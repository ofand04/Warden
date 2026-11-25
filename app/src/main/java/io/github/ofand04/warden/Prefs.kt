package io.github.ofand04.warden

import android.content.Context
import android.content.SharedPreferences

enum class Channel(val label: String) {
    TELEGRAM("Telegram"),
}

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("warden_state", Context.MODE_PRIVATE)

    // These values drive recovery after Android kills and recreates the foreground service.
    // Commit the small state changes synchronously so a sudden process death cannot erase an edge.
    var armed: Boolean
        get() = sp.getBoolean("armed", false)
        set(v) { sp.edit().putBoolean("armed", v).commit() }

    var alarmActive: Boolean
        get() = sp.getBoolean("alarm_active", false)
        set(v) { sp.edit().putBoolean("alarm_active", v).commit() }

    /** Last observed charger state; null means no baseline has been recorded yet. */
    var lastKnownPlugged: Boolean?
        get() = if (sp.contains("power_was_plugged")) sp.getBoolean("power_was_plugged", false) else null
        set(v) {
            val edit = sp.edit()
            if (v == null) edit.remove("power_was_plugged")
            else edit.putBoolean("power_was_plugged", v)
            edit.commit()
        }

    fun armWithBaseline(plugged: Boolean) {
        sp.edit()
            .putBoolean("armed", true)
            .putBoolean("alarm_active", false)
            .putBoolean("power_was_plugged", plugged)
            .commit()
    }

    fun activateAlarm(plugged: Boolean) {
        sp.edit()
            .putBoolean("alarm_active", true)
            .putBoolean("power_was_plugged", plugged)
            .commit()
    }

    fun clearProtection() {
        sp.edit()
            .putBoolean("armed", false)
            .putBoolean("alarm_active", false)
            .remove("power_was_plugged")
            .commit()
    }

    var channel: Channel
        get() = runCatching { Channel.valueOf(sp.getString("channel", null) ?: "") }
            .getOrDefault(Channel.TELEGRAM)
        set(v) = sp.edit().putString("channel", v.name).apply()

    var botToken: String
        get() = sp.getString("bot_token", "") ?: ""
        set(v) = sp.edit().putString("bot_token", v.trim()).apply()

    var chatId: String
        get() = sp.getString("chat_id", "") ?: ""
        set(v) = sp.edit().putString("chat_id", v.trim()).apply()

    /** Keyguard feature mask that was active before the alarm tightened it, or -1 when untouched. */
    var savedKeyguardMask: Int
        get() = sp.getInt("kg_mask", -1)
        set(v) { sp.edit().putInt("kg_mask", v).commit() }

    /** Audio/DND settings are persisted so a restarted alarm can restore the user's settings. */
    var savedAlarmVolume: Int
        get() = sp.getInt("alarm_volume", -1)
        set(v) { sp.edit().putInt("alarm_volume", v).commit() }

    var savedInterruptionFilter: Int
        get() = sp.getInt("interruption_filter", Int.MIN_VALUE)
        set(v) { sp.edit().putInt("interruption_filter", v).commit() }

    fun channelReady(): Boolean =
        botToken.isNotBlank() && chatId.isNotBlank()

    fun channelHint(): String =
        "Add your Telegram bot token and chat id first."
}
