package ru.safeclean.storage

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import ru.safeclean.core.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import java.util.zip.ZipException

/** Adapter for a single analysis pass. A digest is tied to the descriptor's stable stat snapshot. */
class AndroidAnalysisReader(
    private val app: Context, private val signal: CancellationSignal,
    private val skips: MutableList<InventorySkip> = mutableListOf(),
    private val requireOriginalMedia: Boolean = false,
    private val inspectApks: Boolean = true,
    private val acceptOriginalMediaFormat: Boolean = false,
) : AnalysisReader {
    private val trustedAuthorities = mutableMapOf<String, Boolean>()
    private val knownOwners = mutableMapOf<String, Boolean>()
    private val sharedStorage by lazy { SharedStorage(app) }
    private val apkInspector by lazy { ApkInspector(app) }
    private val deletionApkInspector by lazy { ApkInspector(app) }

    override fun removedOwner(packageName: String): Boolean = knownOwners.getOrPut(packageName) {
        try {
            // Archived packages remain restorable. On API 35+ require positive evidence excluding archive state.
            if (Build.VERSION.SDK_INT >= 35 && app.packageManager.getArchivedPackage(packageName) != null)
                return@getOrPut false
            val info = app.packageManager.getApplicationInfo(packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES)
            info.flags and ApplicationInfo.FLAG_INSTALLED == 0
        } catch (_: PackageManager.NameNotFoundException) {
            false // Package visibility restrictions are indistinguishable from absence.
        } catch (_: SecurityException) { false }
    }

    internal fun trusted(entry: InventoryEntry): Boolean {
        if (entry.id.kind == SourceKind.SHARED_STORAGE) return true
        val uri = Uri.parse(entry.id.uri)
        val authority = uri.authority ?: return false
        if (uri.scheme != "content" || authority !in setOf(MediaStore.AUTHORITY, "com.android.externalstorage.documents")) return false
        return trustedAuthorities.getOrPut(authority) {
            val info = app.packageManager.resolveContentProvider(authority, 0)?.applicationInfo
            info != null && info.flags and ApplicationInfo.FLAG_SYSTEM != 0
        }
    }

    private fun open(entry: InventoryEntry): ParcelFileDescriptor =
        if (entry.id.kind == SourceKind.PREVIEW_CACHE) {
            val file = LocalPreviews(app).resolve(entry.id) ?: throw IOException("Missing preview")
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } else if (entry.id.kind == SourceKind.SHARED_STORAGE) {
            sharedStorage.open(entry)
        } else {
            val uri = Uri.parse(entry.id.uri)
            val media = entry.id.kind == SourceKind.MEDIA_STORE
            val openedUri = if (requireOriginalMedia && media && Build.VERSION.SDK_INT >= 29)
                MediaStore.setRequireOriginal(uri) else uri
            if ((requireOriginalMedia || acceptOriginalMediaFormat) && media && Build.VERSION.SDK_INT >= 31) {
                // Request the original up front. Converting a descriptor afterwards can fail for
                // already-original photos or audio because those formats are never transcoded.
                val options = Bundle().apply { putBoolean(MediaStore.EXTRA_ACCEPT_ORIGINAL_MEDIA_FORMAT, true) }
                val asset = app.contentResolver.openTypedAssetFileDescriptor(openedUri, "*/*", options, signal)
                    ?: throw IOException("Missing original descriptor")
                asset.use {
                    if (it.startOffset != 0L || (it.declaredLength >= 0L && it.declaredLength != entry.sizeBytes))
                        throw IOException("Expected a complete file")
                    ParcelFileDescriptor.dup(it.fileDescriptor)
                }
            } else app.contentResolver.openFileDescriptor(openedUri, "r", signal)
                ?: throw IOException("Missing descriptor")
        }

    private fun stamp(fd: ParcelFileDescriptor): FileStamp? {
        val stat = Os.fstat(fd.fileDescriptor)
        if (Build.VERSION.SDK_INT >= 27) return stat.regularStamp()
        if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_ino <= 0) return null
        val identity = BackingFile(stat.st_dev, stat.st_ino)
        // API 26 exposes seconds in StructStat. The Unix attributes retain subsecond precision.
        val times = try {
            Files.readAttributes(File("/proc/self/fd/${fd.fd}").toPath(), "unix:lastModifiedTime,ctime")
        } catch (_: UnsupportedOperationException) { return null }
        val modified = times["lastModifiedTime"] as? FileTime ?: return null
        val changed = times["ctime"] as? FileTime ?: return null
        return FileStamp(identity, stat.st_size, modified.to(TimeUnit.NANOSECONDS), changed.to(TimeUnit.NANOSECONDS))
    }

    private inner class OpenFile(private val fd: ParcelFileDescriptor) : OpenRegularFile {
        override fun snapshot() = stamp(fd)
        override fun sha256(expectedSize: Long) =
            ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use {
                streamSha256(it, expectedSize, signal::throwIfCanceled)
            }
    }

    override fun digest(entry: InventoryEntry): String? = contentSnapshot(entry)?.sha256

    private fun canReadOriginal(entry: InventoryEntry): Boolean =
        entry.id.kind != SourceKind.MEDIA_STORE || Build.VERSION.SDK_INT < 29 || requireOriginalMedia

    internal fun contentSnapshot(entry: InventoryEntry, validateDeletionFormat: Boolean = false): ContentSnapshot? = read(entry) {
        if (!canReadOriginal(entry)) return@read null
        if (entry.id.kind != SourceKind.PREVIEW_CACHE && !trusted(entry)) return@read null
        open(entry).use { fd ->
            val before = stamp(fd) ?: return@use null
            if (before.size != entry.sizeBytes) return@use null
            // Validate archive metadata on the same descriptor used to compute the content snapshot.
            if (validateDeletionFormat && entry.name.endsWith(".zip", true)) {
                try {
                    ZipFile("/proc/self/fd/${fd.fd}").close()
                } catch (_: ZipException) {
                    return@use null
                }
            }
            val hash = OpenFile(fd).sha256(before.size)
            if (hash == null || before != stamp(fd)) return@use null
            if (validateDeletionFormat && entry.name.endsWith(".apk", true)) {
                // The inspector reads from offset zero. The duplicated hashing descriptor shares its offset.
                Os.lseek(fd.fileDescriptor, 0, OsConstants.SEEK_SET)
                if (!deletionApkInspector.inspect(fd, before.size, signal) || before != stamp(fd)) return@use null
            }
            ContentSnapshot(before, hash)
        }
    }

    override fun independentPair(candidate: InventoryEntry, keeper: InventoryEntry, expectedSha: String): FilePair? = read(candidate) {
        if (!canReadOriginal(candidate) || !canReadOriginal(keeper)) return@read null
        if (!trusted(candidate) || !trusted(keeper)) return@read null
        open(candidate).use { first ->
            open(keeper).use { second ->
                confirmOpenCopies(candidate, keeper, expectedSha, OpenFile(first), OpenFile(second))
            }
        }
    }

    internal fun currentStamp(entry: InventoryEntry): FileStamp? =
        read(entry) {
            if (entry.id.kind == SourceKind.PREVIEW_CACHE || trusted(entry)) open(entry).use(::stamp) else null
        }

    internal fun sameCurrentFile(entry: InventoryEntry, expected: FileStamp): Boolean =
        currentStamp(entry) == expected

    internal fun <T> withCurrentMediaFile(
        entry: InventoryEntry, expected: FileStamp, block: (ParcelFileDescriptor, Long) -> T,
    ): T? {
        require(entry.id.kind == SourceKind.MEDIA_STORE)
        val fd = read(entry) { if (trusted(entry)) open(entry) else null } ?: return null
        return fd.use {
            val before = read(entry) { Os.fstat(fd.fileDescriptor) } ?: return@use null
            if (before.regularStamp() != expected) return@use null
            block(fd, before.st_nlink)
        }
    }

    override fun image(entry: InventoryEntry): ImageSignature? {
        val bitmap = thumbnail(entry, 96) ?: return null
        return try {
            val reduced = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
            try { signature(reduced) } finally { if (reduced !== bitmap) reduced.recycle() }
        } finally { bitmap.recycle() }
    }

    fun preview(entry: InventoryEntry, maxSide: Int, saveStill: Boolean): Bitmap? = read(entry) {
        open(entry).use { fd ->
            val current = stamp(fd) ?: return@use null
            if (entry.mimeType?.startsWith("video/") == true) return@use decodeVideoFrame(fd, maxSide)
            if (saveStill && entry.id.kind != SourceKind.PREVIEW_CACHE)
                LocalPreviews(app).preview(entry, current) { decodeThumbnail(fd, maxSide, 24_000_000L) }
            else decodeThumbnail(fd, maxSide, 24_000_000L)
        }
    }

    private fun decodeVideoFrame(fd: ParcelFileDescriptor, maxSide: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < 27) return null
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(fd.fileDescriptor)
            val width = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
            val height = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
            // Some Android implementations decode the full frame before scaling the preview.
            if (width !in 1..4_096 || height !in 1..4_096 || width.toLong() * height > 8_500_000L) return null
            val scale = minOf(1.0, maxSide.toDouble() / maxOf(width, height))
            signal.throwIfCanceled()
            return metadata.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
        } finally {
            metadata.release()
        }
    }

    private fun thumbnail(entry: InventoryEntry, maxSide: Int): Bitmap? = read(entry) {
        open(entry).use { fd ->
            if (stamp(fd) == null) return@use null
            decodeThumbnail(fd, maxSide)
        }
    }

    private fun decodeThumbnail(fd: ParcelFileDescriptor, maxSide: Int, maxPixels: Long = Long.MAX_VALUE): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, options)
        if (options.outWidth !in 1..100_000 || options.outHeight !in 1..100_000) return null
        if (options.outWidth.toLong() * options.outHeight > maxPixels) return null
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > maxSide)
            options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        signal.throwIfCanceled()
        return BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, options)
    }

    private fun signature(bitmap: Bitmap): ImageSignature {
        val pixels = IntArray(72)
        bitmap.getPixels(pixels, 0, 9, 0, 0, 9, 8)
        var bits = 0L
        var red = 0
        var green = 0
        var blue = 0
        var previous = 0
        for ((i, pixel) in pixels.withIndex()) {
            val r = pixel ushr 16 and 255
            val g = pixel ushr 8 and 255
            val b = pixel and 255
            red += r
            green += g
            blue += b
            val luminance = r * 299 + g * 587 + b * 114
            if (i % 9 != 0) bits = (bits shl 1) or if (previous > luminance) 1L else 0L
            previous = luminance
        }
        return ImageSignature(bits, red / 72, green / 72, blue / 72)
    }

    override fun validApk(entry: InventoryEntry): Boolean = read(entry) {
        if (!inspectApks || !trusted(entry)) return@read false
        open(entry).use { fd ->
            val before = stamp(fd) ?: return@use false
            before.size == entry.sizeBytes && apkInspector.inspect(fd, before.size, signal) && before == stamp(fd)
        }
    } ?: false

    private fun <T> read(entry: InventoryEntry, block: () -> T): T? {
        signal.throwIfCanceled()
        return readInventoryPart(entry.scope, entry.id.uri, skips, signal::throwIfCanceled) {
            try { block() } catch (error: ErrnoException) { throw IOException(error) }
        }
    }
}
