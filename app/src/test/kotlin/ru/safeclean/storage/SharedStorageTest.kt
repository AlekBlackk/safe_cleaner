package ru.safeclean.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.safeclean.core.BackingFile
import ru.safeclean.core.FileStamp

class SharedStorageTest {
    @Test
    fun limitsDirectInventoryToSharedPaths() {
        assertTrue(visibleSharedPath(""))
        assertTrue(visibleSharedPath("Download/example.tmp"))
        assertTrue(visibleSharedPath("Android/media/example/file"))
        assertFalse(visibleSharedPath("Android/data/example/cache"))
        assertFalse(visibleSharedPath("android/OBB/example"))
        assertFalse(visibleSharedPath("Download/../../private"))
    }

    @Test
    fun excludesSafeCleanTrashFromVisibleSharedPaths() {
        assertFalse(visibleSharedPath(".SafeCleanTrash"))
        assertFalse(visibleSharedPath(".SafeCleanTrash/42.trash"))
        assertFalse(visibleSharedPath(".safecleantrash/.nomedia"))
        assertTrue(visibleSharedPath("Download/.SafeCleanTrashNote.txt"))
    }

    @Test
    fun roundTripsFileTrashEvidenceWithSpecialCharacters() {
        val original = FileTrashEvidence(
            volume = "primary",
            scopeUri = "file:///storage/emulated/0",
            relativePath = "Download/Отчёты (2026)/Копия файла (1) = черновик.pdf",
            trashName = "42.trash",
            sha256 = "0123456789abcdef0123456789ABCDEF0123456789abcdef0123456789abcdef",
            stamp = FileStamp(
                identity = BackingFile(device = 65024L, inode = 987654L),
                size = 12_345L,
                modifiedNs = 1_700_000_000_123_456_789L,
                changedNs = 1_700_000_001_987_654_321L,
            ),
        )

        val encoded = original.encode()
        assertEquals(original, FileTrashEvidence.decode(encoded))

        assertNull(FileTrashEvidence.decode(""))
        assertNull(FileTrashEvidence.decode("malformed-evidence"))
        assertNull(FileTrashEvidence.decode("volume=\\uZZZZ"))
        assertNull(FileTrashEvidence.decode(original.copy(volume = " ").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(scopeUri = "").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(trashName = "../17.trash").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(trashName = "0.trash").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(trashName = "foo.trash").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(relativePath = "").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(relativePath = "Download//file.txt").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(relativePath = "Download/./file.txt").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(relativePath = "Android/data/com.example/cache.tmp").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(relativePath = ".SafeCleanTrash/17.trash").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(sha256 = "abcd").encode()))
        assertNull(FileTrashEvidence.decode(original.copy(sha256 = "g".repeat(64)).encode()))
        assertNull(
            FileTrashEvidence.decode(
                original.copy(stamp = original.stamp.copy(size = -1L)).encode(),
            ),
        )
        assertNull(
            FileTrashEvidence.decode(
                original.copy(stamp = original.stamp.copy(identity = BackingFile(1L, 0L))).encode(),
            ),
        )
    }
}
