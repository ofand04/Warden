package io.github.ofand04.warden

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

object Power {
    private fun plugType(context: Context): Int {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    }

    fun isPlugged(context: Context): Boolean = plugType(context) != 0

    fun label(context: Context): String = labelFor(plugType(context))

    fun labelFor(type: Int): String = when (type) {
        BatteryManager.BATTERY_PLUGGED_AC -> "AC"
        BatteryManager.BATTERY_PLUGGED_USB -> "USB"
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
        0 -> ""
        else -> "Power"
    }

    fun typeFrom(intent: Intent?): Int = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
}
