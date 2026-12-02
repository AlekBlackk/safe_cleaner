package ru.safeclean.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StorageCapacityTest {
    @Test fun usageIsMeasuredAgainstTheEntireVolume() {
        val capacity = StorageCapacity(totalBytes = 2000, freeBytes = 500)
        assertEquals(1500L, capacity.usedBytes)
        assertEquals(0.75f, capacity.usedFraction, 0f)
    }

    @Test fun unknownAndInconsistentMeasurementsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { StorageCapacity(0, 0) }
        assertThrows(IllegalArgumentException::class.java) { StorageCapacity(100, 101) }
    }
}
