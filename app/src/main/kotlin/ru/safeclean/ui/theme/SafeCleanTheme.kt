package ru.safeclean.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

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
    tertiaryContainer = Color(0xFFFDEAC6),
    onTertiaryContainer = Color(0xFF523508),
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
    tertiaryContainer = Color(0xFF4D3612),
    onTertiaryContainer = Color(0xFFFAD99E),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF742824),
    onErrorContainer = Color(0xFFFFDAD6),
)

internal val SafeCleanTypography = Typography(
    headlineMedium = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

internal val SafeCleanShapes = Shapes(
    extraSmall = RoundedCornerShape(SafeCleanRadii.badge),
    small = RoundedCornerShape(SafeCleanRadii.control),
    medium = RoundedCornerShape(SafeCleanRadii.field),
    large = RoundedCornerShape(SafeCleanRadii.card),
    extraLarge = RoundedCornerShape(SafeCleanRadii.cardLarge),
)

@Composable
fun SafeCleanTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) Night else Day,
        typography = SafeCleanTypography,
        shapes = SafeCleanShapes,
        content = content,
    )
}
