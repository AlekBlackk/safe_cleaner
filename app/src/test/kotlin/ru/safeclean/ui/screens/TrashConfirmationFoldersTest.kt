package ru.safeclean.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.safeclean.core.AccessScope
import ru.safeclean.core.Category
import ru.safeclean.core.Finding
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.ObjectId
import ru.safeclean.core.SafetyLevel
import ru.safeclean.core.SourceKind
import ru.safeclean.storage.CleanupItem
import ru.safeclean.storage.CleanupKind

class TrashConfirmationFoldersTest {
    @Test
    fun combinesFilesFromTheSameKnownFolderInSelectionOrder() {
        val first = media(1, "one.mp4")
        val second = media(2, "two.mp4")

        val folder = groupTrashConfirmationFolders(listOf(first, second)).single()

        assertEquals("Загрузки › AyuGram › Saved Attachments", folder.location?.label)
        assertEquals(listOf(first, second), folder.items)
        assertFalse(folder.showFullPath)
    }

    @Test
    fun opensLocationsForMatchingNamesAndKeepsVolumesDistinct() {
        val first = media(1, "video.mp4")
        val second = media(2, "VIDEO.mp4", volume = "1234-abcd")
        val third = media(3, "other.mp4", parent = "Movies/Other")

        val folders = groupTrashConfirmationFolders(listOf(first, second, third))

        assertEquals(listOf(listOf(first), listOf(second), listOf(third)), folders.map { it.items })
        assertEquals(listOf(true, true, false), folders.map { it.showFullPath })
        assertTrue(folders[1].location?.label.orEmpty().contains("1234-abcd"))
    }

    @Test
    fun keepsUnknownLocationsAndDifferentSourcesSeparate() {
        val first = media(1, "one.mp4")
        val unknown1 = media(2, "two.mp4", knownFolder = false)
        val unknown2 = media(3, "three.mp4", knownFolder = false)
        val shared = CleanupItem(
            first.finding.copy(entry = first.entry.copy(
                id = ObjectId(SourceKind.SHARED_STORAGE, "file:///storage/emulated/0/Download/AyuGram/Saved%20Attachments/one.mp4"),
                scope = AccessScope(SourceKind.SHARED_STORAGE, "file:///storage/emulated/0"),
            )),
            CleanupKind.TRASH_FILE,
            emptyList(),
        )

        val folders = groupTrashConfirmationFolders(listOf(first, unknown1, unknown2, shared))

        assertEquals(listOf(listOf(first), listOf(unknown1), listOf(unknown2), listOf(shared)), folders.map { it.items })
        assertEquals(listOf(true, false, false, true), folders.map { it.location != null })
    }

    @Test
    fun flagsMatchingNamesWithinOneFolderForAdditionalIdentification() {
        val first = media(1, "video.mp4")
        val second = media(2, "video.mp4")

        val folder = groupTrashConfirmationFolders(listOf(first, second)).single()

        assertTrue(folder.showFullPath)
        assertEquals(setOf(first.entry.id, second.entry.id), folder.showItemUris)
    }

    @Test
    fun opensLocationsThatHaveTheSameCompactLabel() {
        val first = media(1, "one.mp4", parent = "Movies/Archive/2026")
        val second = media(2, "two.mp4", parent = "Download/Archive/2026")

        val folders = groupTrashConfirmationFolders(listOf(first, second))

        assertEquals(listOf("Archive › 2026", "Archive › 2026"), folders.map { it.location?.compactLabel })
        assertEquals(listOf(true, true), folders.map { it.showFullPath })
        assertTrue(folders.all { it.showItemUris.isEmpty() })
    }

    private fun media(
        id: Long,
        name: String,
        parent: String = "Download/AyuGram/Saved Attachments",
        volume: String = "primary",
        knownFolder: Boolean = true,
    ): CleanupItem {
        val kind = SourceKind.MEDIA_STORE
        val collection = "content://media/${if (volume == "primary") "external_primary" else volume}/video/media"
        val entry = InventoryEntry(
            ObjectId(kind, "$collection/$id"), AccessScope(kind, "content://media/external/video/media"),
            emptyList(), name, "video/mp4", 1L, 1L, false, "$parent/", null,
            "local:$volume:$parent/$name".takeIf { knownFolder },
        )
        return CleanupItem(Finding(entry, Category.MANUAL_FILE, SafetyLevel.REVIEW, ""), CleanupKind.TRASH, emptyList())
    }
}
