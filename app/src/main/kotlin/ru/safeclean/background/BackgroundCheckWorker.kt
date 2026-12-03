package ru.safeclean.background

import android.content.Context
import android.os.CancellationSignal
import androidx.work.Worker
import androidx.work.WorkerParameters
import ru.safeclean.storage.ScanAnalysis
import ru.safeclean.storage.SourceSelection

class BackgroundCheckWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    private val signal = CancellationSignal()

    override fun doWork(): Result {
        val checks = BackgroundChecks(applicationContext)
        val generation = checks.activeGeneration() ?: return Result.success()
        val selection = SourceSelection(applicationContext)
        val sources = selection.backgroundSources()
        if (sources.readable.isEmpty()) {
            checks.unavailable(generation, ::isStopped)
            return Result.success()
        }

        val report = ScanAnalysis(applicationContext).run(sources.readable, signal, background = true)
        val analysis = report.analysis ?: return Result.success()
        // Discard observations if Android or the user changed source access during this run.
        if (sources != selection.backgroundSources()) return Result.success()
        val failedScopes = report.inventory.skips.mapTo(hashSetOf()) { it.scope }
        if (report.inventory.entries.isEmpty() && sources.readable.all { it in failedScopes }) {
            checks.unavailable(generation, ::isStopped)
            return Result.success()
        }

        val findings = hashSetOf<String>()
        for (finding in analysis.findings) {
            if (isStopped) return Result.success()
            finding.notificationKey()?.let(findings::add)
        }
        val partial = sources.readable != sources.selected || failedScopes.isNotEmpty()
        checks.complete(generation, findings, partial, ::isStopped)
        return Result.success()
    }

    override fun onStopped() {
        signal.cancel()
    }
}
