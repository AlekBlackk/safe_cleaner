package ru.safeclean.storage

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.os.CancellationSignal
import android.system.Os
import android.system.ErrnoException
import android.system.OsConstants
import ru.safeclean.core.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.SecureDirectoryStream
import java.security.MessageDigest

/** Only this private directory and the preview format emitted by SafeClean belong to the cache rule. */
class LocalPreviews(context: Context) {
    private val directory = File(context.cacheDir.canonicalFile, "safeclean-previews")
    val scope = AccessScope(SourceKind.PREVIEW_CACHE, Uri.fromFile(directory).toString())
    private val previewName = Regex("[0-9a-f]{64}\\.png")

    /** Called when the user requests a preview. Scans only enumerate this reproducible output. */
    internal fun preview(entry: InventoryEntry, current: FileStamp, render: () -> Bitmap?): Bitmap? {
        val key = "${entry.id.kind}|${entry.id.uri}|$current"
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        val target = File(directory, "$name.png")
        synchronized(writeLock) {
            if (entry.sizeBytes != null && entry.modifiedMillis != null && target.isFile)
                BitmapFactory.decodeFile(target.path)?.let { return it }
            val thumbnail = render() ?: return null
            // A full cache partition must not prevent the user from seeing the decoded preview.
            if (!directory.isDirectory && !directory.mkdirs()) return thumbnail
            val atomic = AtomicFile(target)
            val stream = try { atomic.startWrite() } catch (_: IOException) { return thumbnail }
            try {
                if (!thumbnail.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw IOException("Cannot encode preview")
                atomic.finishWrite(stream)
            } catch (_: IOException) {
                atomic.failWrite(stream)
            } catch (failure: Throwable) {
                atomic.failWrite(stream)
                throw failure
            }
            return thumbnail
        }
    }

    private companion object { val writeLock = Any() }

    internal fun deleteCurrent(entry: InventoryEntry, check: () -> Boolean): CleanupOutcome = synchronized(writeLock) {
        val file = resolve(entry.id) ?: return@synchronized CleanupOutcome.CHANGED
        if (file.length() != entry.sizeBytes || file.lastModified() != entry.modifiedMillis || !check())
            return@synchronized CleanupOutcome.CHANGED
        Files.newDirectoryStream(directory.toPath()).use { directoryHandle ->
            val secure = directoryHandle as? SecureDirectoryStream ?: return@synchronized CleanupOutcome.UNAVAILABLE
            try {
                secure.deleteFile(file.toPath().fileName)
            } catch (_: NoSuchFileException) {
                return@synchronized CleanupOutcome.CHANGED
            }
        }
        try {
            Os.lstat(file.path)
            CleanupOutcome.UNCERTAIN
        } catch (failure: ErrnoException) {
            if (failure.errno == OsConstants.ENOENT) CleanupOutcome.SUCCESS else CleanupOutcome.UNCERTAIN
        }
    }

    fun resolve(id: ObjectId): File? {
        if (id.kind != SourceKind.PREVIEW_CACHE) return null
        val path = Uri.parse(id.uri).path ?: return null
        val file = File(path)
        if (file.parentFile != directory || !previewName.matches(file.name) || !file.isFile) return null
        if (file.canonicalFile != file) return null
        val mode = try { Os.lstat(path).st_mode } catch (_: ErrnoException) { return null }
        if (!OsConstants.S_ISREG(mode)) return null
        return file
    }

    fun scan(signal: CancellationSignal, collect: (InventoryEntry) -> Unit) {
        if (!directory.exists()) return
        val children = directory.listFiles() ?: throw java.io.IOException("Cannot list preview cache")
        for (child in children) {
            signal.throwIfCanceled()
            val id = ObjectId(SourceKind.PREVIEW_CACHE, Uri.fromFile(child).toString())
            val file = resolve(id) ?: continue
            collect(InventoryEntry(id, scope, emptyList(), file.name, "image/png", file.length(),
                file.lastModified(), false, null, null, file.path))
        }
    }
}
