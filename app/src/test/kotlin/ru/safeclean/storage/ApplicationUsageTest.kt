package ru.safeclean.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApplicationUsageTest {
    private val sample = listOf(
        AppUsage("com.alpha", "Альфа", sizeBytes = 500L, cacheBytes = 20L, lastUsedMillis = 1000L, unused = true),
        AppUsage("com.beta", "Бета", sizeBytes = 200L, cacheBytes = 150L, lastUsedMillis = 5000L, unused = false),
        AppUsage("com.gamma", "Гамма", sizeBytes = 800L, cacheBytes = 0L, lastUsedMillis = 2000L, unused = true),
        AppUsage("com.delta", "Delta App", sizeBytes = null, cacheBytes = null, lastUsedMillis = null, unused = false),
    )

    @Test
    fun filtersSystemServicesWithoutLauncherIcon() {
        val launchable = setOf("com.android.camera", "com.user.app")
        assertFalse(isUserVisibleApp("com.samsung.overlay", isSystemApp = true, launchablePackages = launchable))
        assertTrue(isUserVisibleApp("com.android.camera", isSystemApp = true, launchablePackages = launchable))
        assertTrue(isUserVisibleApp("com.user.keyboard", isSystemApp = false, launchablePackages = launchable))
        assertTrue(isUserVisibleApp("com.user.app", isSystemApp = false, launchablePackages = launchable))
    }

    @Test
    fun summarizesCountsSizesCacheAndUnused() {
        val summary = summarizeApps(sample)
        assertEquals(AppsSummary(count = 4, totalSizeBytes = 1500L, totalCacheBytes = 170L, unusedCount = 2), summary)
        assertEquals(AppsSummary(count = 0, totalSizeBytes = 0L, totalCacheBytes = 0L, unusedCount = 0), summarizeApps(emptyList()))
    }

    @Test
    fun sortsBySizeCacheAndUnusedCorrectly() {
        assertEquals(
            listOf("com.gamma", "com.alpha", "com.beta", "com.delta"),
            filterAndSortApps(sample, AppListFilter.BY_SIZE, "").map { it.packageName },
        )
        assertEquals(
            listOf("com.beta", "com.alpha"),
            filterAndSortApps(sample, AppListFilter.BY_CACHE, "").map { it.packageName },
        )
        assertEquals(
            listOf("com.gamma", "com.alpha"),
            filterAndSortApps(sample, AppListFilter.UNUSED, "").map { it.packageName },
        )

        val tieBreakApps = listOf(
            AppUsage("com.b", "beta", sizeBytes = 300L, cacheBytes = 100L, lastUsedMillis = 2000L, unused = true),
            AppUsage("com.a", "Alpha", sizeBytes = 300L, cacheBytes = 100L, lastUsedMillis = 2000L, unused = true),
            AppUsage("com.older", "Zeta", sizeBytes = 300L, cacheBytes = 100L, lastUsedMillis = 1000L, unused = true),
            AppUsage("com.no_used", "Aaa", sizeBytes = 300L, cacheBytes = 100L, lastUsedMillis = null, unused = true),
            AppUsage("com.bigger", "Omega", sizeBytes = 400L, cacheBytes = 100L, lastUsedMillis = 3000L, unused = true),
        )
        assertEquals(
            listOf("com.bigger", "com.no_used", "com.a", "com.b", "com.older"),
            filterAndSortApps(tieBreakApps, AppListFilter.BY_SIZE, "").map { it.packageName },
        )
        assertEquals(
            listOf("com.bigger", "com.no_used", "com.a", "com.b", "com.older"),
            filterAndSortApps(tieBreakApps, AppListFilter.BY_CACHE, "").map { it.packageName },
        )
        assertEquals(
            listOf("com.bigger", "com.older", "com.a", "com.b", "com.no_used"),
            filterAndSortApps(tieBreakApps, AppListFilter.UNUSED, "").map { it.packageName },
        )
    }

    @Test
    fun searchesCaseInsensitivelyWithTrimmedQuery() {
        assertEquals(
            listOf("com.alpha"),
            filterAndSortApps(sample, AppListFilter.BY_SIZE, "  альф ").map { it.packageName },
        )
        assertEquals(
            listOf("com.delta"),
            filterAndSortApps(sample, AppListFilter.BY_SIZE, "DELTA").map { it.packageName },
        )
        assertEquals(
            emptyList<String>(),
            filterAndSortApps(sample, AppListFilter.BY_SIZE, "нет такого").map { it.packageName },
        )
        assertEquals(
            listOf("com.gamma", "com.alpha", "com.beta", "com.delta"),
            filterAndSortApps(sample, AppListFilter.BY_SIZE, "   ").map { it.packageName },
        )
    }
}
