package ru.safeclean.storage

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.webkit.MimeTypeMap
import ru.safeclean.core.*
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SecureDirectoryStream
import java.util.Locale
import java.util.Properties

internal const val SAFE_CLEAN_TRASH_DIR = ".SafeCleanTrash"

private const val PRIVATE_FILE_MODE = 384 // 0600
private val TRASH_NAME_REGEX = Regex("^[1-9][0-9]*\\.trash$")

private val readNofollowFlags: Int
    get() = OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK

internal data class FileTrashEvidence(
    val volume: String,
    val scopeUri: String,
    val relativePath: String,
    val trashName: String,
    val sha256: String,
    val stamp: FileStamp,
) {
    fun encode(): String {
        val properties = Properties().apply {
            setProperty("volume", volume)
            setProperty("scopeUri", scopeUri)
            setProperty("relativePath", relativePath)
            setProperty("trashName", trashName)
            setProperty("sha256", sha256)
            setProperty("device", stamp.identity.device.toString())
            setProperty("inode", stamp.identity.inode.toString())
            setProperty("size", stamp.size.toString())
            setProperty("modifiedNs", stamp.modifiedNs.toString())
            setProperty("changedNs", stamp.changedNs.toString())
        }
        return StringWriter().also { properties.store(it, null) }.toString()
    }

    companion object {
        fun decode(value: String): FileTrashEvidence? {
            val properties = Properties()
            try {
                properties.load(StringReader(value))
            } catch (_: IOException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
            val volume = properties.getProperty("volume")?.takeIf { it.isNotBlank() } ?: return null
            val scopeUri = properties.getProperty("scopeUri")?.takeIf { it.isNotBlank() } ?: return null
            val relativePath = properties.getProperty("relativePath")?.takeIf(::validSharedRelativePath) ?: return null
            val trashName = properties.getProperty("trashName")?.takeIf(::validTrashName) ?: return null
            val sha256 = properties.getProperty("sha256")?.takeIf(::validSha256) ?: return null
            val device = properties.getProperty("device")?.toLongOrNull() ?: return null
            val inode = properties.getProperty("inode")?.toLongOrNull()?.takeIf { it > 0L } ?: return null
            val size = properties.getProperty("size")?.toLongOrNull()?.takeIf { it >= 0L } ?: return null
            val modifiedNs = properties.getProperty("modifiedNs")?.toLongOrNull() ?: return null
            val changedNs = properties.getProperty("changedNs")?.toLongOrNull() ?: return null
            return FileTrashEvidence(
                volume = volume,
                scopeUri = scopeUri,
                relativePath = relativePath,
                trashName = trashName,
                sha256 = sha256,
                stamp = FileStamp(
                    identity = BackingFile(device, inode),
                    size = size,
                    modifiedNs = modifiedNs,
                    changedNs = changedNs,
                ),
            )
        }
    }
}

/** Access to mounted volumes reported by Android. */
internal class SharedStorage(private val app: Context) {
    fun hasAccess(): Boolean = when {
        Build.VERSION.SDK_INT >= 30 -> Environment.isExternalStorageManager()
        Build.VERSION.SDK_INT <= 28 -> app.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        else -> false
    }

    private val readableVolumes by lazy { volumes() }

    private fun volumes(): Map<File, String> = if (Build.VERSION.SDK_INT >= 30) {
        app.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { volume ->
            val root = volume.directory ?: return@mapNotNull null
            val key = if (volume.isPrimary) "primary" else volume.uuid?.lowercase(Locale.ROOT)
            key?.let { root to it }
        }.toMap()
    } else {
        mapOf(Environment.getExternalStorageDirectory() to "primary")
    }

    fun scopes(): List<AccessScope> = if (!hasAccess()) emptyList() else volumes().keys.map {
        AccessScope(SourceKind.SHARED_STORAGE, Uri.fromFile(it).toString())
    }

    fun scan(scope: AccessScope, signal: CancellationSignal, skips: MutableList<InventorySkip>,
             collect: (InventoryEntry) -> Unit) {
        val root = File(Uri.parse(scope.uri).path ?: return)
        val volume = volumes()[root]
        if (!hasAccess() || volume == null) {
            skips += InventorySkip(scope, scope.uri, SkipReason.ACCESS_DENIED)
            return
        }
        walkDocuments(ObjectId(scope.kind, scope.uri), signal::throwIfCanceled, { id, ancestors ->
            val file = File(Uri.parse(id.uri).path!!)
            readInventoryPart(scope, id.uri, skips, signal::throwIfCanceled) {
                val relative = file.relativeTo(root).invariantSeparatorsPath
                if (!visibleSharedPath(relative)) return@readInventoryPart null
                val stat = try {
                    Os.lstat(file.path)
                } catch (error: ErrnoException) {
                    throw IOException("Storage metadata unavailable", error)
                }
                val directory = OsConstants.S_ISDIR(stat.st_mode)
                if (!directory && !OsConstants.S_ISREG(stat.st_mode)) {
                    skips += InventorySkip(scope, id.uri, SkipReason.INCOMPLETE)
                    return@readInventoryPart null
                }
                val mime = if (directory) null else MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT))
                InventoryEntry(id, scope, ancestors, file.name, mime,
                    if (directory) null else stat.st_size, stat.st_mtime * 1_000, directory,
                    relative.substringBeforeLast('/', ""), null, "local:$volume:$relative",
                    observedFileStamp = stat.regularStamp())
            }
        }, { parent, emit ->
            readInventoryPart(scope, parent.uri, skips, signal::throwIfCanceled) {
                val directory = File(Uri.parse(parent.uri).path!!)
                val expected = File(root.canonicalFile, directory.relativeTo(root).path)
                if (directory.canonicalFile != expected)
                    throw IOException("Directory changed")
                val children = directory.listFiles() ?: throw IOException("Directory unreadable")
                if (directory.canonicalFile != expected) throw IOException("Directory changed")
                for (file in children) {
                    signal.throwIfCanceled()
                    emit(ObjectId(scope.kind, Uri.fromFile(file).toString()))
                }
            }
        }, collect)
    }

    fun open(entry: InventoryEntry): ParcelFileDescriptor {
        val root = File(Uri.parse(entry.scope.uri).path ?: throw IOException("Missing volume"))
        val file = File(Uri.parse(entry.id.uri).path ?: throw IOException("Missing file"))
        if (!hasAccess() || root !in readableVolumes || root == file || !file.toPath().startsWith(root.toPath()) ||
            !visibleSharedPath(file.relativeTo(root).invariantSeparatorsPath))
            throw IOException("Shared file outside scan scope")
        val expected = File(root.canonicalFile, file.relativeTo(root).path)
        if (file.canonicalFile != expected) throw IOException("Shared file changed")
        val fd = try {
            Os.open(file.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK, 0)
        } catch (error: ErrnoException) {
            throw IOException("Shared file unreadable", error)
        }
        return try {
            val descriptor = ParcelFileDescriptor.dup(fd)
            val matchesPath = try {
                Os.readlink("/proc/self/fd/${descriptor.fd}") == expected.path
            } catch (_: ErrnoException) {
                false
            }
            if (!matchesPath) {
                descriptor.close()
                throw IOException("Opened file no longer matches the scan path")
            }
            descriptor
        } finally {
            Os.close(fd)
        }
    }

    fun canDelete(entry: InventoryEntry): Boolean = verifiedTarget(entry) != null

    private data class VerifiedTarget(
        val root: File,
        val volume: String,
        val file: File,
        val relativePath: String,
    )

    private class VerifiedDirectory(
        val directory: File,
        val anchor: String,
        val secure: SecureDirectoryStream<Path>,
    ) {
        fun entryPath(name: String): String = "$anchor/$name"
        fun hasWriteExecuteAccess(): Boolean = Os.access(anchor, OsConstants.W_OK or OsConstants.X_OK)
        fun matchesAnchor(): Boolean = Os.readlink(anchor) == directory.path
    }

    private fun deletionFile(entry: InventoryEntry): File? = verifiedTarget(entry)?.file

    private fun verifiedTarget(entry: InventoryEntry): VerifiedTarget? {
        if (Build.VERSION.SDK_INT < 30 || !hasAccess() || entry.isDirectory ||
            entry.id.kind != SourceKind.SHARED_STORAGE || entry.scope.kind != SourceKind.SHARED_STORAGE) return null
        val root = File(Uri.parse(entry.scope.uri).path ?: return null)
        val file = File(Uri.parse(entry.id.uri).path ?: return null)
        if (Uri.fromFile(root).toString() != entry.scope.uri || Uri.fromFile(file).toString() != entry.id.uri ||
            file == root || !file.toPath().startsWith(root.toPath())) return null
        val volume = volumes()[root] ?: return null
        val relative = file.relativeTo(root).invariantSeparatorsPath
        if (!validSharedRelativePath(relative) ||
            relative.substringBeforeLast('/', "") != entry.relativePath.orEmpty() ||
            relative.substringAfterLast('/') != entry.name || entry.canonicalKey != "local:$volume:$relative") return null
        return VerifiedTarget(root, volume, file, relative)
    }

    private fun verifiedEvidenceRoot(evidence: FileTrashEvidence): File? {
        if (evidence.volume.isBlank() ||
            !validTrashName(evidence.trashName) ||
            !validSharedRelativePath(evidence.relativePath) ||
            !validSha256(evidence.sha256) ||
            evidence.stamp.size < 0L ||
            evidence.stamp.identity.inode <= 0L
        ) {
            return null
        }
        val rootPath = Uri.parse(evidence.scopeUri).path ?: return null
        val root = File(rootPath)
        if (Uri.fromFile(root).toString() != evidence.scopeUri || volumes()[root] != evidence.volume) return null
        return root
    }

    fun deleteCurrent(
        entry: InventoryEntry, expected: FileStamp, sha256: String, onApplying: () -> Boolean,
    ): CleanupOutcome = try {
        withVerifiedSourceCandidate(
            entry = entry,
            expected = expected,
            sha256 = sha256,
            onDenied = { CleanupOutcome.DENIED },
            onUnavailable = { CleanupOutcome.UNAVAILABLE },
            onChanged = { CleanupOutcome.CHANGED },
        ) { target, sourceDir, sourcePath, candidate ->
            if (!onApplying()) return@withVerifiedSourceCandidate CleanupOutcome.CHANGED
            if (deletionFile(entry) != target.file || !sourceDir.hasWriteExecuteAccess())
                return@withVerifiedSourceCandidate CleanupOutcome.DENIED
            if (!sourceDir.matchesAnchor() || sourceDir.directory.canonicalFile != sourceDir.directory ||
                !currentCandidate(sourcePath, candidate, expected)
            ) {
                return@withVerifiedSourceCandidate CleanupOutcome.CHANGED
            }
            // deleteFile uses unlinkat without AT_REMOVEDIR. A replacement directory cannot be removed.
            sourceDir.secure.deleteFile(File(target.file.name).toPath())
            verifyPostMutation {
                absent(sourcePath) && sourceDir.matchesAnchor() && unlinked(candidate, expected)
            }
        }
    } catch (error: ErrnoException) {
        throw IOException("Shared file deletion could not be verified", error)
    }

    fun trashCurrent(
        entry: InventoryEntry,
        actionId: Long,
        expected: FileStamp,
        sha256: String,
        onApplying: () -> Boolean,
    ): Pair<CleanupOutcome, FileTrashEvidence?> {
        if (actionId <= 0L) return CleanupOutcome.UNAVAILABLE to null
        val trashName = "$actionId.trash"
        return try {
            withVerifiedSourceCandidate(
                entry = entry,
                expected = expected,
                sha256 = sha256,
                onDenied = { CleanupOutcome.DENIED to null },
                onUnavailable = { CleanupOutcome.UNAVAILABLE to null },
                onChanged = { CleanupOutcome.CHANGED to null },
            ) { target, sourceDir, sourcePath, candidate ->
                withTrashDirectory(
                    root = target.root,
                    createIfMissing = true,
                    onMissingOrInvalid = { CleanupOutcome.UNAVAILABLE to null },
                    onUnavailable = { CleanupOutcome.UNAVAILABLE to null },
                ) { trashDir ->
                    val trashPath = trashDir.entryPath(trashName)
                    if (!absent(trashPath)) return@withTrashDirectory CleanupOutcome.UNAVAILABLE to null
                    if (!onApplying()) return@withTrashDirectory CleanupOutcome.CHANGED to null
                    if (deletionFile(entry) != target.file ||
                        !sourceDir.hasWriteExecuteAccess() ||
                        !trashDir.hasWriteExecuteAccess()
                    ) {
                        return@withTrashDirectory CleanupOutcome.DENIED to null
                    }
                    val expectedTrashCanonical = File(target.root.canonicalFile, SAFE_CLEAN_TRASH_DIR)
                    if (!sourceDir.matchesAnchor() ||
                        sourceDir.directory.canonicalFile != sourceDir.directory ||
                        !trashDir.matchesAnchor() ||
                        Files.isSymbolicLink(trashDir.directory.toPath()) ||
                        trashDir.directory.canonicalFile != expectedTrashCanonical ||
                        !currentCandidate(sourcePath, candidate, expected)
                    ) {
                        return@withTrashDirectory CleanupOutcome.CHANGED to null
                    }
                    if (!absent(trashPath)) return@withTrashDirectory CleanupOutcome.UNAVAILABLE to null
                    sourceDir.secure.move(
                        File(target.file.name).toPath(),
                        trashDir.secure,
                        File(trashName).toPath(),
                    )
                    val movedStamp = verifyMovedToTrash(sourceDir, sourcePath, trashDir, trashPath, expected.size)
                        ?: return@withTrashDirectory CleanupOutcome.UNCERTAIN to null
                    CleanupOutcome.SUCCESS to FileTrashEvidence(
                        volume = target.volume,
                        scopeUri = entry.scope.uri,
                        relativePath = target.relativePath,
                        trashName = trashName,
                        sha256 = sha256,
                        stamp = movedStamp,
                    )
                }
            }
        } catch (error: ErrnoException) {
            throw IOException("Shared file quarantine could not be verified", error)
        }
    }

    fun restoreTrashed(
        evidence: FileTrashEvidence,
        onApplying: () -> Boolean,
    ): CleanupOutcome {
        if (Build.VERSION.SDK_INT < 30 || !hasAccess()) return CleanupOutcome.DENIED
        val root = verifiedEvidenceRoot(evidence) ?: return CleanupOutcome.UNAVAILABLE
        val targetName = evidence.relativePath.substringAfterLast('/')
        return try {
            withTrashDirectory(
                root = root,
                createIfMissing = false,
                onMissingOrInvalid = { CleanupOutcome.CHANGED },
                onUnavailable = { CleanupOutcome.UNAVAILABLE },
            ) { trashDir ->
                withVerifiedQuarantinedFile(
                    trashDir = trashDir,
                    evidence = evidence,
                    onChanged = { CleanupOutcome.CHANGED },
                ) { trashFilePath, candidate, liveStamp ->
                    val parentFile = prepareRestoreParent(root, evidence.relativePath)
                        ?: return@withVerifiedQuarantinedFile CleanupOutcome.CHANGED
                    withVerifiedDirectory(
                        directory = parentFile,
                        onChanged = { CleanupOutcome.CHANGED },
                        onUnavailable = { CleanupOutcome.UNAVAILABLE },
                    ) { parentDir ->
                        val targetPath = parentDir.entryPath(targetName)
                        if (!absent(targetPath)) return@withVerifiedDirectory CleanupOutcome.CONFLICT
                        if (!onApplying()) return@withVerifiedDirectory CleanupOutcome.CHANGED
                        if (!hasAccess() ||
                            !trashDir.hasWriteExecuteAccess() ||
                            !parentDir.hasWriteExecuteAccess()
                        ) {
                            return@withVerifiedDirectory CleanupOutcome.DENIED
                        }
                        if (verifiedEvidenceRoot(evidence) != root) {
                            return@withVerifiedDirectory CleanupOutcome.UNAVAILABLE
                        }
                        val expectedTrashCanonical = File(root.canonicalFile, SAFE_CLEAN_TRASH_DIR)
                        val expectedParentCanonical = expectedRestoreParentCanonical(root, evidence.relativePath)
                        if (!trashDir.matchesAnchor() ||
                            !parentDir.matchesAnchor() ||
                            Files.isSymbolicLink(trashDir.directory.toPath()) ||
                            Files.isSymbolicLink(parentDir.directory.toPath()) ||
                            trashDir.directory.canonicalFile != expectedTrashCanonical ||
                            parentDir.directory.canonicalFile != expectedParentCanonical ||
                            !currentQuarantinedCandidate(trashFilePath, candidate, liveStamp)
                        ) {
                            return@withVerifiedDirectory CleanupOutcome.CHANGED
                        }
                        if (!absent(targetPath)) return@withVerifiedDirectory CleanupOutcome.CONFLICT
                        // shortcut: renameat replaces an existing target, and android.system.Os has no
                        // renameat2(RENAME_NOREPLACE). A file created between the check above and this move
                        // could be overwritten; switch to RENAME_NOREPLACE once Android exposes it.
                        trashDir.secure.move(
                            File(evidence.trashName).toPath(),
                            parentDir.secure,
                            File(targetName).toPath(),
                        )
                        verifyPostMutation {
                            if (!absent(trashFilePath) || !trashDir.matchesAnchor() || !parentDir.matchesAnchor()) {
                                false
                            } else {
                                val restoredStat = Os.lstat(targetPath)
                                OsConstants.S_ISREG(restoredStat.st_mode) &&
                                    restoredStat.st_size == evidence.stamp.size
                            }
                        }
                    }
                }
            }
        } catch (error: ErrnoException) {
            throw IOException("Quarantined file restoration could not be verified", error)
        }
    }

    fun deleteTrashed(
        evidence: FileTrashEvidence,
        onApplying: () -> Boolean,
    ): CleanupOutcome {
        if (Build.VERSION.SDK_INT < 30 || !hasAccess()) return CleanupOutcome.DENIED
        val root = verifiedEvidenceRoot(evidence) ?: return CleanupOutcome.UNAVAILABLE
        return try {
            withTrashDirectory(
                root = root,
                createIfMissing = false,
                onMissingOrInvalid = { CleanupOutcome.CHANGED },
                onUnavailable = { CleanupOutcome.UNAVAILABLE },
            ) { trashDir ->
                withVerifiedQuarantinedFile(
                    trashDir = trashDir,
                    evidence = evidence,
                    onChanged = { CleanupOutcome.CHANGED },
                ) { trashFilePath, candidate, liveStamp ->
                    if (!onApplying()) return@withVerifiedQuarantinedFile CleanupOutcome.CHANGED
                    if (!hasAccess() || !trashDir.hasWriteExecuteAccess()) {
                        return@withVerifiedQuarantinedFile CleanupOutcome.DENIED
                    }
                    if (verifiedEvidenceRoot(evidence) != root) {
                        return@withVerifiedQuarantinedFile CleanupOutcome.UNAVAILABLE
                    }
                    val expectedTrashCanonical = File(root.canonicalFile, SAFE_CLEAN_TRASH_DIR)
                    if (!trashDir.matchesAnchor() ||
                        Files.isSymbolicLink(trashDir.directory.toPath()) ||
                        trashDir.directory.canonicalFile != expectedTrashCanonical ||
                        !currentQuarantinedCandidate(trashFilePath, candidate, liveStamp)
                    ) {
                        return@withVerifiedQuarantinedFile CleanupOutcome.CHANGED
                    }
                    trashDir.secure.deleteFile(File(evidence.trashName).toPath())
                    val entryRemoval = verifyPostMutation {
                        absent(trashFilePath) && trashDir.matchesAnchor()
                    }
                    if (entryRemoval != CleanupOutcome.SUCCESS) return@withVerifiedQuarantinedFile entryRemoval

                    // Some FUSE implementations cannot confirm that the original inode has no links.
                    val inodeUnlinked = try {
                        unlinked(candidate, liveStamp)
                    } catch (_: ErrnoException) {
                        false
                    }
                    if (inodeUnlinked) CleanupOutcome.SUCCESS else CleanupOutcome.STATE_OBSERVED
                }
            }
        } catch (error: ErrnoException) {
            throw IOException("Quarantined file deletion could not be verified", error)
        }
    }

    fun trashedFilePresent(evidence: FileTrashEvidence): Boolean {
        return try {
            if (Build.VERSION.SDK_INT < 30 || !hasAccess()) return false
            val root = verifiedEvidenceRoot(evidence) ?: return false
            val trashDir = File(root, SAFE_CLEAN_TRASH_DIR)
            if (!trashDir.isDirectory ||
                Files.isSymbolicLink(trashDir.toPath()) ||
                trashDir.canonicalFile != File(root.canonicalFile, SAFE_CLEAN_TRASH_DIR)
            ) {
                return false
            }
            val stat = Os.lstat(File(trashDir, evidence.trashName).path)
            OsConstants.S_ISREG(stat.st_mode) && stat.st_size == evidence.stamp.size
        } catch (_: ErrnoException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    fun trashVolumeAvailable(evidence: FileTrashEvidence): Boolean {
        return try {
            if (Build.VERSION.SDK_INT < 30 || !hasAccess()) return false
            val root = verifiedEvidenceRoot(evidence) ?: return false
            root.isDirectory && !Files.isSymbolicLink(root.toPath())
        } catch (_: RuntimeException) {
            false
        }
    }

    fun originalFilePresent(evidence: FileTrashEvidence): Boolean {
        return try {
            if (Build.VERSION.SDK_INT < 30 || !hasAccess()) return false
            val root = verifiedEvidenceRoot(evidence) ?: return false
            val file = File(root, evidence.relativePath)
            val expectedCanonical = File(root.canonicalFile, evidence.relativePath)
            if (Files.isSymbolicLink(file.toPath()) || file.canonicalFile != expectedCanonical) return false
            val stat = Os.lstat(file.path)
            OsConstants.S_ISREG(stat.st_mode) && stat.st_size == evidence.stamp.size
        } catch (_: ErrnoException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    fun pendingTrashEvidence(
        entry: InventoryEntry,
        actionId: Long,
        expected: FileStamp,
        sha256: String,
    ): FileTrashEvidence? {
        if (actionId <= 0L || !validSha256(sha256)) return null
        val target = verifiedTarget(entry) ?: return null
        return FileTrashEvidence(
            volume = target.volume,
            scopeUri = entry.scope.uri,
            relativePath = target.relativePath,
            trashName = "$actionId.trash",
            sha256 = sha256,
            stamp = expected,
        )
    }

    private fun <T> withVerifiedSourceCandidate(
        entry: InventoryEntry,
        expected: FileStamp,
        sha256: String,
        onDenied: () -> T,
        onUnavailable: () -> T,
        onChanged: () -> T,
        block: (
            target: VerifiedTarget,
            sourceDir: VerifiedDirectory,
            sourcePath: String,
            candidate: ParcelFileDescriptor,
        ) -> T,
    ): T {
        val target = verifiedTarget(entry) ?: return onDenied()
        val parent = target.file.parentFile ?: return onUnavailable()
        if (target.file.canonicalFile != target.file || !entry.matchesSharedStamp(expected)) return onChanged()
        return withVerifiedDirectory(
            directory = parent,
            onChanged = onChanged,
            onUnavailable = onUnavailable,
        ) { sourceDir ->
            val sourcePath = sourceDir.entryPath(target.file.name)
            val descriptor = openCandidateOrNull(sourcePath) ?: return@withVerifiedDirectory onChanged()
            descriptor.use { candidate ->
                val stat = Os.fstat(candidate.fileDescriptor)
                if (stat.regularStamp() != expected || stat.st_nlink != 1L) return@use onChanged()
                val digest = descriptorSha256(candidate, expected.size)
                if (digest != sha256 || !currentCandidate(sourcePath, candidate, expected)) return@use onChanged()
                block(target, sourceDir, sourcePath, candidate)
            }
        }
    }

    private fun <T> withTrashDirectory(
        root: File,
        createIfMissing: Boolean,
        onMissingOrInvalid: () -> T,
        onUnavailable: () -> T,
        block: (VerifiedDirectory) -> T,
    ): T {
        val trashDir = File(root, SAFE_CLEAN_TRASH_DIR)
        if (Files.isSymbolicLink(trashDir.toPath())) return onMissingOrInvalid()
        if (createIfMissing && !trashDir.exists()) {
            trashDir.mkdir()
        }
        val expectedCanonical = File(root.canonicalFile, SAFE_CLEAN_TRASH_DIR)
        if (!trashDir.isDirectory ||
            Files.isSymbolicLink(trashDir.toPath()) ||
            trashDir.canonicalFile != expectedCanonical
        ) {
            return onMissingOrInvalid()
        }
        return withVerifiedDirectory(
            directory = trashDir,
            onChanged = onMissingOrInvalid,
            onUnavailable = onUnavailable,
        ) { verified ->
            if (createIfMissing) ensureNoMedia(verified.anchor)
            block(verified)
        }
    }

    private fun <T> withVerifiedDirectory(
        directory: File,
        onChanged: () -> T,
        onUnavailable: () -> T,
        block: (VerifiedDirectory) -> T,
    ): T {
        val descriptor = openCandidateOrNull(directory.path) ?: return onChanged()
        return descriptor.use { opened ->
            if (!OsConstants.S_ISDIR(Os.fstat(opened.fileDescriptor).st_mode)) return@use onChanged()
            val anchor = "/proc/self/fd/${opened.fd}"
            if (Os.readlink(anchor) != directory.path) return@use onChanged()
            Files.newDirectoryStream(File(anchor).toPath()).use { stream ->
                val secure = stream as? SecureDirectoryStream<Path> ?: return@use onUnavailable()
                block(VerifiedDirectory(directory, anchor, secure))
            }
        }
    }

    private fun <T> withVerifiedQuarantinedFile(
        trashDir: VerifiedDirectory,
        evidence: FileTrashEvidence,
        onChanged: () -> T,
        block: (trashFilePath: String, candidate: ParcelFileDescriptor, liveStamp: FileStamp) -> T,
    ): T {
        // Android FUSE synthetic st_dev can change across reboots; verify size, mtime (seconds), and SHA-256,
        // then pin the live descriptor stamp for the remainder of the operation.
        val trashFilePath = trashDir.entryPath(evidence.trashName)
        val descriptor = openCandidateOrNull(trashFilePath) ?: return onChanged()
        return descriptor.use { candidate ->
            val stat = Os.fstat(candidate.fileDescriptor)
            val liveStamp = stat.regularStamp()
            if (!OsConstants.S_ISREG(stat.st_mode) ||
                stat.st_nlink != 1L ||
                stat.st_size != evidence.stamp.size ||
                stat.st_mtime != evidence.stamp.modifiedNs / 1_000_000_000L ||
                liveStamp == null
            ) {
                return@use onChanged()
            }
            if (!currentQuarantinedCandidate(trashFilePath, candidate, liveStamp)) return@use onChanged()
            val digest = descriptorSha256(candidate, evidence.stamp.size) ?: return@use onChanged()
            if (!digest.equals(evidence.sha256, ignoreCase = true) ||
                !currentQuarantinedCandidate(trashFilePath, candidate, liveStamp)
            ) {
                return@use onChanged()
            }
            block(trashFilePath, candidate, liveStamp)
        }
    }

    private fun ensureNoMedia(trashAnchor: String) {
        val noMediaPath = "$trashAnchor/.nomedia"
        if (!absent(noMediaPath)) return
        try {
            val fd = Os.open(
                noMediaPath,
                OsConstants.O_CREAT or OsConstants.O_EXCL or OsConstants.O_WRONLY or OsConstants.O_NOFOLLOW,
                PRIVATE_FILE_MODE,
            )
            Os.close(fd)
        } catch (error: ErrnoException) {
            if (error.errno != OsConstants.EEXIST) throw error
        }
    }

    private fun prepareRestoreParent(root: File, relativePath: String): File? {
        if (Files.isSymbolicLink(root.toPath()) || !root.isDirectory) return null
        val rootCanonical = root.canonicalFile
        val parentSegments = relativePath.split('/').dropLast(1)
        var current = root
        val partial = StringBuilder()
        for (segment in parentSegments) {
            if (partial.isNotEmpty()) partial.append('/')
            partial.append(segment)
            val next = File(current, segment)
            if (Files.isSymbolicLink(next.toPath())) return null
            if (!next.exists()) {
                next.mkdir()
            }
            if (!next.isDirectory ||
                Files.isSymbolicLink(next.toPath()) ||
                next.canonicalFile != File(rootCanonical, partial.toString())
            ) {
                return null
            }
            current = next
        }
        return current
    }

    private fun expectedRestoreParentCanonical(root: File, relativePath: String): File {
        val parentRelative = relativePath.substringBeforeLast('/', "")
        return if (parentRelative.isEmpty()) root.canonicalFile else File(root.canonicalFile, parentRelative)
    }

    private fun verifyMovedToTrash(
        sourceDir: VerifiedDirectory,
        sourcePath: String,
        trashDir: VerifiedDirectory,
        trashPath: String,
        expectedSize: Long,
    ): FileStamp? = try {
        if (!absent(sourcePath) || !sourceDir.matchesAnchor() || !trashDir.matchesAnchor()) {
            null
        } else {
            openDescriptor(trashPath, readNofollowFlags).use { moved ->
                val movedStat = Os.fstat(moved.fileDescriptor)
                if (OsConstants.S_ISREG(movedStat.st_mode) &&
                    movedStat.st_nlink == 1L &&
                    movedStat.st_size == expectedSize
                ) {
                    movedStat.regularStamp()
                } else {
                    null
                }
            }
        }
    } catch (_: ErrnoException) {
        null
    }

    private inline fun verifyPostMutation(check: () -> Boolean): CleanupOutcome = try {
        if (check()) CleanupOutcome.SUCCESS else CleanupOutcome.UNCERTAIN
    } catch (_: ErrnoException) {
        CleanupOutcome.UNCERTAIN
    }

    private fun openCandidateOrNull(path: String): ParcelFileDescriptor? = try {
        openDescriptor(path, readNofollowFlags)
    } catch (error: ErrnoException) {
        if (error.errno == OsConstants.ENOENT ||
            error.errno == OsConstants.ELOOP ||
            error.errno == OsConstants.ENOTDIR
        ) {
            null
        } else {
            throw error
        }
    }

    private fun descriptorSha256(candidate: ParcelFileDescriptor, expectedSize: Long): String? =
        ParcelFileDescriptor.AutoCloseInputStream(
            ParcelFileDescriptor.dup(candidate.fileDescriptor),
        ).use { streamSha256(it, expectedSize) {} }

    private fun openDescriptor(path: String, flags: Int): ParcelFileDescriptor {
        val fd = Os.open(path, flags, 0)
        return try { ParcelFileDescriptor.dup(fd) } finally { Os.close(fd) }
    }

    private fun currentCandidate(path: String, candidate: ParcelFileDescriptor, expected: FileStamp): Boolean {
        val opened = Os.fstat(candidate.fileDescriptor)
        val named = Os.lstat(path)
        return opened.st_nlink == 1L && named.st_nlink == 1L &&
            opened.regularStamp() == expected && named.regularStamp() == expected
    }

    // Android FUSE / MediaProvider may refresh st_ctim asynchronously right after a rename into
    // .SafeCleanTrash without altering file content; match inode identity, size, mtime, and link count.
    private fun currentQuarantinedCandidate(path: String, candidate: ParcelFileDescriptor, expected: FileStamp): Boolean {
        val opened = Os.fstat(candidate.fileDescriptor)
        val named = try {
            Os.lstat(path)
        } catch (error: ErrnoException) {
            if (error.errno == OsConstants.ENOENT) return false
            throw error
        }
        val openedStamp = opened.regularStamp() ?: return false
        val namedStamp = named.regularStamp() ?: return false
        return opened.st_nlink == 1L && named.st_nlink == 1L &&
            openedStamp.identity == expected.identity && namedStamp.identity == expected.identity &&
            openedStamp.size == expected.size && namedStamp.size == expected.size &&
            openedStamp.modifiedNs == expected.modifiedNs && namedStamp.modifiedNs == expected.modifiedNs
    }

    private fun absent(path: String): Boolean = try {
        Os.lstat(path)
        false
    } catch (error: ErrnoException) {
        if (error.errno != OsConstants.ENOENT) throw error
        true
    }

    private fun unlinked(candidate: ParcelFileDescriptor, expected: FileStamp): Boolean = try {
        val stat = Os.fstat(candidate.fileDescriptor)
        stat.st_dev == expected.identity.device && stat.st_ino == expected.identity.inode && stat.st_nlink == 0L
    } catch (error: ErrnoException) {
        // Some FUSE implementations stop exposing inode metadata as soon as the name is gone.
        if (error.errno != OsConstants.ENOENT) throw error
        false
    }
}

internal fun StructStat.regularStamp(): FileStamp? {
    if (Build.VERSION.SDK_INT < 27 || !OsConstants.S_ISREG(st_mode) || st_ino <= 0) return null
    return FileStamp(BackingFile(st_dev, st_ino), st_size,
        st_mtim.tv_sec * 1_000_000_000L + st_mtim.tv_nsec,
        st_ctim.tv_sec * 1_000_000_000L + st_ctim.tv_nsec)
}

internal fun InventoryEntry.matchesSharedStamp(stamp: FileStamp): Boolean =
    sizeBytes == stamp.size && modifiedMillis == stamp.modifiedNs / 1_000_000_000L * 1_000

internal fun visibleSharedPath(relative: String): Boolean {
    val segments = relative.split('/')
    val first = segments.first()
    return segments.none { it == ".." } &&
        !first.equals(SAFE_CLEAN_TRASH_DIR, ignoreCase = true) &&
        !(first.equals("Android", ignoreCase = true) &&
            segments.getOrNull(1)?.lowercase(Locale.ROOT) in setOf("data", "obb"))
}

private fun validSharedRelativePath(relative: String): Boolean =
    relative.isNotEmpty() &&
        '\u0000' !in relative &&
        visibleSharedPath(relative) &&
        relative.split('/').none { it.isEmpty() || it == "." }

private fun validTrashName(name: String): Boolean =
    '\n' !in name && '\r' !in name && TRASH_NAME_REGEX.matches(name)

private fun validSha256(value: String): Boolean =
    value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
