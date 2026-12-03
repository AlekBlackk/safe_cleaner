package ru.safeclean.background

import org.junit.Assert.*
import org.junit.Test
import ru.safeclean.core.*

class BackgroundFindingsTest {
    private val source = AccessScope(SourceKind.SAF, "content://fixture/tree")
    private val entry = InventoryEntry(ObjectId(SourceKind.SAF, "content://fixture/document"), source,
        emptyList(), "fixture.jpg", "image/jpeg", 500L, 123L, false, "Download", null,
        "local:primary:Download/fixture.jpg")
    private val finding = Finding(entry, Category.LARGE, SafetyLevel.REVIEW, "fixture")

    @Test
    fun findingIdentityIsStableAcrossProviderAliasesAndLocalizedExplanations() {
        val alias = entry.copy(id = ObjectId(SourceKind.MEDIA_STORE, "content://media/1"), modifiedMillis = 0)
        assertEquals(finding.notificationKey(), finding.copy(entry = alias, explanation = "other").notificationKey())
        assertNotEquals(finding.notificationKey(), finding.copy(entry = entry.copy(modifiedMillis = 4567)).notificationKey())
        assertNull(finding.copy(level = SafetyLevel.PROTECTED).notificationKey())
    }

    @Test
    fun partialScanRemembersPreviouslySeenItemsAndOnlyReportsAdditions() {
        val partial = compareFindings(setOf("old", "remaining"), setOf("remaining", "new"), partial = true)
        assertEquals(1, partial.added)
        assertEquals(setOf("old", "remaining", "new"), partial.known)
        val next = compareFindings(partial.known, setOf("old", "remaining"), partial = false)
        assertEquals(0, next.added)
        assertEquals(setOf("old", "remaining"), next.known)
    }
}
