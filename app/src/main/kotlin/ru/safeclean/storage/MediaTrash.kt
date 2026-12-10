package ru.safeclean.storage

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as Columns
import org.json.JSONObject
import ru.safeclean.core.InventoryEntry
import java.io.IOException
import java.util.Locale

internal data class MediaRow(
    val version: String, val added: Long, val modified: Long, val trashed: Boolean,
    val name: String, val path: String, val volume: String, val mime: String, val size: Long,
    val modifiedMillis: Long, val expiry: Long?,
) {
    val canonicalKey: String
        get() {
            val disk = if (volume == "external_primary") "primary" else volume.lowercase(Locale.ROOT)
            val directory = path.trim('/')
            return "local:$disk:" + if (directory.isEmpty()) name else "$directory/$name"
        }

    fun matches(entry: InventoryEntry) =
        !trashed && entry.name == name && entry.sizeBytes == size && entry.modifiedMillis == modifiedMillis &&
            entry.mimeType == mime && entry.canonicalKey == canonicalKey && entry.relativePath == path

    fun sameItem(other: MediaRow) = volume == other.volume && version == other.version && added == other.added &&
        name == other.name && path == other.path && mime == other.mime && size == other.size

    fun matchesTrashedJournal(expected: MediaRow) =
        trashed && expected.trashed && sameItem(expected) &&
            modified == expected.modified && modifiedMillis == expected.modifiedMillis
}

internal data class MediaEvidence(val row: MediaRow, val sha: String?) {
    fun encode(): String = JSONObject().apply {
        put("version", row.version)
        put("added", row.added)
        put("modified", row.modified)
        put("trashed", row.trashed)
        put("name", row.name)
        put("path", row.path)
        put("volume", row.volume)
        put("mime", row.mime)
        put("size", row.size)
        put("modifiedMillis", row.modifiedMillis)
        // A selected MediaStore row can be moved without access to unredacted media bytes.
        put("sha", sha ?: JSONObject.NULL)
    }.toString()

    companion object {
        fun decode(value: String): MediaEvidence = JSONObject(value).run {
            MediaEvidence(MediaRow(getString("version"), getLong("added"), getLong("modified"),
                getBoolean("trashed"), getString("name"), getString("path"), getString("volume"),
                getString("mime"), getLong("size"), getLong("modifiedMillis"), null),
                if (get("sha") == JSONObject.NULL) null else getString("sha"))
        }
    }
}

internal class MediaTrash(private val context: Context) {
    private val resolver = context.contentResolver

    fun canTarget(uri: Uri): Boolean {
        val path = uri.pathSegments
        return Build.VERSION.SDK_INT >= 30 && uri.scheme == ContentResolver.SCHEME_CONTENT &&
            uri.authority == MediaStore.AUTHORITY && path.size == 4 &&
            path[0] != MediaStore.VOLUME_EXTERNAL && path[0] != MediaStore.VOLUME_INTERNAL &&
            path[1] in setOf("images", "video", "audio") && path[2] == "media" &&
            (path[3].toLongOrNull() ?: 0) > 0 && uri.query == null && uri.fragment == null
    }

    fun request(uris: List<Uri>): PendingIntent? {
        if (Build.VERSION.SDK_INT < 30) return null
        require(uris.isNotEmpty() && uris.all(::canTarget))
        return MediaStore.createWriteRequest(resolver, uris)
    }

    fun row(uri: Uri): MediaRow? {
        if (Build.VERSION.SDK_INT < 30 || !canTarget(uri)) return null
        val volume = uri.pathSegments.first()
        val version = MediaStore.getVersion(context, volume) ?: return null
        val args = includingTrashed()
        val projection = arrayOf(Columns._ID, Columns.GENERATION_ADDED, Columns.GENERATION_MODIFIED,
            Columns.IS_TRASHED, Columns.IS_PENDING, Columns.DISPLAY_NAME, Columns.RELATIVE_PATH,
            Columns.VOLUME_NAME, Columns.MIME_TYPE, Columns.SIZE, Columns.DATE_MODIFIED, Columns.DATE_EXPIRES)
        val cursor = resolver.query(uri, projection, args, null) ?: throw IOException("Missing media result")
        return cursor.use {
            if (!it.moveToFirst()) return@use null
            if (it.count != 1 || it.getLong(0) != uri.lastPathSegment?.toLongOrNull() ||
                (0..10).any(it::isNull) || it.getInt(4) != 0 || it.getString(7) != volume ||
                it.getLong(1) <= 0 || it.getLong(2) <= 0 || MediaStore.getVersion(context, volume) != version)
                return@use null
            MediaRow(version, it.getLong(1), it.getLong(2), it.getInt(3) != 0, it.getString(5),
                it.getString(6), volume, it.getString(8), it.getLong(9), it.getLong(10) * 1000,
                if (it.isNull(11)) null else it.getLong(11).takeIf { seconds -> seconds > 0 }?.times(1000))
        }
    }

    fun exists(uri: Uri): Boolean? {
        if (Build.VERSION.SDK_INT < 30 || !canTarget(uri)) return null
        val volume = uri.pathSegments.first()
        val version = MediaStore.getVersion(context, volume) ?: return null
        val args = includingTrashed().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        val cursor = resolver.query(uri, arrayOf(Columns._ID), args, null) ?: return null
        val present = cursor.use { it.moveToFirst() }
        return if (MediaStore.getVersion(context, volume) == version) present else null
    }

    fun setTrashed(uri: Uri, before: MediaRow, trashed: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 30 || !canTarget(uri) ||
            MediaStore.getVersion(context, before.volume) != before.version) return false
        val values = ContentValues().apply { put(Columns.IS_TRASHED, if (trashed) 1 else 0) }
        return resolver.update(uri, values, generationGuard(before)) == 1
    }

    fun delete(uri: Uri, before: MediaRow): Boolean {
        if (Build.VERSION.SDK_INT < 30 || !canTarget(uri) || uri.pathSegments.first() != before.volume ||
            MediaStore.getVersion(context, before.volume) != before.version) return false
        if (resolver.delete(uri, generationGuard(before)) != 1) return false
        // Only a successful guarded deletion followed by an empty provider result confirms removal.
        val args = includingTrashed().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        val cursor = resolver.query(uri, arrayOf(Columns._ID), args, null) ?: return false
        return cursor.use { !it.moveToFirst() } &&
            MediaStore.getVersion(context, before.volume) == before.version
    }

    private fun includingTrashed() = Bundle().apply {
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
    }

    private fun generationGuard(before: MediaRow) =
        includingTrashed().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                "${Columns.GENERATION_ADDED} = ? AND ${Columns.GENERATION_MODIFIED} = ? " +
                    "AND ${Columns.IS_TRASHED} = ? AND ${Columns.IS_PENDING} = 0")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(
                before.added.toString(), before.modified.toString(), if (before.trashed) "1" else "0"))
        }

    fun nameAvailable(uri: Uri, row: MediaRow): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val collection = MediaStore.Files.getContentUri(row.volume)
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                "${Columns.RELATIVE_PATH} = ? AND ${Columns.DISPLAY_NAME} = ? AND ${Columns._ID} != ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                arrayOf(row.path, row.name, requireNotNull(uri.lastPathSegment)))
        }
        return resolver.query(collection, arrayOf(Columns._ID), args, null)?.use { !it.moveToFirst() } == true
    }
}
