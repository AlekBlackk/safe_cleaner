package ru.safeclean.storage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.safeclean.core.*
import ru.safeclean.persistence.SafeCleanDatabase.Action

class CleanupOperationsTest {
    private val scope = AccessScope(SourceKind.SHARED_STORAGE, "file:///synthetic")
    private val candidateStamp = FileStamp(BackingFile(1, 2), 8, 0, 0)
    private val keeperStamp = FileStamp(BackingFile(1, 3), 8, 0, 0)
    private val candidate = entry("candidate.pdf")
    private val keeper = entry("keeper.pdf").copy(observedFileStamp = keeperStamp)
    private val hash = "a".repeat(64)
    private val duplicate = DuplicateEvidence(keeper, hash, 8, candidateStamp.identity, keeperStamp.identity,
        candidateStamp, keeperStamp)
    private val finding = Finding(candidate, Category.EXACT_COPY, SafetyLevel.REVIEW, "", duplicate)

    @Test
    fun acceptsStampedDuplicateWithoutStandaloneSnapshot() {
        assertTrue(directDeletionReady(finding))
    }

    @Test
    fun requiresStampedKeeperForDirectDuplicateDeletion() {
        val unverified = finding.copy(duplicate = duplicate.copy(keeperStamp = null),
            cleanupSnapshot = ContentSnapshot(candidateStamp, hash))
        assertFalse(directDeletionReady(unverified))
    }

    @Test
    fun requiresStandaloneValidationSnapshotForIndividualFile() {
        val archive = entry("download.zip").copy(mimeType = "application/zip")
        val standalone = finding.copy(entry = archive, category = Category.DOWNLOAD, duplicate = null)
        assertFalse(directDeletionReady(standalone))
        assertTrue(directDeletionReady(standalone.copy(cleanupSnapshot = ContentSnapshot(candidateStamp, hash))))
    }

    @Test
    fun refusesPermanentDeletionForRecognizedMediaEvenWithoutAnObservedAlias() {
        val media = entry("image.jpg").copy(mimeType = "image/jpeg")
        val mediaFinding = finding.copy(entry = media, cleanupSnapshot = ContentSnapshot(candidateStamp, hash))
        assertFalse(directDeletionReady(mediaFinding))
    }

    @Test
    fun prefersDirectPdfObservationToReadOnlySafAlias() {
        val saf = candidate.copy(id = ObjectId(SourceKind.SAF, "content://synthetic/document/pdf"),
            scope = AccessScope(SourceKind.SAF, "content://synthetic/tree/download"), observedFileStamp = null)
        val inventory = InventoryResult(listOf(saf, candidate), emptyList(), false)
        val preferred = inventory.preferDirectObservations(originalMediaAccess = false)
        assertEquals(listOf(candidate), preferred.uniqueEntries)
        assertEquals(setOf(saf, candidate), preferred.entries.toSet())
    }

    @Test
    fun keepsMediaStoreRouteForObservedMedia() {
        val direct = entry("image.jpg").copy(mimeType = "image/jpeg")
        val media = direct.copy(id = ObjectId(SourceKind.MEDIA_STORE, "content://media/synthetic/42"),
            observedFileStamp = null, observedMediaGeneration = MediaGeneration("version", 1, 1))
        val inventory = InventoryResult(listOf(media, direct), emptyList(), false)
        assertEquals(listOf(media), inventory.preferDirectObservations(originalMediaAccess = true).uniqueEntries)
        assertEquals(listOf(direct), inventory.preferDirectObservations(originalMediaAccess = false).uniqueEntries)
    }

    @Test
    fun prefersIndexedVideoToReadOnlySafAliasWithoutOriginalMediaAccess() {
        val file = entry("video.mp4").copy(mimeType = "video/mp4", observedFileStamp = null)
        val saf = file.copy(id = ObjectId(SourceKind.SAF, "content://synthetic/document/video"),
            scope = AccessScope(SourceKind.SAF, "content://synthetic/tree/movies"))
        val media = file.copy(id = ObjectId(SourceKind.MEDIA_STORE, "content://media/synthetic/43"),
            observedMediaGeneration = MediaGeneration("version", 2, 2))
        val inventory = InventoryResult(listOf(saf, media), emptyList(), false)
        val preferred = inventory.preferDirectObservations(originalMediaAccess = false)
        assertEquals(listOf(media), preferred.uniqueEntries)
        assertEquals(setOf(saf, media), preferred.entries.toSet())
    }

    @Test
    fun requiresSameTrashedGenerationAsJournalEvidence() {
        val journal = MediaRow("version", 10, 12, true, "image.jpg", "Pictures/",
            "external_primary", "image/jpeg", 8, 1_000, null)
        val current = journal.copy(expiry = 10_000)
        assertTrue(current.matchesTrashedJournal(journal))
        assertFalse(current.copy(modified = 13).matchesTrashedJournal(journal))
        assertFalse(current.copy(added = 11).matchesTrashedJournal(journal))
        assertFalse(current.copy(version = "new").matchesTrashedJournal(journal))
        assertFalse(current.copy(trashed = false).matchesTrashedJournal(journal))
        assertFalse(current.matchesTrashedJournal(journal.copy(trashed = false)))
    }

    @Test
    fun activeTrashIncludesUnexpiredMediaAndAllPresentFileTrashUntilRestoredOrDeleted() {
        val now = 10_000L
        val activeFile = actionRow(
            id = 1,
            kind = CleanupKind.TRASH_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/expired-still-on-disk.pdf",
            status = CleanupOutcome.SUCCESS,
            evidence = fileEvidence(1, "expired-still-on-disk.pdf").encode(),
            expiresMillis = now - 1,
        )
        val restoredFileTrash = actionRow(
            id = 2,
            kind = CleanupKind.TRASH_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/restored.pdf",
            status = CleanupOutcome.SUCCESS,
            evidence = fileEvidence(2, "restored.pdf").encode(),
            expiresMillis = now + 5_000L,
        )
        val restoredFile = actionRow(
            id = 3,
            kind = CleanupKind.RESTORE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/restored.pdf",
            status = CleanupOutcome.SUCCESS,
            evidence = fileEvidence(2, "restored.pdf").encode(),
        )
        val deletedFileTrash = actionRow(
            id = 4,
            kind = CleanupKind.TRASH_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/deleted.pdf",
            status = CleanupOutcome.SUCCESS,
            evidence = fileEvidence(4, "deleted.pdf").encode(),
            expiresMillis = now + 5_000L,
        )
        val deletedFile = actionRow(
            id = 5,
            kind = CleanupKind.DELETE_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/deleted.pdf",
            status = CleanupOutcome.SUCCESS,
            evidence = fileEvidence(4, "deleted.pdf").encode(),
        )
        val pendingDeleteTrash = actionRow(
            id = 6,
            kind = CleanupKind.TRASH_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/uncertain-delete.pdf",
            status = CleanupOutcome.SUCCESS,
            evidence = fileEvidence(6, "uncertain-delete.pdf").encode(),
            expiresMillis = now + 5_000L,
        )
        val pendingDelete = actionRow(
            id = 7,
            kind = CleanupKind.DELETE_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/uncertain-delete.pdf",
            status = CleanupOutcome.UNCERTAIN,
            evidence = fileEvidence(6, "uncertain-delete.pdf").encode(),
        )
        val activeMedia = actionRow(
            id = 8,
            kind = CleanupKind.TRASH,
            source = SourceKind.MEDIA_STORE,
            uri = "content://media/external/images/media/8",
            status = CleanupOutcome.SUCCESS,
            evidence = "media-evidence-8",
            expiresMillis = now + 1,
        )
        val expiredMedia = actionRow(
            id = 9,
            kind = CleanupKind.TRASH,
            source = SourceKind.MEDIA_STORE,
            uri = "content://media/external/images/media/9",
            status = CleanupOutcome.SUCCESS,
            evidence = "media-evidence-9",
            expiresMillis = now,
        )
        val history = listOf(
            expiredMedia,
            activeMedia,
            pendingDelete,
            pendingDeleteTrash,
            deletedFile,
            deletedFileTrash,
            restoredFile,
            restoredFileTrash,
            activeFile,
        )

        val snapshot = activeTrashSnapshot(history, now)
        assertEquals(listOf(8L, 1L), snapshot.items.map { it.id })
        assertEquals(1, snapshot.unresolvedDeletes)
    }

    @Test
    fun clearableHistoryIdsPreservesActiveTrashAndUnresolvedRows() {
        val now = 20_000L
        val oldRestoredMediaTrash = actionRow(
            id = 1,
            kind = CleanupKind.TRASH,
            source = SourceKind.MEDIA_STORE,
            uri = "content://media/external/images/media/1",
            status = CleanupOutcome.SUCCESS,
            evidence = "media-1",
            expiresMillis = now + 10_000L,
        )
        val oldRestoredMedia = actionRow(
            id = 2,
            kind = CleanupKind.RESTORE,
            source = SourceKind.MEDIA_STORE,
            uri = "content://media/external/images/media/1",
            status = CleanupOutcome.SUCCESS,
            evidence = "media-1",
        )
        val deniedRow = actionRow(
            id = 3,
            kind = CleanupKind.TRASH_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/denied.pdf",
            status = CleanupOutcome.DENIED,
        )
        val activeFileTrash = actionRow(
            id = 4,
            kind = CleanupKind.TRASH_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/active.pdf",
            status = CleanupOutcome.SUCCESS,
            evidence = fileEvidence(4, "active.pdf").encode(),
            expiresMillis = now + 10_000L,
        )
        val activeMediaTrash = actionRow(
            id = 5,
            kind = CleanupKind.TRASH,
            source = SourceKind.MEDIA_STORE,
            uri = "content://media/external/images/media/5",
            status = CleanupOutcome.SUCCESS,
            evidence = "media-5",
            expiresMillis = now + 10_000L,
        )
        val pendingDeleteFileTrash = actionRow(
            id = 6,
            kind = CleanupKind.TRASH_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/pending-delete.pdf",
            status = CleanupOutcome.SUCCESS,
            evidence = fileEvidence(6, "pending-delete.pdf").encode(),
            expiresMillis = now + 10_000L,
        )
        val pendingDeleteUncertain = actionRow(
            id = 7,
            kind = CleanupKind.DELETE_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/pending-delete.pdf",
            status = CleanupOutcome.UNCERTAIN,
            evidence = fileEvidence(6, "pending-delete.pdf").encode(),
        )
        val waitingRow = actionRow(
            id = 8,
            kind = CleanupKind.TRASH_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/waiting.pdf",
            status = CleanupOutcome.WAITING,
        )
        val history = listOf(
            waitingRow,
            pendingDeleteUncertain,
            pendingDeleteFileTrash,
            activeMediaTrash,
            activeFileTrash,
            deniedRow,
            oldRestoredMedia,
            oldRestoredMediaTrash,
        )

        val clearable = clearableHistoryIds(history, now)
        assertEquals(setOf(1L, 2L, 3L), clearable.toSet())
    }

    @Test
    fun safeCleanTrashRelativePathMatchesOnlyRootTrashFolderCaseInsensitively() {
        assertTrue(isSafeCleanTrashRelativePath(".SafeCleanTrash"))
        assertTrue(isSafeCleanTrashRelativePath(".SafeCleanTrash/"))
        assertTrue(isSafeCleanTrashRelativePath("/.safecleantrash/12.trash"))
        assertFalse(isSafeCleanTrashRelativePath("Download/.SafeCleanTrash/12.trash"))
        assertFalse(isSafeCleanTrashRelativePath("Download/report.pdf"))
        assertFalse(isSafeCleanTrashRelativePath(null))
    }

    @Test
    fun observeActiveMediaTrashRespectsCurrentStateAndReadPermission() {
        val trashedRow = MediaRow("v1", 10, 12, true, "photo.jpg", "Pictures/",
            "external_primary", "image/jpeg", 8, 1_000, null)
        assertNull(observeActiveMediaTrash(trashedRow, hasReadPermission = true, exists = true))
        assertEquals(
            CleanupKind.RESTORE,
            observeActiveMediaTrash(trashedRow.copy(trashed = false), hasReadPermission = false, exists = null),
        )
        assertEquals(
            CleanupKind.DELETE_MEDIA,
            observeActiveMediaTrash(current = null, hasReadPermission = true, exists = false),
        )
        assertNull(observeActiveMediaTrash(current = null, hasReadPermission = false, exists = false))
        assertNull(observeActiveMediaTrash(current = null, hasReadPermission = true, exists = true))
        assertNull(observeActiveMediaTrash(current = null, hasReadPermission = true, exists = null))
    }

    @Test
    fun shouldAutoDeleteExpiredSharedTrashSkipsWhenNewerChangedDeleteExistsForSameKey() {
        val now = 30_000L
        val uri = "file:///synthetic/expired.pdf"
        val expiredRow = actionRow(
            id = 10,
            kind = CleanupKind.TRASH_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = uri,
            status = CleanupOutcome.SUCCESS,
            evidence = fileEvidence(10, "expired.pdf").encode(),
            expiresMillis = now - 1,
        )
        val unexpiredRow = actionRow(
            id = 11,
            kind = CleanupKind.TRASH_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = uri,
            status = CleanupOutcome.SUCCESS,
            evidence = fileEvidence(11, "expired.pdf").encode(),
            expiresMillis = now + 1_000L,
        )
        val olderChanged = actionRow(
            id = 5,
            kind = CleanupKind.DELETE_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = uri,
            status = CleanupOutcome.CHANGED,
        )
        val newerChangedOtherUri = actionRow(
            id = 12,
            kind = CleanupKind.DELETE_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = "file:///synthetic/other.pdf",
            status = CleanupOutcome.CHANGED,
        )
        val newerChangedSameUri = actionRow(
            id = 13,
            kind = CleanupKind.DELETE_FILE,
            source = SourceKind.SHARED_STORAGE,
            uri = uri,
            status = CleanupOutcome.CHANGED,
        )

        assertFalse(shouldAutoDeleteExpiredSharedTrash(unexpiredRow, listOf(unexpiredRow), now))
        assertTrue(shouldAutoDeleteExpiredSharedTrash(expiredRow, listOf(expiredRow, olderChanged, newerChangedOtherUri), now))
        assertFalse(shouldAutoDeleteExpiredSharedTrash(expiredRow, listOf(expiredRow, newerChangedSameUri), now))
    }

    private fun fileEvidence(actionId: Long, relativePath: String) = FileTrashEvidence(
        volume = "primary",
        scopeUri = scope.uri,
        relativePath = relativePath,
        trashName = "$actionId.trash",
        sha256 = hash,
        stamp = candidateStamp,
    )

    private fun actionRow(
        id: Long,
        kind: CleanupKind,
        source: SourceKind,
        uri: String,
        status: CleanupOutcome,
        evidence: String? = null,
        expiresMillis: Long? = null,
    ) = Action().apply {
        this.id = id
        this.kind = kind.name
        this.source = source.name
        this.uri = uri
        this.name = uri.substringAfterLast('/')
        this.status = status.name
        this.sizeBytes = 8
        this.evidence = evidence
        this.expiresMillis = expiresMillis
    }

    private fun entry(name: String) = InventoryEntry(ObjectId(scope.kind, "${scope.uri}/$name"),
        scope, emptyList(), name, "application/pdf", 8, 0, false, "", null, "local:primary:$name",
        observedFileStamp = candidateStamp)
}
