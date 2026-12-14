/*
 *  Copyright (C) 2026 白い熊 (ShiroiKuma0)
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package cx.ring.utils

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import cx.ring.service.MemoryGuardReceiver
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * SK-MEMGUARD (2026-12-13). The daemon's native heap grows with uptime and nothing inside a running
 * process can give it back: measured on the Master, about 100 MB after a start, 430 MB after four
 * days in November, 900 MB after three and a half days in December (1.07 GB resident, the second
 * largest process on a phone that was short of memory). The cause found on 2026-12-14 — OpenDHT's
 * listen requests owning themselves, cured by `patches/opendht-listen-request-cycle.patch` — is
 * one leak; this guard is the bound for whatever else grows, and for that one should the patch
 * ever be lost in a sync.
 *
 * The bound: when the native heap is over the limit, the
 * process ends itself at a moment when nothing can be lost — every account is asleep for the
 * background optimization, so there is no call, no transfer, no message waiting and nothing on
 * screen (the caller, [cx.ring.application.JamiApplication], checks all of that) — and an alarm
 * three seconds ahead starts it again. A fresh process registers every account, which is the
 * reachable state; the next push sends them back to sleep as usual.
 *
 * The figure is read from the runtime itself, never from a diagnostic file or switch.
 */
object MemoryGuard {
    const val DEFAULT_LIMIT_MB = 500
    const val MIN_LIMIT_MB = 300
    const val MAX_LIMIT_MB = 4000

    /** A process younger than this is never restarted by the limit: whatever the heap holds, it is
     *  not the slow growth this guards against, and a limit set below the resting footprint must
     *  not become a restart loop. */
    private const val MIN_UPTIME_MS = 6 * 3_600_000L
    private const val RESTART_DELAY_MS = 3_000L

    private val startElapsed = SystemClock.elapsedRealtime()

    /** The daemon's (native) heap, allocated bytes, in MB. One cheap call. */
    fun nativeMb(): Int = (Debug.getNativeHeapAllocatedSize() shr 20).toInt()

    fun uptimeMs(): Long = SystemClock.elapsedRealtime() - startElapsed

    fun uptimeLabel(): String {
        val m = uptimeMs() / 60_000
        return if (m >= 1440) "${m / 1440}d ${(m % 1440) / 60}h" else "${m / 60}h ${m % 60}m"
    }

    /** True when the switch is on, the heap is over the limit and the process is old enough. */
    fun isDue(c: Context): Boolean =
        UiPrefs.isMemoryGuardOn(c) && uptimeMs() >= MIN_UPTIME_MS && nativeMb() >= UiPrefs.getMemoryGuardLimitMb(c)

    /**
     * Ends this process and has it started again by an alarm. The caller has made sure that the
     * moment is safe. [reason] goes into the recovery log, which is where every restart is recorded.
     */
    fun restart(c: Context, reason: String) {
        val app = c.applicationContext
        val mb = nativeMb()
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            app, 0, Intent(app, MemoryGuardReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val at = SystemClock.elapsedRealtime() + RESTART_DELAY_MS
        val type = AlarmManager.ELAPSED_REALTIME_WAKEUP
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms())
                am.setExactAndAllowWhileIdle(type, at, pi)
            else
                am.setAndAllowWhileIdle(type, at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(type, at, pi)
        }
        UiPrefs.setMemoryGuardLast(app, System.currentTimeMillis(), mb)
        log(app, "memory guard: restarting the process — daemon memory $mb MB after ${uptimeLabel()} ($reason)")
        // The log and the mark are written asynchronously; give them a moment before the exit.
        Handler(Looper.getMainLooper()).postDelayed({ Runtime.getRuntime().exit(0) }, 800L)
    }

    /** Called by the receiver in the new process. */
    fun onRestarted(c: Context) {
        val app = c.applicationContext
        val at = UiPrefs.getMemoryGuardLastAt(app)
        val gap = if (at > 0L) (System.currentTimeMillis() - at) / 1000 else -1L
        log(app, "memory guard: process started again after ${gap}s — daemon memory ${nativeMb()} MB")
    }

    private fun log(c: Context, line: String) = runCatching {
        // Made per use: a formatter kept in a field keeps the time zone it was created in.
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        UiPrefs.appendRecoveryLog(c, "$ts  $line")
    }
}
