package ru.safeclean.storage

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.safeclean.core.StorageCapacity

class StorageBreakdownTest {
    @Test
    fun calculatesOtherAsRemainingUsedSpace() {
        val capacity = StorageCapacity(totalBytes = 1000L, freeBytes = 400L) // used = 600
        val breakdown = buildStorageBreakdown(
            capacity = capacity,
            appsTotalBytes = 200L,
            imageBytes = 100L,
            videoBytes = 50L,
            audioBytes = 25L,
        )
        assertEquals(StorageBreakdown(200L, 100L, 50L, 25L, 225L, 400L), breakdown)
    }

    @Test
    fun clampsOtherToZeroWhenCategoriesExceedUsedSpace() {
        val capacity = StorageCapacity(totalBytes = 1000L, freeBytes = 700L) // used = 300
        val breakdown = buildStorageBreakdown(
            capacity = capacity,
            appsTotalBytes = 250L,
            imageBytes = 100L,
            videoBytes = 50L,
            audioBytes = 10L,
        )
        assertEquals(0L, breakdown.otherBytes)
        assertEquals(700L, breakdown.freeBytes)
    }

    @Test
    fun clampsNegativeMeasurementsToZero() {
        val capacity = StorageCapacity(totalBytes = 500L, freeBytes = 100L) // used = 400
        val breakdown = buildStorageBreakdown(
            capacity = capacity,
            appsTotalBytes = -10L,
            imageBytes = -5L,
            videoBytes = 50L,
            audioBytes = 0L,
        )
        assertEquals(StorageBreakdown(0L, 0L, 50L, 0L, 350L, 100L), breakdown)
    }

    @Test
    fun avoidsLongOverflowWhenCategoriesAreNearMaxValue() {
        val halfMaxPlus = Long.MAX_VALUE / 2L + 1000L
        val capacity = StorageCapacity(totalBytes = Long.MAX_VALUE, freeBytes = 100L)
        val overflowBreakdown = buildStorageBreakdown(
            capacity = capacity,
            appsTotalBytes = halfMaxPlus,
            imageBytes = halfMaxPlus,
            videoBytes = halfMaxPlus,
            audioBytes = halfMaxPlus,
        )
        assertEquals(0L, overflowBreakdown.otherBytes)
        assertEquals(100L, overflowBreakdown.freeBytes)

        val exactRemainingBreakdown = buildStorageBreakdown(
            capacity = capacity,
            appsTotalBytes = Long.MAX_VALUE - 500L,
            imageBytes = 100L,
            videoBytes = 50L,
            audioBytes = 25L,
        )
        assertEquals(225L, exactRemainingBreakdown.otherBytes)
    }
}
