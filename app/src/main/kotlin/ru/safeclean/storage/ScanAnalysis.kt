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
        background: Boolean = false, onPhase: (ScanPhase) -> Unit = {}, onProgress: (Int) -> Unit = {},
    ): ScanReport {
        val cache = if (background) null else LocalPreviews(app).scope
        val originalMediaAccess = SourceSelection(app).originalMediaAccess()
        // Prefer the reversible MediaStore route only when it can supply the original bytes.
        onPhase(ScanPhase.LISTING)
        val preferred = if (originalMediaAccess) SourceKind.MEDIA_STORE else SourceKind.SAF
        val ordered = scopes.sortedBy { it.kind != preferred }
        val inventory = InventoryScanner(app).scan(ordered + listOfNotNull(cache), signal, onProgress)
        if (inventory.cancelled) return ScanReport(inventory, null, null)
        val skips = inventory.skips.toMutableList()
        return try {
            onPhase(ScanPhase.ANALYSIS)
            if (cache != null && !ApkInspector(app).reclaimScratch())
                skips += InventorySkip(cache, cache.uri, SkipReason.READ_FAILURE)
            val policy = ScanPolicy(app)
            val rules = policy.rules(installDefaults = !background)
            val now = System.currentTimeMillis()
            val reader = AndroidAnalysisReader(app, signal, skips,
                requireOriginalMedia = originalMediaAccess, inspectApks = !background)
            val analysis = FileAnalyzer(reader).analyze(
                inventory, policy.exclusions(), rules, now, signal::throwIfCanceled)
            val withSnapshots = if (background) analysis else analysis.copy(findings = analysis.findings.map { finding ->
                if (finding.category in manualCleanupCategories && finding.level != SafetyLevel.PROTECTED &&
                    finding.entry.id.kind != SourceKind.SAF)
                    finding.copy(cleanupSnapshot = reader.contentSnapshot(finding.entry))
                else finding
            })
            val apps = if (!background) {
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
