package ru.safeclean.storage

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import ru.safeclean.core.AccessScope
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.SourceKind

class SourceSelection(private val context: Context) {
    private val prefs = context.getSharedPreferences("scan_sources", Context.MODE_PRIVATE)
    val trees: Set<String> get() = prefs.getStringSet("trees", emptySet()).orEmpty().toSet()
    fun unavailableTrees(): Set<String> {
        val granted = context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }
            .mapTo(mutableSetOf()) { it.uri.toString() }
        return trees - granted
    }

    var mediaEnabled: Boolean
        get() = prefs.getBoolean("media", false)
        set(value) { prefs.edit().putBoolean("media", value).apply() }

    val mediaConfigured: Boolean get() = prefs.contains("media")

    fun addTree(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs.edit().putStringSet("trees", trees + uri.toString()).apply()
    }

    fun removeTree(value: String) {
        prefs.edit().putStringSet("trees", trees - value).apply()
        try {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(value), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Access may already have been revoked outside the app.
        }
    }

    private val sharedStorage = SharedStorage(context)
    fun fullStorageAccess() = sharedStorage.hasAccess()
    var storageAccessOffered: Boolean
        get() = prefs.getBoolean("storage_access_offered", false)
        set(value) { prefs.edit().putBoolean("storage_access_offered", value).apply() }

    fun scopes(includeShared: Boolean = false): List<AccessScope> = buildList {
        val shared = if (includeShared) sharedStorage.scopes() else emptyList()
        addAll(shared)
        for (tree in trees.sorted()) add(AccessScope(SourceKind.SAF, tree))
        // Legacy media rows lack the volume and relative path needed to match a direct observation.
        if (mediaEnabled && (shared.isEmpty() || Build.VERSION.SDK_INT >= 29)) {
            val selectedVisuals = Build.VERSION.SDK_INT >= 34 &&
                context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
            for (collection in listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)) {
                val permission = mediaReadPermission(collection)
                if (shared.isEmpty() || context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED ||
                    selectedVisuals && permission != Manifest.permission.READ_MEDIA_AUDIO)
                    add(AccessScope(SourceKind.MEDIA_STORE, collection.toString()))
            }
        }
    }

    fun fullMediaAccess() = mediaPermissions().filterNot {
        it == "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
    }.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun hasFullMediaPermission(entry: InventoryEntry): Boolean =
        mediaPermissions(entry).firstOrNull()?.let { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } == true

    internal fun backgroundSources(): BackgroundSources {
        val selected = scopes()
        val unavailable = unavailableTrees()
        val mediaPermissions = if (selected.any { it.kind == SourceKind.MEDIA_STORE })
            mediaPermissions().filter { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }.toSet()
            else emptySet()
        val selectedVisuals = Build.VERSION.SDK_INT >= 34 &&
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED in mediaPermissions
        val readable = selected.filter { scope ->
            when (scope.kind) {
                SourceKind.SAF -> scope.uri !in unavailable
                SourceKind.MEDIA_STORE -> {
                    val permission = mediaReadPermission(Uri.parse(scope.uri))
                    permission in mediaPermissions || selectedVisuals &&
                        permission != Manifest.permission.READ_MEDIA_AUDIO
                }
                SourceKind.PREVIEW_CACHE, SourceKind.SHARED_STORAGE -> false
            }
        }
        return BackgroundSources(selected, readable, mediaPermissions, originalMediaAccess())
    }

    fun originalMediaAccess(): Boolean = Build.VERSION.SDK_INT >= 29 &&
        context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED

    companion object {
        fun treeLabel(uri: String): String = DocumentsContract.getTreeDocumentId(Uri.parse(uri))
        fun mediaPermissions(entry: InventoryEntry): Array<String> {
            val collection = when {
                entry.id.kind == SourceKind.MEDIA_STORE -> Uri.parse(entry.scope.uri)
                entry.mimeType?.startsWith("image/") == true -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                entry.mimeType?.startsWith("video/") == true -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                entry.mimeType?.startsWith("audio/") == true || entry.mimeType == "application/ogg" ->
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                else -> return emptyArray()
            }
            val permission = mediaReadPermission(collection)
            return if (Build.VERSION.SDK_INT >= 34 && permission != Manifest.permission.READ_MEDIA_AUDIO)
                arrayOf(permission, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            else arrayOf(permission)
        }

        fun mediaPermissions(): Array<String> = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }
}

internal data class BackgroundSources(
    val selected: List<AccessScope>,
    val readable: List<AccessScope>,
    val mediaPermissions: Set<String>,
    val originalMediaAccess: Boolean,
)
