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

    @Test fun directReviewRequiresSupportedFormatAndPreservesKeepers() {
        val archive = entry("sample.zip").copy(
            id = ObjectId(SourceKind.SHARED_STORAGE, "archive"),
            scope = AccessScope(SourceKind.SHARED_STORAGE, "volume"),
            relativePath = "Download", canonicalKey = "local:primary:Download/sample.zip", mimeType = "application/zip",
        )
        val snapshot = ContentSnapshot(FileStamp(pair.candidate, 10, 1, 1), "sha")
        val review = Finding(archive, Category.DOWNLOAD, SafetyLevel.REVIEW, "", cleanupSnapshot = snapshot)
        assertTrue(isDirectDeletionCandidate(review))
        assertFalse(isDirectDeletionCandidate(review.copy(entry = archive.copy(name = "sample.backup.zip"))))
        assertFalse(isDirectDeletionCandidate(review.copy(entry = archive.copy(name = "sample.mp4"))))
        assertFalse(isDirectDeletionCandidate(review.copy(category = Category.KEEPER)))
        assertFalse(isDirectDeletionCandidate(review.copy(entry = archive.copy(id = first.id))))
    }

    @Test fun directExactCopyOfAnyUserFileRequiresPairedStamps() {
        val document = entry("sample.pdf").copy(id = ObjectId(SourceKind.SHARED_STORAGE, "document"),
            relativePath = "Download", canonicalKey = "local:primary:Download/sample.pdf",
            mimeType = "application/pdf")
        val copy = finding.copy(entry = document)
        val evidence = finding.duplicate!!.copy(
            candidateStamp = FileStamp(pair.candidate, 10, 1, 1),
            keeperStamp = FileStamp(pair.keeper, 10, 1, 1),
        )
        assertFalse(isDirectDeletionCandidate(copy))
        assertTrue(isDirectDeletionCandidate(copy.copy(duplicate = evidence)))
        assertFalse(isDirectDeletionCandidate(copy.copy(duplicate = evidence, entry = document.copy(name = "vault.pem"))))
        assertNull(validateCopy(copy, listOf(document, keeper), emptyList(), pair))
    }

    @Test fun keepingADifferentCopyRebasesEverySiblingAndProtectsTheNewKeeper() {
        val third = entry("third.png")
        val report = duplicateReport(third)
        val inventory = InventoryResult(report.findings.map { it.entry }, emptyList(), false)
        val result = requireNotNull(chooseDuplicateKeeper(report, inventory, first.id))
        assertEquals(listOf(Category.EXACT_COPY, Category.KEEPER, Category.EXACT_COPY), result.findings.map { it.category })
        val ready = selectedForCleanup(result.findings, setOf(keeper.id, third.id))
        assertEquals(listOf(keeper, third), ready.map { it.entry })
        assertTrue(ready.all { it.duplicate?.keeper == first && it.duplicate.keeperFile == pair.candidate })
        assertEquals(report.findings[1].duplicate?.keeperStamp, ready[0].duplicate?.candidateStamp)
        assertTrue(selectedForCleanup(result.findings, setOf(first.id)).isEmpty())
    }

    @Test fun keeperSwitchRefusesIncompleteOrAliasedSiblingsAndProtectedOldKeeper() {
        val report = duplicateReport(entry("third.png"))
        val inventory = InventoryResult(report.findings.map { it.entry }, emptyList(), false)
        val (oldKeeper, candidate, sibling) = report.findings
        val evidence = sibling.duplicate!!
        for (invalidSibling in listOf(
            evidence.copy(candidateFile = pair.candidate, candidateStamp = candidate.duplicate!!.candidateStamp),
            evidence.copy(keeperStamp = evidence.keeperStamp!!.copy(changedNs = 2)),
            evidence.copy(candidateStamp = null),
        )) {
            assertNull(chooseDuplicateKeeper(report.copy(findings = listOf(
                oldKeeper, candidate, sibling.copy(duplicate = invalidSibling),
            )), inventory, first.id))
        }
        assertNull(chooseDuplicateKeeper(report.copy(findings = listOf(
            oldKeeper.copy(category = Category.PROTECTED), candidate, sibling,
        )), inventory, first.id))
    }

    private fun duplicateReport(third: InventoryEntry): AnalysisResult {
        val oldKeeper = Finding(keeper, Category.KEEPER, SafetyLevel.PROTECTED, "")
        val evidence = finding.duplicate!!.copy(
            candidateStamp = FileStamp(pair.candidate, 10, 1, 1),
            keeperStamp = FileStamp(pair.keeper, 10, 1, 1),
        )
        val thirdFile = BackingFile(5, 3)
        return AnalysisResult(listOf(
            oldKeeper,
            finding.copy(duplicate = evidence),
            finding.copy(entry = third, duplicate = evidence.copy(
                candidateFile = thirdFile, candidateStamp = FileStamp(thirdFile, 10, 1, 1),
            )),
        ), rulesVersion = 1)
    }
}
