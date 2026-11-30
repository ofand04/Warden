package io.github.ofand04.warden

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small persistent event trail so a failure on a real phone can be read inside the app
 * (no adb needed). Holds technical events only: no tokens, no chat ids, no photos.
 */
object EventLog {
    private const val MAX_LINES = 300
    private const val TAG = "Warden"

    val lines = MutableStateFlow<List<String>>(emptyList())

    private val lock = Any()
    private var file: File? = null
    private val clock = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        synchronized(lock) {
            if (file != null) return
            val f = File(context.applicationContext.filesDir, "warden-events.log")
            file = f
            val old = runCatching { f.readLines() }.getOrDefault(emptyList())
            lines.value = old.takeLast(MAX_LINES)
        }
    }

    fun d(source: String, message: String) {
        val line = "${clock.format(Date())} [$source] $message"
        Log.i(TAG, "[$source] $message")
        synchronized(lock) {
            val next = (lines.value + line).takeLast(MAX_LINES)
            lines.value = next
            runCatching {
                val f = file ?: return@runCatching
                if (f.length() > 64 * 1024) {
                    f.writeText(next.joinToString("\n") + "\n")
                } else {
                    f.appendText(line + "\n")
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            lines.value = emptyList()
            runCatching { file?.delete() }
        }
    }

    fun dump(): String = lines.value.joinToString("\n")
}
