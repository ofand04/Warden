package io.github.ofand04.warden

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        if (!prefs.armed && !prefs.alarmActive) return
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, GuardService::class.java).setAction(GuardService.ACTION_RESTORE),
            )
        }
    }
}
