package ru.safeclean.persistence

import android.content.Context
import ru.safeclean.core.*

class ScanPolicy(context: Context) {
    private val dao = SafeCleanDatabase.open(context).policy()

    fun rules(installDefaults: Boolean = true): AnalysisRules = synchronized(rulesLock) {
        val defaults = AnalysisRules()
        if (installDefaults) dao.installRules(SafeCleanDatabase.Rules().apply {
            version = defaults.version
            oldDays = defaults.oldDays
            largeBytes = defaults.largeBytes
        })
        val latest = dao.latestRules() ?: return@synchronized defaults
        AnalysisRules(latest.version, latest.oldDays, latest.largeBytes)
    }

    fun updateRules(oldDays: Int, largeBytes: Long): AnalysisRules = synchronized(rulesLock) {
        val version = dao.latestRules()?.version ?: AnalysisRules().version
        val updated = AnalysisRules(version, oldDays, largeBytes)
        dao.saveRules(SafeCleanDatabase.Rules().apply {
            this.version = updated.version
            this.oldDays = updated.oldDays
            this.largeBytes = updated.largeBytes
        })
        updated
    }

    fun exclusions(): List<Exclusion> = dao.exclusions().map {
        Exclusion(ObjectId(SourceKind.valueOf(it.source), it.uri), it.canonicalKey, it.directory)
    }

    fun protect(entry: InventoryEntry) = synchronized(exclusionLock) {
        dao.protect(SafeCleanDatabase.Excluded().apply {
            source = entry.id.kind.name
            uri = entry.id.uri
            canonicalKey = entry.canonicalKey
            directory = entry.isDirectory
        })
    }

    fun unprotect(id: ObjectId) = synchronized(exclusionLock) { dao.unprotect(id.kind.name, id.uri) }

    internal fun <T> withExclusions(block: (List<Exclusion>) -> T): T =
        synchronized(exclusionLock) { block(exclusions()) }

    private companion object {
        val exclusionLock = Any()
        val rulesLock = Any()
    }
}
