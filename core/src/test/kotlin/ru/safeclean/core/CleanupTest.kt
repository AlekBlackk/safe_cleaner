package ru.safeclean.core

import org.junit.Assert.*
import org.junit.Test

class CleanupTest {
    private val tree = AccessScope(SourceKind.SAF, "tree")
    private fun entry(name: String) = InventoryEntry(ObjectId(SourceKind.SAF, name), tree,
        emptyList(), name, "image/png", 10, 1, false, "Pictures", 4, "local:primary:Pictures/$name")
    private val keeper = entry("keeper.png")
    private val first = entry("copy.png")
    private val pair = FilePair(BackingFile(5, 2), BackingFile(5, 1))
    private val finding = Finding(first, Category.EXACT_COPY, SafetyLevel.REVIEW, "",
        DuplicateEvidence(keeper, "sha", 10, pair.candidate, pair.keeper))

    @Test fun onlyExplicitSelectionsEnterPlanAndKeeperCannotBeSelected() {
        val keeperFinding = Finding(keeper, Category.KEEPER, SafetyLevel.PROTECTED, "")
        assertEquals(emptyList<Finding>(), selectedForCleanup(listOf(finding, keeperFinding), emptySet()))
        assertEquals(listOf(finding), selectedForCleanup(listOf(finding, keeperFinding), setOf(first.id)))
        assertTrue(selectedForCleanup(listOf(finding, keeperFinding), setOf(first.id, keeper.id)).isEmpty())
    }

    @Test fun newExclusionsAndMissingOrReplacedCopyPreventMutation() {
        val parent = Exclusion(ObjectId(SourceKind.SAF, "parent"), "local:primary:Pictures", true)
        assertEquals(CleanupOutcome.PROTECTED, validateCopy(finding, listOf(first, keeper), listOf(parent), pair))
        assertEquals(CleanupOutcome.CHANGED, validateCopy(finding, listOf(first, keeper), emptyList(), null))
        assertEquals(CleanupOutcome.CHANGED, validateCopy(finding, listOf(first, keeper), emptyList(),
            pair.copy(keeper = BackingFile(5, 3))))
        assertNull(validateCopy(finding, listOf(first, keeper), emptyList(), pair))
    }

    @Test fun interruptionsNeverReplayActionsOrCreditExternalChangesAsAppSuccess() {
        assertEquals(CleanupOutcome.CANCELLED, recoverCleanup(CleanupOutcome.WAITING, false))
        assertEquals(CleanupOutcome.UNCERTAIN, recoverCleanup(CleanupOutcome.APPLYING, false))
        assertEquals(CleanupOutcome.STATE_OBSERVED, recoverCleanup(CleanupOutcome.APPLYING, true))
        assertEquals(CleanupOutcome.STATE_OBSERVED, recoverCleanup(CleanupOutcome.UNCERTAIN, true))
        assertEquals(CleanupOutcome.DENIED, recoverCleanup(CleanupOutcome.DENIED, true))
    }

    @Test fun manualReviewRequiresSnapshotAndDoesNotMutateSimilarImagesOrKeeper() {
        val snapshot = ContentSnapshot(FileStamp(pair.candidate, 10, 1, 1), "sha")
        val review = Finding(first, Category.LARGE, SafetyLevel.REVIEW, "")
        val explicit = setOf(first.id)
        assertTrue(selectedForCleanup(listOf(review), explicit).isEmpty())
        val complete = review.copy(cleanupSnapshot = snapshot)
        assertEquals(listOf(complete), selectedForCleanup(listOf(complete), explicit))
        assertTrue(selectedForCleanup(listOf(complete.copy(category = Category.SIMILAR_IMAGE)), explicit).isEmpty())
        val keeperAsReview = complete.copy(entry = keeper)
        assertTrue(selectedForCleanup(listOf(finding, keeperAsReview), setOf(keeper.id)).isEmpty())
    }
}
