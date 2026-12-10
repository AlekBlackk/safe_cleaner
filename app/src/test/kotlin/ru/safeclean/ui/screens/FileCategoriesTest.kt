package ru.safeclean.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.safeclean.core.AccessScope
import ru.safeclean.core.BackingFile
import ru.safeclean.core.Category
import ru.safeclean.core.DuplicateEvidence
import ru.safeclean.core.Finding
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.ObjectId
import ru.safeclean.core.SafetyLevel
import ru.safeclean.core.SourceKind

class FileCategoriesTest {
    @Test
    fun duplicateGroupIncludesBothCopiesAndOtherFilesIncludeProtectedEntries() {
        val keeper = entry("keeper.pdf")
        val duplicate = entry("copy.pdf")
        val other = entry("secret.key")
        val evidence = DuplicateEvidence(keeper, "sha", 12, BackingFile(1, 2), BackingFile(1, 1))
        val findings = listOf(
            Finding(keeper, Category.PROTECTED, SafetyLevel.PROTECTED, "Document"),
            Finding(duplicate, Category.PROTECTED, SafetyLevel.PROTECTED, "Document", duplicate = evidence),
            Finding(other, Category.PROTECTED, SafetyLevel.PROTECTED, "Key"),
        )
        val categories = fileDisplayCategories(findings)
        assertEquals(Category.EXACT_COPY, categories[keeper.observationKey])
        assertEquals(Category.EXACT_COPY, categories[duplicate.observationKey])
        assertEquals(Category.UNKNOWN, categories[other.observationKey])
    }

    private fun entry(name: String): InventoryEntry {
        val kind = SourceKind.SHARED_STORAGE
        return InventoryEntry(ObjectId(kind, name), AccessScope(kind, "volume"), emptyList(),
            name, null, 12, 1, false, "Download", null, "local:primary:Download/$name")
    }
}
