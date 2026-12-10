package ru.safeclean.storage

import android.graphics.Bitmap
import android.graphics.Color

import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Environment
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import ru.safeclean.core.AccessScope
import ru.safeclean.core.AnalysisResult
import ru.safeclean.core.Category
import ru.safeclean.core.CleanupOutcome
import ru.safeclean.core.Finding
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.ObjectId
import ru.safeclean.core.InventoryResult
import ru.safeclean.core.MediaGeneration
import ru.safeclean.core.SafetyLevel
import ru.safeclean.core.SourceKind
import ru.safeclean.core.streamSha256
import ru.safeclean.persistence.SafeCleanDatabase
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlin.random.Random

class SharedStorageDeletionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun explicitlySelectedProtectedFileCanBeDeleted() = withSyntheticFile(".tachibk") { shared, entry, target, sibling ->
        withJournal { database ->
            val finding = Finding(entry, Category.PROTECTED, SafetyLevel.PROTECTED, "synthetic")
            val operations = CleanupOperations(context, database.cleanup())
            val report = AnalysisResult(listOf(finding), 1)
            val inventory = InventoryResult(listOf(entry), emptyList(), false)
            assertEquals(emptyList<CleanupItem>(), operations.plan(report, inventory, emptySet()))
            val selected = operations.plan(report, inventory, setOf(entry.id))
            assertEquals(CleanupKind.TRASH_FILE, selected.single().kind)
            val pending = operations.prepareBatch(selected)
            operations.complete(pending, approved = true)
            val trashedRow = database.cleanup().history().single()
            assertEquals(CleanupOutcome.SUCCESS.name, trashedRow.status)
            assertFalse(target.exists())
            assertArrayEquals(byteArrayOf(4, 5, 6), sibling.readBytes())

            val restorePending = operations.prepareRestoreBatch(listOf(trashedRow))
            operations.complete(restorePending, approved = true)
            assertEquals(CleanupOutcome.SUCCESS.name, database.cleanup().history().first().status)
            assertArrayEquals(byteArrayOf(1, 2, 3), target.readBytes())

            val refreshedEntry = entry.copy(
                observedFileStamp = AndroidAnalysisReader(context, CancellationSignal()).currentStamp(entry),
            )
            val secondSelected = operations.plan(
                AnalysisResult(listOf(Finding(refreshedEntry, Category.PROTECTED, SafetyLevel.PROTECTED, "synthetic")), 1),
                InventoryResult(listOf(refreshedEntry), emptyList(), false),
                setOf(refreshedEntry.id),
            )
            assertEquals(CleanupKind.TRASH_FILE, secondSelected.single().kind)
            val secondTrashPending = operations.prepareBatch(secondSelected)
            operations.complete(secondTrashPending, approved = true)
            val secondTrashRow = database.cleanup().history().first()
            assertEquals(CleanupOutcome.SUCCESS.name, secondTrashRow.status)
            val evidence = requireNotNull(secondTrashRow.decodeFileTrashEvidence())
            assertTrue(shared.trashedFilePresent(evidence))

            val deletePending = operations.prepareDeleteTrashedBatch(listOf(secondTrashRow))
            operations.complete(deletePending, approved = true)
            val history = database.cleanup().history()
            val deletion = history.first()
            assertEquals(CleanupKind.DELETE_FILE.name, deletion.kind)
            assertTrue("Unexpected deletion outcome: ${deletion.status}",
                deletion.status in setOf(CleanupOutcome.SUCCESS.name, CleanupOutcome.STATE_OBSERVED.name))
            assertEquals(TrashSnapshot(emptyList(), 0), activeTrashSnapshot(history))
            assertFalse(target.exists())
            assertFalse(shared.trashedFilePresent(evidence))
            assertArrayEquals(byteArrayOf(4, 5, 6), sibling.readBytes())
        }
    }

    @Test
    fun manuallySelectedFileRewrittenAfterScanIsPreserved() = withSyntheticFile(".txt") { _, entry, target, _ ->
        withJournal { database ->
            val observed = requireNotNull(AndroidAnalysisReader(context, CancellationSignal()).currentStamp(entry))
            val scanned = entry.copy(observedFileStamp = observed)
            val finding = Finding(scanned, Category.UNKNOWN, SafetyLevel.REVIEW, "synthetic")
            val operations = CleanupOperations(context, database.cleanup())
            val selected = operations.plan(AnalysisResult(listOf(finding), 1),
                InventoryResult(listOf(scanned), emptyList(), false), setOf(scanned.id))
            target.writeBytes(byteArrayOf(7, 8, 9))
            assumeTrue(target.setLastModified(requireNotNull(scanned.modifiedMillis)))
            val pending = operations.prepareBatch(selected)
            operations.complete(pending, approved = true)
            assertEquals(CleanupOutcome.CHANGED.name, database.cleanup().history().single().status)
            assertArrayEquals(byteArrayOf(7, 8, 9), target.readBytes())
        }
    }

    @Test
    fun deniedMixedBatchLeavesSharedFileUntouched() = withSyntheticFile(".txt") { _, entry, target, sibling ->
        withJournal { database ->
            val finding = Finding(entry, Category.UNKNOWN, SafetyLevel.REVIEW, "synthetic")
            val operations = CleanupOperations(context, database.cleanup())
            val selected = operations.plan(
                AnalysisResult(listOf(finding), 1),
                InventoryResult(listOf(entry), emptyList(), false),
                setOf(entry.id),
            )
            assertEquals(CleanupKind.TRASH_FILE, selected.single().kind)
            val pending = operations.prepareBatch(selected)
            operations.complete(pending, approved = false)
            assertEquals(CleanupOutcome.DENIED.name, database.cleanup().history().single().status)
            assertTrue(target.exists())
            assertArrayEquals(byteArrayOf(1, 2, 3), target.readBytes())
            assertArrayEquals(byteArrayOf(4, 5, 6), sibling.readBytes())
        }
    }

    @Test
    fun selectedVideoUsesObservedMediaStoreRoute() = withSyntheticFile(".mp4") { _, file, _, _ ->
        withJournal { database ->
            val entry = file.copy(mimeType = "video/mp4")
            val media = entry.copy(
                id = ObjectId(SourceKind.MEDIA_STORE, "content://media/external_primary/video/media/123"),
                scope = AccessScope(SourceKind.MEDIA_STORE, "content://media/external/video/media"),
                relativePath = "${entry.relativePath}/",
                observedFileStamp = null,
                observedMediaGeneration = MediaGeneration("version", 1, 1),
            )
            val operations = CleanupOperations(context, database.cleanup())
            val plan = operations.plan(
                AnalysisResult(listOf(Finding(entry, Category.UNKNOWN, SafetyLevel.REVIEW, "synthetic")), 1),
                InventoryResult(listOf(entry, media), emptyList(), false), setOf(entry.id),
            )
            assertEquals(CleanupKind.TRASH, plan.single().kind)
            assertEquals(media.id, plan.single().entry.id)
            assertEquals(entry.id, plan.single().selectionId)
        }
    }

    @Test
    fun verifiedDeletionRemovesOnlyTheSyntheticTarget() = withSyntheticFile { shared, entry, target, sibling ->
        val snapshot = AndroidAnalysisReader(context, CancellationSignal()).contentSnapshot(entry)
        assertNotNull(snapshot)
        val current = requireNotNull(snapshot)
        assertEquals(CleanupOutcome.SUCCESS, shared.deleteCurrent(entry, current.stamp, current.sha256) { true })
        assertFalse(target.exists())
        assertArrayEquals(byteArrayOf(4, 5, 6), sibling.readBytes())
    }

    @Test
    fun survivingImagePreviewDecodesAfterDeletingNeighbor() = withSyntheticFile { shared, entry, target, sibling ->
        val image = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(Color.BLUE)
            sibling.outputStream().use { output ->
                check(image.compress(Bitmap.CompressFormat.PNG, 100, output))
            }
        } finally {
            image.recycle()
        }
        val survivor = entry.copy(
            id = ObjectId(entry.id.kind, Uri.fromFile(sibling).toString()),
            name = sibling.name,
            mimeType = "image/png",
            sizeBytes = sibling.length(),
            modifiedMillis = sibling.lastModified() / 1_000 * 1_000,
            canonicalKey = "local:primary:${Environment.DIRECTORY_DOWNLOADS}/${sibling.name}",
            observedFileStamp = null,
        )
        fun assertPreview() {
            val bitmap = requireNotNull(AndroidAnalysisReader(context, CancellationSignal())
                .preview(survivor, 112, saveStill = false))
            try {
                assertEquals(Color.BLUE, bitmap.getPixel(0, 0))
            } finally {
                bitmap.recycle()
            }
        }

        assertPreview()
        val snapshot = requireNotNull(AndroidAnalysisReader(context, CancellationSignal()).contentSnapshot(entry))
        assertEquals(CleanupOutcome.SUCCESS, shared.deleteCurrent(entry, snapshot.stamp, snapshot.sha256) { true })
        assertFalse(target.exists())
        assertPreview()
    }

    @Test
    fun changedSyntheticFileIsPreservedBeforeApplying() = withSyntheticFile { shared, entry, target, sibling ->
        val snapshot = requireNotNull(AndroidAnalysisReader(context, CancellationSignal()).contentSnapshot(entry))
        target.writeBytes(byteArrayOf(7, 8, 9))
        assertEquals(CleanupOutcome.CHANGED, shared.deleteCurrent(entry, snapshot.stamp, snapshot.sha256) {
            error("A changed target must be rejected before applying")
        })
        assertArrayEquals(byteArrayOf(7, 8, 9), target.readBytes())
        assertArrayEquals(byteArrayOf(4, 5, 6), sibling.readBytes())
    }

    @Test
    fun verifiedSyntheticPdfDuplicateLeavesKeeperIntact() = withSyntheticFile(".pdf") { shared, entry, target, sibling ->
        val bytes = "%PDF-1.4\n% synthetic SafeClean test\n%%EOF\n".encodeToByteArray()
        target.writeBytes(bytes)
        sibling.writeBytes(bytes)
        val candidate = entry.copy(mimeType = "application/pdf", sizeBytes = target.length(),
            modifiedMillis = target.lastModified() / 1_000 * 1_000)
        val keeper = candidate.copy(id = ObjectId(entry.id.kind, Uri.fromFile(sibling).toString()),
            name = sibling.name, modifiedMillis = sibling.lastModified() / 1_000 * 1_000,
            canonicalKey = "local:primary:${Environment.DIRECTORY_DOWNLOADS}/${sibling.name}")
        val reader = AndroidAnalysisReader(context, CancellationSignal())
        val hash = requireNotNull(bytes.inputStream().use { streamSha256(it, bytes.size.toLong()) {} })
        val pair = requireNotNull(reader.independentPair(candidate, keeper, hash))
        val outcome = shared.deleteCurrent(candidate, requireNotNull(pair.candidateStamp), hash) {
            reader.sameCurrentFile(keeper, requireNotNull(pair.keeperStamp))
        }
        assertEquals(CleanupOutcome.SUCCESS, outcome)
        assertFalse(target.exists())
        assertArrayEquals(bytes, sibling.readBytes())
    }

    @Test
    fun syntheticFileMovesToTrashAndRestoresWithIdenticalBytes() = withSyntheticFile { shared, entry, target, sibling ->
        val actionId = 900_001L
        val trashCopy = File(Environment.getExternalStorageDirectory(), "$SAFE_CLEAN_TRASH_DIR/$actionId.trash")
        trashCopy.delete()
        try {
            val snapshot = requireNotNull(AndroidAnalysisReader(context, CancellationSignal()).contentSnapshot(entry))
            val (trashOutcome, maybeEvidence) = shared.trashCurrent(
                entry,
                actionId,
                snapshot.stamp,
                snapshot.sha256,
            ) { true }
            assertEquals(CleanupOutcome.SUCCESS, trashOutcome)
            val evidence = requireNotNull(maybeEvidence)
            assertFalse(target.exists())
            assertTrue(File(Environment.getExternalStorageDirectory(), ".SafeCleanTrash/.nomedia").exists())
            assertTrue(shared.trashedFilePresent(evidence))

            assertEquals(CleanupOutcome.SUCCESS, shared.restoreTrashed(evidence) { true })
            assertFalse(shared.trashedFilePresent(evidence))
            assertArrayEquals(byteArrayOf(1, 2, 3), target.readBytes())
            assertArrayEquals(byteArrayOf(4, 5, 6), sibling.readBytes())
        } finally {
            trashCopy.delete()
        }
    }

    @Test
    fun deletingSyntheticFileFromTrashClosesJournalEntry() = withSyntheticFile { shared, entry, target, sibling ->
        val actionId = Random.nextLong(1_000_000_000_000L, Long.MAX_VALUE / 2)
        val trashCopy = File(Environment.getExternalStorageDirectory(), "$SAFE_CLEAN_TRASH_DIR/$actionId.trash")
        assertTrue(Files.notExists(trashCopy.toPath(), NOFOLLOW_LINKS))
        try {
            val snapshot = requireNotNull(AndroidAnalysisReader(context, CancellationSignal()).contentSnapshot(entry))
            val (trashOutcome, fileEvidence) = shared.trashCurrent(entry, actionId, snapshot.stamp, snapshot.sha256) { true }
            assertEquals(CleanupOutcome.SUCCESS, trashOutcome)
            val evidence = requireNotNull(fileEvidence)
            assertTrue(trashCopy.exists())

            withJournal { database ->
                val operations = CleanupOperations(context, database.cleanup())
                val original = SafeCleanDatabase.Action().apply {
                    id = actionId
                    kind = CleanupKind.TRASH_FILE.name
                    source = SourceKind.SHARED_STORAGE.name
                    uri = entry.id.uri
                    name = entry.name
                    sizeBytes = snapshot.stamp.size
                    createdMillis = System.currentTimeMillis()
                    status = CleanupOutcome.SUCCESS.name
                    this.evidence = evidence.encode()
                }
                database.cleanup().record(listOf(original))

                val pending = operations.prepareDeleteTrashedBatch(listOf(original))
                operations.complete(pending, approved = true)

                val history = operations.history()
                val deletion = history.first()
                assertEquals(CleanupKind.DELETE_FILE.name, deletion.kind)
                assertTrue("Unexpected deletion outcome: ${deletion.status}",
                    deletion.status in setOf(CleanupOutcome.SUCCESS.name, CleanupOutcome.STATE_OBSERVED.name))
                assertEquals(TrashSnapshot(emptyList(), 0), activeTrashSnapshot(history))
            }
            assertTrue(Files.notExists(trashCopy.toPath(), NOFOLLOW_LINKS))
            assertFalse(target.exists())
            assertArrayEquals(byteArrayOf(4, 5, 6), sibling.readBytes())
        } finally {
            trashCopy.delete()
        }
    }

    @Test
    fun restoreRejectsOccupiedDestinationWithoutOverwriting() = withSyntheticFile { shared, entry, target, sibling ->
        val actionId = 900_002L
        val trashCopy = File(Environment.getExternalStorageDirectory(), "$SAFE_CLEAN_TRASH_DIR/$actionId.trash")
        trashCopy.delete()
        try {
            val snapshot = requireNotNull(AndroidAnalysisReader(context, CancellationSignal()).contentSnapshot(entry))
            val (trashOutcome, maybeEvidence) = shared.trashCurrent(
                entry,
                actionId,
                snapshot.stamp,
                snapshot.sha256,
            ) { true }
            assertEquals(CleanupOutcome.SUCCESS, trashOutcome)
            val evidence = requireNotNull(maybeEvidence)
            assertFalse(target.exists())

            target.writeBytes(byteArrayOf(9, 9, 9))
            assertEquals(CleanupOutcome.CONFLICT, shared.restoreTrashed(evidence) { true })
            assertArrayEquals(byteArrayOf(9, 9, 9), target.readBytes())
            assertTrue(shared.trashedFilePresent(evidence))

            val deletion = shared.deleteTrashed(evidence) { true }
            assertTrue("Unexpected deletion outcome: $deletion",
                deletion in setOf(CleanupOutcome.SUCCESS, CleanupOutcome.STATE_OBSERVED))
            assertFalse(trashCopy.exists())
            assertArrayEquals(byteArrayOf(9, 9, 9), target.readBytes())
            assertArrayEquals(byteArrayOf(4, 5, 6), sibling.readBytes())
        } finally {
            trashCopy.delete()
        }
    }

    private fun withJournal(test: (SafeCleanDatabase) -> Unit) {
        val database = Room.inMemoryDatabaseBuilder(context, SafeCleanDatabase::class.java).build()
        try {
            test(database)
        } finally {
            database.close()
        }
    }

    private fun withSyntheticFile(extension: String = ".tmp",
                                  test: (SharedStorage, InventoryEntry, File, File) -> Unit) {
        val shared = SharedStorage(context)
        assumeTrue(Build.VERSION.SDK_INT >= 30 && shared.hasAccess())
        val root = Environment.getExternalStorageDirectory()
        val downloads = File(root, Environment.DIRECTORY_DOWNLOADS)
        val target = File.createTempFile("safeclean-target-", extension, downloads)
        val sibling = File.createTempFile("safeclean-sibling-", extension, downloads)
        try {
            target.writeBytes(byteArrayOf(1, 2, 3))
            sibling.writeBytes(byteArrayOf(4, 5, 6))
            val scope = AccessScope(SourceKind.SHARED_STORAGE, Uri.fromFile(root).toString())
            val metadata = InventoryEntry(ObjectId(scope.kind, Uri.fromFile(target).toString()), scope,
                emptyList(), target.name, null, target.length(), target.lastModified() / 1_000 * 1_000,
                false, Environment.DIRECTORY_DOWNLOADS, null,
                "local:primary:${Environment.DIRECTORY_DOWNLOADS}/${target.name}")
            val entry = metadata.copy(observedFileStamp = AndroidAnalysisReader(context, CancellationSignal())
                .currentStamp(metadata))
            test(shared, entry, target, sibling)
        } finally {
            target.delete()
            sibling.delete()
        }
    }
}
