package ru.safeclean.storage

import android.content.Context
import android.os.CancellationSignal
import android.os.OperationCanceledException
import ru.safeclean.core.*
import ru.safeclean.persistence.ScanPolicy

data class ScanReport(val inventory: InventoryResult, val analysis: AnalysisResult?, val apps: AppsReport?)

/** Both foreground and scheduled callers run this read-only pipeline on an IO dispatcher. */
class ScanAnalysis(context: Context) {
    private val app = context.applicationContext

    fun run(
        scopes: List<AccessScope>, signal: CancellationSignal,
        includeApps: Boolean = true, onProgress: (Int) -> Unit = {},
    ): ScanReport {
        val cache = LocalPreviews(app).scope
        val inventory = InventoryScanner(app).scan(scopes + cache, signal, onProgress)
        if (inventory.cancelled) return ScanReport(inventory, null, null)
        val skips = inventory.skips.toMutableList()
        return try {
            if (!ApkInspector(app).reclaimScratch())
                skips += InventorySkip(cache, cache.uri, SkipReason.READ_FAILURE)
            val policy = ScanPolicy(app)
            val rules = policy.rules()
            val now = System.currentTimeMillis()
            val analysis = FileAnalyzer(AndroidAnalysisReader(app, signal, skips)).analyze(
                inventory, policy.exclusions(), rules, now, signal::throwIfCanceled)
            val apps = if (includeApps) ApplicationUsage(app).read(signal, rules.oldDays, now) else null
            signal.throwIfCanceled()
            ScanReport(inventory.copy(skips = skips.distinct()), analysis, apps)
        } catch (cancelled: OperationCanceledException) {
            if (!signal.isCanceled) throw cancelled
            ScanReport(inventory.copy(cancelled = true, skips = skips.distinct()), null, null)
        }
    }
}
