package ru.safeclean.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanTimingTest {
    @Test
    fun estimatesOnlyWithRemainingWorkAndAUsefulSample() {
        assertNull(estimateRemainingMillis(100, 1, 10))
        assertNull(estimateRemainingMillis(2000, 0, 10))
        assertNull(estimateRemainingMillis(2000, 10, 10))
        assertEquals(6000L, estimateRemainingMillis(2000, 25, 100))
    }
}
