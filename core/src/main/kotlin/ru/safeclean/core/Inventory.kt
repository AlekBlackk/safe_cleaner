package ru.safeclean.core

import java.io.FileNotFoundException
import java.io.IOException

enum class SourceKind { SAF, MEDIA_STORE, PREVIEW_CACHE, SHARED_STORAGE }
data class AccessScope(val kind: SourceKind, val uri: String)
data class ObjectId(val kind: SourceKind, val uri: String)
data class MediaGeneration(val version: String, val added: Long, val modified: Long)

data class InventoryEntry(
    val id: ObjectId,
    val scope: AccessScope,
    val ancestors: List<ObjectId>,
    val name: String,
    val mimeType: String?,
    val sizeBytes: Long?,
    val modifiedMillis: Long?,
    val isDirectory: Boolean,
    val relativePath: String?,
    val documentFlags: Int?,
    val canonicalKey: String?,
    val ownerPackage: String? = null,
    val observedFileStamp: FileStamp? = null,
    val observedMediaGeneration: MediaGeneration? = null,
) {
    val observationKey: String get() = canonicalKey ?: "${id.kind}:${id.uri}"
}

enum class SkipReason { ACCESS_DENIED, DISAPPEARED, READ_FAILURE, INCOMPLETE }

val InventoryEntry.isTachiyomiBackup: Boolean
    get() = !isDirectory && name.endsWith(".tachibk", ignoreCase = true)

fun documentMetadataSkip(incomplete: Boolean, hasRow: Boolean): SkipReason? = when {
    incomplete -> SkipReason.INCOMPLETE
    !hasRow -> SkipReason.DISAPPEARED
    else -> null
}
data class InventorySkip(val scope: AccessScope, val uri: String, val reason: SkipReason)
data class InventoryResult(
    val entries: List<InventoryEntry>,
    val skips: List<InventorySkip>,
    val cancelled: Boolean,
) {
    val uniqueEntries: List<InventoryEntry> = entries.groupBy { it.observationKey }.values.map { aliases ->
        val selected = aliases.first()
        val owner = aliases.filter { it.id.kind == SourceKind.MEDIA_STORE }
            .mapNotNull { it.ownerPackage }.distinct().singleOrNull()
        if (owner == selected.ownerPackage) selected else selected.copy(ownerPackage = owner)
    }
}

/** Providers may fail after returning some rows. Attribute the failure to its own subtree. */
fun <T> readInventoryPart(
    scope: AccessScope, uri: String, skips: MutableList<InventorySkip>,
    checkCancelled: () -> Unit, read: () -> T,
): T? {
    val reason = try {
        return read()
    } catch (_: SecurityException) {
        SkipReason.ACCESS_DENIED
    } catch (_: FileNotFoundException) {
        SkipReason.DISAPPEARED
    } catch (_: IOException) {
        SkipReason.READ_FAILURE
    } catch (_: RuntimeException) {
        // Android providers may propagate database, binder and unsupported-query errors.
        checkCancelled()
        SkipReason.READ_FAILURE
    }
    skips += InventorySkip(scope, uri, reason)
    return null
}

enum class IdentityRelation { SAME, INDEPENDENT, UNKNOWN }
data class BackingFile(val device: Long, val inode: Long)

// Supply fstat identities only for simultaneously opened regular files from trusted local providers.
fun identityRelation(
    first: InventoryEntry, second: InventoryEntry,
    firstFile: BackingFile? = null, secondFile: BackingFile? = null,
): IdentityRelation = when {
    first.id == second.id -> IdentityRelation.SAME
    first.canonicalKey != null && first.canonicalKey == second.canonicalKey -> IdentityRelation.SAME
    firstFile == null || secondFile == null -> IdentityRelation.UNKNOWN
    firstFile == secondFile -> IdentityRelation.SAME
    // FUSE and the backing filesystem can expose the same object on different devices.
    firstFile.device != secondFile.device || firstFile.inode <= 0 || secondFile.inode <= 0 -> IdentityRelation.UNKNOWN
    else -> IdentityRelation.INDEPENDENT
}

/** A child id can disappear between enumeration and its metadata query. Keep other siblings. */
fun walkDocuments(
    root: ObjectId,
    checkCancelled: () -> Unit,
    readEntry: (ObjectId, List<ObjectId>) -> InventoryEntry?,
    listChildren: (ObjectId, (ObjectId) -> Unit) -> Unit,
    onEntry: (InventoryEntry) -> Unit,
) {
    val visitedDirectories = HashSet<ObjectId>()
    val pending = ArrayDeque<Pair<ObjectId, List<ObjectId>>>()
    fun visit(id: ObjectId, ancestors: List<ObjectId>) {
        checkCancelled()
        val entry = readEntry(id, ancestors) ?: return
        if (entry.isDirectory && !visitedDirectories.add(id)) return
        onEntry(entry)
        if (entry.isDirectory) pending.addLast(id to (ancestors + id))
    }
    visit(root, emptyList())
    while (pending.isNotEmpty()) {
        checkCancelled()
        val (directory, ancestors) = pending.removeLast()
        listChildren(directory) { visit(it, ancestors) }
    }
}
