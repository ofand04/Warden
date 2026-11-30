package io.github.ofand04.warden


/*
 * Keys used throughout the app
 */
object Keys {

    // preferences (default shared preferences, written by the settings screen)
    const val PREF_BOT_TOKEN: String = "TELEGRAM_BOT_TOKEN"
    const val PREF_CHAT_ID: String = "TELEGRAM_CHAT_ID"

    // persisted protection state, so the guard survives a service or process restart
    const val STATE_ARMED: String = "STATE_ARMED"
    const val STATE_ALARM_ACTIVE: String = "STATE_ALARM_ACTIVE"
    const val STATE_SAVED_ALARM_VOLUME: String = "STATE_SAVED_ALARM_VOLUME"
    const val STATE_SAVED_KEYGUARD_MASK: String = "STATE_SAVED_KEYGUARD_MASK"

    // intent actions
    const val ACTION_DEVICE_STATE_CHANGED: String = "io.github.ofand04.warden.action.DEVICE_STATE_CHANGED"
    const val ACTION_RESTORE: String = "io.github.ofand04.warden.action.RESTORE"

    // intent extras
    const val EXTRA_SHOW_ACTIVITY_ON_LOCKSCREEN: String = "SHOW_ACTIVITY_ON_LOCKSCREEN"
    const val EXTRA_DEVICE_PLUGGED_IN: String = "DEVICE_PLUGGED_IN"

    // keys
    const val KEY_AUTH_IN_PROGRESS = "auth_in_progress"
    const val KEY_LAST_AUTH_ATTEMPT = "last_auth_attempt"

    // values
    const val AUTH_RETRY_COOLDOWN = 500L // milliseconds
    const val PHOTO_INTERVAL = 1000L // milliseconds
    const val LOCK_RETRY_INTERVAL = 2000L // milliseconds
    const val LOCK_MAX_ATTEMPTS = 8

    // notification
    const val CHANNEL_ID_OBSERVING_DEVICE_STATE: String = "channelIdObservingDeviceState"
    const val NOTIFICATION_ID_OBSERVING_DEVICE_STATE: Int = 10
    const val CHANNEL_ID_ALERT_USER: String = "channelIdAlertUser"
    const val NOTIFICATION_ID_ALERT_USER: Int = 11
    const val NOTIFICATION_ID_ALERT_FULLSCREEN: Int = 12

    // links
    const val URL_AUTHOR: String = "https://github.com/ofand04"

}
