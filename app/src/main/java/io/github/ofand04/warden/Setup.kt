package io.github.ofand04.warden

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat

data class SetupState(
    val camera: Boolean,
    val admin: Boolean,
    val secure: Boolean,
    val notifications: Boolean,
    val battery: Boolean,
    val dnd: Boolean,
) {
    companion object {
        fun read(context: Context): SetupState {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            return SetupState(
                camera = hasCamera(context),
                admin = AdminReceiver.isActive(context),
                secure = km.isDeviceSecure,
                notifications = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED,
                battery = pm.isIgnoringBatteryOptimizations(context.packageName),
                dnd = nm.isNotificationPolicyAccessGranted,
            )
        }

        fun hasCamera(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
    }
}
