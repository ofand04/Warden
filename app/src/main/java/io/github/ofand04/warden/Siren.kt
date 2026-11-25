package io.github.ofand04.warden

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log

/**
 * Plays the bundled anti-theft alarm recording on Android's alarm audio stream.
 * The recording loops until stop() is called. A watchdog restores alarm volume
 * and restarts playback if the media player unexpectedly stops.
 */
class Siren(context: Context) {
    private val ctx = context.applicationContext
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs(ctx)

    private var player: MediaPlayer? = null
    private var prepared = false
    private var focus: AudioFocusRequest? = null
    @Volatile private var active = false

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val watchdog = object : Runnable {
        override fun run() {
            if (!tick()) return
            main.postDelayed(this, WATCHDOG_MS)
        }
    }

    @Synchronized
    fun start() {
        if (active) return
        active = true

        if (prefs.savedAlarmVolume < 0) {
            runCatching { audio.getStreamVolume(AudioManager.STREAM_ALARM) }
                .getOrNull()
                ?.let { prefs.savedAlarmVolume = it }
        }

        lowerDndWall()
        requestFocus()
        forceMaxVolume()
        vibrate()

        // Construct MediaPlayer on the main looper so its async callbacks are delivered there.
        main.post {
            synchronized(this) {
                if (active && player == null) createPlayer()
            }
        }
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, WATCHDOG_MS)
    }

    @Synchronized
    fun stop() {
        active = false
        main.removeCallbacks(watchdog)
        releasePlayer()

        focus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        focus = null
        runCatching { ctx.getSystemService(Vibrator::class.java)?.cancel() }

        // Restore the user's saved settings even if this Siren instance was recreated.
        val savedVolume = prefs.savedAlarmVolume
        if (savedVolume >= 0) {
            val restored = runCatching {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0)
            }.isSuccess
            if (restored) prefs.savedAlarmVolume = -1
        }
        restoreDnd()
    }

    @Synchronized
    private fun createPlayer() {
        if (!active || player != null) return

        try {
            val media = MediaPlayer()
            player = media
            prepared = false

            media.setAudioAttributes(attrs)
            media.isLooping = true
            media.setVolume(1f, 1f)

            media.setOnPreparedListener { ready ->
                synchronized(this) {
                    if (!active || player !== ready) {
                        runCatching { ready.release() }
                        return@synchronized
                    }
                    prepared = true
                    forceMaxVolume()
                    runCatching { ready.start() }
                        .onFailure { Log.e(TAG, "Unable to start alarm playback", it) }
                }
            }

            media.setOnErrorListener { failed, what, extra ->
                Log.e(TAG, "Alarm MediaPlayer error: what=$what extra=$extra")
                synchronized(this) {
                    if (player === failed) releasePlayer()
                    if (active) {
                        main.postDelayed({
                            synchronized(this) {
                                if (active && player == null) createPlayer()
                            }
                        }, RESTART_DELAY_MS)
                    }
                }
                true
            }

            val soundUri = Uri.parse(
                "android.resource://${ctx.packageName}/${R.raw.instoreantitheftalarm}",
            )
            media.setDataSource(ctx, soundUri)
            media.prepareAsync()
        } catch (error: Exception) {
            Log.e(TAG, "Unable to prepare bundled anti-theft alarm", error)
            releasePlayer()
            if (active) {
                main.postDelayed({
                    synchronized(this) {
                        if (active && player == null) createPlayer()
                    }
                }, RESTART_DELAY_MS)
            }
        }
    }

    @Synchronized
    private fun tick(): Boolean {
        if (!active) return false
        forceMaxVolume()

        val current = player
        if (current == null) {
            createPlayer()
        } else if (prepared) {
            val playing = runCatching { current.isPlaying }.getOrDefault(false)
            if (!playing) {
                runCatching { current.start() }
                    .onFailure { Log.e(TAG, "Unable to resume alarm playback", it) }
            }
        }
        return true
    }

    private fun releasePlayer() {
        val old = player
        player = null
        prepared = false
        if (old != null) {
            runCatching { if (old.isPlaying) old.stop() }
            runCatching { old.reset() }
            runCatching { old.release() }
        }
    }

    private fun forceMaxVolume() {
        runCatching {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (audio.getStreamVolume(AudioManager.STREAM_ALARM) != max) {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
            }
            if (audio.isStreamMute(AudioManager.STREAM_ALARM)) {
                audio.adjustStreamVolume(AudioManager.STREAM_ALARM, AudioManager.ADJUST_UNMUTE, 0)
            }
        }
    }

    private fun requestFocus() {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { }
            .build()
        focus = request
        runCatching { audio.requestAudioFocus(request) }
    }

    private fun lowerDndWall() {
        runCatching {
            val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.isNotificationPolicyAccessGranted) {
                if (prefs.savedInterruptionFilter == Int.MIN_VALUE) {
                    prefs.savedInterruptionFilter = manager.currentInterruptionFilter
                }
                manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            }
        }
    }

    private fun restoreDnd() {
        val previous = prefs.savedInterruptionFilter
        if (previous == Int.MIN_VALUE) return
        runCatching {
            val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.isNotificationPolicyAccessGranted) {
                manager.setInterruptionFilter(previous)
                prefs.savedInterruptionFilter = Int.MIN_VALUE
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        runCatching {
            ctx.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 250), 0), attrs)
        }
    }

    companion object {
        private const val TAG = "WardenSiren"
        private const val WATCHDOG_MS = 250L
        private const val RESTART_DELAY_MS = 750L
    }
}
