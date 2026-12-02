package ru.safeclean.storage

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.storage.StorageManager
import ru.safeclean.core.StorageCapacity
import java.io.IOException

internal fun readInternalVolume(context: Context): StorageCapacity {
    val stats = context.getSystemService(StorageStatsManager::class.java)
    val volume = StorageManager.UUID_DEFAULT
    val total = stats.getTotalBytes(volume)
    val free = stats.getFreeBytes(volume)
    if (total <= 0 || free !in 0..total) throw IOException("Invalid volume measurements")
    return StorageCapacity(total, free)
}
