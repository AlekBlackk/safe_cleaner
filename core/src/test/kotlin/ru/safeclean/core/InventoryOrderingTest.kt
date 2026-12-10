package ru.safeclean.core

import org.junit.Assert.assertEquals
import org.junit.Test

class InventoryOrderingTest {
    @Test fun sizeSortKeepsUnknownValuesLastInBothDirections() {
        val entries = listOf(entry("unknown"), entry("empty", 0), entry("large", 10), entry("invalid", -1))
        assertEquals(listOf("large", "empty", "invalid", "unknown"), entries.sortedForResults().map { it.name })
        assertEquals(
            listOf("empty", "large", "invalid", "unknown"),
            entries.sortedForResults(InventorySort.SIZE, ascending = true).map { it.name },
        )
    }

    @Test fun dateSortKeepsUnknownValuesLastInBothDirections() {
        val entries = listOf(entry("unknown"), entry("old", modified = 1), entry("new", modified = 2), entry("epoch", modified = 0))
        assertEquals(
            listOf("new", "old", "epoch", "unknown"),
            entries.sortedForResults(InventorySort.MODIFIED, ascending = false).map { it.name },
        )
        assertEquals(
            listOf("old", "new", "epoch", "unknown"),
            entries.sortedForResults(InventorySort.MODIFIED, ascending = true).map { it.name },
        )
    }

    @Test fun nameSortIgnoresCase() {
        val entries = listOf(entry("beta"), entry("Alpha"), entry("Zip"))
        assertEquals(
            listOf("Alpha", "beta", "Zip"),
            entries.sortedForResults(InventorySort.NAME, ascending = true).map { it.name },
        )
        assertEquals(
            listOf("Zip", "beta", "Alpha"),
            entries.sortedForResults(InventorySort.NAME, ascending = false).map { it.name },
        )
    }

    @Test fun nameSortUsesRussianAlphabet() {
        val entries = listOf(entry("Яша"), entry("Ёлка"), entry("Елена"))
        assertEquals(
            listOf("Елена", "Ёлка", "Яша"),
            entries.sortedForResults(InventorySort.NAME, ascending = true).map { it.name },
        )
    }

    private fun entry(name: String, size: Long? = null, modified: Long? = null) = InventoryEntry(
        ObjectId(SourceKind.SAF, name), AccessScope(SourceKind.SAF, "tree"), emptyList(),
        name, null, size, modified, false, null, null, null,
    )
}
