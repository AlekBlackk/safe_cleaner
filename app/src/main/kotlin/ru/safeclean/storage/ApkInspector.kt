package ru.safeclean.storage

import android.content.Context
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import ru.safeclean.core.copyExactBytes
import java.io.File
import java.io.IOException

/** PackageManager requires a filesystem archive; SAF grants access only to the descriptor. */
internal class ApkInspector(private val app: Context) {
    private var remainingBytes = 256L * MIB

    fun inspect(fd: ParcelFileDescriptor, size: Long, signal: CancellationSignal): Boolean =
        synchronized(lock) {
            signal.throwIfCanceled()
            if (size !in 1..minOf(128L * MIB, remainingBytes)) return@synchronized false
            val directory = File(app.cacheDir, "apk-inspection")
            val path = File(directory, "current.apk")
            // Reclaim any scratch file left by process death before checking the free space.
            removeInspectionFile(path)
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create archive inspection directory")
            if (directory.usableSpace < size + 32L * MIB) return@synchronized false
            remainingBytes -= size
            try {
                val complete = ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { input ->
                    path.outputStream().use { output -> copyExactBytes(input, output, size, signal::throwIfCanceled) }
                }
                signal.throwIfCanceled()
                complete && app.packageManager.getPackageArchiveInfo(path.path, 0)?.packageName?.isNotEmpty() == true
            } finally {
                removeInspectionFile(path)
            }
        }

    private companion object {
        private const val MIB = 1024L * 1024
        private val lock = Any()
        private fun removeInspectionFile(path: File) {
            if (path.exists() && !path.delete()) throw IOException("Cannot release temporary inspection space")
        }
    }
}
