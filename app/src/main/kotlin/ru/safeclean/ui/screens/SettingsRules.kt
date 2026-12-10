package ru.safeclean.ui.screens

internal data class LargeFilePreset(val bytes: Long, val label: String)

internal data class InactivityDaysPreset(val days: Int, val label: String)

internal val LargeFilePresets: List<LargeFilePreset> = listOf(
    LargeFilePreset(50_000_000L, "50 МБ"),
    LargeFilePreset(100_000_000L, "100 МБ"),
    LargeFilePreset(250_000_000L, "250 МБ"),
    LargeFilePreset(500_000_000L, "500 МБ"),
)

internal val InactivityDaysPresets: List<InactivityDaysPreset> = listOf(
    InactivityDaysPreset(30, "30 дн"),
    InactivityDaysPreset(60, "60 дн"),
    InactivityDaysPreset(90, "90 дн"),
    InactivityDaysPreset(180, "180 дн"),
)

// The previous default threshold was 100 MiB (104_857_600 bytes); map it to the 100 MB decimal preset in the UI.
private const val LEGACY_DEFAULT_LARGE_BYTES = 100L * 1024 * 1024

internal fun selectedLargeFilePreset(bytes: Long): Long? =
    if (bytes == LEGACY_DEFAULT_LARGE_BYTES) 100_000_000L
    else LargeFilePresets.firstOrNull { it.bytes == bytes }?.bytes

internal fun selectedInactivityDaysPreset(days: Int): Int? =
    InactivityDaysPresets.firstOrNull { it.days == days }?.days
