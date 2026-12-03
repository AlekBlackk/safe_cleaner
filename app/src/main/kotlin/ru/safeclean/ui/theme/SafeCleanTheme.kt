package ru.safeclean.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Day = lightColorScheme(
    primary = Color(0xFF006C50),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD4F5E7),
    onPrimaryContainer = Color(0xFF064C38),
    secondaryContainer = Color(0xFFD4F5E7),
    onSecondaryContainer = Color(0xFF064C38),
    background = Color(0xFFF3F7F4),
    onBackground = Color(0xFF12231C),
    surface = Color.White,
    surfaceContainerLow = Color(0xFFF7FAF8),
    surfaceContainer = Color(0xFFEAF2ED),
    surfaceContainerHigh = Color(0xFFE1EDE5),
    surfaceContainerHighest = Color(0xFFD8E8DE),
    outline = Color(0xFF687C71),
    onSurface = Color(0xFF12231C),
    onSurfaceVariant = Color(0xFF485D52),
    surfaceVariant = Color(0xFFE1EDE5),
    outlineVariant = Color(0xFFC7D8CF),
    tertiary = Color(0xFF795116),
    error = Color(0xFFA52F29),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val Night = darkColorScheme(
    primary = Color(0xFF75E4BE),
    onPrimary = Color(0xFF062C21),
    primaryContainer = Color(0xFF214C3E),
    onPrimaryContainer = Color(0xFF9FF4D5),
    secondaryContainer = Color(0xFF214C3E),
    onSecondaryContainer = Color(0xFF9FF4D5),
    background = Color(0xFF101816),
    onBackground = Color(0xFFEFF8F3),
    surface = Color(0xFF18231F),
    surfaceContainerLow = Color(0xFF141F1B),
    surfaceContainer = Color(0xFF1E2C27),
    surfaceContainerHigh = Color(0xFF25362F),
    surfaceContainerHighest = Color(0xFF2D4037),
    outline = Color(0xFF829B8E),
    onSurface = Color(0xFFEFF8F3),
    onSurfaceVariant = Color(0xFFB1C2B9),
    surfaceVariant = Color(0xFF293C34),
    outlineVariant = Color(0xFF42564B),
    tertiary = Color(0xFFF2CA83),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF742824),
    onErrorContainer = Color(0xFFFFDAD6),
)

@Composable
fun SafeCleanTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Night else Day, content = content)
}
