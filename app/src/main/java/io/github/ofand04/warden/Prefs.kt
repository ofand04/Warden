package io.github.ofand04.warden

import android.content.Context
import android.content.SharedPreferences

enum class Channel(val label: String) {
    TELEGRAM("Telegram"),
    WHATSAPP("WhatsApp"),
    SIGNAL("Signal"),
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

    var phone: String
        get() = sp.getString("phone", "") ?: ""
        set(v) = sp.edit().putString("phone", v.trim()).apply()

    /** Keyguard feature mask that was active before the alarm tightened it, or -1 when untouched. */
    var savedKeyguardMask: Int
        get() = sp.getInt("kg_mask", -1)
        set(v) = sp.edit().putInt("kg_mask", v).apply()

    fun channelReady(): Boolean = when (channel) {
        Channel.TELEGRAM -> botToken.isNotBlank() && chatId.isNotBlank()
        Channel.WHATSAPP, Channel.SIGNAL -> true
    }

    fun channelHint(): String = when (channel) {
        Channel.TELEGRAM -> "Add your bot token and chat id first."
        else -> ""
    }
}
