package io.github.ofand04.warden

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf

class MainActivity : ComponentActivity() {

    /** Set when the "forward photos" notification is tapped. */
    val evidenceRequest = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = Prefs(this)
        GuardStatus.sync(prefs)
        if ((prefs.armed || prefs.alarmActive) && !GuardStatus.serviceRunning) {
            // Opening the app is the moment the service may (again) claim camera access.
            runCatching { GuardService.restore(this) }
        }
        handle(intent)

        setContent {
            WardenTheme { WardenScreen() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent?.action == ACTION_SEND_EVIDENCE) evidenceRequest.value = true
    }

    companion object {
        const val ACTION_SEND_EVIDENCE = "io.github.ofand04.warden.SEND_EVIDENCE"
    }
}
