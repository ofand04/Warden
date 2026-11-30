package io.github.ofand04.warden

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Minimal Telegram Bot API client: photo upload and chat-id discovery. */
object Telegram {
    private const val API = "https://api.telegram.org/bot"

    class Result(val ok: Boolean, val retryAfter: Int = 0, val detail: String = "")

    fun sendPhotos(token: String, chatId: String, photos: List<ByteArray>, caption: String): Result {
        if (photos.isEmpty()) return Result(false, detail = "No photos")
        val boundary = "----warden${System.currentTimeMillis()}"
        val body = ByteArrayOutputStream()

        fun text(name: String, value: String) {
            body.write(
                ("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
                    .toByteArray(Charsets.UTF_8),
            )
        }

        fun file(name: String, bytes: ByteArray) {
            body.write(
                ("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"; filename=\"$name.jpg\"\r\n" +
                    "Content-Type: image/jpeg\r\n\r\n").toByteArray(Charsets.UTF_8),
            )
            body.write(bytes)
            body.write("\r\n".toByteArray())
        }

        text("chat_id", chatId)
        val method: String
        if (photos.size == 1) {
            method = "sendPhoto"
            text("caption", caption)
            file("photo", photos[0])
        } else {
            method = "sendMediaGroup"
            val media = JSONArray()
            photos.forEachIndexed { i, _ ->
                media.put(
                    JSONObject().apply {
                        put("type", "photo")
                        put("media", "attach://p$i")
                        if (i == 0) put("caption", caption)
                    },
                )
            }
            text("media", media.toString())
            photos.forEachIndexed { i, bytes -> file("p$i", bytes) }
        }
        body.write("--$boundary--\r\n".toByteArray())

        return post("$API$token/$method", "multipart/form-data; boundary=$boundary", body.toByteArray())
    }

    /** Looks at the bot's recent updates and returns the chat id of the latest private message. */
    fun findChatId(token: String): Pair<String?, String> {
        return try {
            val conn = URL("$API$token/getUpdates?limit=50").openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 15000
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            val json = JSONObject(text)
            if (!json.optBoolean("ok")) return null to json.optString("description", "Telegram refused the token")
            val updates = json.getJSONArray("result")
            for (i in updates.length() - 1 downTo 0) {
                val chat = updates.getJSONObject(i).optJSONObject("message")?.optJSONObject("chat")
                if (chat != null) return chat.getLong("id").toString() to "Linked"
            }
            null to "Open your bot in Telegram, press Start, send it any message, then try again"
        } catch (e: Exception) {
            null to "No connection"
        }
    }

    private fun post(url: String, contentType: String, payload: ByteArray): Result {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 8000
            conn.readTimeout = 20000
            conn.setRequestProperty("Content-Type", contentType)
            conn.setFixedLengthStreamingMode(payload.size)
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code in 200..299) {
                Result(true)
            } else {
                val json = runCatching { JSONObject(text) }.getOrNull()
                Result(
                    ok = false,
                    retryAfter = json?.optJSONObject("parameters")?.optInt("retry_after", 0) ?: 0,
                    detail = json?.optString("description").orEmpty().ifBlank { "HTTP $code" },
                )
            }
        } catch (e: Exception) {
            Result(false, detail = "No connection")
        } finally {
            conn?.disconnect()
        }
    }
}
