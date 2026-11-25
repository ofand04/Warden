package io.github.ofand04.warden

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel as KChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Watches the charger. Armed: a plug-to-unplug transition starts the alarm. Alarm: siren at full
 * blast, screen locked, photos captured and sent, until the device is unlocked with the password.
 */
class GuardService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var prefs: Prefs
    private lateinit var siren: Siren
    private var camera: SelfieCamera? = null

    private var powerJob: Job? = null
    private var unlockJob: Job? = null
    private var photoJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var receiverRegistered = false
    private var cameraAllowed = false
    @Volatile private var alarmStarted = false
    @Volatile private var stopping = false

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            checkPower()
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        siren = Siren(this)
        Notif.ensureChannels(this)
        GuardStatus.serviceRunning = true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISARM) {
            shutdown()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_ARM) {
            stopping = false
            alarmStarted = false
            val pluggedAtArm = Power.isPlugged(this)
            prefs.armWithBaseline(pluggedAtArm)
            Log.i(TAG, "Protection armed; charger connected=$pluggedAtArm")
        }
        if (!prefs.armed && !prefs.alarmActive) {
            // Nothing to guard (service was restarted by the system after a clean disarm).
            startForegroundSafely(Notif.armed(this, degraded = false))
            shutdown()
            return START_NOT_STICKY
        }
        val foregroundStarted = if (prefs.alarmActive) {
            startForegroundSafely(Notif.alarm(this))
        } else {
            startForegroundSafely(Notif.armed(this, degraded = false))
        }
        if (!foregroundStarted) {
            if (intent?.action == ACTION_ARM) prefs.clearProtection()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (prefs.alarmActive) {
            beginAlarm()
        } else {
            if (!cameraAllowed || !prefs.channelReady()) {
                notify(
                    Notif.armed(
                        this,
                        degraded = true,
                        cameraPermission = hasCameraPermission(),
                        channelReady = prefs.channelReady(),
                    ),
                )
            }
            beginArmed()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        siren.stop()
        restoreKeyguard()
        releaseWakeLock()
        unregisterPower()
        camera?.close()
        camera = null
        alarmStarted = false
        scope.cancel()
        GuardStatus.serviceRunning = false
        super.onDestroy()
    }

    // ---------------------------------------------------------------- armed

    private fun beginArmed() {
        GuardStatus.mode.value = Mode.ARMED
        // The screen can be off for hours while armed. Keep the CPU available for charger
        // broadcasts and the fallback poll; this is released on disarm or service destruction.
        acquireWakeLock()
        registerPower()
        checkPower()
        powerJob?.cancel()
        powerJob = scope.launch {
            while (isActive) {
                checkPower()
                delay(POWER_POLL_INTERVAL_MS)
            }
        }
    }

    @Synchronized
    private fun checkPower() {
        if (stopping || !prefs.armed || GuardStatus.mode.value != Mode.ARMED) return

        val plugged = Power.isPlugged(this)
        val previous = prefs.lastKnownPlugged
        // Only write when the state changes; the persisted edge lets a sticky-service restart
        // detect that the cable was removed while the process was not alive.
        if (previous == true && !plugged) {
            // Persist the alarm before updating the edge baseline. If Android kills the process
            // between these writes, the alarm flag still guarantees that it resumes on restart.
            prefs.activateAlarm(plugged)
            Log.w(TAG, "Charger removal detected; starting alarm")
            notify(Notif.alarm(this))
            beginAlarm()
        } else if (previous == null || previous != plugged) {
            prefs.lastKnownPlugged = plugged
        }
    }

    // ---------------------------------------------------------------- alarm

    @Synchronized
    private fun beginAlarm() {
        if (stopping || alarmStarted) return
        alarmStarted = true
        GuardStatus.mode.value = Mode.ALARM
        Log.i(TAG, "Alarm sequence started")
        acquireWakeLock()
        registerPower()

        // Sound first: every millisecond counts once the cable is out.
        siren.start()
        tightenKeyguard()
        // Re-lock even after a service restart. A persisted alarm must never resume silently
        // just because Android recreated the service after the user had opened the lock screen.
        lockScreen()

        startUnlockWatch()
        startPhotoLoop()
    }

    private fun startUnlockWatch() {
        unlockJob?.cancel()
        unlockJob = scope.launch {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            var sawLocked = false
            while (isActive) {
                val locked = km.isDeviceLocked
                if (locked) {
                    sawLocked = true
                } else if (sawLocked) {
                    // Locked earlier, unlocked now: the password (or PIN/pattern) was entered.
                    shutdown()
                    break
                }
                delay(150)
            }
        }
    }

    private fun startPhotoLoop() {
        photoJob?.cancel()
        if (!cameraAllowed || !hasCameraPermission() || !prefs.channelReady()) return
        photoJob = scope.launch {
            val cam = SelfieCamera(this@GuardService).also { camera = it }
            val queue = KChannel<List<ByteArray>>(2, BufferOverflow.DROP_OLDEST)
            val sender = PhotoSender(this@GuardService, prefs)
            launch {
                for (batch in queue) sender.deliver(batch)
            }
            while (isActive) {
                val started = SystemClock.elapsedRealtime()
                val shots = cam.captureAll()
                if (shots.isNotEmpty()) queue.trySend(shots)
                val spent = SystemClock.elapsedRealtime() - started
                delay((PHOTO_INTERVAL_MS - spent).coerceAtLeast(0))
            }
        }
    }

    // ---------------------------------------------------------------- admin helpers

    private fun lockScreen() {
        runCatching {
            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            if (dpm.isAdminActive(AdminReceiver.component(this))) dpm.lockNow()
        }
    }

    /** Switches off fingerprint / face / iris unlock while the alarm runs, so only the password works. */
    private fun tightenKeyguard() {
        runCatching {
            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = AdminReceiver.component(this)
            if (!dpm.isAdminActive(admin)) return
            if (prefs.savedKeyguardMask < 0) {
                prefs.savedKeyguardMask = dpm.getKeyguardDisabledFeatures(admin)
            }
            val biometrics = DevicePolicyManager.KEYGUARD_DISABLE_FINGERPRINT or
                DevicePolicyManager.KEYGUARD_DISABLE_FACE or
                DevicePolicyManager.KEYGUARD_DISABLE_IRIS
            dpm.setKeyguardDisabledFeatures(admin, prefs.savedKeyguardMask or biometrics)
        }
    }

    private fun restoreKeyguard() {
        val saved = prefs.savedKeyguardMask
        if (saved < 0) return
        runCatching {
            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = AdminReceiver.component(this)
            if (dpm.isAdminActive(admin)) dpm.setKeyguardDisabledFeatures(admin, saved)
        }
        prefs.savedKeyguardMask = -1
    }

    // ---------------------------------------------------------------- shutdown

    @Synchronized
    private fun shutdown() {
        if (stopping) return
        stopping = true
        Log.i(TAG, "Protection stopped")
        powerJob?.cancel()
        unlockJob?.cancel()
        photoJob?.cancel()
        siren.stop()
        restoreKeyguard()
        releaseWakeLock()
        unregisterPower()
        prefs.clearProtection()
        alarmStarted = false
        GuardStatus.mode.value = Mode.OFF

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------------------------------------------------------------- plumbing

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * Camera access is only granted to a foreground service that was started while the app was
     * visible. If that is not the case (boot, restart) we fall back to a siren-only service.
     */
    private fun startForegroundSafely(notification: Notification): Boolean {
        val special = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        cameraAllowed = false
        if (Build.VERSION.SDK_INT >= 30 && hasCameraPermission()) {
            val withCamera = special or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            try {
                ServiceCompat.startForeground(this, Notif.ID_GUARD, notification, withCamera)
                cameraAllowed = true
                return true
            } catch (e: Exception) {
                cameraAllowed = false
                Log.w(TAG, "Camera foreground-service type unavailable; using siren-only mode", e)
            }
        } else if (Build.VERSION.SDK_INT < 30) {
            cameraAllowed = hasCameraPermission()
        }
        try {
            ServiceCompat.startForeground(this, Notif.ID_GUARD, notification, special)
        } catch (e: Exception) {
            cameraAllowed = false
            Log.e(TAG, "Could not start the foreground guard service", e)
            return false
        }
        return true
    }

    private fun notify(notification: Notification) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(Notif.ID_GUARD, notification)
    }

    private fun registerPower() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        ContextCompat.registerReceiver(this, powerReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
    }

    private fun unregisterPower() {
        if (!receiverRegistered) return
        runCatching { unregisterReceiver(powerReceiver) }
        receiverRegistered = false
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "warden:guard").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    companion object {
        const val ACTION_ARM = "io.github.ofand04.warden.ARM"
        const val ACTION_DISARM = "io.github.ofand04.warden.DISARM"
        const val ACTION_RESTORE = "io.github.ofand04.warden.RESTORE"
        private const val TAG = "WardenGuard"
        private const val PHOTO_INTERVAL_MS = 1000L
        private const val POWER_POLL_INTERVAL_MS = 1000L

        fun arm(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, GuardService::class.java).setAction(ACTION_ARM),
            )
        }

        fun restore(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, GuardService::class.java).setAction(ACTION_RESTORE),
            )
        }

        fun disarm(context: Context) {
            context.startService(Intent(context, GuardService::class.java).setAction(ACTION_DISARM))
        }

        fun caption(): String {
            val time = DateFormat.getDateTimeInstance().format(Date())
            return "Warden alert from ${Build.MODEL} - $time"
        }
    }
}
