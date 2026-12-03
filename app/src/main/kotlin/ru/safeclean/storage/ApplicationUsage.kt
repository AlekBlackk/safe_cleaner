package ru.safeclean.storage

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.CancellationSignal
import android.os.Process
import java.io.IOException

data class AppUsage(
    val packageName: String, val label: String, val sizeBytes: Long?, val cacheBytes: Long?,
    val lastUsedMillis: Long?, val unused: Boolean,
)
data class AppsReport(val usageAccess: Boolean, val apps: List<AppUsage>)

internal class ApplicationUsage(private val app: Context) {
    fun hasAccess(): Boolean {
        val ops = app.getSystemService(AppOpsManager::class.java)
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    fun read(signal: CancellationSignal, oldDays: Int, now: Long): AppsReport {
        val allowed = hasAccess()
        val lastUse = if (!allowed) emptyMap() else {
            val manager = app.getSystemService(UsageStatsManager::class.java)
            try {
                manager.queryAndAggregateUsageStats(now - 365L * 86_400_000, now).orEmpty().mapValues { it.value.lastTimeUsed }
            } catch (_: SecurityException) { emptyMap() }
        }
        val stats = app.getSystemService(StorageStatsManager::class.java)
        val pm = app.packageManager
        val apps = pm.getInstalledApplications(0).map { info ->
            signal.throwIfCanceled()
            val sizes = if (allowed || info.uid == Process.myUid()) try {
                stats.queryStatsForPackage(info.storageUuid, info.packageName, Process.myUserHandle())
            } catch (_: PackageManager.NameNotFoundException) { null }
              catch (_: IOException) { null }
              catch (_: SecurityException) { null }
              catch (_: IllegalStateException) { null }
            else null
            val used = lastUse[info.packageName]?.takeIf { it in 1..now }
            AppUsage(info.packageName, info.loadLabel(pm).toString(),
                sizes?.let { it.appBytes + it.dataBytes }, sizes?.cacheBytes, used,
                used != null && used < now - oldDays * 86_400_000L)
        }.sortedWith(compareByDescending<AppUsage> { it.sizeBytes ?: -1L }.thenBy { it.label })
        return AppsReport(allowed, apps)
    }
}
