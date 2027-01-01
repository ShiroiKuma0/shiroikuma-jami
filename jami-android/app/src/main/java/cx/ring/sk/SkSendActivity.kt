/*
 * 白い熊 fork (sk): the small window that sends what another app shares into one chat, over that app and
 * never as Jami's full window (the black-yellow skill, "白い熊 GNU Jami — a chat as a direct target"). It
 * shows the chat, what is sent and a message to write; nothing goes out before "Send". The item goes
 * first and the message after it, or the other way round with the switch, which is off every time.
 * What is forwarded from one of our own chats comes here too, from Jami's own list of chats: one or
 * several messages, each sent on its own, in the order in which they were marked.
 */
package cx.ring.sk

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import cx.ring.R
import cx.ring.application.JamiApplication
import cx.ring.client.ShareActivity
import cx.ring.services.VCardServiceImpl
import cx.ring.utils.ContentUri
import cx.ring.utils.ContentUri.getShareItems
import cx.ring.utils.ConversationPath
import cx.ring.utils.DeviceUtils
import cx.ring.utils.DialogTheme
import cx.ring.utils.Flash
import cx.ring.utils.showThemed
import dagger.hilt.android.AndroidEntryPoint
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import net.jami.model.Account
import net.jami.model.Conversation
import net.jami.services.AccountService
import net.jami.services.ContactService
import net.jami.services.ConversationFacade
import net.jami.smartlist.ConversationItemViewModel
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@AndroidEntryPoint
class SkSendActivity : AppCompatActivity() {
    @Inject lateinit var accounts: AccountService
    @Inject lateinit var contacts: ContactService
    @Inject lateinit var facade: ConversationFacade

    private class Gone : Exception()
    private class Off(val account: String) : Exception()
    private class Chat(val conversation: Conversation, val vm: ConversationItemViewModel, val account: String, val owner: String)

    private val bag = CompositeDisposable()
    private var uris: List<Uri> = emptyList()
    private var words = ""
    private var files: List<SkChatSend.Sent> = emptyList()
    /** Forwarded from a chat of ours into the one that was picked in our own list. */
    private var picked: ConversationPath? = null
    private var forwarded: List<ContentUri.ShareItem> = emptyList()
    private var ordered: List<SkChatSend.Part> = emptyList()
    private var chat: Chat? = null
    private var job: SkChatSend? = null

    private lateinit var dialog: AlertDialog
    private lateinit var who: LinearLayout
    private lateinit var item: LinearLayout
    private lateinit var writing: LinearLayout
    private lateinit var message: EditText
    private lateinit var before: SwitchCompat
    private lateinit var says: TextView
    private lateinit var foot: SkFlow

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val old = savedInstanceState?.getString(STATE_JOB)
        if (old != null) {
            // Sent is sent: a window that comes back only looks at what is running.
            job = SkChatSend.of(old)
            if (job == null) { finish(); return }
        }
        val inside = intent.getStringExtra(EXTRA_INSIDE) == INSIDE
        // A file of this app is taken from this app only: another one must not have it sent for it.
        if (inside) picked = ConversationPath.fromBundle(intent.extras)
        if (picked != null) forwarded = intent.getShareItems(this)
        uris = intent.getShareItems(this).mapNotNull { it.data }.filter { inside || it.authority?.substringAfterLast('@')?.startsWith(packageName) != true }
        words = if (picked != null) "" else intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (job == null && forwarded.isEmpty() && uris.isEmpty() && words.isEmpty()) { Flash.show(applicationContext, R.string.sk_send_nothing); finish(); return }
        build(savedInstanceState?.getString(STATE_TEXT).orEmpty())
        job?.let { it.watcher = ::draw; draw(); return }
        JamiApplication.instance?.startDaemon(this)
        say(R.string.sk_send_starting)
        val d = picked?.let { SkChatTargets.Destination(it.accountId, "", it.conversationUri.rawRingId, "", "") } ?: SkChatTargets.read(intent.getStringExtra(SkShareLinks.EXTRA_DESTINATION))
        if (d == null || picked == null && !SkChatTargets.allowed(this, d)) { failed(Gone()); return }
        bag.add(find(d).zipWith(Single.fromCallable(::parts).subscribeOn(Schedulers.io())) { c, p -> c to p }
            .observeOn(DeviceUtils.uiScheduler)
            .subscribe({ (c, p) -> chat = c; ordered = p; files = p.filterIsInstance<SkChatSend.Sent>(); ready() }, ::failed))
    }

    /** What is sent, in its order; not for the main thread. */
    private fun parts(): List<SkChatSend.Part> =
        if (picked != null) forwarded.mapNotNull { i -> i.data?.let { SkChatSend.look(this, it) } ?: i.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { SkChatSend.Words(it) } }
        else uris.map { SkChatSend.look(this, it) } + if (words.isNotEmpty()) listOf(SkChatSend.Words(words)) else emptyList()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        job?.let { outState.putString(STATE_JOB, it.id) }
        if (::message.isInitialized) outState.putString(STATE_TEXT, message.text.toString())
    }

    override fun onDestroy() {
        bag.clear()
        job?.watcher = null
        // the right to read the files ends with this window
        if (isFinishing) job?.cancel()
        if (::dialog.isInitialized) dialog.dismiss()
        super.onDestroy()
    }

    // ---- the chat

    /** The account by its id, else by its own address, then the conversation; the process may just have begun. */
    private fun find(d: SkChatTargets.Destination): Single<Chat> = accounts.observableAccountList
        .filter { it.isNotEmpty() }.firstOrError().timeout(20, TimeUnit.SECONDS)
        .flatMap { all ->
            val account = all.firstOrNull { it.accountId == d.accountId && (picked != null || it.username == d.owner) } ?: all.firstOrNull { it.username == d.owner } ?: throw Gone()
            if (!account.isEnabled) throw Off(account.displayUsername ?: account.accountId)
            account.getConversationsSubject().filter { it.isNotEmpty() }.firstOrError().timeout(15, TimeUnit.SECONDS).flatMap { list ->
                val found = account.getSwarm(d.conversation) ?: list.firstOrNull { c -> d.peer.isNotEmpty() && c.isSwarm && !c.mode.blockingFirst().isGroup && c.contacts.any { !it.isUser && it.uri.rawRingId == d.peer } } ?: throw Gone()
                contacts.getLoadedConversation(found).zipWith(name(account)) { vm, name -> Chat(found, vm, name, account.username.orEmpty()) }
            }
        }

    private fun name(account: Account): Single<String> = VCardServiceImpl.loadProfile(this, account).firstOrError()
        .map { it.displayName?.takeIf { n -> n.isNotBlank() } ?: account.displayUsername ?: account.accountId }
        .onErrorReturnItem(account.displayUsername ?: account.accountId)

    private fun failed(e: Throwable) {
        when (e) {
            is Gone -> { Flash.show(applicationContext, R.string.sk_send_gone); otherwise() }
            is Off -> { say(getString(R.string.sk_send_off, e.account), SkRole.DANGER); buttons(R.string.sk_send_otherwise to ::otherwise) }
            else -> { Log.e(TAG, "the chat cannot be opened", e); say(getString(R.string.sk_send_not_ready), SkRole.DANGER); buttons(R.string.sk_send_otherwise to ::otherwise) }
        }
    }

    /** Jami's ordinary share screen, with what was shared. */
    private fun otherwise() {
        if (picked != null) {
            startActivity(Intent(intent).setClass(this, ShareActivity::class.java).apply { removeExtra(ConversationPath.KEY_ACCOUNT_ID); removeExtra(ConversationPath.KEY_CONVERSATION_URI) })
            finish()
            return
        }
        val send = Intent(if (uris.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).setClass(this, ShareActivity::class.java).setType(intent.type ?: if (uris.isEmpty()) "text/plain" else "*/*")
        if (intent.getStringExtra(EXTRA_INSIDE) == INSIDE) send.putExtra(EXTRA_INSIDE, INSIDE)
        if (words.isNotEmpty()) send.putExtra(Intent.EXTRA_TEXT, words)
        if (uris.isNotEmpty()) {
            if (uris.size > 1) send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)) else send.putExtra(Intent.EXTRA_STREAM, uris[0])
            send.clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(send)
        finish()
    }

    // ---- the window

    private fun build(text: String) {
        val note = skColor(SkRole.TEXT_SECONDARY)
        who = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        item = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = skBox(context, skColor(SkRole.DIVIDER), 1.25f, 14f)
            setPadding(skDp(12f), skDp(10f), skDp(12f), skDp(10f))
            visibility = View.GONE
        }
        message = EditText(this).apply {
            background = skBox(context, skColor(SkRole.FIELD_FRAME), 1.25f, 14f)
            setPadding(skDp(12f), skDp(10f), skDp(12f), skDp(10f))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(skColor(SkRole.FIELD_TEXT))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 5
            contentDescription = getString(R.string.sk_send_message)
            setText(text)
        }
        before = SwitchCompat(this).apply { setText(R.string.sk_send_message_first); setTextColor(skColor(SkRole.DIALOG_TEXT)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); isSaveEnabled = false; SkSwitches.style(this) }
        writing = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(skText(context, getString(R.string.sk_send_message), 13f, note), LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = skDp(4f) })
            addView(message, LinearLayout.LayoutParams(FILL, WRAP))
            addView(before, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = skDp(10f) })
        }
        says = skText(this, "", 15f, note, line = 20f)
        foot = SkFlow(this, skDp(10f), skDp(8f), atEnd = true)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(skDp(20f), skDp(8f), skDp(20f), skDp(16f))
            fun row(v: View) = addView(v, LinearLayout.LayoutParams(FILL, WRAP).apply { if (childCount > 0) topMargin = skDp(10f) })
            row(who); row(item); row(writing); row(says); row(foot)
        }
        dialog = DialogTheme.builder(this).setTitle(R.string.sk_send_title).setIcon(R.mipmap.ic_launcher)
            .setView(ScrollView(this).apply { addView(column) }).setCancelable(false).showThemed()
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnKeyListener { _, code, e -> (code == android.view.KeyEvent.KEYCODE_BACK).also { if (it && e.action == android.view.KeyEvent.ACTION_UP) leave() } }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        buttons()
    }

    /** Back and Cancel: while the files are copied it stops that, afterwards it only closes the window. */
    private fun leave() { finish() }

    private fun say(text: Int) = say(getString(text), SkRole.TEXT_SECONDARY)
    private fun say(text: String?, role: SkRole) {
        says.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        says.text = text
        says.setTextColor(skColor(role))
    }

    /** Cancel, or Close where nothing can be stopped any more, and the [main] action. */
    private fun buttons(main: Pair<Int, () -> Unit>? = null, cancel: Int = android.R.string.cancel) {
        foot.removeAllViews()
        foot.addView(TextView(this).apply { applySkPill(); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); setText(cancel); setOnClickListener { leave() } })
        main?.let { (label, run) -> foot.addView(skActionPill(this, getString(label), if (label == R.string.sk_send_send) R.drawable.baseline_send_24 else R.drawable.sk_ic_f_file, skColor(SkRole.MENU_ICON_VIEW), 16f, main = true) { run() }) }
    }

    private fun ready() {
        val c = chat ?: return
        who.removeAllViews()
        who.addView(FrameLayout(this).apply {
            addView(ImageView(context).apply { setImageDrawable(SkChatTargets.avatar(context, c.vm)) }, FrameLayout.LayoutParams(skDp(48f), skDp(48f)))
            addView(ImageView(context).apply { setImageResource(R.mipmap.ic_launcher) }, FrameLayout.LayoutParams(skDp(18f), skDp(18f), Gravity.BOTTOM or Gravity.RIGHT))
        }, LinearLayout.LayoutParams(skDp(48f), skDp(48f)))
        who.addView(two(SkChatTargets.label(this, c.vm, null), 18f, true, c.account), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = skDp(12f) })
        who.visibility = View.VISIBLE

        // what is sent: one thing by its name, several by their number
        item.removeAllViews()
        val known = files.filter { it.size >= 0 }.sumOf { it.size }
        val size = if (known > 0) SkDisk.size(known) else ""
        val subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()?.trim().orEmpty()
        val (title, below) = when {
            files.size == 1 -> files[0].name to listOf(size, words).filter { it.isNotEmpty() }.joinToString("\n")
            files.isNotEmpty() -> resources.getQuantityString(R.plurals.sk_send_files, files.size, files.size) to listOf(size, words).filter { it.isNotEmpty() }.joinToString("\n")
            picked != null -> ordered.firstOrNull()?.name.orEmpty() to ""
            subject.isNotEmpty() && subject != words -> subject to words
            else -> words to ""
        }
        if (picked != null && ordered.size > 1) item.addView(numbered(), LinearLayout.LayoutParams(FILL, WRAP)) else {
        item.addView(skIconView(this, if (files.isEmpty()) R.drawable.sk_ic_f_text_file else skFileIcon(files[0].name), skColor(SkRole.MENU_ICON_VIEW)), LinearLayout.LayoutParams(skDp(24f), skDp(24f)))
        item.addView(two(title, 15f, false, below), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = skDp(12f) })
        }
        item.visibility = View.VISIBLE
        writing.visibility = View.VISIBLE
        say(null, SkRole.TEXT_SECONDARY)
        buttons(R.string.sk_send_send to ::go)
    }

    /** Several forwarded messages, each with the number it was marked with. */
    private fun numbered() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        ordered.forEachIndexed { n, p ->
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(skText(context, "${n + 1}", 13f, skColor(SkRole.MARK_ON), true).apply {
                    gravity = Gravity.CENTER
                    minWidth = skDp(24f); minHeight = skDp(24f)
                    setPadding(skDp(6f), 0, skDp(6f), 0)
                    background = skBox(context, skColor(SkRole.MARK_ON), 2f, 12f)
                }, LinearLayout.LayoutParams(WRAP, WRAP))
                addView(skIconView(context, if (p is SkChatSend.Sent) skFileIcon(p.name) else R.drawable.sk_ic_f_text_file, skColor(SkRole.MENU_ICON_VIEW)), LinearLayout.LayoutParams(skDp(24f), skDp(24f)).apply { marginStart = skDp(8f) })
                addView(skText(context, p.name, 15f, skColor(SkRole.DIALOG_TEXT), lines = 2), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = skDp(8f) })
            }, LinearLayout.LayoutParams(FILL, WRAP).apply { if (n > 0) topMargin = skDp(8f) })
        }
    }

    private fun two(first: String, sp: Float, bold: Boolean, second: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(skText(context, first, sp, skColor(SkRole.DIALOG_TEXT), bold, lines = 3))
        if (second.isNotEmpty()) addView(skText(context, second, 13f, skColor(SkRole.TEXT_SECONDARY), lines = 3), LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = skDp(2f) })
    }

    private fun go() {
        val c = chat ?: return
        if (job != null) return
        val written = message.text.toString().trim().let { if (it.isEmpty()) emptyList() else listOf(SkChatSend.Words(it)) }
        val send = SkChatSend(applicationContext, facade, c.conversation, c.owner)
        job = send
        send.watcher = ::draw
        send.start(if (before.isChecked) written + ordered else ordered + written)
        draw()
    }

    private fun draw() {
        val j = job ?: return
        writing.visibility = View.GONE
        val n = getString(R.string.sk_send_of, minOf(j.at + 1, j.parts.size), j.parts.size)
        when (j.stage) {
            SkChatSend.Stage.COPYING -> { say(getString(R.string.sk_send_copying) + "  " + n, SkRole.TEXT_SECONDARY); buttons() }
            SkChatSend.Stage.SENDING -> { say(getString(R.string.sk_send_sending) + "  " + n, SkRole.TEXT_SECONDARY); buttons(cancel = R.string.sk_set_close) }
            SkChatSend.Stage.SENT -> { say(getString(R.string.sk_send_sent), SkRole.DIALOG_TEXT); buttons(cancel = R.string.sk_set_close); foot.postDelayed({ finish() }, 1200) }
            SkChatSend.Stage.FAILED -> { say(getString(R.string.sk_send_failed) + "\n" + j.missing().joinToString("\n") { "– " + it.name.replace('\n', ' ').take(80) }, SkRole.DANGER); buttons(cancel = R.string.sk_set_close) }
            SkChatSend.Stage.CANCELLED -> finish()
        }
    }

    companion object {
        private const val TAG = "SkSendActivity"
        private const val STATE_JOB = "job"
        private const val STATE_TEXT = "text"
        /** Says that this app itself shares; true of this process only, and no other app can know it. */
        internal const val EXTRA_INSIDE = "sk.inside"
        internal val INSIDE: String = UUID.randomUUID().toString()
    }
}
