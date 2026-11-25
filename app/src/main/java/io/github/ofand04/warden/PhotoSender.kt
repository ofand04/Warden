package io.github.ofand04.warden

import android.content.Context
import kotlinx.coroutines.delay

/** Sends a batch of captured photos through whichever channel the user picked. */
class PhotoSender(private val context: Context, private val prefs: Prefs) {

    /** Sends captured photos exclusively through Telegram. */
    suspend fun deliver(photos: List<ByteArray>): Boolean {
        if (photos.isEmpty()) return false
        return sendTelegram(photos)
    }

    private suspend fun sendTelegram(photos: List<ByteArray>): Boolean {
        val token = prefs.botToken
        val chat = prefs.chatId
        if (token.isBlank() || chat.isBlank()) return false
        val caption = GuardService.caption()
        repeat(2) { attempt ->
            val r = Telegram.sendPhotos(token, chat, photos, caption)
            if (r.ok) return true
            if (attempt == 0) delay(if (r.retryAfter > 0) minOf(r.retryAfter, 5) * 1000L else 700L)
        }
        return false
    }
}
