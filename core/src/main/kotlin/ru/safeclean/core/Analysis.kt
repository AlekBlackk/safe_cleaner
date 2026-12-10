package ru.safeclean.core

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale

enum class SafetyLevel { SAFE, REVIEW, PROTECTED }
enum class Category { PREVIEW_CACHE, EXACT_COPY, KEEPER, SIMILAR_IMAGE, OLD_APK, DOWNLOAD, LARGE, EMPTY_DIRECTORY, PACKAGE_REMNANT, TEMPORARY, MANUAL_FILE, PROTECTED, UNKNOWN }

data class Exclusion(val id: ObjectId, val canonicalKey: String?, val directory: Boolean)

data class AnalysisRules(
    val version: Int = 1,
    val oldDays: Int = 90,
    val largeBytes: Long = 100L * 1024 * 1024,
) {
    init { require(version > 0 && oldDays in 1..3650 && largeBytes > 0) }
}

data class DuplicateEvidence(
    val keeper: InventoryEntry, val sha256: String, val sizeBytes: Long,
    val candidateFile: BackingFile, val keeperFile: BackingFile,
    val candidateStamp: FileStamp? = null, val keeperStamp: FileStamp? = null,
)

data class Finding(
    val entry: InventoryEntry, val category: Category, val level: SafetyLevel,
    val explanation: String, val duplicate: DuplicateEvidence? = null,
    val similarTo: ObjectId? = null,
    val cleanupSnapshot: ContentSnapshot? = null,
    val temporaryBeforeDuplicate: Boolean = false,
)

data class AnalysisResult(val findings: List<Finding>, val rulesVersion: Int)
data class FilePair(
    val candidate: BackingFile, val keeper: BackingFile,
    val candidateStamp: FileStamp? = null, val keeperStamp: FileStamp? = null,
)
data class FileStamp(val identity: BackingFile, val size: Long, val modifiedNs: Long, val changedNs: Long)
data class ContentSnapshot(val stamp: FileStamp, val sha256: String)

/** Both handles stay open for the entire check, including the final stat of each file. */
interface OpenRegularFile {
    fun snapshot(): FileStamp?
    fun sha256(expectedSize: Long): String?
}

fun confirmOpenCopies(
    candidate: InventoryEntry, keeper: InventoryEntry, expectedSha: String,
    first: OpenRegularFile, second: OpenRegularFile,
): FilePair? {
    val a = first.snapshot() ?: return null
    val b = second.snapshot() ?: return null
    if (a.size != candidate.sizeBytes || b.size != keeper.sizeBytes || a.size != b.size ||
        identityRelation(candidate, keeper, a.identity, b.identity) != IdentityRelation.INDEPENDENT) return null
    if (first.sha256(a.size) != expectedSha || second.sha256(b.size) != expectedSha) return null
    if (a != first.snapshot() || b != second.snapshot()) return null
    return FilePair(a.identity, b.identity, a, b)
}
data class ImageSignature(val gradient: Long, val red: Int, val green: Int, val blue: Int) {
    fun resembles(other: ImageSignature): Boolean =
        java.lang.Long.bitCount(gradient xor other.gradient) <= 5 &&
            kotlin.math.abs(red - other.red) <= 28 && kotlin.math.abs(green - other.green) <= 28 &&
            kotlin.math.abs(blue - other.blue) <= 28
}

interface AnalysisReader {
    fun digest(entry: InventoryEntry): String?
    /** The adapter must hold both trusted regular descriptors open while comparing identities. */
    fun independentPair(candidate: InventoryEntry, keeper: InventoryEntry, expectedSha: String): FilePair?
    fun image(entry: InventoryEntry): ImageSignature?
    fun validApk(entry: InventoryEntry): Boolean
    fun removedOwner(packageName: String): Boolean
}

private fun readExactBytes(stream: InputStream, expectedSize: Long, checkCancelled: () -> Unit,
                           consume: (ByteArray, Int) -> Unit): Boolean {
    val buffer = ByteArray(64 * 1024)
    var bytes = 0L
    while (true) {
        checkCancelled()
        val count = stream.read(buffer)
        if (count < 0) break
        if (count == 0 || count > expectedSize - bytes) return false
        consume(buffer, count)
        bytes += count
    }
    return bytes == expectedSize
}

fun streamSha256(stream: InputStream, expectedSize: Long, checkCancelled: () -> Unit): String? {
    val digest = MessageDigest.getInstance("SHA-256")
    val complete = readExactBytes(stream, expectedSize, checkCancelled) { bytes, count -> digest.update(bytes, 0, count) }
    return if (complete) digest.digest().joinToString("") { "%02x".format(it) } else null
}

fun copyExactBytes(stream: InputStream, output: OutputStream, expectedSize: Long, checkCancelled: () -> Unit): Boolean =
    readExactBytes(stream, expectedSize, checkCancelled) { bytes, count -> output.write(bytes, 0, count) }

/** Match a path component, including the root of a volume, across overlapping local providers. */
private fun covers(parent: String, child: String): Boolean {
    if (parent == child) return true
    if (!parent.startsWith("local:") || !child.startsWith("local:")) return false
    val prefix = if (parent.substringAfter("local:").endsWith(':')) parent else parent.trimEnd('/') + "/"
    return child.startsWith(prefix, ignoreCase = true)
}

private fun isTrashEntry(entry: InventoryEntry): Boolean {
    if (entry.name.startsWith(".trashed-", ignoreCase = true)) return true
    val path = entry.canonicalKey?.takeIf { it.startsWith("local:") }
        ?.substringAfter("local:")?.substringAfter(':') ?: entry.relativePath.orEmpty()
    if (path.trimStart('/').split('/').firstOrNull().equals(".SafeCleanTrash", ignoreCase = true)) return true
    return path.split('/').zipWithNext().any { (parent, child) ->
        parent.equals("Android", ignoreCase = true) && child.equals(".Trash", ignoreCase = true)
    }
}

class ProtectionIndex(entries: List<InventoryEntry>, private val exclusions: List<Exclusion>) {
    private val byId = entries.associateBy { it.id }
    private val aliases = entries.groupBy { it.observationKey }

    internal fun isTrash(entry: InventoryEntry): Boolean =
        aliases[entry.observationKey].orEmpty().ifEmpty { listOf(entry) }.any(::isTrashEntry)

    fun reason(entry: InventoryEntry): String? = reason(entry, exactCopy = false)

    fun exactCopyReason(entry: InventoryEntry): String? = reason(entry, exactCopy = true)

    private fun reason(entry: InventoryEntry, exactCopy: Boolean): String? {
        val observations = aliases[entry.observationKey].orEmpty().ifEmpty { listOf(entry) }
        if (observations.any { it.isTachiyomiBackup })
            return "Резервная копия Tachiyomi. Может понадобиться для восстановления библиотеки."
        if (observations.any(::looksLikeBackupArchive))
            return "Имя архива указывает на резервную копию или данные для восстановления."
        if (observations.any { observation ->
                val ids = observation.ancestors + observation.id
                exclusions.any { exclusion ->
                    exclusion.id in ids || exclusion.canonicalKey?.let { key ->
                        ids.any { byId[it]?.canonicalKey == key } ||
                            observation.canonicalKey?.let { other ->
                                key.equals(other, ignoreCase = true) || exclusion.directory && covers(key, other)
                            } == true
                    } == true
                }
            }) return "Файл или родительская папка входят в список исключений."
        if (entry.id.kind == SourceKind.PREVIEW_CACHE) return null
        if (observations.any(::isTrashEntry)) return if (entry.isDirectory)
            "Папка находится в корзине." else "Файл находится в корзине."
        if (!exactCopy && !entry.isDirectory && observations.any {
                it.name.endsWith(".pdf", ignoreCase = true) || it.mimeType == "application/pdf"
            }) return "Документ PDF защищён от очистки."
        val path = entry.canonicalKey?.takeIf { it.startsWith("local:") }
            ?.substringAfter("local:")?.substringAfter(':')
            ?: return "Провайдер не подтвердил расположение объекта."
        val segments = path.lowercase(Locale.ROOT).split('/')
        val sharedAppMedia = exactCopy && !entry.isDirectory &&
            segments.size >= 4 && segments[0] == "android" && segments[1] == "media"
        val protectedSegments = if (sharedAppMedia) segments.drop(1) else segments
        if (protectedSegments.any { it in importantFolders || it.startsWith('.') } || observations.any { observation ->
                val extension = observation.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                observation.name.startsWith('.') ||
                    extension in protectedStateExtensions || extension.matches(whatsAppBackupExtension) ||
                    observation.mimeType in protectedStateMimeTypes ||
                    (!exactCopy && (extension in protectedDocumentExtensions ||
                        observation.mimeType in protectedDocumentMimeTypes ||
                        segments.firstOrNull() == "documents" && observation.mimeType?.startsWith("text/") == true))
            })
            return "Защищённая область, пользовательский документ, настройки, сохранение или резервная копия."
        if (entry.isDirectory && observations.any { it.ancestors.isEmpty() })
            return "Корень предоставленной области сохраняется."
        return null
    }

    private companion object {
        val importantFolders = setOf("android", "system", "data", "obb", "backup", "backups", "databases", "private",
            "резервные копии", "saves", "savegames", "settings", "config", "keys", "ключи", "passwords")
        val protectedStateExtensions = setOf("bak", "backup", "db", "sqlite", "sqlite3", "sav", "keystore",
            "key", "pem", "p12", "pfx", "gpg", "asc", "kdbx", "conf", "ini", "cfg", "jks", "ab",
            "db-wal", "db-shm", "db-journal", "sqlite-wal", "sqlite-shm", "sqlite-journal",
            "sqlite3-wal", "sqlite3-shm", "sqlite3-journal")
        val whatsAppBackupExtension = Regex("crypt[0-9]+")
        val protectedStateMimeTypes = setOf("application/pkcs12", "application/pgp-keys")
        val protectedDocumentExtensions = setOf("doc", "docx", "xls", "xlsx", "odt", "ods", "pdf", "rtf", "ppt", "pptx")
        val protectedDocumentMimeTypes = setOf("application/pdf", "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
    }
}

enum class AnalysisStage { CLASSIFICATION, DUPLICATE_HASHING, DUPLICATE_COMPARISON, SIMILAR_PHOTOS }

class FileAnalyzer(private val reader: AnalysisReader) {
    fun analyze(
        inventory: InventoryResult, exclusions: List<Exclusion>, rules: AnalysisRules,
        nowMillis: Long, checkCancelled: () -> Unit,
        onProgress: (AnalysisStage, Int, Int) -> Unit = { _, _, _ -> },
    ): AnalysisResult {
        checkCancelled()
        val protection = ProtectionIndex(inventory.entries, exclusions)
        val parents = inventory.entries.mapNotNull { it.ancestors.lastOrNull() }.toSet()
        val incomplete = inventory.skips.map { it.scope }.toSet()
        val findings = LinkedHashMap<String, Finding>()
        val total = inventory.uniqueEntries.size
        onProgress(AnalysisStage.CLASSIFICATION, 0, total)
        for ((index, entry) in inventory.uniqueEntries.withIndex()) {
            checkCancelled()
            val protected = protection.reason(entry)
            val empty = entry.isDirectory && !inventory.cancelled && entry.scope !in incomplete && entry.id !in parents
            findings[entry.observationKey] = when {
                protected != null -> Finding(entry, Category.PROTECTED, SafetyLevel.PROTECTED, protected)
                else -> classify(entry, rules, nowMillis, empty)
            }
            onProgress(AnalysisStage.CLASSIFICATION, index + 1, total)
        }
        if (!inventory.cancelled) {
            exactCopies(findings, protection, checkCancelled, onProgress)
            similarImages(findings, checkCancelled, onProgress)
        }
        return AnalysisResult(findings.values.toList(), rules.version)
    }

    private fun classify(entry: InventoryEntry, rules: AnalysisRules, now: Long, empty: Boolean): Finding {
        fun review(category: Category, reason: String) = Finding(entry, category, SafetyLevel.REVIEW, reason)
        val old = entry.modifiedMillis?.let { it in 1..(now - rules.oldDays * 86_400_000L) } == true
        val recognized = entry.mimeType?.let { it.startsWith("image/") || it.startsWith("audio/") ||
            it.startsWith("video/") || it.startsWith("text/") || it == "application/pdf" ||
            entry.id.kind == SourceKind.SHARED_STORAGE && it in setOf(
                "application/zip", "application/x-7z-compressed", "application/vnd.rar", "application/x-rar-compressed",
            ) } == true
        val download = entry.relativePath?.trim('/')?.substringBefore('/')?.equals("Download", true) == true
        val temporary = entry.id.kind == SourceKind.SHARED_STORAGE && old && hasTemporaryReviewLocation(entry)
        return when {
            entry.id.kind == SourceKind.PREVIEW_CACHE && !entry.isDirectory ->
                Finding(entry, Category.PREVIEW_CACHE, SafetyLevel.SAFE, "Эскиз создан SafeClean из оригинала и может быть построен повторно.")
            empty -> review(Category.EMPTY_DIRECTORY, "Папка полностью прочитана и не содержит объектов.")
            entry.isDirectory -> Finding(entry, Category.UNKNOWN, SafetyLevel.PROTECTED, "Содержимое папки сохраняется.")
            old && (entry.mimeType == "application/vnd.android.package-archive" || entry.name.endsWith(".apk", true)) &&
                reader.validApk(entry) -> review(Category.OLD_APK, "Android распознал установщик, который не менялся более ${rules.oldDays} дней.")
            entry.ownerPackage != null && download && reader.removedOwner(entry.ownerPackage) ->
                review(Category.PACKAGE_REMNANT, "Владелец загрузки по MediaStore — ${entry.ownerPackage}. Android сохранил запись об удалённом пакете. Проверьте содержимое вручную.")
            temporary -> review(Category.TEMPORARY, "Давно не менялся, находится в загрузках или временной папке и имеет расширение временного файла. Проверьте, завершена ли работа с ним.")
            entry.id.kind == SourceKind.SHARED_STORAGE && hasDirectReviewFormat(entry) &&
                (!entry.name.endsWith(".apk", true) || reader.validApk(entry)) ->
                review(Category.MANUAL_FILE, "Установщик или ZIP-архив. Удаление доступно по вашему выбору.")
            recognized && download && old -> review(Category.DOWNLOAD, "Файл находится в загрузках и не менялся более ${rules.oldDays} дней. Проверьте, нужен ли он.")
            recognized && (entry.sizeBytes ?: 0) >= rules.largeBytes -> review(Category.LARGE, "Файл занимает много места. Решение принимает владелец.")
            else -> Finding(entry, Category.UNKNOWN, SafetyLevel.PROTECTED, "Назначение или необходимость очистки не подтверждены.")
        }
    }

    private fun exactCopies(
        findings: MutableMap<String, Finding>,
        protection: ProtectionIndex,
        checkCancelled: () -> Unit,
        onProgress: (AnalysisStage, Int, Int) -> Unit,
    ) {
        val bySize = findings.values.map { it.entry }.filter {
            !it.isDirectory && (it.sizeBytes ?: 0) > 0 && it.id.kind != SourceKind.PREVIEW_CACHE
        }.groupBy { it.sizeBytes!! }.filterValues { it.size >= 2 }
        val hashTotal = bySize.values.sumOf { it.size }
        var hashed = 0
        onProgress(AnalysisStage.DUPLICATE_HASHING, hashed, hashTotal)
        val comparisons = mutableListOf<CopyComparison>()
        for ((size, entries) in bySize) {
            val byDigest = entries.mapNotNull { entry ->
                checkCancelled()
                val digest = reader.digest(entry)
                onProgress(AnalysisStage.DUPLICATE_HASHING, ++hashed, hashTotal)
                digest?.let { it to entry }
            }.groupBy({ it.first }, { it.second })
            for ((sha, matches) in byDigest) {
                checkCancelled()
                if (matches.size < 2) continue
                val protected = matches.filter { protection.exactCopyReason(it) != null }.toSet()
                val preferred = matches.sortedWith(compareBy<InventoryEntry>(
                    // A trash entry can expire independently of SafeClean.
                    { protection.isTrash(it) },
                    { it !in protected },
                    { isInDownloads(it) },
                    { it.observationKey.lowercase(Locale.ROOT) },
                    { it.id.uri },
                ))
                val keeper = preferred.first()
                val candidates = matches.filter { it != keeper }
                comparisons += CopyComparison(sha, size, keeper, protected, candidates)
            }
        }
        val comparisonTotal = comparisons.sumOf { it.candidates.size }
        var compared = 0
        onProgress(AnalysisStage.DUPLICATE_COMPARISON, compared, comparisonTotal)
        for ((sha, size, keeper, protected, candidates) in comparisons) {
            checkCancelled()
            var confirmed = false
            for (candidate in candidates) {
                checkCancelled()
                val finding = findings.getValue(candidate.observationKey)
                val readOnly = candidate in protected
                val pair = verifiedPair(candidate, keeper, sha)
                if (pair == null || !readOnly && protected.any { it != keeper && verifiedPair(candidate, it, sha) == null }) {
                    if (!readOnly)
                        findings[candidate.observationKey] = Finding(candidate, Category.PROTECTED, SafetyLevel.PROTECTED,
                            "Содержимое совпало. Независимость от сохраняемых файлов не подтверждена.")
                } else {
                    val evidence = DuplicateEvidence(keeper, sha, size, pair.candidate, pair.keeper,
                        pair.candidateStamp, pair.keeperStamp)
                    confirmed = true
                    findings[candidate.observationKey] = if (readOnly) finding.copy(duplicate = evidence)
                    else finding.asExactCopy(evidence)
                }
                onProgress(AnalysisStage.DUPLICATE_COMPARISON, ++compared, comparisonTotal)
            }
            if (keeper !in protected)
                findings[keeper.observationKey] = if (confirmed)
                    Finding(keeper, Category.KEEPER, SafetyLevel.PROTECTED, "Сохраняемая копия группы точных дубликатов.",
                        temporaryBeforeDuplicate = findings.getValue(keeper.observationKey).category == Category.TEMPORARY)
                else Finding(keeper, Category.PROTECTED, SafetyLevel.PROTECTED, "Отдельная копия файла не подтверждена.")
        }
    }

    private data class CopyComparison(
        val sha: String, val size: Long, val keeper: InventoryEntry,
        val protected: Set<InventoryEntry>, val candidates: List<InventoryEntry>,
    )

    private fun isInDownloads(entry: InventoryEntry): Boolean = entry.relativePath.orEmpty().split('/').any {
        it.equals("Download", true) || it.equals("Downloads", true)
    }

    private fun verifiedPair(candidate: InventoryEntry, keeper: InventoryEntry, sha: String): FilePair? =
        reader.independentPair(candidate, keeper, sha)?.takeIf {
            identityRelation(candidate, keeper, it.candidate, it.keeper) == IdentityRelation.INDEPENDENT
        }

    private fun similarImages(
        findings: MutableMap<String, Finding>,
        checkCancelled: () -> Unit,
        onProgress: (AnalysisStage, Int, Int) -> Unit,
    ) {
        // With at most five differing bits, at least one of six disjoint bands stays equal.
        val bands = Array(6) { HashMap<Int, MutableList<Pair<InventoryEntry, ImageSignature>>>() }
        val photos = findings.values.filter { (entry, category) ->
            entry.mimeType?.startsWith("image/") == true && !entry.isDirectory &&
                category !in setOf(Category.PROTECTED, Category.EXACT_COPY, Category.PREVIEW_CACHE)
        }
        onProgress(AnalysisStage.SIMILAR_PHOTOS, 0, photos.size)
        for ((index, finding) in photos.withIndex()) {
            val entry = finding.entry
            checkCancelled()
            val signature = reader.image(entry)
            if (signature != null) {
                val keys = bands.indices.map { band -> ((signature.gradient ushr (band * 11)) and 2047).toInt() }
                val match = keys.indices.asSequence().flatMap { bands[it][keys[it]].orEmpty().asSequence() }
                    .firstOrNull { checkCancelled(); signature.resembles(it.second) }
                if (match != null && finding.category != Category.KEEPER)
                    findings[entry.observationKey] = Finding(entry, Category.SIMILAR_IMAGE, SafetyLevel.REVIEW,
                        "Уменьшенные изображения похожи. Сравните с «${match.first.name}» вручную.", similarTo = match.first.id)
                for (band in keys.indices) bands[band].getOrPut(keys[band]) { mutableListOf() }.add(entry to signature)
            }
            onProgress(AnalysisStage.SIMILAR_PHOTOS, index + 1, photos.size)
        }
    }
}
