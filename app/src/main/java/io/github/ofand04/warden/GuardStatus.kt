package io.github.ofand04.warden

import kotlinx.coroutines.flow.MutableStateFlow

enum class Mode { OFF, ARMED, ALARM }

/** Process-wide view of what the guard service is doing, observed by the UI. */
object GuardStatus {
    val mode = MutableStateFlow(Mode.OFF)

    @Volatile
    var serviceRunning: Boolean = false

    fun sync(prefs: Prefs) {
        mode.value = when {
            prefs.alarmActive -> Mode.ALARM
            prefs.armed -> Mode.ARMED
            else -> Mode.OFF
        }
    }
}
