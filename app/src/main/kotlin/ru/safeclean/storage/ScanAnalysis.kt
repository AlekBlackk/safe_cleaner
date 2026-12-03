package ru.safeclean.storage

import android.content.Context
import android.os.CancellationSignal
import android.os.OperationCanceledException
import ru.safeclean.core.*
import ru.safeclean.persistence.ScanPolicy

enum class ScanPhase { LISTING, ANALYSIS, APPLICATIONS }

data class ScanReport(val inventory: InventoryResult, val analysis: AnalysisResult?, val apps: AppsReport?)

/** Both foreground and scheduled callers run this read-only pipeline on an IO dispatcher. */
class ScanAnalysis(context: Context) {
    private val app = context.applicationContext

    fun run(
        scopes: List<AccessScope>, signal: CancellationSignal,
        includeApps: Boolean = true, onPhase: (ScanPhase) -> Unit = {}, onProgress: (Int) -> Unit = {},
    ): ScanReport {
        val cache = LocalPreviews(app).scope
        // Prefer the reversible MediaStore route for locally indexed files seen through both providers.
        onPhase(ScanPhase.LISTING)
        val inventory = InventoryScanner(app).scan(scopes.sortedBy { it.kind != SourceKind.MEDIA_STORE } + cache,
            signal, onProgress)
        if (inventory.cancelled) return ScanReport(inventory, null, null)
        val skips = inventory.skips.toMutableList()
        return try {
            onPhase(ScanPhase.ANALYSIS)
            if (!ApkInspector(app).reclaimScratch())
                skips += InventorySkip(cache, cache.uri, SkipReason.READ_FAILURE)
            val policy = ScanPolicy(app)
            val rules = policy.rules()
            val now = System.currentTimeMillis()
            val reader = AndroidAnalysisReader(app, signal, skips,
                requireOriginalMedia = SourceSelection(app).originalMediaAccess())
            val analysis = FileAnalyzer(reader).analyze(
                inventory, policy.exclusions(), rules, now, signal::throwIfCanceled)
            val withSnapshots = analysis.copy(findings = analysis.findings.map { finding ->
                if (finding.category in manualCleanupCategories && finding.level != SafetyLevel.PROTECTED &&
                    finding.entry.id.kind != SourceKind.SAF)
                    finding.copy(cleanupSnapshot = reader.contentSnapshot(finding.entry))
                else finding
            })
            val apps = if (includeApps) {
                onPhase(ScanPhase.APPLICATIONS)
                ApplicationUsage(app).read(signal, rules.oldDays, now)
            } else null
            signal.throwIfCanceled()
            ScanReport(inventory.copy(skips = skips.distinct()), withSnapshots, apps)
        } catch (cancelled: OperationCanceledException) {
            if (!signal.isCanceled) throw cancelled
            ScanReport(inventory.copy(cancelled = true, skips = skips.distinct()), null, null)
        }
    }
}
