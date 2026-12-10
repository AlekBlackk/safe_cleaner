package ru.safeclean.storage

import android.content.ContentUris
import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document as Doc
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as Media
import ru.safeclean.core.*
import java.io.IOException
import java.util.Locale

class InventoryScanner(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver

    internal fun currentDocument(entry: InventoryEntry): InventoryEntry? {
        val skips = mutableListOf<InventorySkip>()
        val current = Reader(entry.scope, CancellationSignal(), skips)
            .document(entry.id, entry.ancestors)
        return current.takeIf { skips.isEmpty() }
    }

    /** Call on an IO thread. A cancelled read still returns the already observed entries. */
    fun scan(
        scopes: List<AccessScope>,
        signal: CancellationSignal,
        onProgress: (Int) -> Unit = {},
    ): InventoryResult {
        val entries = mutableListOf<InventoryEntry>()
        val skips = mutableListOf<InventorySkip>()
        val observed = HashSet<String>()
        val collect: (InventoryEntry) -> Unit = {
            entries.add(it)
            if (observed.add(it.observationKey) && (observed.size == 1 || observed.size % 32 == 0))
                onProgress(observed.size)
        }
        try {
            for (scope in scopes.distinct()) {
                signal.throwIfCanceled()
                val reader = Reader(scope, signal, skips)
                when (scope.kind) {
                    SourceKind.SHARED_STORAGE -> SharedStorage(app).scan(scope, signal, skips, collect)
                    SourceKind.SAF -> reader.documents(collect)
                    SourceKind.MEDIA_STORE -> reader.media(collect)
                    SourceKind.PREVIEW_CACHE -> readInventoryPart(scope, scope.uri, skips, signal::throwIfCanceled) {
                        LocalPreviews(app).scan(signal, collect)
                    }
                }
            }
        } catch (cancelled: OperationCanceledException) {
            if (!signal.isCanceled) throw cancelled
        }
        onProgress(observed.size)
        return InventoryResult(entries, skips, signal.isCanceled)
    }

    private inner class Reader(
        val scope: AccessScope, val signal: CancellationSignal, val skips: MutableList<InventorySkip>,
    ) {
        fun documents(collect: (InventoryEntry) -> Unit) {
            val tree = Uri.parse(scope.uri)
            read(tree) {
                val root = documentId(tree, DocumentsContract.getTreeDocumentId(tree))
                walkDocuments(root, signal::throwIfCanceled, { id, ancestors ->
                    document(id, ancestors)?.takeUnless(::isSafeCleanTrashEntry)
                }, { parent, emit ->
                    val uri = Uri.parse(parent.uri)
                    read(uri) {
                        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(uri))
                        query(children, arrayOf(Doc.COLUMN_DOCUMENT_ID)) { rows ->
                            while (rows.moveToNext()) {
                                signal.throwIfCanceled()
                                emit(documentId(tree, rows.getString(0)))
                            }
                            if (rows.incomplete())
                                skips += InventorySkip(scope, parent.uri, SkipReason.INCOMPLETE)
                        }
                    }
                }, collect)
            }
        }

        fun document(id: ObjectId, ancestors: List<ObjectId>): InventoryEntry? {
            val uri = Uri.parse(id.uri)
            return read(uri) {
                query(uri, documentColumns) { row ->
                    val incomplete = row.incomplete()
                    val hasRow = row.moveToFirst()
                    documentMetadataSkip(incomplete, hasRow)?.let {
                        skips += InventorySkip(scope, id.uri, it)
                    }
                    if (!hasRow) return@query null
                    val rawId = row.getString(0)
                    if (rawId != DocumentsContract.getDocumentId(uri)) throw IOException("Document ID changed")
                    val local = if (uri.authority == EXTERNAL_DOCUMENTS && ':' in rawId) rawId else null
                    val mime = row.text(2)
                    InventoryEntry(id, scope, ancestors, row.text(1) ?: rawId, mime,
                        row.number(3), row.number(4), mime == Doc.MIME_TYPE_DIR,
                        local?.substringAfter(':')?.substringBeforeLast('/', ""),
                        row.number(5)?.toInt(), local?.let(::localKey)
                            ?: DocumentsContract.buildDocumentUri(uri.authority, rawId).toString())
                }
            }
        }

        private fun documentId(tree: Uri, rawId: String) = ObjectId(
            SourceKind.SAF, DocumentsContract.buildDocumentUriUsingTree(tree, rawId).toString(),
        )

        fun media(collect: (InventoryEntry) -> Unit) {
            val collection = Uri.parse(scope.uri)
            val permission = mediaReadPermission(collection)
            val limited = app.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
            // Some providers expose device sounds even after the audio permission was denied.
            if (limited && "audio" in collection.pathSegments) {
                skips += InventorySkip(scope, scope.uri, SkipReason.ACCESS_DENIED)
                return
            }
            val columns = mutableListOf(Media._ID, Media.DISPLAY_NAME, Media.MIME_TYPE, Media.SIZE, Media.DATE_MODIFIED)
            if (Build.VERSION.SDK_INT >= 29) columns.addAll(listOf(Media.VOLUME_NAME, Media.RELATIVE_PATH))
            val versions = if (Build.VERSION.SDK_INT >= 30) {
                columns.addAll(listOf(Media.OWNER_PACKAGE_NAME, Media.GENERATION_ADDED, Media.GENERATION_MODIFIED))
                read(collection) {
                    MediaStore.getExternalVolumeNames(app).associateWith { MediaStore.getVersion(app, it) }
                }.orEmpty()
            } else emptyMap()
            read(collection) {
                query(collection, columns.toTypedArray()) { rows ->
                    while (rows.moveToNext()) {
                        signal.throwIfCanceled()
                        val id = rows.getLong(0)
                        val name = rows.text(1)
                        val volume = if (Build.VERSION.SDK_INT >= 29) rows.text(5) else null
                        val path = if (Build.VERSION.SDK_INT >= 29) rows.text(6) else null
                        if (isSafeCleanTrashRelativePath(path)) continue
                        val specific = if (volume == null) collection else collection.buildUpon()
                            .path("/" + (listOf(volume) + collection.pathSegments.drop(1)).joinToString("/")).build()
                        val uri = ContentUris.withAppendedId(specific, id)
                        val disk = if (volume == "external_primary") "primary" else volume
                        val key = if (disk != null && path != null && name != null)
                            localKey(disk + ":" + path.trimEnd('/').let { if (it.isEmpty()) name else "$it/$name" })
                        else null
                        val generation = if (Build.VERSION.SDK_INT >= 30) volume?.let(versions::get)?.let { version ->
                            val added = rows.number(8)
                            val modified = rows.number(9)
                            if (added != null && added > 0 && modified != null && modified > 0)
                                MediaGeneration(version, added, modified)
                            else null
                        } else null
                        collect(InventoryEntry(ObjectId(SourceKind.MEDIA_STORE, uri.toString()), scope,
                            emptyList(), name ?: id.toString(), rows.text(2), rows.number(3),
                            rows.number(4)?.times(1000), false, path, null, key,
                            if (Build.VERSION.SDK_INT >= 30) rows.text(7) else null,
                            observedMediaGeneration = generation))
                    }
                    if (limited) skips += InventorySkip(scope, scope.uri, SkipReason.ACCESS_DENIED)
                }
            }
        }

        private fun <T> query(uri: Uri, columns: Array<String>, consume: (Cursor) -> T): T {
            val cursor = resolver.query(uri, columns, null, null, null, signal)
                ?: throw IOException("Provider returned no cursor")
            return cursor.use(consume)
        }

        private fun <T> read(uri: Uri, block: () -> T): T? =
            readInventoryPart(scope, uri.toString(), skips, signal::throwIfCanceled, block)
    }

    private companion object {
        const val EXTERNAL_DOCUMENTS = "com.android.externalstorage.documents"
        val documentColumns = arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_DISPLAY_NAME, Doc.COLUMN_MIME_TYPE,
            Doc.COLUMN_SIZE, Doc.COLUMN_LAST_MODIFIED, Doc.COLUMN_FLAGS)
        fun localKey(path: String) = "local:" + path.substringBefore(':').lowercase(Locale.ROOT) + ":" + path.substringAfter(':')
        fun Cursor.text(index: Int): String? = if (isNull(index)) null else getString(index)
        fun Cursor.incomplete() = extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
            extras.getString(DocumentsContract.EXTRA_ERROR) != null
        fun Cursor.number(index: Int): Long? = if (isNull(index)) null else getLong(index).takeIf { it >= 0 }
    }
}

internal fun isSafeCleanTrashRelativePath(relativePath: String?): Boolean {
    val first = relativePath?.trimStart('/')?.substringBefore('/') ?: return false
    return first.equals(SAFE_CLEAN_TRASH_DIR, ignoreCase = true)
}

private fun isSafeCleanTrashEntry(entry: InventoryEntry): Boolean {
    val localPath = entry.canonicalKey?.takeIf { it.startsWith("local:") }
        ?.substringAfter("local:")?.substringAfter(':')
    return isSafeCleanTrashRelativePath(localPath ?: entry.relativePath)
}

internal fun mediaReadPermission(collection: Uri): String = when {
    Build.VERSION.SDK_INT < 33 -> Manifest.permission.READ_EXTERNAL_STORAGE
    "images" in collection.pathSegments -> Manifest.permission.READ_MEDIA_IMAGES
    "video" in collection.pathSegments -> Manifest.permission.READ_MEDIA_VIDEO
    else -> Manifest.permission.READ_MEDIA_AUDIO
}
