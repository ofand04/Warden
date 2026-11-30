package io.github.ofand04.warden

import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaPlayer.OnPreparedListener
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.BatteryManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.core.app.ServiceCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import io.github.ofand04.warden.helpers.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch


/*
 * GuardService observes the charging state of the device. While armed, a device that is not
 * connected to power sounds the alarm. The alarm only ends when the phone is unlocked with its
 * PIN, pattern or password (or the user disarms the app and authenticates).
 *
 * The arming flow, the receivers, the foreground service type and the MediaPlayer siren follow
 * the proven Stay Put design. Everything added on top (volume lock, screen lock, photos) runs in
 * its own isolated step, so a failure there can never silence the siren.
 */
class GuardService: Service(), OnPreparedListener {

    /* Define log tag */
    private val TAG: String = GuardService::class.java.simpleName


    /* Main class variables */
    var isArmed: Boolean = false
        set(value) {
            field = value
            sharedPreferences.edit().putBoolean(Keys.STATE_ARMED, value).commit()
        }
    var alertIsActive: Boolean = false
    var deviceIsPluggedIn: Boolean = false
    var deviceIsSecured: Boolean = false
    private val binder = LocalBinder()
    private var bound: Boolean = false
    private var prepared: Boolean = false
    private var cameraTypeAdded: Boolean = false
    private var sawLocked: Boolean = false
    private var lockAttempts: Int = 0
    private var lastLockAttemptAt: Long = 0L
    private var alarmStartedAt: Long = 0L
    private var booster: LoudnessEnhancer? = null
    private var photoJob: Job? = null
    private var cameraHelper: SelfieCamera? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var notificationManager: NotificationManager
    private lateinit var player: MediaPlayer
    private lateinit var sharedPreferences: SharedPreferences


    /* Overrides onCreate from Service */
    override fun onCreate() {
        super.onCreate()
        EventLog.init(this)
        // get notification manager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // start receiving power connection updates
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        registerReceiver(powerConnectionReceiver, filter)
        // get user preferences
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
        // listen for changes in the system volume
        contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
        // get isPluggedIn and start receiving power connection updates
        val batteryManager = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        deviceIsPluggedIn = batteryManager.isCharging
        registerReceiver(powerConnectionReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        // check if device is secured
        deviceIsSecured = isDeviceSecured()
        // setup the player for the alarm sound
        initializePlayer()
        EventLog.d(TAG, "service created (plugged=$deviceIsPluggedIn secured=$deviceIsSecured)")
    }


    /* Overrides onStartCommand from Service */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // restart by the system (no intent) or by the boot receiver: bring protection back
        if (intent == null || intent.action == Keys.ACTION_RESTORE) {
            restoreProtection()
        }
        return START_STICKY
    }


    /* Overrides onBind from Service */
    override fun onBind(p0: Intent?): IBinder {
        bound = true
        // return reference to this service
        return binder
    }


    /* Overrides onRebind from Service */
    override fun onRebind(intent: Intent?) {
        bound = true
    }


    /* Overrides onUnbind from Service */
    override fun onUnbind(intent: Intent?): Boolean {
        bound = false
        // ensures onRebind is called
        return true
    }


    /* Overrides onDestroy from Service */
    override fun onDestroy() {
        super.onDestroy()
        EventLog.d(TAG, "service destroyed (armed=$isArmed alarm=$alertIsActive)")
        mainHandler.removeCallbacksAndMessages(null)
        photoJob?.cancel()
        cameraHelper?.close()
        cameraHelper = null
        scope.cancel()
        releaseBooster()
        player.release()
        unregisterReceiver(powerConnectionReceiver)
        contentResolver.unregisterContentObserver(volumeObserver)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }


    /* Overrides onPrepared from OnPreparedListener */
    override fun onPrepared(player: MediaPlayer) {
        prepared = true
        EventLog.d(TAG, "siren player prepared")
        try {
            player.setVolume(1f, 1f)
            if (Build.VERSION.SDK_INT >= 28) {
                speakerDevice()?.let { player.setPreferredDevice(it) }
            }
            attachBooster(player.audioSessionId)
        } catch (e: Exception) {
            EventLog.d(TAG, "siren routing step failed: ${e.javaClass.simpleName}")
        }
        // start alarm immediately if conditions are met
        if (alertIsActive || (isArmed && !deviceIsPluggedIn)) {
            player.start()
        }
    }


    /* Starts observing device state */
    fun startObserving() {
        // show observer notification
        val notification = NotificationHelper.showObserverNotification(this@GuardService)
        // start this service as a foreground service
        ServiceCompat.startForeground(this, Keys.NOTIFICATION_ID_OBSERVING_DEVICE_STATE, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        EventLog.d(TAG, "armed: foreground service running (plugged=$deviceIsPluggedIn)")
        // add the camera type on top while the app is still visible; failure only means no photos
        addCameraType()
    }


    /* Stops observing device state */
    fun stopObserving() {
        // stop alarm first if it is active
        if (alertIsActive) {
            stopAlarm()
        }
        sharedPreferences.edit().putBoolean(Keys.STATE_ARMED, false).commit()
        EventLog.d(TAG, "disarmed")
        // cancel observer notification
        notificationManager.cancel(Keys.NOTIFICATION_ID_OBSERVING_DEVICE_STATE)
        // remove this service as a foreground service - service will be stopped automatically when all clients unbind
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }


    /* Starts the alarm */
    fun startAlarm() {
        val firstCall = !alertIsActive
        alertIsActive = true
        // show alert notification
        NotificationHelper.showAlertNotification(this@GuardService)
        // play alarm sound
        if (prepared && !player.isPlaying) player.start()
        if (!firstCall) return

        EventLog.d(TAG, "ALARM started (siren prepared=$prepared)")
        sharedPreferences.edit().putBoolean(Keys.STATE_ALARM_ACTIVE, true).commit()
        alarmStartedAt = SystemClock.elapsedRealtime()
        sawLocked = false
        lockAttempts = 0
        lastLockAttemptAt = 0L
        // every extra step is isolated: none of them can interfere with the siren above
        step("volume") { startVolumeGuard() }
        step("keyguard") { tightenKeyguard() }
        step("lock") { lockScreen() }
        step("photos") { startPhotos() }
        step("unlock watch") { mainHandler.postDelayed(unlockWatch, UNLOCK_POLL_MS) }
    }


    /* Stops the alarm */
    fun stopAlarm() {
        alertIsActive = false
        sharedPreferences.edit().putBoolean(Keys.STATE_ALARM_ACTIVE, false).commit()
        // stop alert notification
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(Keys.NOTIFICATION_ID_ALERT_USER)
        // pause alarm sound
        if (prepared && player.isPlaying) player.pause()
        step("cleanup") {
            mainHandler.removeCallbacks(volumeGuard)
            mainHandler.removeCallbacks(unlockWatch)
            photoJob?.cancel()
            photoJob = null
            cameraHelper?.close()
            cameraHelper = null
            restoreKeyguard()
            restoreAlarmVolume()
        }
        EventLog.d(TAG, "alarm stopped")
    }


    /* Brings protection back after the service was recreated */
    private fun restoreProtection() {
        val wasArmed = sharedPreferences.getBoolean(Keys.STATE_ARMED, false)
        val hadAlarm = sharedPreferences.getBoolean(Keys.STATE_ALARM_ACTIVE, false)
        EventLog.d(TAG, "restore requested (armed=$wasArmed alarm=$hadAlarm)")
        if ((!wasArmed && !hadAlarm) || isArmed) return
        try {
            isArmed = true
            startObserving()
            // the cable may have been pulled while the service was not running
            if (hadAlarm || !deviceIsPluggedIn) startAlarm()
        } catch (e: Exception) {
            EventLog.d(TAG, "restore failed: ${e.javaClass.simpleName} ${e.message}")
        }
    }


    /* Runs one extra step and keeps a failure from spreading */
    private inline fun step(name: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            EventLog.d(TAG, "step '$name' failed: ${e.javaClass.simpleName} ${e.message}")
        }
    }


    /* Initializes MediaPlayer with the alarm sound */
    private fun initializePlayer() {
        player = MediaPlayer().apply {
            setOnPreparedListener(this@GuardService)
            setDataSource(this@GuardService, getAlarmSoundUri())
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build()
            )
            isLooping = true
            prepareAsync()
        }
    }


    /* Gets the Uri for the alarm sound */
    private fun getAlarmSoundUri(): Uri {
        return Uri.parse("android.resource://$packageName/${R.raw.warden_siren}")
    }


    /* Checks if device is secured by either PIN, Password, Pattern or Biometric */
    private fun isDeviceSecured(): Boolean {
        val biometricManager = BiometricManager.from(this)
        if (android.os.Build.VERSION.SDK_INT > android.os.Build.VERSION_CODES.Q) {
            // Android 11+ (API 30+)
            return biometricManager.canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            // Android 10 and below
            val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            return keyguardManager.isDeviceSecure
        }
    }


    /* Sends a broadcast that device state has changed */
    private fun sendDeviceStateChangedBroadcast(extra: String, state: Boolean) {
        val deviceStateChangedIntent = Intent()
        deviceStateChangedIntent.action = Keys.ACTION_DEVICE_STATE_CHANGED
        deviceStateChangedIntent.putExtra(extra, state)
        LocalBroadcastManager.getInstance(this).sendBroadcast(deviceStateChangedIntent)
   }


    // ------------------------------------------------------------------ volume

    /* Forces the alarm volume to maximum and keeps it there while the alarm is active */
    private fun startVolumeGuard() {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (sharedPreferences.getInt(Keys.STATE_SAVED_ALARM_VOLUME, -1) < 0) {
            val current = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            sharedPreferences.edit().putInt(Keys.STATE_SAVED_ALARM_VOLUME, current).commit()
        }
        forceMaxAlarmVolume()
        mainHandler.removeCallbacks(volumeGuard)
        mainHandler.post(volumeGuard)
    }


    /* Sets the alarm stream to its maximum and unmutes it */
    private fun forceMaxAlarmVolume() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (audioManager.getStreamVolume(AudioManager.STREAM_ALARM) != max) {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, max, 0) // flags - set to 0 to avoid showing the volume UI
            }
            if (audioManager.isStreamMute(AudioManager.STREAM_ALARM)) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_ALARM, AudioManager.ADJUST_UNMUTE, 0)
            }
        } catch (e: Exception) {
            // volume change refused (for example by a Do Not Disturb policy): the siren still plays
        }
    }


    /* Puts the alarm volume back to what the user had chosen */
    private fun restoreAlarmVolume() {
        val saved = sharedPreferences.getInt(Keys.STATE_SAVED_ALARM_VOLUME, -1)
        if (saved < 0) return
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, saved, 0)
            sharedPreferences.edit().putInt(Keys.STATE_SAVED_ALARM_VOLUME, -1).commit()
        } catch (e: Exception) {
            // keep the saved value; it is restored on the next stop
        }
    }


    /* Finds the built-in speaker so the siren is not routed to headphones or a Bluetooth speaker */
    private fun speakerDevice(): AudioDeviceInfo? {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    }


    /* Adds a loudness boost on top of the player */
    private fun attachBooster(sessionId: Int) {
        releaseBooster()
        booster = try {
            LoudnessEnhancer(sessionId).apply {
                setTargetGain(BOOST_MILLIBELS)
                setEnabled(true)
            }
        } catch (e: Exception) {
            null
        }
    }


    private fun releaseBooster() {
        try { booster?.release() } catch (e: Exception) { }
        booster = null
    }


    // ------------------------------------------------------------------ screen lock

    /* Asks the device admin to lock the screen */
    private fun lockScreen() {
        lockAttempts++
        lastLockAttemptAt = SystemClock.elapsedRealtime()
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isAdminActive(AdminReceiver.component(this))) {
            dpm.lockNow()
            EventLog.d(TAG, "lockNow() called (attempt $lockAttempts)")
        } else {
            EventLog.d(TAG, "device admin is not active: screen cannot be locked")
        }
    }


    /* Turns off fingerprint / face / iris unlock while the alarm is active, so only the password works */
    private fun tightenKeyguard() {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = AdminReceiver.component(this)
        if (!dpm.isAdminActive(admin)) return
        if (sharedPreferences.getInt(Keys.STATE_SAVED_KEYGUARD_MASK, -1) < 0) {
            sharedPreferences.edit().putInt(Keys.STATE_SAVED_KEYGUARD_MASK, dpm.getKeyguardDisabledFeatures(admin)).commit()
        }
        val saved = sharedPreferences.getInt(Keys.STATE_SAVED_KEYGUARD_MASK, 0)
        val biometrics = DevicePolicyManager.KEYGUARD_DISABLE_FINGERPRINT or
            DevicePolicyManager.KEYGUARD_DISABLE_FACE or
            DevicePolicyManager.KEYGUARD_DISABLE_IRIS
        dpm.setKeyguardDisabledFeatures(admin, saved or biometrics)
        EventLog.d(TAG, "biometric unlock disabled for the alarm")
    }


    /* Gives fingerprint / face / iris unlock back */
    private fun restoreKeyguard() {
        val saved = sharedPreferences.getInt(Keys.STATE_SAVED_KEYGUARD_MASK, -1)
        if (saved < 0) return
        try {
            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = AdminReceiver.component(this)
            if (dpm.isAdminActive(admin)) dpm.setKeyguardDisabledFeatures(admin, saved)
        } catch (e: Exception) {
            EventLog.d(TAG, "restoring keyguard features failed: ${e.javaClass.simpleName}")
        }
        sharedPreferences.edit().putInt(Keys.STATE_SAVED_KEYGUARD_MASK, -1).commit()
    }


    /* Watches the lock state: locked first, then unlocked means the password was entered */
    private fun watchKeyguard() {
        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val locked = keyguardManager.isDeviceLocked
        val now = SystemClock.elapsedRealtime()
        if (locked) {
            if (!sawLocked) EventLog.d(TAG, "device is locked: waiting for the password")
            sawLocked = true
            return
        }
        if (sawLocked) {
            EventLog.d(TAG, "device unlocked: ending the alarm")
            disarmAfterUnlock()
            return
        }
        // not locked yet: keep asking the admin to lock until it takes
        if (now - alarmStartedAt >= Keys.LOCK_RETRY_INTERVAL && lockAttempts < Keys.LOCK_MAX_ATTEMPTS &&
            now - lastLockAttemptAt >= Keys.LOCK_RETRY_INTERVAL) {
            step("lock retry") { lockScreen() }
        }
    }


    /* The password was entered: stop the alarm and switch the guard off */
    private fun disarmAfterUnlock() {
        isArmed = false
        stopObserving()
        sendDeviceStateChangedBroadcast(Keys.EXTRA_DEVICE_PLUGGED_IN, deviceIsPluggedIn)
    }


    // ------------------------------------------------------------------ photos and camera

    private fun hasCameraPermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED


    /* Adds the camera foreground type on top of the plain one. Failure only means no photos. */
    private fun addCameraType() {
        if (cameraTypeAdded || Build.VERSION.SDK_INT < 30) return
        if (!hasCameraPermission()) return
        try {
            val notification = NotificationHelper.showObserverNotification(this@GuardService)
            ServiceCompat.startForeground(
                this, Keys.NOTIFICATION_ID_OBSERVING_DEVICE_STATE, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
            cameraTypeAdded = true
            EventLog.d(TAG, "camera foreground type added")
        } catch (e: Exception) {
            EventLog.d(TAG, "camera foreground type refused: ${e.javaClass.simpleName} ${e.message}")
        }
    }


    /* Takes photos with both cameras about once a second and sends them over Telegram */
    private fun startPhotos() {
        if (photoJob != null) return
        val token = sharedPreferences.getString(Keys.PREF_BOT_TOKEN, "") ?: ""
        val chatId = sharedPreferences.getString(Keys.PREF_CHAT_ID, "") ?: ""
        if (token.isBlank() || chatId.isBlank()) {
            EventLog.d(TAG, "photos skipped: Telegram is not set up")
            return
        }
        if (!hasCameraPermission()) {
            EventLog.d(TAG, "photos skipped: camera permission missing")
            return
        }
        if (Build.VERSION.SDK_INT >= 30 && !cameraTypeAdded) addCameraType()
        if (Build.VERSION.SDK_INT >= 30 && !cameraTypeAdded) {
            EventLog.d(TAG, "photos skipped: camera foreground type refused by Android")
            return
        }
        photoJob = scope.launch {
            val cam = SelfieCamera(this@GuardService).also { cameraHelper = it }
            while (isActive) {
                val started = SystemClock.elapsedRealtime()
                val shots = cam.captureAll()
                if (shots.isNotEmpty()) {
                    // sending runs on its own so the next capture is not held up by the network
                    launch(Dispatchers.IO) {
                        val result = Telegram.sendPhotos(token, chatId, shots, caption())
                        EventLog.d(TAG, "telegram: ${shots.size} photo(s) ${if (result.ok) "sent" else "failed (${result.detail})"}")
                    }
                } else {
                    EventLog.d(TAG, "no camera produced a photo")
                }
                val spent = SystemClock.elapsedRealtime() - started
                delay((Keys.PHOTO_INTERVAL - spent).coerceAtLeast(0))
            }
        }
    }


    private fun caption(): String {
        val time = java.text.DateFormat.getDateTimeInstance().format(java.util.Date())
        return "Warden alert from ${Build.MODEL} - $time"
    }


    // ------------------------------------------------------------------ observers

    /*
     * Re-applies maximum alarm volume while the alarm is active
     */
    private val volumeGuard = object : Runnable {
        override fun run() {
            if (!alertIsActive) return
            forceMaxAlarmVolume()
            mainHandler.postDelayed(this, VOLUME_GUARD_MS)
        }
    }
    /*
     * End of declaration
     */


    /*
     * Polls the lock state while the alarm is active
     */
    private val unlockWatch = object : Runnable {
        override fun run() {
            if (!alertIsActive) return
            step("watch keyguard") { watchKeyguard() }
            if (alertIsActive) mainHandler.postDelayed(this, UNLOCK_POLL_MS)
        }
    }
    /*
     * End of declaration
     */


    /*
     * Defines ContentObserver that listens for changes in the system volume
     */
    private val volumeObserver by lazy {
        object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                super.onChange(selfChange)
                if (alertIsActive) forceMaxAlarmVolume()
            }
        }
    }
    /*
     * End of declaration
     */


    /*
     * Defines a BroadcastReceiver that receives changes in charging state
     */
    private val powerConnectionReceiver by lazy {
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // the power broadcasts carry no extras, so the action itself says what happened
                deviceIsPluggedIn = when (intent.action) {
                    Intent.ACTION_POWER_CONNECTED -> true
                    Intent.ACTION_POWER_DISCONNECTED -> false
                    else -> intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 // 0 means device is on battery
                }
                if (intent.action != Intent.ACTION_BATTERY_CHANGED) {
                    EventLog.d(TAG, "power broadcast ${intent.action?.substringAfterLast('.')} -> plugged=$deviceIsPluggedIn (armed=$isArmed)")
                }
                // device is un-plugged while armed => immediately start the alarm (a re-plug never stops it)
                if (!deviceIsPluggedIn && isArmed) {
                    startAlarm()
                }
                sendDeviceStateChangedBroadcast(Keys.EXTRA_DEVICE_PLUGGED_IN, deviceIsPluggedIn)
            }
        }
    }
    /*
     * End of declaration
     */


    /*
     * Inner class: Local Binder that returns this service
     */
    inner class LocalBinder : Binder() {
        val service: GuardService = this@GuardService
    }
    /*
     * End of inner class
     */


    companion object {
        private const val VOLUME_GUARD_MS = 100L
        private const val UNLOCK_POLL_MS = 150L
        private const val BOOST_MILLIBELS = 900
    }

}
