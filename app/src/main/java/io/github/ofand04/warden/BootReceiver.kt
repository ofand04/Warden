package io.github.ofand04.warden

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager


/*
 * Re-arms the guard after a reboot or an app update if it was switched on.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (!prefs.getBoolean(Keys.STATE_ARMED, false) && !prefs.getBoolean(Keys.STATE_ALARM_ACTIVE, false)) return
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, GuardService::class.java).setAction(Keys.ACTION_RESTORE),
            )
        }
    }
}
