package ru.safeclean.storage

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import ru.safeclean.core.*
import java.io.File
import java.io.IOException

/** Adapter for a single analysis pass. A digest is tied to the descriptor's stable stat snapshot. */
class AndroidAnalysisReader(
    private val app: Context, private val signal: CancellationSignal,
    private val skips: MutableList<InventorySkip> = mutableListOf(),
) : AnalysisReader {
    private data class Stamp(val file: BackingFile, val size: Long, val modified: Long, val changed: Long)
    private val hashed = mutableMapOf<ObjectId, Stamp>()
    private val trustedAuthorities = mutableMapOf<String, Boolean>()
    private val knownOwners = mutableMapOf<String, Boolean>()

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

    private fun trusted(entry: InventoryEntry): Boolean {
        val uri = Uri.parse(entry.id.uri)
        val authority = uri.authority ?: return false
        if (uri.scheme != "content" || authority !in setOf(MediaStore.AUTHORITY, "com.android.externalstorage.documents")) return false
        return trustedAuthorities.getOrPut(authority) {
            val info = app.packageManager.resolveContentProvider(authority, 0)?.applicationInfo
            info != null && info.flags and ApplicationInfo.FLAG_SYSTEM != 0
        }
    }

    private fun open(entry: InventoryEntry): ParcelFileDescriptor =
        app.contentResolver.openFileDescriptor(Uri.parse(entry.id.uri), "r", signal)
            ?: throw IOException("Missing descriptor")

    private fun stamp(fd: ParcelFileDescriptor): Stamp? {
        val stat = Os.fstat(fd.fileDescriptor)
        if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_ino <= 0) return null
        return Stamp(BackingFile(stat.st_dev, stat.st_ino), stat.st_size, stat.st_mtime, stat.st_ctime)
    }

    override fun digest(entry: InventoryEntry): String? = read(entry) {
        if (!trusted(entry)) return@read null
        open(entry).use { fd ->
            val before = stamp(fd) ?: return@use null
            if (before.size != entry.sizeBytes) return@use null
            val hash = ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use {
                streamSha256(it, before.size, signal::throwIfCanceled)
            }
            if (hash == null || before != stamp(fd)) return@use null
            hashed[entry.id] = before
            hash
        }
    }

    override fun independentPair(candidate: InventoryEntry, keeper: InventoryEntry): FilePair? = read(candidate) {
        if (!trusted(candidate) || !trusted(keeper)) return@read null
        open(candidate).use { first ->
            open(keeper).use second@{ second ->
                val a = stamp(first) ?: return@second null
                val b = stamp(second) ?: return@second null
                if (hashed[candidate.id] != a || hashed[keeper.id] != b ||
                    identityRelation(candidate, keeper, a.file, b.file) != IdentityRelation.INDEPENDENT) return@second null
                FilePair(a.file, b.file)
            }
        }
    }

    override fun image(entry: InventoryEntry): ImageSignature? {
        val bitmap = thumbnail(entry, 96) ?: return null
        return try {
            val reduced = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
            try { signature(reduced) } finally { if (reduced !== bitmap) reduced.recycle() }
        } finally { bitmap.recycle() }
    }

    fun thumbnail(entry: InventoryEntry, maxSide: Int): Bitmap? = read(entry) {
        require(maxSide in 16..1024)
        open(entry).use { fd ->
            if (stamp(fd) == null) return@use null
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, options)
            if (options.outWidth !in 1..100_000 || options.outHeight !in 1..100_000) return@use null
            options.inSampleSize = 1
            while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > maxSide)
                options.inSampleSize *= 2
            options.inJustDecodeBounds = false
            signal.throwIfCanceled()
            BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, options)
        }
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
        if (!trusted(entry)) return@read false
        open(entry).use { fd ->
            if (stamp(fd) == null) return@use false
            // Some Android releases require a .apk suffix. Only use the resolved path if it names this very descriptor.
            val link = "/proc/self/fd/${fd.fd}"
            val path = File(Os.readlink(link))
            val source = if (path.isAbsolute && path.name.endsWith(".apk", true)) {
                val actual = runCatching { Os.stat(path.path) }.getOrNull()
                val opened = Os.fstat(fd.fileDescriptor)
                if (actual?.st_dev == opened.st_dev && actual.st_ino == opened.st_ino) path.path else link
            } else link
            app.packageManager.getPackageArchiveInfo(source, 0)?.packageName?.isNotEmpty() == true
        }
    } ?: false

    private fun <T> read(entry: InventoryEntry, block: () -> T): T? {
        signal.throwIfCanceled()
        return readInventoryPart(entry.scope, entry.id.uri, skips, signal::throwIfCanceled) {
            try { block() } catch (error: ErrnoException) { throw IOException(error) }
        }
    }
}
