package ru.safeclean.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.safeclean.core.AccessScope
import ru.safeclean.core.AnalysisResult
import ru.safeclean.core.BackingFile
import ru.safeclean.core.Category
import ru.safeclean.core.DuplicateEvidence
import ru.safeclean.core.Finding
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.InventoryResult
import ru.safeclean.core.ObjectId
import ru.safeclean.core.SafetyLevel
import ru.safeclean.core.SourceKind

class OverviewSummaryTest {
    @Test
    fun accessIssueReturnsNullWhenFullStorageAccessAndNoUnavailableTrees() {
        val state = InventoryState(
            trees = emptyList(),
            mediaEnabled = false,
            fullMediaAccess = false,
            fullStorageAccess = true,
            unavailableTrees = emptySet(),
        )

        assertNull(overviewAccessIssue(state))
    }

    @Test
    fun accessIssuePrioritizesUnavailableTreesEvenWithFullStorageAccess() {
        val state = InventoryState(
            trees = listOf("content://tree/1"),
            mediaEnabled = true,
            fullMediaAccess = true,
            fullStorageAccess = true,
            unavailableTrees = setOf("content://tree/1"),
        )

        assertEquals(
            OverviewAccessIssue(
                title = "Есть папки без доступа",
                subtitle = "Проверьте разрешения в настройках источников",
                isWarning = true,
            ),
            overviewAccessIssue(state),
        )
    }

    @Test
    fun accessIssueReportsNotConfiguredWhenNoSourcesAtAll() {
        val state = InventoryState(
            trees = emptyList(),
            mediaEnabled = false,
            fullMediaAccess = false,
            fullStorageAccess = false,
        )

        assertEquals(
            OverviewAccessIssue(
                title = "Доступ не настроен",
                subtitle = "Разрешения запросятся при первой проверке или в источниках",
                isWarning = false,
            ),
            overviewAccessIssue(state),
        )
    }

    @Test
    fun accessIssueReturnsNullWhenSafTreeConfiguredAndAccessible() {
        val state = InventoryState(
            trees = listOf("content://tree/1"),
            mediaEnabled = false,
            fullMediaAccess = false,
            fullStorageAccess = false,
            unavailableTrees = emptySet(),
        )

        assertNull(overviewAccessIssue(state))
    }

    @Test
    fun accessIssueReportsLimitedMediaAccess() {
        val state = InventoryState(
            trees = emptyList(),
            mediaEnabled = true,
            fullMediaAccess = false,
            fullStorageAccess = false,
        )

        assertEquals(
            OverviewAccessIssue(
                title = "Ограниченный доступ к медиатеке",
                subtitle = "Часть фото и видео не видна при проверке",
                isWarning = true,
            ),
            overviewAccessIssue(state),
        )
    }

    @Test
    fun findingsSummaryReturnsNullWhenNoResultOrRunning() {
        val noResult = InventoryState(
            trees = emptyList(),
            mediaEnabled = true,
            fullMediaAccess = true,
            result = null,
            running = false,
        )
        val runningWithResult = noResult.copy(
            running = true,
            result = InventoryResult(emptyList(), emptyList(), cancelled = false),
            analysis = AnalysisResult(emptyList(), rulesVersion = 1),
        )

        assertNull(buildOverviewFindingsSummary(noResult))
        assertNull(buildOverviewFindingsSummary(runningWithResult))
    }

    @Test
    fun findingsSummaryExcludesDirectoriesAndUnknownSortsBySizeAndLimitsToTopThree() {
        val large = entry("movie.mkv", sizeBytes = 500L)
        val keeper = entry("photo.jpg", sizeBytes = 200L)
        val duplicate = entry("photo_copy.jpg", sizeBytes = 200L)
        val download = entry("archive.zip", sizeBytes = 300L)
        val oldApk = entry("installer.apk", sizeBytes = 100L)
        val temp = entry("cache.tmp", sizeBytes = 50L)
        val protectedFile = entry("wallet.key", sizeBytes = 900L)
        val directory = entry("Downloads", sizeBytes = null, isDirectory = true)

        val duplicateEvidence = DuplicateEvidence(
            keeper = keeper,
            sha256 = "abc123",
            sizeBytes = 200L,
            candidateFile = BackingFile(1, 2),
            keeperFile = BackingFile(1, 1),
        )
        val findings = listOf(
            Finding(large, Category.LARGE, SafetyLevel.REVIEW, "Large file"),
            Finding(keeper, Category.KEEPER, SafetyLevel.PROTECTED, "Keeper"),
            Finding(duplicate, Category.EXACT_COPY, SafetyLevel.REVIEW, "Copy", duplicate = duplicateEvidence),
            Finding(download, Category.DOWNLOAD, SafetyLevel.REVIEW, "Download"),
            Finding(oldApk, Category.OLD_APK, SafetyLevel.REVIEW, "Old APK"),
            Finding(temp, Category.TEMPORARY, SafetyLevel.REVIEW, "Temporary"),
            Finding(protectedFile, Category.PROTECTED, SafetyLevel.PROTECTED, "Protected"),
            Finding(directory, Category.TEMPORARY, SafetyLevel.REVIEW, "Directory"),
        )
        val entries = listOf(large, keeper, duplicate, download, oldApk, temp, protectedFile, directory)
        val state = InventoryState(
            trees = emptyList(),
            mediaEnabled = true,
            fullMediaAccess = true,
            result = InventoryResult(entries, emptyList(), cancelled = false),
            analysis = AnalysisResult(findings, rulesVersion = 1),
        )

        val summary = buildOverviewFindingsSummary(state)!!

        assertEquals(7, summary.totalFiles)
        assertEquals(6, summary.highlightedFiles)
        assertEquals(1350L, summary.highlightedBytes)
        assertEquals(
            listOf(Category.LARGE, Category.EXACT_COPY, Category.DOWNLOAD),
            summary.topCategories.map { it.category },
        )
        assertEquals(2, summary.topCategories[1].count)
        assertEquals(400L, summary.topCategories[1].knownBytes)
        assertFalse(summary.isPartial)
        assertFalse(summary.cancelled)
    }

    @Test
    fun findingsSummaryHandlesUnknownSizesAndCancelledWithoutAnalysis() {
        val firstDownload = entry("part1.bin", sizeBytes = null)
        val secondDownload = entry("part2.bin", sizeBytes = null)
        val unknownSizeState = InventoryState(
            trees = emptyList(),
            mediaEnabled = true,
            fullMediaAccess = true,
            result = InventoryResult(listOf(firstDownload, secondDownload), emptyList(), cancelled = false),
            analysis = AnalysisResult(
                findings = listOf(
                    Finding(firstDownload, Category.DOWNLOAD, SafetyLevel.REVIEW, "Download"),
                    Finding(secondDownload, Category.DOWNLOAD, SafetyLevel.REVIEW, "Download"),
                ),
                rulesVersion = 1,
            ),
        )

        val unknownSizeSummary = buildOverviewFindingsSummary(unknownSizeState)!!
        assertEquals(2, unknownSizeSummary.totalFiles)
        assertEquals(2, unknownSizeSummary.highlightedFiles)
        assertNull(unknownSizeSummary.highlightedBytes)
        assertEquals(
            listOf(OverviewCategoryHighlight(Category.DOWNLOAD, 2, null)),
            unknownSizeSummary.topCategories,
        )

        val cancelledState = InventoryState(
            trees = emptyList(),
            mediaEnabled = true,
            fullMediaAccess = true,
            result = InventoryResult(
                entries = listOf(
                    entry("partial1.jpg", sizeBytes = 100L),
                    entry("partial2.jpg", sizeBytes = 200L),
                    entry("DCIM", sizeBytes = null, isDirectory = true),
                ),
                skips = emptyList(),
                cancelled = true,
            ),
            analysis = null,
        )

        val cancelledSummary = buildOverviewFindingsSummary(cancelledState)!!
        assertEquals(2, cancelledSummary.totalFiles)
        assertEquals(0, cancelledSummary.highlightedFiles)
        assertNull(cancelledSummary.highlightedBytes)
        assertTrue(cancelledSummary.topCategories.isEmpty())
        assertTrue(cancelledSummary.isPartial)
        assertTrue(cancelledSummary.cancelled)
    }

    @Test
    fun encodeAndDecodeOverviewSummaryRoundTripsWithAndWithoutCategories() {
        val full = OverviewFindingsSummary(
            totalFiles = 9194,
            highlightedFiles = 974,
            highlightedBytes = 938_900_000L,
            topCategories = listOf(
                OverviewCategoryHighlight(Category.EXACT_COPY, 728, 594_500_000L),
                OverviewCategoryHighlight(Category.OLD_APK, 11, 265_500_000L),
                OverviewCategoryHighlight(Category.MANUAL_FILE, 12, null),
            ),
            isPartial = true,
            cancelled = false,
        )
        assertEquals(full, decodeOverviewSummary(encodeOverviewSummary(full)))

        val empty = OverviewFindingsSummary(
            totalFiles = 42,
            highlightedFiles = 0,
            highlightedBytes = null,
            topCategories = emptyList(),
            isPartial = false,
            cancelled = false,
        )
        assertEquals(empty, decodeOverviewSummary(encodeOverviewSummary(empty)))
    }

    @Test
    fun decodeOverviewSummaryRejectsCorruptOrUnknownInput() {
        assertNull(decodeOverviewSummary(null))
        assertNull(decodeOverviewSummary(""))
        assertNull(decodeOverviewSummary("v2|1|0|-1|0|0|"))
        assertNull(decodeOverviewSummary("v1|-1|0|-1|0|0|"))
        assertNull(decodeOverviewSummary("v1|1|1|10|0|0|NO_SUCH_CATEGORY:1:10"))
        assertNull(decodeOverviewSummary("v1|1|1|10|0|0|OLD_APK:0:10"))
        assertNull(decodeOverviewSummary("v1|1|1|-2|0|0|"))
        assertNull(decodeOverviewSummary("v1|1|5|100|0|0|OLD_APK:5:100"))
        assertNull(decodeOverviewSummary("v1|10|0|-1|0|0|OLD_APK:1:10"))
        assertNull(decodeOverviewSummary("v1|10|2|100|0|0|UNKNOWN:2:100"))
        assertNull(decodeOverviewSummary("v1|10|2|100|0|0|PROTECTED:2:100"))
        assertNull(decodeOverviewSummary("v1|10|2|100|0|0|OLD_APK:1:50,OLD_APK:1:50"))
    }

    private fun entry(name: String, sizeBytes: Long?, isDirectory: Boolean = false): InventoryEntry {
        val kind = SourceKind.SHARED_STORAGE
        return InventoryEntry(
            id = ObjectId(kind, name),
            scope = AccessScope(kind, "volume"),
            ancestors = emptyList(),
            name = name,
            mimeType = null,
            sizeBytes = sizeBytes,
            modifiedMillis = 1L,
            isDirectory = isDirectory,
            relativePath = "Download",
            documentFlags = null,
            canonicalKey = "local:primary:Download/$name",
        )
    }
}
