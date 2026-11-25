package io.github.ofand04.warden

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Bg = Color(0xFF0F0E17)
val Surface1 = Color(0xFF1B1A2B)
val Surface2 = Color(0xFF262440)
val Outline = Color(0xFF3A3857)
val Purple = Color(0xFF6D4AFF)
val PurpleSoft = Color(0xFF9A82FF)
val Green = Color(0xFF1FB98F)
val Red = Color(0xFFFF4D5E)
val Amber = Color(0xFFFFB547)
val TextMain = Color(0xFFF3F2FA)
val TextMuted = Color(0xFF9E9BBA)

@Composable
fun WardenTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Purple,
            onPrimary = Color.White,
            background = Bg,
            onBackground = TextMain,
            surface = Surface1,
            onSurface = TextMain,
            outline = Outline,
        ),
        content = content,
    )
}
