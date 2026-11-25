package io.github.ofand04.warden

import android.content.Context
import android.content.SharedPreferences

enum class Channel(val label: String) {
    TELEGRAM("Telegram"),
}

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("warden_state", Context.MODE_PRIVATE)

    var armed: Boolean
        get() = sp.getBoolean("armed", false)
        set(v) = sp.edit().putBoolean("armed", v).apply()

    var alarmActive: Boolean
        get() = sp.getBoolean("alarm_active", false)
        set(v) = sp.edit().putBoolean("alarm_active", v).apply()

    /** Last charger state observed while armed; null means no baseline has been recorded yet. */
    var lastKnownPlugged: Boolean?
        get() = if (sp.contains("last_known_plugged")) sp.getBoolean("last_known_plugged", false) else null
        set(v) {
            val editor = sp.edit()
            if (v == null) editor.remove("last_known_plugged") else editor.putBoolean("last_known_plugged", v)
            // Persist state transitions before returning so process death cannot lose the baseline.
            editor.commit()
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
        set(v) = sp.edit().putInt("kg_mask", v).apply()

    /** Preserve alarm audio settings across service restarts. */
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
