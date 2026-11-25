package io.github.ofand04.warden

import android.app.Application

class WardenApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notif.ensureChannels(this)
        GuardStatus.sync(Prefs(this))
    }
}
