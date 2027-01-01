/*
 * 白い熊 fork (sk): the sending behind the small window of SkSendActivity. Each part — a file, the shared
 * text or link, the message — is an entry of its own in the chat, and each waits until the one before it
 * is in the chat, which the daemon says by the message coming back with our own address: so every
 * receiver has them in this order. It belongs to the process, not to the window, and goes on when the
 * window is closed; only the copying of the files needs the window, whose right to read them it uses.
 */
package cx.ring.sk

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import cx.ring.R
import cx.ring.utils.Flash
import net.jami.model.Conversation
import net.jami.services.BridgeTap
import net.jami.services.BridgeTaps
import net.jami.services.ConversationFacade
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class SkChatSend(private val app: Context, private val facade: ConversationFacade, private val conversation: Conversation, private val owner: String) {
    enum class Stage { COPYING, SENDING, SENT, FAILED, CANCELLED }

    /** Something to send; [name] is what the window calls it. */
    sealed class Part(val name: String)
    class Words(val text: String) : Part(text)
    class Sent(val uri: Uri, name: String, val size: Long) : Part(name)

    val id: String = UUID.randomUUID().toString()
    @Volatile var stage = Stage.COPYING; private set
    /** The part that is being copied or sent, from 0. */
    @Volatile var at = 0; private set
    @Volatile var parts: List<Part> = emptyList(); private set
    /** The window; without one the end is said in a notice. */
    @Volatile var watcher: (() -> Unit)? = null
    @Volatile private var cancelled = false
    private val main = Handler(Looper.getMainLooper())
    private val directory = File(app.cacheDir, "chat-send-$id")

    fun cancel() { if (stage == Stage.COPYING) cancelled = true }

    private fun tell(to: Stage, n: Int) {
        stage = to; at = n
        main.post {
            val w = watcher
            if (w != null) w() else if (to == Stage.FAILED) Flash.show(app, app.getString(R.string.sk_send_failed) + "\n" + missing().joinToString("\n") { it.name.take(60) })
            if (to >= Stage.SENT) main.postDelayed({ running.remove(id) }, 60_000)
        }
    }

    /** What did not get into the chat. */
    fun missing(): List<Part> = parts.drop(at)

    fun start(parts: List<Part>) {
        this.parts = parts
        running[id] = this
        thread(name = "sk-chat-send") {
            try {
                val copies = HashMap<Part, File>()
                parts.forEachIndexed { i, p ->
                    if (p is Sent) { tell(Stage.COPYING, i); copies[p] = copy(p, i) ?: run { tell(if (cancelled) Stage.CANCELLED else Stage.FAILED, 0); return@thread } }
                }
                if (cancelled) { tell(Stage.CANCELLED, 0); return@thread }
                parts.forEachIndexed { i, p ->
                    tell(Stage.SENDING, i)
                    if (!put(p, copies[p])) { tell(Stage.FAILED, i); return@thread }
                }
                tell(Stage.SENT, parts.size)
            } catch (e: Throwable) {
                Log.e(TAG, "sending into a chat failed", e)
                tell(Stage.FAILED, if (stage == Stage.SENDING) at else 0)
            } finally {
                directory.deleteRecursively()
            }
        }
    }

    private fun copy(p: Sent, n: Int): File? = runCatching {
        val to = File(File(directory, n.toString()).apply { mkdirs() }, p.name.replace(Regex("[/\\p{Cntrl}]"), "_").trim().ifEmpty { "file" }.let { if (it == "." || it == "..") "file" else it })
        app.contentResolver.openInputStream(p.uri)!!.use { from ->
            to.outputStream().use { out ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    if (cancelled) return null
                    val r = from.read(buffer)
                    if (r < 0) break
                    out.write(buffer, 0, r)
                }
            }
        }
        to
    }.onFailure { Log.e(TAG, "a shared file cannot be read", it) }.getOrNull()

    /** Hands one part to the daemon and waits until it stands in the chat. */
    private fun put(p: Part, file: File?): Boolean {
        val there = CountDownLatch(1)
        val size = file?.length()
        val account = conversation.accountId
        val chat = conversation.uri.rawRingId
        val tap = object : BridgeTap {
            override fun onMessage(accountId: String, conversationId: String, id: String, type: String, body: Map<String, String>, editions: Int, updated: Boolean) {
                if (updated || accountId != account || conversationId != chat || body["author"] != owner) return
                val ours = if (p is Words) type == "text/plain" && body["body"] == p.text
                    else type == "application/data-transfer+json" && body["totalSize"] == size.toString()
                if (ours) there.countDown()
            }
            override fun onReaction(accountId: String, conversationId: String, messageId: String, reaction: Map<String, String>) {}
            override fun onReactionRemoved(accountId: String, conversationId: String, messageId: String, reactionId: String) {}
            override fun onTransfer(accountId: String, conversationId: String, interactionId: String, fileId: String, eventCode: Int) {}
        }
        BridgeTaps.others += tap
        try {
            if (p is Words) facade.sendTextMessage(conversation, conversation.uri, p.text).blockingAwait()
            else facade.sendFile(conversation, conversation.uri, file!!).blockingAwait()
            // The daemon reads the whole file for its checksum before it stands in the chat.
            return there.await(30 + (size ?: 0) / 2_000_000, TimeUnit.SECONDS)
        } finally {
            BridgeTaps.others -= tap
        }
    }

    companion object {
        private const val TAG = "SkChatSend"
        private val running = ConcurrentHashMap<String, SkChatSend>()
        fun of(id: String?): SkChatSend? = id?.let { running[it] }

        /** The name and size of a shared file; not for the main thread. */
        fun look(c: Context, uri: Uri): Sent {
            var name: String? = null
            var size = -1L
            runCatching {
                c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { q ->
                    if (q.moveToFirst()) {
                        q.getColumnIndex(OpenableColumns.DISPLAY_NAME).let { if (it >= 0) name = q.getString(it) }
                        q.getColumnIndex(OpenableColumns.SIZE).let { if (it >= 0 && !q.isNull(it)) size = q.getLong(it) }
                    }
                }
            }
            return Sent(uri, name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file", size)
        }
    }
}
