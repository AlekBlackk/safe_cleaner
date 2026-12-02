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
    background = Color(0xFFF3F7F4),
    onBackground = Color(0xFF12231C),
    surface = Color.White,
    onSurface = Color(0xFF12231C),
    onSurfaceVariant = Color(0xFF485D52),
    surfaceVariant = Color(0xFFE1EDE5),
    outlineVariant = Color(0xFFC7D8CF),
    error = Color(0xFFA52F29),
)

private val Night = darkColorScheme(
    primary = Color(0xFF75E4BE),
    onPrimary = Color(0xFF062C21),
    background = Color(0xFF101816),
    onBackground = Color(0xFFEFF8F3),
    surface = Color(0xFF18231F),
    onSurface = Color(0xFFEFF8F3),
    onSurfaceVariant = Color(0xFFB1C2B9),
    surfaceVariant = Color(0xFF293C34),
    outlineVariant = Color(0xFF42564B),
    error = Color(0xFFFFB4AB),
)

@Composable
fun SafeCleanTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Night else Day, content = content)
}
