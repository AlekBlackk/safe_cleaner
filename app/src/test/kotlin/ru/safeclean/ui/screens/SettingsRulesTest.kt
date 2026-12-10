package ru.safeclean.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.safeclean.ui.components.formatBytes

class SettingsRulesTest {
    @Test
    fun largeFilePresetsMatchExpectedDecimalSizes() {
        assertEquals(
            listOf(50_000_000L, 100_000_000L, 250_000_000L, 500_000_000L),
            LargeFilePresets.map { it.bytes },
        )
        assertEquals(
            listOf("50 МБ", "100 МБ", "250 МБ", "500 МБ"),
            LargeFilePresets.map { it.label },
        )
    }

    @Test
    fun inactivityDaysPresetsMatchExpectedValues() {
        assertEquals(
            listOf(30, 60, 90, 180),
            InactivityDaysPresets.map { it.days },
        )
        assertEquals(
            listOf("30 дн", "60 дн", "90 дн", "180 дн"),
            InactivityDaysPresets.map { it.label },
        )
    }

    @Test
    fun legacyDefaultLargeBytesMapsToHundredMbPreset() {
        assertEquals(100_000_000L, selectedLargeFilePreset(100L * 1024 * 1024))
    }

    @Test
    fun exactAndUnknownPresetSelection() {
        assertEquals(250_000_000L, selectedLargeFilePreset(250_000_000L))
        assertNull(selectedLargeFilePreset(75_000_000L))
        assertEquals(90, selectedInactivityDaysPreset(90))
        assertNull(selectedInactivityDaysPreset(45))
    }

    @Test
    fun formatBytesMatchesPresetLabels() {
        for (preset in LargeFilePresets) {
            assertEquals(preset.label, formatBytes(preset.bytes))
        }
    }
}
