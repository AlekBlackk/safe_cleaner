package ru.safeclean.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import ru.safeclean.core.Category

internal object SafeCleanSpacing {
    val screenHorizontal = 20.dp
    val screenTop = 16.dp
    val screenBottom = 24.dp
    val sectionGap = 20.dp
    val cardPaddingLarge = 20.dp
    val cardPadding = 16.dp
    val groupGap = 16.dp
    val itemGap = 12.dp
    val titleToContent = 8.dp
    val tightGap = 4.dp
}

internal object SafeCleanRadii {
    val cardLarge = 24.dp
    val card = 20.dp
    val field = 16.dp
    val control = 12.dp
    val badge = 8.dp
}

internal val TabularNumberStyle = TextStyle(fontFeatureSettings = "tnum")

private val LightCategoryPalette = listOf(
    Color(0xFF007A5A), // OLD_APK
    Color(0xFF0E7490), // EXACT_COPY / KEEPER
    Color(0xFF3B6EA5), // SIMILAR_IMAGE
    Color(0xFF6B5CA5), // MANUAL_FILE
    Color(0xFFB4741B), // TEMPORARY / DOWNLOAD
    Color(0xFFC2593F), // LARGE
    Color(0xFF9C4F7C), // PREVIEW_CACHE / PACKAGE_REMNANT
    Color(0xFF647970), // PROTECTED / UNKNOWN / EMPTY_DIRECTORY
)

private val DarkCategoryPalette = listOf(
    Color(0xFF63D9B3), // OLD_APK
    Color(0xFF56C2DC), // EXACT_COPY / KEEPER
    Color(0xFF7FAEE8), // SIMILAR_IMAGE
    Color(0xFFA799E2), // MANUAL_FILE
    Color(0xFFE8B767), // TEMPORARY / DOWNLOAD
    Color(0xFFEA8B73), // LARGE
    Color(0xFFD68BB6), // PREVIEW_CACHE / PACKAGE_REMNANT
    Color(0xFF8EA399), // PROTECTED / UNKNOWN / EMPTY_DIRECTORY
)

internal fun categoryPalette(dark: Boolean): List<Color> =
    if (dark) DarkCategoryPalette else LightCategoryPalette

internal fun categoryColor(category: Category, dark: Boolean): Color {
    val index = when (category) {
        Category.OLD_APK -> 0
        Category.EXACT_COPY, Category.KEEPER -> 1
        Category.SIMILAR_IMAGE -> 2
        Category.MANUAL_FILE -> 3
        Category.TEMPORARY, Category.DOWNLOAD -> 4
        Category.LARGE -> 5
        Category.PREVIEW_CACHE, Category.PACKAGE_REMNANT -> 6
        Category.PROTECTED, Category.UNKNOWN, Category.EMPTY_DIRECTORY -> 7
    }
    return categoryPalette(dark)[index]
}
