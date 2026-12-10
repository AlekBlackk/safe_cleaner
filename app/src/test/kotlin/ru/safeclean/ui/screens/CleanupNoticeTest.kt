package ru.safeclean.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.safeclean.core.CleanupOutcome
import ru.safeclean.core.SourceKind
import ru.safeclean.persistence.SafeCleanDatabase.Action
import ru.safeclean.storage.CleanupKind

class CleanupNoticeTest {
    @Test
    fun returnsNullForEmptyBatch() {
        assertNull(buildCleanupNotice(emptyList()))
    }

    @Test
    fun summarizesSuccessfulTrashBatchWithTrashAction() {
        val rows = listOf(
            action(1, CleanupKind.TRASH, SourceKind.MEDIA_STORE, CleanupOutcome.SUCCESS),
            action(2, CleanupKind.TRASH, SourceKind.MEDIA_STORE, CleanupOutcome.SUCCESS),
            action(3, CleanupKind.TRASH, SourceKind.MEDIA_STORE, CleanupOutcome.SUCCESS),
            action(4, CleanupKind.TRASH_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.SUCCESS),
        )
        val notice = requireNotNull(buildCleanupNotice(rows))
        assertEquals("Перемещено в корзину: 4", notice.message)
        assertEquals("В корзину", notice.actionLabel)
        assertEquals(NoticeDestination.TRASH, notice.destination)
    }

    @Test
    fun summarizesMixedTrashBatchWithSkippedCount() {
        val rows = listOf(
            action(1, CleanupKind.TRASH, SourceKind.MEDIA_STORE, CleanupOutcome.SUCCESS),
            action(2, CleanupKind.TRASH_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.SUCCESS),
            action(3, CleanupKind.TRASH_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.CHANGED),
        )
        val notice = requireNotNull(buildCleanupNotice(rows))
        assertEquals("В корзине: 2 · Пропущено: 1", notice.message)
        assertEquals("В корзину", notice.actionLabel)
        assertEquals(NoticeDestination.TRASH, notice.destination)
    }

    @Test
    fun summarizesAllDeniedWithoutAction() {
        val rows = listOf(
            action(1, CleanupKind.TRASH, SourceKind.MEDIA_STORE, CleanupOutcome.DENIED),
            action(2, CleanupKind.TRASH_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.DENIED),
        )
        val notice = requireNotNull(buildCleanupNotice(rows))
        assertEquals("Доступ не выдан, файлы не изменены", notice.message)
        assertNull(notice.actionLabel)
        assertNull(notice.destination)
    }

    @Test
    fun summarizesFailedTrashMoveWithJournalAction() {
        val rows = listOf(
            action(1, CleanupKind.TRASH, SourceKind.MEDIA_STORE, CleanupOutcome.CHANGED),
            action(2, CleanupKind.TRASH_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.UNAVAILABLE),
        )
        val notice = requireNotNull(buildCleanupNotice(rows))
        assertEquals("Не удалось переместить файлы", notice.message)
        assertEquals("Журнал", notice.actionLabel)
        assertEquals(NoticeDestination.JOURNAL, notice.destination)
    }

    @Test
    fun summarizesSuccessfulRestoreAndPermanentDeleteWithoutAction() {
        val restoreRows = listOf(
            action(1, CleanupKind.RESTORE, SourceKind.MEDIA_STORE, CleanupOutcome.SUCCESS),
            action(2, CleanupKind.RESTORE, SourceKind.SHARED_STORAGE, CleanupOutcome.SUCCESS),
        )
        val restoreNotice = requireNotNull(buildCleanupNotice(restoreRows))
        assertEquals("Восстановлено: 2", restoreNotice.message)
        assertNull(restoreNotice.actionLabel)
        assertNull(restoreNotice.destination)

        val deleteRows = listOf(
            action(3, CleanupKind.DELETE_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.SUCCESS),
            action(4, CleanupKind.DELETE_MEDIA, SourceKind.MEDIA_STORE, CleanupOutcome.SUCCESS),
        )
        val deleteNotice = requireNotNull(buildCleanupNotice(deleteRows))
        assertEquals("Удалено навсегда: 2", deleteNotice.message)
        assertNull(deleteNotice.actionLabel)
        assertNull(deleteNotice.destination)
    }

    @Test
    fun reportsObservedFileDeletionAsRemovedFromTrash() {
        val rows = listOf(action(1, CleanupKind.DELETE_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.STATE_OBSERVED))
        val notice = requireNotNull(buildCleanupNotice(rows))
        assertEquals("Удалено из корзины: 1", notice.message)
        assertEquals("Журнал", notice.actionLabel)
        assertEquals(NoticeDestination.JOURNAL, notice.destination)
    }

    @Test
    fun countsObservedAndVerifiedDeletionsInPartialTrashBatch() {
        val rows = listOf(
            action(1, CleanupKind.DELETE_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.STATE_OBSERVED),
            action(2, CleanupKind.DELETE_MEDIA, SourceKind.MEDIA_STORE, CleanupOutcome.SUCCESS),
            action(3, CleanupKind.DELETE_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.UNCERTAIN),
        )
        val notice = requireNotNull(buildCleanupNotice(rows))
        assertEquals("Удалено из корзины: 2 · Пропущено: 1", notice.message)
        assertEquals("Журнал", notice.actionLabel)
        assertEquals(NoticeDestination.JOURNAL, notice.destination)
    }

    @Test
    fun summarizesClearPreviewAndMixedTrashPreviewBatches() {
        val previewRows = listOf(
            action(1, CleanupKind.CLEAR_PREVIEW, SourceKind.PREVIEW_CACHE, CleanupOutcome.SUCCESS),
            action(2, CleanupKind.CLEAR_PREVIEW, SourceKind.PREVIEW_CACHE, CleanupOutcome.SUCCESS),
        )
        val previewNotice = requireNotNull(buildCleanupNotice(previewRows))
        assertEquals("Эскизы очищены: 2", previewNotice.message)
        assertNull(previewNotice.actionLabel)
        assertNull(previewNotice.destination)

        val mixedRows = listOf(
            action(3, CleanupKind.TRASH_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.SUCCESS),
            action(4, CleanupKind.CLEAR_PREVIEW, SourceKind.PREVIEW_CACHE, CleanupOutcome.SUCCESS),
        )
        val mixedNotice = requireNotNull(buildCleanupNotice(mixedRows))
        assertEquals("В корзине: 1 · Эскиз очищен", mixedNotice.message)
        assertEquals("В корзину", mixedNotice.actionLabel)
        assertEquals(NoticeDestination.TRASH, mixedNotice.destination)

        val skipped = action(5, CleanupKind.TRASH_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.CHANGED)
        val partialNotice = requireNotNull(buildCleanupNotice(mixedRows + skipped))
        assertEquals("В корзине: 1 · Эскиз очищен · Пропущено: 1", partialNotice.message)
        assertEquals("В корзину", partialNotice.actionLabel)
        assertEquals(NoticeDestination.TRASH, partialNotice.destination)
    }

    @Test
    fun summarizesPartialAndFailedRestoreAndDeleteWithJournalAction() {
        val conflictRestore = requireNotNull(
            buildCleanupNotice(listOf(action(1, CleanupKind.RESTORE, SourceKind.SHARED_STORAGE, CleanupOutcome.CONFLICT))),
        )
        assertEquals("Не удалось восстановить: исходное имя занято", conflictRestore.message)
        assertEquals("Журнал", conflictRestore.actionLabel)
        assertEquals(NoticeDestination.JOURNAL, conflictRestore.destination)

        val conflictBatch = listOf(
            action(2, CleanupKind.RESTORE, SourceKind.SHARED_STORAGE, CleanupOutcome.CONFLICT),
            action(3, CleanupKind.RESTORE, SourceKind.SHARED_STORAGE, CleanupOutcome.CONFLICT),
        )
        val conflictBatchNotice = requireNotNull(buildCleanupNotice(conflictBatch))
        assertEquals("Не удалось восстановить: исходные имена заняты", conflictBatchNotice.message)
        assertEquals(NoticeDestination.JOURNAL, conflictBatchNotice.destination)

        val partialDelete = requireNotNull(
            buildCleanupNotice(
                listOf(
                    action(2, CleanupKind.DELETE_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.SUCCESS),
                    action(3, CleanupKind.DELETE_MEDIA, SourceKind.MEDIA_STORE, CleanupOutcome.UNCERTAIN),
                ),
            ),
        )
        assertEquals("Удалено навсегда: 1 · Пропущено: 1", partialDelete.message)
        assertEquals("Журнал", partialDelete.actionLabel)
        assertEquals(NoticeDestination.JOURNAL, partialDelete.destination)
    }

    @Test
    fun usesSingularMessagesForOneFileOrPreview() {
        val delete = action(1, CleanupKind.DELETE_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.CHANGED)
        val deleteNotice = requireNotNull(buildCleanupNotice(listOf(delete)))
        assertEquals("Не удалось удалить файл", deleteNotice.message)
        assertEquals(NoticeDestination.JOURNAL, deleteNotice.destination)

        val preview = action(2, CleanupKind.CLEAR_PREVIEW, SourceKind.PREVIEW_CACHE, CleanupOutcome.SUCCESS)
        val previewNotice = requireNotNull(buildCleanupNotice(listOf(preview)))
        assertEquals("Эскиз очищен", previewNotice.message)
        assertNull(previewNotice.destination)
    }

    @Test
    fun removesInventoryEntryIncludesClearPreviewAndExcludesRestore() {
        assertTrue(CleanupKind.CLEAR_PREVIEW.removesInventoryEntry())
        assertTrue(CleanupKind.TRASH.removesInventoryEntry())
        assertTrue(CleanupKind.TRASH_FILE.removesInventoryEntry())
        assertTrue(CleanupKind.DELETE_FILE.removesInventoryEntry())
        assertTrue(CleanupKind.DELETE_MEDIA.removesInventoryEntry())
        assertFalse(CleanupKind.RESTORE.removesInventoryEntry())
    }

    @Test
    fun assignsUniqueIdsToRepeatedIdenticalNotices() {
        val rows = listOf(action(1, CleanupKind.TRASH_FILE, SourceKind.SHARED_STORAGE, CleanupOutcome.SUCCESS))
        val first = requireNotNull(buildCleanupNotice(rows))
        val second = requireNotNull(buildCleanupNotice(rows))
        assertNotEquals(first.id, second.id)
    }

    private fun action(
        id: Long,
        kind: CleanupKind,
        source: SourceKind,
        status: CleanupOutcome,
    ) = Action().apply {
        this.id = id
        this.kind = kind.name
        this.source = source.name
        this.uri = "file:///synthetic/$id"
        this.name = "file-$id.bin"
        this.sizeBytes = 1024
        this.createdMillis = 1_000L + id
        this.status = status.name
    }
}
