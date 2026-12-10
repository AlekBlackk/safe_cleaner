package ru.safeclean.storage

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Process
import android.os.storage.StorageManager
import java.io.IOException

data class AppUsage(
    val packageName: String, val label: String, val sizeBytes: Long?, val cacheBytes: Long?,
    val lastUsedMillis: Long?, val unused: Boolean,
)
data class AppsReport(val usageAccess: Boolean, val apps: List<AppUsage>)

internal enum class AppListFilter { BY_SIZE, BY_CACHE, UNUSED }

internal data class AppsSummary(
    val count: Int,
    val totalSizeBytes: Long,
    val totalCacheBytes: Long,
    val unusedCount: Int,
)

internal fun isUserVisibleApp(
    packageName: String,
    isSystemApp: Boolean,
    launchablePackages: Set<String>,
): Boolean = !isSystemApp || packageName in launchablePackages

internal fun summarizeApps(apps: List<AppUsage>): AppsSummary = AppsSummary(
    count = apps.size,
    totalSizeBytes = apps.sumOf { (it.sizeBytes ?: 0L).coerceAtLeast(0L) },
    totalCacheBytes = apps.sumOf { (it.cacheBytes ?: 0L).coerceAtLeast(0L) },
    unusedCount = apps.count { it.unused },
)

internal fun filterAndSortApps(
    apps: List<AppUsage>,
    filter: AppListFilter,
    query: String,
): List<AppUsage> {
    val normalized = query.trim()
    val filtered = apps.filter { app ->
        val matchesFilter = when (filter) {
            AppListFilter.BY_SIZE -> true
            AppListFilter.BY_CACHE -> (app.cacheBytes ?: 0L) > 0L
            AppListFilter.UNUSED -> app.unused
        }
        matchesFilter && (normalized.isEmpty() || app.label.contains(normalized, ignoreCase = true))
    }
    val comparator = when (filter) {
        AppListFilter.BY_SIZE -> bySizeComparator
        AppListFilter.BY_CACHE -> byCacheComparator
        AppListFilter.UNUSED -> byUnusedComparator
    }
    return filtered.sortedWith(comparator)
}

private val bySizeComparator = compareBy<AppUsage> { it.sizeBytes == null }
    .thenByDescending { it.sizeBytes ?: Long.MIN_VALUE }
    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }

private val byCacheComparator = compareByDescending<AppUsage> { it.cacheBytes ?: Long.MIN_VALUE }
    .thenBy { it.sizeBytes == null }
    .thenByDescending { it.sizeBytes ?: Long.MIN_VALUE }
    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }

private val byUnusedComparator = compareBy<AppUsage> { it.sizeBytes == null }
    .thenByDescending { it.sizeBytes ?: Long.MIN_VALUE }
    .thenBy { it.lastUsedMillis == null }
    .thenBy { it.lastUsedMillis ?: Long.MAX_VALUE }
    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }

internal class ApplicationUsage(private val app: Context) {
    fun hasAccess(): Boolean {
        val ops = app.getSystemService(AppOpsManager::class.java)
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    fun read(signal: CancellationSignal, oldDays: Int, now: Long): AppsReport {
        signal.throwIfCanceled()
        val allowed = hasAccess()
        // Без Usage Access не перебираем установленные пакеты — UI скрывает список приложений.
        if (!allowed) return AppsReport(false, emptyList())

        val lastUse = try {
            app.getSystemService(UsageStatsManager::class.java)
                ?.queryAndAggregateUsageStats(now - 365L * 86_400_000L, now)
                .orEmpty()
                .mapValues { it.value.lastTimeUsed }
        } catch (_: SecurityException) {
            emptyMap()
        }
        signal.throwIfCanceled()

        val stats = app.getSystemService(StorageStatsManager::class.java)
        val pm = app.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchablePackages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }.mapNotNullTo(HashSet()) { it.activityInfo?.packageName }

        val installedApps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }

        val apps = installedApps
            .filter { info ->
                isUserVisibleApp(
                    packageName = info.packageName,
                    isSystemApp = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    launchablePackages = launchablePackages,
                )
            }
            .map { info ->
                signal.throwIfCanceled()
                val sizes = if (stats != null) {
                    try {
                        stats.queryStatsForPackage(
                            info.storageUuid ?: StorageManager.UUID_DEFAULT,
                            info.packageName,
                            Process.myUserHandle(),
                        )
                    } catch (_: PackageManager.NameNotFoundException) {
                        null
                    } catch (_: IOException) {
                        null
                    } catch (_: SecurityException) {
                        null
                    } catch (_: IllegalStateException) {
                        null
                    }
                } else {
                    null
                }
                val used = lastUse[info.packageName]?.takeIf { it in 1..now }
                AppUsage(
                    packageName = info.packageName,
                    label = info.loadLabel(pm).toString(),
                    sizeBytes = sizes?.let { it.appBytes + it.dataBytes },
                    cacheBytes = sizes?.cacheBytes,
                    lastUsedMillis = used,
                    unused = used != null && used < now - oldDays * 86_400_000L,
                )
            }
            .sortedWith(bySizeComparator)
        return AppsReport(true, apps)
    }
}
