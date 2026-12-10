package ru.safeclean.core

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class AnalysisTest {
    private val tree = AccessScope(SourceKind.SAF, "tree")
    private val now = 200L * 86_400_000
    private fun entry(path: String, mime: String? = "text/plain", size: Long? = 10) = InventoryEntry(
        ObjectId(SourceKind.SAF, path), tree, listOf(ObjectId(SourceKind.SAF, "root")),
        path.substringAfterLast('/'), mime, size, 1, false, path.substringBeforeLast('/', ""), null,
        "local:primary:$path",
    )

    private class SyntheticReader : AnalysisReader {
        val content = mutableMapOf<ObjectId, String>()
        val backing = mutableMapOf<ObjectId, BackingFile>()
        val images = mutableMapOf<ObjectId, ImageSignature>()
        val parsed = mutableSetOf<ObjectId>()
        val removed = mutableSetOf<String>()
        val hashed = mutableListOf<ObjectId>()
        override fun digest(entry: InventoryEntry): String? {
            hashed += entry.id
            return content[entry.id]
        }
        override fun independentPair(candidate: InventoryEntry, keeper: InventoryEntry, expectedSha: String): FilePair? {
            return FilePair(backing[candidate.id] ?: return null, backing[keeper.id] ?: return null)
        }
        override fun image(entry: InventoryEntry) = images[entry.id]
        override fun validApk(entry: InventoryEntry) = entry.id in parsed
        override fun removedOwner(packageName: String) = packageName in removed
    }
    private val reader = SyntheticReader()
    private fun analyze(entries: List<InventoryEntry>, excluded: List<Exclusion> = emptyList(),
                        skips: List<InventorySkip> = emptyList(), cancelled: Boolean = false) =
        FileAnalyzer(reader).analyze(InventoryResult(entries, skips, cancelled), excluded,
            AnalysisRules(), now, {}).findings

    @Test fun progressCountsCompletedWorkForEachAnalysisStage() {
        val keeper = entry("Pictures/original.png", "image/png")
        val duplicate = entry("Pictures/copy.png", "image/png")
        val noDigest = entry("Pictures/other.txt")
        val singleSize = entry("Pictures/large.png", "image/png", size = 200L * 1024 * 1024)
        reader.content[keeper.id] = "same"
        reader.content[duplicate.id] = "same"
        reader.backing[keeper.id] = BackingFile(5, 1)
        reader.backing[duplicate.id] = BackingFile(5, 2)

        val events = mutableListOf<Triple<AnalysisStage, Int, Int>>()
        val files = listOf(keeper, duplicate, noDigest, singleSize)
        FileAnalyzer(reader).analyze(InventoryResult(files, emptyList(), false), emptyList(),
            AnalysisRules(), now, {}, onProgress = { stage, completed, total ->
                events += Triple(stage, completed, total)
            })

        val totals = listOf(
            AnalysisStage.CLASSIFICATION to 4, AnalysisStage.DUPLICATE_HASHING to 3,
            AnalysisStage.DUPLICATE_COMPARISON to 1, AnalysisStage.SIMILAR_PHOTOS to 2,
        )
        assertEquals(totals.flatMap { (stage, total) ->
            (0..total).map { completed -> Triple(stage, completed, total) }
        }, events)
    }

    @Test fun temporaryFilesRequireAgeAndContextAndRespectExclusions() {
        fun shared(path: String, modified: Long = 1): InventoryEntry {
            val file = entry(path, null)
            return file.copy(
                id = ObjectId(SourceKind.SHARED_STORAGE, path),
                scope = AccessScope(SourceKind.SHARED_STORAGE, "root"),
                modifiedMillis = modified,
            )
        }
        val old = shared("Download/old.tmp")
        val fresh = shared("Download/fresh.tmp", now)
        val outside = shared("Pictures/old.tmp")
        val protected = shared("Download/backup/old.tmp")
        val findings = analyze(listOf(old, fresh, outside, protected))
        assertEquals(Category.TEMPORARY, findings[0].category)
        assertEquals(SafetyLevel.REVIEW, findings[0].level)
        assertEquals(listOf(Category.UNKNOWN, Category.UNKNOWN, Category.PROTECTED),
            findings.drop(1).map { it.category })
    }

    @Test fun tachiyomiBackupsRemainProtectedEvenWhenTheirContentsMatch() {
        val backups = listOf(entry("Download/old.TACHIBK"), entry("Download/new.tachibk"))
        backups.forEachIndexed { index, file ->
            reader.content[file.id] = "same"
            reader.backing[file.id] = BackingFile(5, index.toLong() + 1)
        }
        val findings = analyze(backups)
        assertTrue(findings.all { it.category == Category.PROTECTED })
        assertEquals(1, findings.count { it.duplicate != null })
        assertTrue(findings.all { "Tachiyomi" in it.explanation })
    }

    @Test fun whatsappDocumentsCanBeSelectedWhenTheyAreVerifiedExactCopies() {
        val results = matchingFiles(
            "WhatsApp/Media/WhatsApp Documents/fixture.pdf",
            "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/fixture.pdf",
            mime = "application/pdf",
        )
        assertEquals(listOf(Category.EXACT_COPY, Category.KEEPER), results.map { it.category })
        assertEquals(results[1].entry, results[0].duplicate?.keeper)
        assertEquals(listOf(results[0]), selectedForCleanup(results, setOf(results[0].entry.id)))
    }

    @Test fun galleryTrashVideosExposeReadOnlyDuplicateEvidence() {
        val results = matchingFiles(
            "Android/.Trash/com.sec.android.gallery3d/a.mp4",
            "Android/.Trash/com.sec.android.gallery3d/b.mp4",
            mime = "video/mp4",
        )
        assertTrue(results.all { it.category == Category.PROTECTED && it.level == SafetyLevel.PROTECTED })
        assertEquals(results[0].entry, results[1].duplicate?.keeper)
        assertTrue(results.all { it.explanation == "Файл находится в корзине." })
        assertTrue(selectedForCleanup(results, setOf(results[1].entry.id)).isEmpty())
    }

    @Test fun trashFilesCannotBecomeTheKeeperForALiveCopy() {
        val results = matchingFiles(
            "Android/.Trash/com.sec.android.gallery3d/a.mp4",
            "DCIM/.trashed-12345-b.mp4",
            "DCIM/c.mp4",
            "Download/d.mp4",
            mime = "video/mp4",
        )
        assertEquals(listOf(Category.PROTECTED, Category.PROTECTED, Category.KEEPER, Category.EXACT_COPY),
            results.map { it.category })
        assertEquals(results[2].entry, results[0].duplicate?.keeper)
        assertEquals(results[2].entry, results[1].duplicate?.keeper)
        assertEquals(results[2].entry, results[3].duplicate?.keeper)
        assertEquals(listOf(results[3]), selectedForCleanup(results, setOf(results[0].entry.id, results[3].entry.id)))
    }

    @Test fun protectedDuplicatesWithUnconfirmedIdentityRemainSeparate() {
        val files = listOf(entry("A/a.pdf"), entry("B/b.pdf"))
        files.forEach { file ->
            reader.content[file.id] = "same"
            reader.backing[file.id] = BackingFile(5, 1)
        }
        assertTrue(analyze(files).all { it.duplicate == null && it.level == SafetyLevel.PROTECTED })
    }

    private fun matchingFiles(vararg paths: String, mime: String): List<Finding> {
        val files = paths.map { entry(it, mime) }
        files.forEachIndexed { index, file ->
            reader.content[file.id] = "same"
            reader.backing[file.id] = BackingFile(5, index + 1L)
        }
        return analyze(files)
    }

    @Test fun keeperRemainsOutsideDownloadsRegardlessOfProviderOrder() {
        val original = entry("Documents/fixture/Originals/lighthouse.png", "image/png")
        val copy = entry("Documents/fixture/Downloads/lighthouse-copy.png", "image/png")
        reader.content[original.id] = "same"
        reader.content[copy.id] = "same"
        reader.backing[original.id] = BackingFile(5, 1)
        reader.backing[copy.id] = BackingFile(5, 2)

        assertEquals(original, analyze(listOf(copy, original)).first().duplicate?.keeper)
        assertEquals(original, analyze(listOf(original, copy)).last().duplicate?.keeper)
    }

    @Test fun exactCopiesRequireHashAndPhysicalIndependenceAndAlwaysProtectAnAnchor() {
        val files = listOf("a/file", "b/file", "c/file", "d/file", "e/file").map { entry(it) }
        files.forEachIndexed { index, file ->
            reader.content[file.id] = if (index == 4) "different" else "same"
            reader.backing[file.id] = listOf(BackingFile(5, 1), BackingFile(5, 2), BackingFile(5, 1),
                BackingFile(6, 2), BackingFile(5, 5))[index]
        }
        val singleSize = entry("a/unique", size = 20)
        val results = analyze(files + singleSize)
        assertEquals(listOf(Category.KEEPER, Category.EXACT_COPY, Category.PROTECTED, Category.PROTECTED,
            Category.UNKNOWN, Category.UNKNOWN), results.map { it.category })
        val evidence = results[1].duplicate!!
        assertEquals(files.first(), evidence.keeper)
        assertEquals("same", evidence.sha256)
        assertEquals(BackingFile(5, 2), evidence.candidateFile)
        assertEquals(SafetyLevel.PROTECTED, results.first().level)
        assertFalse(singleSize.id in reader.hashed)
    }

    @Test fun differentPathsAndMatchingHashAloneDoNotProveIndependence() {
        val files = listOf(entry("a/one"), entry("b/one"))
        files.forEach { reader.content[it.id] = "same" }
        assertTrue(analyze(files).all { it.duplicate == null && it.level == SafetyLevel.PROTECTED })
    }

    @Test fun staleDigestAndSameSecondWriteDuringThePairedReadFailClosed() {
        val first = entry("a", size = 3)
        val second = entry("b", size = 3)
        class File(inode: Long) : OpenRegularFile {
            var bytes = "abc"
            var stamp = FileStamp(BackingFile(7, inode), 3, 1_000_000_001, 2_000_000_001)
            var afterHash = {}
            override fun snapshot() = stamp
            override fun sha256(expectedSize: Long) = streamSha256(bytes.byteInputStream(), expectedSize) {}.also { afterHash() }
        }
        val a = File(1)
        val b = File(2)
        val expected = a.sha256(3)!!
        assertNotNull(confirmOpenCopies(first, second, expected, a, b))
        a.bytes = "xyz"
        assertNull(confirmOpenCopies(first, second, expected, a, b))
        a.bytes = "abc"
        b.afterHash = { a.stamp = a.stamp.copy(changedNs = a.stamp.changedNs + 1) }
        assertNull(confirmOpenCopies(first, second, expected, a, b))
    }

    @Test fun mediaOwnerSurvivesBothOrdersOfConfirmedSafOverlap() {
        val saf = entry("Download/old-item", "application/octet-stream")
        val media = saf.copy(id = ObjectId(SourceKind.MEDIA_STORE, "content://media/1"), ownerPackage = "vendor.removed")
        reader.removed += "vendor.removed"
        for (aliases in listOf(listOf(saf, media), listOf(media, saf))) {
            val only = analyze(aliases).single()
            assertEquals(Category.PACKAGE_REMNANT, only.category)
            assertEquals("vendor.removed", only.entry.ownerPackage)
            assertEquals(aliases.first().id, only.entry.id)
        }
        val conflicting = media.copy(id = ObjectId(SourceKind.MEDIA_STORE, "content://media/2"), ownerPackage = "other.owner")
        assertNull(analyze(listOf(saf, media, conflicting)).single().entry.ownerPackage)
    }

    @Test fun archiveInspectionCopyRejectsTooShortAndNeverWritesPastDeclaredSize() {
        val output = java.io.ByteArrayOutputStream()
        val contents = ByteArray(150_000)
        assertFalse(copyExactBytes(contents.inputStream(), output, 70_000) {})
        assertTrue(output.size() <= 70_000)
        output.reset()
        assertFalse(copyExactBytes(contents.inputStream(), output, 150_001) {})
        output.reset()
        assertTrue(copyExactBytes(contents.inputStream(), output, contents.size.toLong()) {})
        assertArrayEquals(contents, output.toByteArray())
    }

    @Test fun aliasOfASecondProtectedFileCannotBecomeAnActionableCopy() {
        val files = listOf(entry("Download/a.backup"), entry("Download/b.backup"), entry("Download/media.txt"))
        files.forEachIndexed { index, file ->
            reader.content[file.id] = "same"
            reader.backing[file.id] = BackingFile(7, if (index == 0) 10 else 11)
        }
        assertTrue(analyze(files).all { it.level == SafetyLevel.PROTECTED })
    }

    @Test fun excludedAncestorIsHonoredInMediaStoreWithoutSafTreeAndUsesPathBoundaries() {
        val inside = entry("Download/Secret/one").copy(id = ObjectId(SourceKind.MEDIA_STORE, "media/21"))
        val adjacent = entry("Download/Secrets/two")
        val excluded = Exclusion(ObjectId(SourceKind.SAF, "unmounted"), "local:primary:Download/Secret", true)
        val files = analyze(listOf(inside, adjacent), listOf(excluded))
        assertEquals(Category.PROTECTED, files.first().category)
        assertEquals(Category.DOWNLOAD, files.last().category)
        val volume = excluded.copy(canonicalKey = "local:primary:")
        assertTrue(analyze(listOf(inside, adjacent), listOf(volume)).all { it.category == Category.PROTECTED })
    }

    @Test fun ancestorThroughAnotherSafGrantAndExplicitProtectionBeatDuplicateAndVisualRules() {
        val one = entry("Download/a", "image/png")
        val two = entry("Download/b", "image/png")
        val opaqueParent = entry("folder").copy(canonicalKey = "content://provider/document/folder", isDirectory = true)
        val alias = two.copy(id = ObjectId(SourceKind.SAF, "tree-2/b"), ancestors = listOf(opaqueParent.id))
        listOf(one, two).forEachIndexed { i, file ->
            reader.content[file.id] = "same"
            reader.backing[file.id] = BackingFile(1, i + 1L)
            reader.images[file.id] = ImageSignature(0, 0, 0, 0)
        }
        val protected = Exclusion(opaqueParent.id, opaqueParent.canonicalKey, true)
        val results = analyze(listOf(one, two, alias, opaqueParent), listOf(protected))
        assertEquals(two, results.first().duplicate!!.keeper)
        assertEquals(Category.PROTECTED, results[1].category)
    }

    @Test fun imageCollisionOnlyRequestsManualComparisonAndNeverGetsDuplicateEvidence() {
        val first = entry("Pictures/a", "image/png", 5)
        val second = entry("Pictures/b", "image/jpeg", 7)
        val different = entry("Pictures/c", "image/jpeg", 11)
        reader.images[first.id] = ImageSignature(12345, 80, 20, 45)
        reader.images[second.id] = ImageSignature(12347, 82, 22, 46)
        reader.images[different.id] = ImageSignature(12345, 80, 255, 45)
        val result = analyze(listOf(first, second, different))
        assertEquals(Category.SIMILAR_IMAGE, result[1].category)
        assertEquals(SafetyLevel.REVIEW, result[1].level)
        assertEquals(first.id, result[1].similarTo)
        assertNull(result[1].duplicate)
        assertNull(result[2].similarTo)
    }

    @Test fun incompleteOrCancelledDirectoryListingCannotProveEmptyAndUnknownLargeFilesStayProtected() {
        val dir = entry("Download/empty").copy(isDirectory = true)
        val unknown = entry("Download/big", "application/octet-stream", 400_000_000L)
        assertEquals(Category.EMPTY_DIRECTORY, analyze(listOf(dir)).single().category)
        val skip = InventorySkip(tree, "lost-child", SkipReason.READ_FAILURE)
        assertEquals(Category.UNKNOWN, analyze(listOf(dir), skips = listOf(skip)).single().category)
        assertEquals(Category.UNKNOWN, analyze(listOf(dir), cancelled = true).single().category)
        assertEquals(SafetyLevel.PROTECTED, analyze(listOf(unknown)).single().level)
    }

    @Test fun apkNameAndPackageNameAreInsufficientAndSystemDataAlwaysWins() {
        val bad = entry("Download/fake.apk", "application/octet-stream")
        val good = entry("Download/real.apk", "application/vnd.android.package-archive")
        reader.parsed += good.id
        val hidden = entry("Download/com.vendor", "application/octet-stream").copy(ownerPackage = "vendor.app")
        val removed = hidden.copy(id = ObjectId(SourceKind.MEDIA_STORE, "media/4"),
            canonicalKey = "local:primary:Download/left", ownerPackage = "vendor.removed")
        reader.removed += "vendor.removed"
        val protected = good.copy(id = ObjectId(SourceKind.SAF, "another"), canonicalKey = "local:primary:Android/data/another")
        val result = analyze(listOf(bad, good, hidden, removed, protected))
        assertEquals(listOf(Category.UNKNOWN, Category.OLD_APK, Category.UNKNOWN,
            Category.PACKAGE_REMNANT, Category.PROTECTED), result.map { it.category })
    }

    @Test fun cacheRequiresOwnedSourceAndDownloadsAndLargeFilesAreManual() {
        val fake = entry("Download/cache.png", "image/png", 400_000_000L)
        val actual = fake.copy(id = ObjectId(SourceKind.PREVIEW_CACHE, "private"), canonicalKey = "private")
        val large = entry("Movies/long.mp4", "video/mp4", 400_000_000L)
        val results = analyze(listOf(fake, actual, large))
        assertEquals(listOf(Category.DOWNLOAD, Category.PREVIEW_CACHE, Category.LARGE), results.map { it.category })
        assertEquals(listOf(SafetyLevel.REVIEW, SafetyLevel.SAFE, SafetyLevel.REVIEW), results.map { it.level })
    }

    @Test fun streamingHashChecksLengthAndCanStopBetweenReads() {
        val bytes = "abc".toByteArray()
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            streamSha256(bytes.inputStream(), 3) {})
        assertNull(streamSha256(bytes.inputStream(), 2) {})
        assertNull(streamSha256(bytes.inputStream(), 4) {})
        var calls = 0
        assertThrows(CancellationException::class.java) {
            streamSha256(ByteArray(512_000).inputStream(), 512_000) {
                if (++calls == 3) throw CancellationException()
            }
        }
    }

    @Test fun documentsBecomeCandidatesOnlyWhenMatchedButSecretsAndSettingsStayProtected() {
        val paths = listOf("Download/contract.pdf", "Download/vault.kdbx", "Documents/letter.txt", "keys/note")
        val files = paths.map { entry(it, "text/plain", 400_000_000L) }
        assertTrue(analyze(files).all { it.category == Category.PROTECTED })
        files.forEachIndexed { index, file ->
            reader.content[file.id] = "same"
            reader.backing[file.id] = BackingFile(5, index + 1L)
        }
        val findings = analyze(files)
        assertEquals(listOf(Category.EXACT_COPY, Category.PROTECTED, Category.EXACT_COPY, Category.PROTECTED),
            findings.map { it.category })
        assertEquals(3, findings.count { it.duplicate != null })
    }

    @Test fun whatsappBackupsAndPrivateAndroidFilesStayProtected() {
        val findings = matchingFiles(
            "Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db.crypt14",
            "Android/media/com.whatsapp/WhatsApp/Backups/settings",
            "Android/data/com.whatsapp/files/document.pdf",
            "Android/obb/com.whatsapp/files/document.pdf",
            "Android/media/com.whatsapp/WhatsApp/Media/.hidden/document.pdf",
            "Download/msgstore.db.crypt14",
            "Download/archived-backup.7z",
            "Download/application.sqlite3-wal",
            mime = "application/pdf",
        )
        assertTrue(findings.all { it.category == Category.PROTECTED })
        assertEquals(7, findings.count { it.duplicate != null })
    }

    @Test fun safeCleanTrashEntriesAreRecognizedAsTrashAndNeverChosenAsDuplicateKeeper() {
        val trashUpper = entry(".SafeCleanTrash/1.trash", "image/jpeg", 16)
        val trashLower = entry(".safecleantrash/2.trash", "image/jpeg", 16)
        val relativeFallback = entry("3.trash", "image/jpeg", 16).copy(
            canonicalKey = "content://provider/document/3",
            relativePath = ".SafeCleanTrash/",
        )
        val regular = entry("Download/photo.jpg", "image/jpeg", 16)
        val entries = listOf(trashUpper, trashLower, relativeFallback, regular)
        val protection = ProtectionIndex(entries, emptyList())
        assertTrue(protection.isTrash(trashUpper))
        assertTrue(protection.isTrash(trashLower))
        assertTrue(protection.isTrash(relativeFallback))
        assertFalse(protection.isTrash(regular))

        entries.forEachIndexed { index, file ->
            reader.content[file.id] = "duplicate-payload"
            reader.backing[file.id] = BackingFile(9, index + 1L)
        }
        val findings = analyze(entries)
        val byId = findings.associateBy { it.entry.id }
        assertEquals(Category.PROTECTED, byId.getValue(trashUpper.id).category)
        assertEquals(Category.PROTECTED, byId.getValue(trashLower.id).category)
        assertEquals(Category.PROTECTED, byId.getValue(relativeFallback.id).category)
        assertNull(byId.getValue(regular.id).duplicate)
        assertTrue(findings.none { it.duplicate?.keeper?.id in setOf(trashUpper.id, trashLower.id, relativeFallback.id) })
    }
}
