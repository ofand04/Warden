package io.github.ofand04.warden

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat

object Notif {
    const val CH_GUARD = "guard"
    const val CH_ALARM = "alarm"
    const val ID_GUARD = 41

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CH_GUARD, "Protection status", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALARM, "Alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    private fun openApp(context: Context, action: String? = null): PendingIntent {
        val i = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (action != null) this.action = action
        }
        return PendingIntent.getActivity(
            context, if (action == null) 0 else 1, i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    fun armed(
        context: Context,
        degraded: Boolean,
        cameraPermission: Boolean = true,
        channelReady: Boolean = true,
    ): Notification {
        val detail = when {
            !cameraPermission -> "Siren protection is active; allow camera access for photos."
            !channelReady -> "Siren protection is active; configure Telegram for photo delivery."
            degraded -> "Siren protection is active; open Warden to restore background photo capture."
            else -> "The siren fires if the charger is unplugged."
        }
        return NotificationCompat.Builder(context, CH_GUARD)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle("Warden is armed")
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openApp(context))
            .build()
    }

    fun alarm(context: Context): Notification =
        NotificationCompat.Builder(context, CH_ALARM)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle("Alarm active")
            .setContentText("Enter the phone password to stop the siren.")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openApp(context))
            .build()

}
