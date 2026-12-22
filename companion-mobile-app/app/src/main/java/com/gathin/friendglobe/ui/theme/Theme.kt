package com.gathin.friendglobe.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val SnapYellow = Color(0xFFFFFC00)
val OrbitBlue = Color(0xFF6BE3FF)
val DeepSpace = Color(0xFF060B18)
val CardSurface = Color(0xFF10192E)
val CardStroke = Color(0xFF233252)

private val ColorScheme = darkColorScheme(
    primary = SnapYellow,
    onPrimary = Color(0xFF0A0D14),
    secondary = OrbitBlue,
    onSecondary = Color(0xFF04121F),
    background = DeepSpace,
    onBackground = Color(0xFFF3F6FF),
    surface = CardSurface,
    onSurface = Color(0xFFF3F6FF),
    surfaceVariant = Color(0xFF17233F),
    onSurfaceVariant = Color(0xFFB3C0DC)
)

@Composable
fun FriendGlobeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ColorScheme,
        content = content
    )
}
