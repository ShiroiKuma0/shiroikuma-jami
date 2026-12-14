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
package cx.ring.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.util.Log
import androidx.core.content.ContextCompat
import cx.ring.application.JamiApplication
import cx.ring.backup.JamiBackupAgent
import cx.ring.utils.MemoryGuard

/**
 * SK-MEMGUARD: the alarm [MemoryGuard.restart] set before the process ended itself. Receiving it is
 * what starts the new process — the application's own start brings the daemon and the accounts up.
 * The short foreground service is the one the boot receiver uses, for the same reason: it gives the
 * accounts time to register before the system may put the process aside again.
 */
class MemoryGuardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (context.applicationContext !is JamiApplication || JamiBackupAgent.isActive) return
        MemoryGuard.onRestarted(context)
        try {
            ContextCompat.startForegroundService(context, Intent(SyncService.ACTION_START)
                .setClass(context, SyncService::class.java)
                .putExtra(SyncService.EXTRA_TIMEOUT, 20 * DateUtils.SECOND_IN_MILLIS))
        } catch (e: Exception) {
            Log.e(TAG, "Could not start the service after a memory restart", e)
        }
    }

    companion object {
        private val TAG = MemoryGuardReceiver::class.simpleName!!
    }
}
