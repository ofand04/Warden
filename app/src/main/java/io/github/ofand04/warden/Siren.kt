package io.github.ofand04.warden

import android.content.Context
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Synthesised, hard-clipped siren played on the alarm stream. While it runs, a watchdog
 * re-applies maximum volume ten times a second so the hardware keys cannot turn it down.
 */
class Siren(context: Context) {
    private val ctx = context.applicationContext
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs(ctx)

    private var track: AudioTrack? = null
    private var booster: LoudnessEnhancer? = null
    private var focus: AudioFocusRequest? = null
    private var active = false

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
        val savedVolume = prefs.savedAlarmVolume
        if (savedVolume < 0) {
            runCatching { audio.getStreamVolume(AudioManager.STREAM_ALARM) }.getOrDefault(-1).also {
                if (it >= 0) prefs.savedAlarmVolume = it
            }
        }
        lowerDndWall()
        requestFocus()
        forceMaxVolume()
        rebuildTrack()
        vibrate()
        main.post(watchdog)
    }

    @Synchronized
    fun stop() {
        active = false
        main.removeCallbacks(watchdog)
        releaseTrack()
        focus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        focus = null
        runCatching { ctx.getSystemService(Vibrator::class.java)?.cancel() }

        // Read persisted values as well: a fresh Siren instance may be stopping an alarm
        // resumed after Android killed the previous process.
        val savedVolume = prefs.savedAlarmVolume
        if (savedVolume >= 0) {
            val restored = runCatching {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0)
            }.isSuccess
            if (restored) prefs.savedAlarmVolume = -1
        }
        restoreDnd()
    }

    /** With Do Not Disturb access granted, "total silence" is lifted for the duration of the alarm. */
    private fun lowerDndWall() {
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.isNotificationPolicyAccessGranted) {
                if (prefs.savedInterruptionFilter == Int.MIN_VALUE) {
                    val current = nm.currentInterruptionFilter
                    if (current >= 0) prefs.savedInterruptionFilter = current
                }
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            }
        }
    }

    private fun restoreDnd() {
        val previous = prefs.savedInterruptionFilter
        if (previous == Int.MIN_VALUE) return
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(previous)
                prefs.savedInterruptionFilter = Int.MIN_VALUE
            }
        }
    }

    @Synchronized
    private fun tick(): Boolean {
        if (!active) return false
        forceMaxVolume()
        val t = track
        if (t == null || t.state != AudioTrack.STATE_INITIALIZED) {
            rebuildTrack()
        } else if (t.playState != AudioTrack.PLAYSTATE_PLAYING) {
            runCatching { t.play() }
        }
        return true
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
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { }
            .build()
        focus = req
        runCatching { audio.requestAudioFocus(req) }
    }

    private fun rebuildTrack() {
        releaseTrack()
        var candidate: AudioTrack? = null
        runCatching {
            val pcm = PCM
            val t = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
            candidate = t
            t.write(pcm, 0, pcm.size)
            t.setLoopPoints(0, pcm.size, -1)
            t.setVolume(AudioTrack.getMaxVolume())
            // Always use the built-in speaker, even with headphones or a Bluetooth speaker attached.
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?.let { t.preferredDevice = it }
            booster = runCatching {
                LoudnessEnhancer(t.audioSessionId).apply {
                    setTargetGain(BOOST_MB)
                    enabled = true
                }
            }.getOrNull()
            t.play()
            track = t
            candidate = null
        }.onFailure { error ->
            runCatching { candidate?.release() }
            Log.e(TAG, "Unable to initialize siren audio track", error)
        }
    }

    private fun releaseTrack() {
        runCatching { booster?.release() }
        booster = null
        track?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        track = null
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        runCatching {
            ctx.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 250), 0), attrs)
        }
    }

    private class Seg(val seconds: Double, val from: Double, val to: Double)

    companion object {
        private const val TAG = "WardenSiren"
        private const val SAMPLE_RATE = 44100
        private const val WATCHDOG_MS = 100L
        private const val BOOST_MB = 900

        /** Two slow wails followed by six piercing yelps, ~4.4 s, looped forever. */
        private val PCM: ShortArray by lazy { synthesize() }

        private fun synthesize(): ShortArray {
            val segs = buildList {
                repeat(2) {
                    add(Seg(0.9, 700.0, 1750.0))
                    add(Seg(0.9, 1750.0, 700.0))
                }
                repeat(6) { add(Seg(0.14, 1100.0, 3000.0)) }
            }
            val total = segs.sumOf { (it.seconds * SAMPLE_RATE).toInt() }
            val out = ShortArray(total)
            var phase = 0.0
            var idx = 0
            for (s in segs) {
                val n = (s.seconds * SAMPLE_RATE).toInt()
                for (i in 0 until n) {
                    val f = s.from + (s.to - s.from) * i / n
                    phase += 2.0 * PI * f / SAMPLE_RATE
                    if (phase > 2.0 * PI) phase -= 2.0 * PI
                    // Saturating the sine yields a near-square wave: far higher average power.
                    out[idx++] = (tanh(3.2 * sin(phase)) * 32000.0).toInt().toShort()
                }
            }
            return out
        }
    }
}
