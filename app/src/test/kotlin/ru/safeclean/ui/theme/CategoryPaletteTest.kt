package ru.safeclean.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.safeclean.core.Category

class CategoryPaletteTest {
    @Test
    fun paletteHasEightDistinctColorsInBothThemes() {
        val light = categoryPalette(dark = false)
        val dark = categoryPalette(dark = true)

        assertEquals(8, light.size)
        assertEquals(8, light.toSet().size)
        assertEquals(8, dark.size)
        assertEquals(8, dark.toSet().size)
    }

    @Test
    fun primaryCategoriesHavePairwiseDistinctColorsInBothThemes() {
        val primaryCategories = listOf(
            Category.OLD_APK,
            Category.EXACT_COPY,
            Category.SIMILAR_IMAGE,
            Category.MANUAL_FILE,
            Category.TEMPORARY,
            Category.LARGE,
            Category.PREVIEW_CACHE,
            Category.UNKNOWN,
        )

        for (dark in listOf(false, true)) {
            val colors = primaryCategories.map { categoryColor(it, dark) }
            assertEquals(8, colors.toSet().size)
        }
    }

    @Test
    fun exactCopyAndKeeperShareSameColorInBothThemes() {
        for (dark in listOf(false, true)) {
            assertEquals(
                categoryColor(Category.EXACT_COPY, dark),
                categoryColor(Category.KEEPER, dark),
            )
        }
    }
}
