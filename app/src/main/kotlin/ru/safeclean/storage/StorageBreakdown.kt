package ru.safeclean.storage

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.Process
import android.os.storage.StorageManager
import ru.safeclean.core.StorageCapacity
import java.io.IOException

internal data class StorageBreakdown(
    val appsBytes: Long,
    val imageBytes: Long,
    val videoBytes: Long,
    val audioBytes: Long,
    val otherBytes: Long,
    val freeBytes: Long,
)

internal fun buildStorageBreakdown(
    capacity: StorageCapacity,
    appsTotalBytes: Long,
    imageBytes: Long,
    videoBytes: Long,
    audioBytes: Long,
): StorageBreakdown {
    val apps = appsTotalBytes.coerceAtLeast(0L)
    val images = imageBytes.coerceAtLeast(0L)
    val video = videoBytes.coerceAtLeast(0L)
    val audio = audioBytes.coerceAtLeast(0L)
    // Пошаговое вычитание с насыщением в 0 исключает переполнение Long при суммировании категорий.
    val other = capacity.usedBytes.coerceAtLeast(0L)
        .subtractClamped(apps)
        .subtractClamped(images)
        .subtractClamped(video)
        .subtractClamped(audio)
    return StorageBreakdown(
        appsBytes = apps,
        imageBytes = images,
        videoBytes = video,
        audioBytes = audio,
        otherBytes = other,
        freeBytes = capacity.freeBytes.coerceAtLeast(0L),
    )
}

internal fun readStorageBreakdown(
    context: Context,
    capacity: StorageCapacity,
    signal: CancellationSignal,
): StorageBreakdown? {
    signal.throwIfCanceled()
    val stats = context.getSystemService(StorageStatsManager::class.java) ?: return null
    val external = try {
        stats.queryExternalStatsForUser(StorageManager.UUID_DEFAULT, Process.myUserHandle())
    } catch (_: SecurityException) {
        return null
    } catch (_: IOException) {
        return null
    } catch (_: IllegalStateException) {
        return null
    }

    val pm = context.packageManager
    val installedApps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
    } else {
        @Suppress("DEPRECATION")
        pm.getInstalledApplications(0)
    }

    // Учитываем только внутренний том (UUID_DEFAULT) и дедуплицируем по uid,
    // чтобы пакеты с общим sharedUserId и приложения на adoptable SD-карте не искажали разбивку.
    val seenUids = HashSet<Int>()
    var appsTotal = 0L
    for (info in installedApps) {
        signal.throwIfCanceled()
        val uuid = info.storageUuid ?: StorageManager.UUID_DEFAULT
        if (uuid != StorageManager.UUID_DEFAULT) continue
        if (!seenUids.add(info.uid)) continue
        val uidStats = try {
            stats.queryStatsForUid(uuid, info.uid)
        } catch (cancelled: OperationCanceledException) {
            throw cancelled
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        } ?: continue
        appsTotal = appsTotal
            .addSaturated(uidStats.appBytes)
            .addSaturated(uidStats.dataBytes)
    }

    return buildStorageBreakdown(
        capacity = capacity,
        appsTotalBytes = appsTotal,
        imageBytes = external.imageBytes,
        videoBytes = external.videoBytes,
        audioBytes = external.audioBytes,
    )
}

private fun Long.subtractClamped(value: Long): Long = if (value >= this) 0L else this - value

private fun Long.addSaturated(value: Long): Long {
    val positive = value.coerceAtLeast(0L)
    return if (Long.MAX_VALUE - this <= positive) Long.MAX_VALUE else this + positive
}
