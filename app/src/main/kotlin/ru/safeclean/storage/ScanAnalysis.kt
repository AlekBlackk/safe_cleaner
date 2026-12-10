package ru.safeclean.storage

import android.content.Context
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.SystemClock
import ru.safeclean.core.*
import ru.safeclean.persistence.ScanPolicy

enum class ScanPhase { LISTING, CLASSIFICATION, DUPLICATE_HASHING, DUPLICATE_COMPARISON, SIMILAR_PHOTOS, SNAPSHOTS }

data class ScanReport(val inventory: InventoryResult, val analysis: AnalysisResult?)

internal fun InventoryEntry.hasMediaMimeType(): Boolean =
    when (mimeType?.substringBefore('/')) {
        "image", "audio", "video" -> true
        else -> mimeType == "application/ogg"
    }

// An anchored representative can be rechecked even when another provider observed the same path.
internal fun InventoryResult.preferDirectObservations(originalMediaAccess: Boolean): InventoryResult =
    copy(entries = entries.sortedBy { entry ->
        when {
            entry.id.kind == SourceKind.MEDIA_STORE && entry.observedMediaGeneration != null ->
                if (originalMediaAccess) 0 else 1
            entry.id.kind == SourceKind.SHARED_STORAGE && entry.observedFileStamp != null ->
                if (originalMediaAccess) 1 else 0
            else -> 2
        }
    })

/** Both foreground and scheduled callers run this read-only pipeline on an IO dispatcher. */
class ScanAnalysis(context: Context) {
    private val app = context.applicationContext

    fun run(
        scopes: List<AccessScope>, signal: CancellationSignal,
        background: Boolean = false, onPhase: (ScanPhase) -> Unit = {}, onProgress: (Int) -> Unit = {},
        onSnapshotEstimate: (Long) -> Unit = {},
        onPhaseProgress: (Int, Int) -> Unit = { _, _ -> },
    ): ScanReport {
        var currentPhase = ScanPhase.LISTING
        var lastUpdate = 0L
        fun reportProgress(phase: ScanPhase, completed: Int, total: Int) {
            if (background) return
            if (phase != currentPhase) {
                currentPhase = phase
                onPhase(phase)
            }
            val now = SystemClock.elapsedRealtime()
            if (completed == 0 || completed == total || now - lastUpdate >= 250) {
                onPhaseProgress(completed, total)
                lastUpdate = now
            }
        }
        val cache = if (background) null else LocalPreviews(app).scope
        val originalMediaAccess = SourceSelection(app).originalMediaAccess()
        val manualActions = !background && Build.VERSION.SDK_INT >= 30
        onPhase(ScanPhase.LISTING)
        val ordered = scopes.sortedBy { scope ->
            when (scope.kind) {
                SourceKind.MEDIA_STORE -> if (originalMediaAccess) 0 else if (manualActions) 1 else 3
                SourceKind.SAF -> if (manualActions) 2 else 1
                SourceKind.SHARED_STORAGE -> if (!manualActions) 2 else if (originalMediaAccess) 1 else 0
                SourceKind.PREVIEW_CACHE -> 4
            }
        }
        val scanned = InventoryScanner(app).scan(ordered + listOfNotNull(cache), signal, onProgress)
        val inventory = if (manualActions) scanned.preferDirectObservations(originalMediaAccess) else scanned
        if (inventory.cancelled) return ScanReport(inventory, null)
        reportProgress(ScanPhase.CLASSIFICATION, 0, inventory.uniqueEntries.size)
        val directReview = manualActions && ordered.any { it.kind == SourceKind.SHARED_STORAGE }
        val skips = inventory.skips.toMutableList()
        return try {
            if (cache != null && !ApkInspector(app).reclaimScratch())
                skips += InventorySkip(cache, cache.uri, SkipReason.READ_FAILURE)
            val policy = ScanPolicy(app)
            val rules = policy.rules(installDefaults = !background)
            val now = System.currentTimeMillis()
            val reader = AndroidAnalysisReader(app, signal, skips,
                requireOriginalMedia = originalMediaAccess, inspectApks = !background)
            val analysis = FileAnalyzer(reader).analyze(
                inventory, policy.exclusions(), rules, now, signal::throwIfCanceled,
                onProgress = { stage, completed, total ->
                    val phase = when (stage) {
                        AnalysisStage.CLASSIFICATION -> ScanPhase.CLASSIFICATION
                        AnalysisStage.DUPLICATE_HASHING -> ScanPhase.DUPLICATE_HASHING
                        AnalysisStage.DUPLICATE_COMPARISON -> ScanPhase.DUPLICATE_COMPARISON
                        AnalysisStage.SIMILAR_PHOTOS -> ScanPhase.SIMILAR_PHOTOS
                    }
                    reportProgress(phase, completed, total)
                })
            val withSnapshots = if (background) analysis else {
                fun Finding.needsSnapshot() = duplicate == null &&
                    (directReview && isDirectDeletionCandidate(this) ||
                        category in manualCleanupCategories && level != SafetyLevel.PROTECTED &&
                        entry.id.kind in setOf(SourceKind.MEDIA_STORE, SourceKind.PREVIEW_CACHE))
                val candidates = analysis.findings.filter { it.needsSnapshot() }
                val total = candidates.size
                reportProgress(ScanPhase.SNAPSHOTS, 0, total)
                val totalBytes = candidates.sumOf { it.entry.sizeBytes ?: 0 }
                val startedAt = SystemClock.elapsedRealtime()
                var checked = 0
                var checkedBytes = 0L
                var lastEstimate = startedAt
                analysis.copy(findings = analysis.findings.map { finding ->
                    if (!finding.needsSnapshot()) return@map finding
                    signal.throwIfCanceled()
                    val snapshot = reader.contentSnapshot(finding.entry, validateDeletionFormat =
                        finding.entry.id.kind == SourceKind.SHARED_STORAGE)
                    reportProgress(ScanPhase.SNAPSHOTS, ++checked, total)
                    checkedBytes += finding.entry.sizeBytes ?: 0
                    val nowElapsed = SystemClock.elapsedRealtime()
                    if (nowElapsed - lastEstimate >= 1_000) {
                        estimateRemainingMillis(nowElapsed - startedAt, checkedBytes, totalBytes)
                            ?.let(onSnapshotEstimate)
                        lastEstimate = nowElapsed
                    }
                    finding.copy(cleanupSnapshot = snapshot)
                })
            }
            signal.throwIfCanceled()
            ScanReport(inventory.copy(skips = skips.distinct()), withSnapshots)
        } catch (cancelled: OperationCanceledException) {
            if (!signal.isCanceled) throw cancelled
            ScanReport(inventory.copy(cancelled = true, skips = skips.distinct()), null)
        }
    }
}
