/*
 *  shiroikuma.jami fork, SK-CONVHEADER (白い熊, 2026-12-15): when a contact was last connected, for the
 *  line under the conversation's header (“offline · seen yesterday 22:40”).
 *
 *  Jami keeps no such time. This records what this phone saw: a contact counts as seen while it is
 *  connected (a yellow dot), and the time is kept when it stops being connected. While the accounts sleep
 *  nothing is seen, so the time is the last one this phone observed, not necessarily the contact's last.
 */
package cx.ring.utils

import android.content.Context
import android.content.SharedPreferences
import net.jami.model.Contact
import java.util.concurrent.ConcurrentHashMap

object SkLastSeen {
    private const val PREFS = "sk_last_seen"
    private const val WRITE_EVERY_MS = 60_000L
    private var prefs: SharedPreferences? = null
    private val lastWrite = ConcurrentHashMap<String, Long>()

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        Contact.skPresenceHook = { peer, before, now ->
            if (now == Contact.PresenceStatus.CONNECTED) note(peer)
            else if (before == Contact.PresenceStatus.CONNECTED) note(peer, force = true)
        }
    }

    /** The contact is connected now (or has just stopped being). */
    fun note(peer: String, force: Boolean = false) {
        val p = prefs ?: return
        val now = System.currentTimeMillis()
        if (!force && now - (lastWrite[peer] ?: 0L) < WRITE_EVERY_MS) return
        lastWrite[peer] = now
        p.edit().putLong(peer, now).apply()
    }

    fun get(peer: String): Long? = prefs?.getLong(peer, 0L)?.takeIf { it > 0L }
}
