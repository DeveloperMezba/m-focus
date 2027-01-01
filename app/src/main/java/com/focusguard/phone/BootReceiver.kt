package com.focusguard.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Restore the foreground session service after boot or keep its wall deadline in sync after clock changes. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> Session.syncWallDeadline(c)
            Intent.ACTION_BOOT_COMPLETED -> Unit // elapsedRealtime is reset; Session performs bounded reboot recovery.
            else -> return
        }
        if (Session.isActive(c)) {
            runCatching { ContextCompat.startForegroundService(c, Intent(c, KeepAliveService::class.java)) }
        } else {
            runCatching { c.stopService(Intent(c, KeepAliveService::class.java)) }
        }
    }
}
