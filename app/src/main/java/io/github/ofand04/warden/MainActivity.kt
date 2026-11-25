package io.github.ofand04.warden

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = Prefs(this)
        GuardStatus.sync(prefs)
        if ((prefs.armed || prefs.alarmActive) && !GuardStatus.serviceRunning) {
            runCatching { GuardService.restore(this) }
        }

        setContent {
            WardenTheme { WardenScreen() }
        }
    }
}
