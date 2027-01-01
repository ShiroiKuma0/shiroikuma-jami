/*
 * 白い熊 fork (sk): the chats that may be shared to directly, from another app or from this app's own share
 * dialog (the black-yellow skill, "Direct targets in another app — the contract"). The other app keeps
 * an opaque text and hands it back with every share: the account by its id and by its own address (the
 * id can change when a backup is restored), the conversation, the other person of a chat of two, and a
 * random token that is bound to that very chat. Without a token that stands here nothing is sent; taking
 * a chat off the list on the UI page revokes it. The tokens do not travel in the export.
 */
package cx.ring.sk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import cx.ring.R
import cx.ring.utils.ProtectedContactsPrefs
import cx.ring.views.AvatarDrawable
import net.jami.model.Account
import net.jami.smartlist.ConversationItemViewModel
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID

object SkChatTargets {
    private const val PREFS = "shiroikuma_share_targets"
    const val ICON_PX = 96

    /** What the text of a destination says. */
    class Destination(val accountId: String, val owner: String, val conversation: String, val peer: String, val token: String)

    /** A chat that was given out. */
    class Given(val token: String, val label: String)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun bound(owner: String, conversation: String) = "$owner/$conversation"

    /** The text that stands for this chat; the same token as before where the chat was given out already. */
    @Synchronized
    fun give(c: Context, account: Account, vm: ConversationItemViewModel, label: String): String {
        val owner = account.username.orEmpty()
        val conversation = vm.uri.rawRingId
        val chat = bound(owner, conversation)
        val token = prefs(c).all.keys.firstOrNull { entry(c, it)?.optString("chat") == chat } ?: UUID.randomUUID().toString()
        prefs(c).edit(commit = true) { putString(token, JSONObject().put("chat", chat).put("label", label).toString()) }
        val peer = if (vm.isGroup()) "" else vm.contacts.firstOrNull { !it.contact.isUser }?.contact?.uri?.rawRingId.orEmpty()
        return JSONObject().put("a", account.accountId).put("o", owner).put("c", conversation).put("p", peer).put("t", token).toString()
    }

    private fun entry(c: Context, token: String): JSONObject? = runCatching { JSONObject(prefs(c).getString(token, null)!!) }.getOrNull()

    fun read(text: String?): Destination? = runCatching {
        val o = JSONObject(text!!)
        Destination(o.getString("a"), o.getString("o"), o.getString("c"), o.optString("p"), o.getString("t"))
    }.getOrNull()

    /** Whether the token was given out for this very chat. */
    fun allowed(c: Context, d: Destination): Boolean = entry(c, d.token)?.optString("chat") == bound(d.owner, d.conversation)

    fun given(c: Context): List<Given> = prefs(c).all.keys.mapNotNull { t -> entry(c, t)?.let { Given(t, it.optString("label")) } }.sortedBy { it.label }

    fun revoke(c: Context, token: String) = prefs(c).edit { remove(token) }

    /** The name on the pill: a group is marked as one, and the [account] stands behind where there are several. */
    fun label(c: Context, vm: ConversationItemViewModel, account: String?): String =
        (if (vm.isGroup()) c.getString(R.string.sk_target_group, vm.title) else vm.title) + if (account.isNullOrEmpty()) "" else " · $account"

    /** Protected: the contact, or any member of a group, by address or by registered name, as for the notifications. */
    fun isProtected(c: Context, vm: ConversationItemViewModel): Boolean = vm.contacts.any { m ->
        !m.contact.isUser && (ProtectedContactsPrefs.isProtected(c, m.contact.uri.uri) || ProtectedContactsPrefs.isProtected(c, m.contact.uri.rawRingId) ||
            m.registeredName?.let { ProtectedContactsPrefs.isProtected(c, it) } == true)
    }

    fun avatar(c: Context, vm: ConversationItemViewModel): AvatarDrawable =
        AvatarDrawable.Builder().withViewModel(vm).withCircleCrop(true).withPresence(false).build(c)

    /** The chat's picture as a PNG for the pill; whoever shows it puts the app's icon at its corner. */
    fun picture(c: Context, vm: ConversationItemViewModel): ByteArray {
        val bitmap = createBitmap(ICON_PX, ICON_PX)
        avatar(c, vm).apply { setBounds(0, 0, ICON_PX, ICON_PX); draw(Canvas(bitmap)) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}
