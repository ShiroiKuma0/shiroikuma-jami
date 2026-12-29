package cx.ring.automation

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import cx.ring.client.ConversationActivity
import cx.ring.client.HomeActivity
import cx.ring.service.DRingService
import cx.ring.utils.ConversationPath
import dagger.hilt.android.AndroidEntryPoint
import net.jami.model.Uri
import net.jami.services.AccountService
import javax.inject.Inject

/**
 * Opens a conversation again from the link that [ScreenShown] gave a screenshot.
 *
 * `Intent(ACTION_VIEW, Uri.parse(link)).setPackage(this app)` lands here. It is exported, and it is
 * deliberately token-free: it can only OPEN a conversation, never send, call or change anything, so
 * it is not one of the token-gated intents of [AutomationActivity].
 *
 * If the conversation is gone (the account is loaded and no such conversation is in it), the list
 * opens instead. A link that does not parse opens the list too. Nothing here crashes on a bad link.
 * Translucent and without history, like [AutomationActivity]: it shows nothing of its own.
 */
@AndroidEntryPoint
class ConversationLinkActivity : ComponentActivity() {

    @Inject
    lateinit var accountService: AccountService

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            open(intent?.data)
        } catch (e: Exception) {
            Log.w(TAG, "conversation link failed", e)
            openList()
        }
        finish()
    }

    private fun open(data: android.net.Uri?) {
        val segments = data
            ?.takeIf { it.scheme == ScreenShown.LINK_SCHEME && it.host == ScreenShown.LINK_HOST }
            ?.pathSegments.orEmpty()
        val account = segments.getOrNull(0)
        val conversation = segments.getOrNull(1)
        if (account.isNullOrEmpty() || conversation.isNullOrEmpty()) {
            openList()
            return
        }

        // The daemon may still be starting; the same start as the other entry points.
        try {
            startService(Intent(this, DRingService::class.java))
        } catch (e: Exception) {
            Log.w(TAG, "could not start daemon service", e)
        }

        // Only a loaded account can say that a conversation is gone; before it loads, the link
        // is trusted and the conversation screen decides.
        val loaded = accountService.getAccount(account)
        if (loaded != null && loaded.getByUri(Uri.fromString(conversation)) == null) {
            openList()
            return
        }

        startActivity(
            Intent(Intent.ACTION_VIEW, ConversationPath.toUri(account, Uri.fromString(conversation)),
                this, ConversationActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun openList() {
        startActivity(Intent(this, HomeActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        private val TAG = ConversationLinkActivity::class.java.simpleName
    }
}
