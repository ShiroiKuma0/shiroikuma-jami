package cx.ring.automation

import android.content.Context
import android.net.Uri as AndroidUri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import cx.ring.fragments.ConversationFragment
import cx.ring.utils.ConversationPath
import cx.ring.utils.ProtectedContactsPrefs
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * What is on the screen right now, for the provider's `screen_state` method (the 自由作業盤 screenshots).
 *
 * A screenshot keeps a link that opens the conversation again, and nothing else: no message text,
 * no words, no addresses beyond what the link itself needs. The answer is built from the
 * [ConversationFragment] that is resumed, so it describes what the user is looking at, never what
 * was open a while ago.
 *
 * [ConversationFragment] reports itself here in `onResume` and withdraws in `onPause`. Only the
 * main thread touches [shown]; [answer] is called on a binder thread and waits at most
 * [WAIT_MS] for the main thread, then answers `ERROR:busy`.
 */
object ScreenShown {

    /** The scheme of the link. Opens only, sends nothing; see [ConversationLinkActivity]. */
    const val LINK_SCHEME = "jami-view"
    const val LINK_HOST = "conversation"

    /** The whole answer of a call waits no longer than this for the main thread. */
    const val WAIT_MS = 1500L

    private val main = Handler(Looper.getMainLooper())
    private var shown: WeakReference<ConversationFragment>? = null

    /** Main thread only. */
    fun show(fragment: ConversationFragment) {
        shown = WeakReference(fragment)
    }

    /** Main thread only. Withdraws only the fragment that was shown last. */
    fun hide(fragment: ConversationFragment) {
        if (shown?.get() === fragment) shown = null
    }

    /** Binder thread. Never throws: every outcome is a bundle of strings. */
    fun answer(context: Context): Bundle {
        val result = AtomicReference<Bundle?>()
        val done = CountDownLatch(1)
        main.post {
            try {
                result.set(read(context))
            } catch (e: Exception) {
                result.set(error("ERROR:unreadable"))
            } finally {
                done.countDown()
            }
        }
        if (!done.await(WAIT_MS, TimeUnit.MILLISECONDS)) return error("ERROR:busy")
        return result.get() ?: error("ERROR:busy")
    }

    /** Main thread only. */
    private fun read(context: Context): Bundle {
        val fragment = shown?.get() ?: return error(NOTHING)
        if (!fragment.isResumed || !fragment.isAdded) return error(NOTHING)
        val path = ConversationPath.fromBundle(fragment.arguments) ?: return error(NOTHING)
        val title = fragment.screenTitle().orEmpty()

        // A protected contact is answered as private, with nothing about it but the refusal.
        // Protection is by ring id or by registered name; the title bar shows the registered name
        // for most contacts, so both are asked.
        if (ProtectedContactsPrefs.isProtected(context, path.conversationId) ||
            (title.isNotEmpty() && ProtectedContactsPrefs.isProtected(context, title))
        ) {
            return Bundle().apply {
                putString(KEY_RESULT, "ERROR:private")
                putString(KEY_PRIVATE, "true")
            }
        }

        return Bundle().apply {
            putString(KEY_RESULT, "OK")
            putString(KEY_KIND, KIND_CONVERSATION)
            putString(KEY_TITLE, title)
            putString(KEY_URL, linkFor(path.accountId, path.conversationId))
        }
    }

    /** `jami-view://conversation/<account>/<conversation>`, each part percent-encoded. */
    fun linkFor(accountId: String, conversationId: String): String =
        "$LINK_SCHEME://$LINK_HOST/" +
            AndroidUri.encode(accountId) + "/" + AndroidUri.encode(conversationId)

    private fun error(why: String) = Bundle().apply { putString(KEY_RESULT, why) }

    const val KEY_RESULT = "result"
    const val KEY_KIND = "kind"
    const val KEY_TITLE = "title"
    const val KEY_URL = "url"
    const val KEY_PRIVATE = "private"
    const val KIND_CONVERSATION = "conversation"
    private const val NOTHING = "ERROR:no conversation on the screen"
}
