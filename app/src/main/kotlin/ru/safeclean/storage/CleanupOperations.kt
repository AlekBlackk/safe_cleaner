package ru.safeclean.storage

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.CancellationSignal
import android.os.Process
import org.json.JSONException
import ru.safeclean.core.*
import ru.safeclean.persistence.SafeCleanDatabase
import ru.safeclean.persistence.SafeCleanDatabase.Action
import ru.safeclean.persistence.ScanPolicy
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal enum class CleanupKind { TRASH, CLEAR_PREVIEW, RESTORE }

internal fun Action.isRestorableTrash(now: Long = System.currentTimeMillis()): Boolean =
    kind == CleanupKind.TRASH.name &&
        (status == CleanupOutcome.SUCCESS.name || status == CleanupOutcome.STATE_OBSERVED.name) &&
        evidence != null && (expiresMillis ?: Long.MAX_VALUE) > now

internal data class CleanupItem(
    val finding: Finding,
    val kind: CleanupKind,
    val observations: List<InventoryEntry>,
) {
    val entry get() = finding.entry
    val hash get() = finding.duplicate?.sha256 ?: requireNotNull(finding.cleanupSnapshot).sha256
}

internal data class PendingCleanup(
    val targets: List<CleanupTarget>,
    val authorization: PendingIntent?,
)

internal data class CleanupTarget(val action: Action, val item: CleanupItem?, val media: MediaEvidence?)

internal class CleanupOperations(
    private val app: Context,
    private val dao: SafeCleanDatabase.CleanupDao = SafeCleanDatabase.open(app).cleanup(),
) {
    private val sources = SourceSelection(app)
    private val policy = ScanPolicy(app)
    private val inventory = InventoryScanner(app)
    private val media = MediaTrash(app)

    fun reserveSession() = session.compareAndSet(false, true)
    fun releaseSession() { session.set(false) }

    fun originalMediaAccess() = sources.originalMediaAccess()

    fun kind(finding: Finding): CleanupKind? {
        val entry = finding.entry
        if (finding.level == SafetyLevel.PROTECTED || entry.isDirectory ||
            (finding.duplicate == null && finding.cleanupSnapshot == null)) return null
        return when (entry.id.kind) {
            SourceKind.MEDIA_STORE -> CleanupKind.TRASH.takeIf {
                originalMediaAccess() && media.canTarget(Uri.parse(entry.id.uri))
            }
            SourceKind.SAF -> null
            SourceKind.PREVIEW_CACHE -> CleanupKind.CLEAR_PREVIEW.takeIf { finding.category == Category.PREVIEW_CACHE }
        }
    }

    fun plan(report: AnalysisResult, inventory: InventoryResult, selected: Set<ObjectId>): List<CleanupItem> {
        val observations = inventory.entries.groupBy { it.observationKey }
        return selectedForCleanup(report.findings, selected).mapNotNull { finding ->
            val entry = finding.entry
            val aliases = observations[entry.observationKey].orEmpty()
            val operation = kind(finding) ?: return@mapNotNull null
            CleanupItem(finding, operation, aliases)
        }
    }

    fun prepare(items: List<CleanupItem>, kind: CleanupKind): PendingCleanup {
        val targets = items.map { item ->
            require(item.kind == kind)
            val action = Action().apply {
                this.kind = kind.name
                uri = item.entry.id.uri
                name = item.entry.name
                sizeBytes = item.entry.sizeBytes ?: 0
                source = item.entry.id.kind.name
                createdMillis = System.currentTimeMillis()
                status = CleanupOutcome.WAITING.name
            }
            val evidence = if (kind == CleanupKind.TRASH) providerRead {
                media.row(Uri.parse(action.uri))?.takeIf { it.matches(item.entry) }
                    ?.let { MediaEvidence(it, item.hash) }
            } else null
            CleanupTarget(action, item, evidence)
        }
        return recordAndRequest(targets, kind)
    }

    fun prepareRestore(original: Action): PendingCleanup {
        require(original.isRestorableTrash())
        val evidence = decode(original)
        val uri = Uri.parse(original.uri)
        val expected = evidence?.takeIf { it.row.trashed && originalMediaAccess() && media.canTarget(uri) }
        val action = Action().apply {
            kind = CleanupKind.RESTORE.name
            source = original.source
            this.uri = original.uri
            name = original.name
            sizeBytes = original.sizeBytes
            createdMillis = System.currentTimeMillis()
            status = CleanupOutcome.WAITING.name
        }
        return recordAndRequest(listOf(CleanupTarget(action, null, expected)), CleanupKind.RESTORE)
    }

    private fun recordAndRequest(targets: List<CleanupTarget>, kind: CleanupKind): PendingCleanup {
        val rows = targets.map { it.action }
        val ids = dao.record(rows)
        rows.zip(ids).forEach { (row, id) -> row.id = id }
        if (kind == CleanupKind.CLEAR_PREVIEW) return PendingCleanup(targets, null)
        val ready = targets.filter {
            if (it.media != null) true
            else {
                finish(it.action, CleanupOutcome.UNAVAILABLE)
                false
            }
        }
        if (ready.isEmpty()) return PendingCleanup(emptyList(), null)
        // Android consent grants write access. It does not change the files while the dialog is open.
        val request = providerRead { media.request(ready.map { Uri.parse(it.action.uri) }) }
        if (request == null) {
            ready.forEach { finish(it.action, CleanupOutcome.UNAVAILABLE) }
            return PendingCleanup(emptyList(), null)
        }
        return PendingCleanup(ready, request)
    }

    fun complete(pending: PendingCleanup, approved: Boolean) {
        for (target in pending.targets) {
            val action = target.action
            if (!approved) {
                finish(action, CleanupOutcome.DENIED)
                continue
            }
            val result = try {
                apply(target)
            } catch (_: SecurityException) {
                if (action.status == CleanupOutcome.APPLYING.name) CleanupOutcome.UNCERTAIN else CleanupOutcome.DENIED
            } catch (_: IOException) {
                failureStatus(action)
            } catch (_: RuntimeException) {
                failureStatus(action)
            }
            // Success for an actual mutation is recorded inside its provider-specific verification.
            if (result != null) finish(action, result, action.evidence)
        }
    }

    private fun failureStatus(action: Action) =
        if (action.status == CleanupOutcome.APPLYING.name) CleanupOutcome.UNCERTAIN else CleanupOutcome.UNAVAILABLE

    private fun apply(target: CleanupTarget): CleanupOutcome? {
        val action = target.action
        val uri = Uri.parse(action.uri)
        val kind = CleanupKind.valueOf(action.kind)
        val item = target.item
        val evidence = target.media
        if (kind != CleanupKind.CLEAR_PREVIEW && (!hasWrite(uri) || !originalMediaAccess())) return CleanupOutcome.DENIED
        val reader = originalReader()
        if (item == null) {
            require(kind == CleanupKind.RESTORE && evidence != null)
            return restore(target, uri, evidence, reader)
        }

        val entry = item.entry
        val duplicate = item.finding.duplicate
        val keeper = duplicate?.keeper
        if (!active(entry) || (keeper != null && !active(keeper))) return CleanupOutcome.DENIED
        if (kind == CleanupKind.TRASH && media.row(uri) != evidence?.row) return CleanupOutcome.CHANGED
        if (keeper != null && !sameKeeperMetadata(keeper)) return CleanupOutcome.CHANGED

        val pair = duplicate?.let { reader.independentPair(entry, it.keeper, it.sha256) }
        val candidateStamp = if (duplicate != null) {
            if (!matchesCopy(duplicate, pair)) return CleanupOutcome.CHANGED
            pair?.candidateStamp ?: return CleanupOutcome.CHANGED
        } else {
            val expected = requireNotNull(item.finding.cleanupSnapshot)
            if (reader.contentSnapshot(entry) != expected) return CleanupOutcome.CHANGED
            expected.stamp
        }
        return policy.withExclusions { exclusions ->
            if (duplicate != null) {
                validateCopy(item.finding, item.observations, exclusions, pair)?.let { return@withExclusions it }
            } else if (ProtectionIndex(item.observations, exclusions).reason(entry) != null) {
                return@withExclusions CleanupOutcome.PROTECTED
            }
            if (!active(entry) || (keeper != null && !active(keeper)) ||
                (kind != CleanupKind.CLEAR_PREVIEW && (!hasWrite(uri) || !originalMediaAccess())))
                return@withExclusions CleanupOutcome.DENIED
            if (duplicate != null && (!sameKeeperMetadata(duplicate.keeper) ||
                    !reader.sameCurrentFile(duplicate.keeper, duplicate.keeperStamp ?: return@withExclusions CleanupOutcome.CHANGED)))
                return@withExclusions CleanupOutcome.CHANGED
            if (kind != CleanupKind.CLEAR_PREVIEW && !reader.sameCurrentFile(entry, candidateStamp))
                return@withExclusions CleanupOutcome.CHANGED
            when (kind) {
                CleanupKind.TRASH -> mutateMedia(action, uri, requireNotNull(evidence), true, reader)
                CleanupKind.CLEAR_PREVIEW -> LocalPreviews(app).deleteCurrent(entry) {
                    if (!reader.sameCurrentFile(entry, candidateStamp)) false
                    else {
                        begin(action, null)
                        true
                    }
                }
                CleanupKind.RESTORE -> error("Restore has a separate validation path")
            }
        }
    }

    private fun restore(
        target: CleanupTarget, uri: Uri, evidence: MediaEvidence, reader: AndroidAnalysisReader,
    ): CleanupOutcome? {
        val action = target.action
        val row = media.row(uri)?.takeIf {
            it.trashed && it.sameItem(evidence.row) && it.modified == evidence.row.modified &&
                it.modifiedMillis == evidence.row.modifiedMillis
        } ?: return CleanupOutcome.CHANGED
        val entry = mediaEntry(uri, row)
        val snapshot = reader.contentSnapshot(entry)
        if (media.row(uri) != row || snapshot?.sha256 != evidence.sha)
            return CleanupOutcome.CHANGED
        val current = evidence.copy(row = row)
        return policy.withExclusions { exclusions ->
            if (!hasWrite(uri) || !originalMediaAccess()) return@withExclusions CleanupOutcome.DENIED
            if (ProtectionIndex(listOf(entry), exclusions).reason(entry) != null)
                return@withExclusions CleanupOutcome.PROTECTED
            if (media.row(uri) != row || !reader.sameCurrentFile(entry, snapshot.stamp))
                return@withExclusions CleanupOutcome.CHANGED
            if (!media.nameAvailable(uri, row)) return@withExclusions CleanupOutcome.CONFLICT
            mutateMedia(action, uri, current, false, reader)
        }
    }

    private fun mutateMedia(
        action: Action, uri: Uri, evidence: MediaEvidence, trashed: Boolean, reader: AndroidAnalysisReader,
    ): CleanupOutcome? {
        begin(action, evidence)
        if (!media.setTrashed(uri, evidence.row, trashed)) return CleanupOutcome.UNCERTAIN
        val after = verifiedMedia(uri, evidence, trashed, reader) ?: return CleanupOutcome.UNCERTAIN
        finish(action, CleanupOutcome.SUCCESS, MediaEvidence(after, evidence.sha).encode(), after.expiry)
        return null
    }

    private fun active(entry: InventoryEntry): Boolean = entry.id.kind == SourceKind.PREVIEW_CACHE ||
        entry.scope in sources.scopes() &&
        (entry.id.kind != SourceKind.SAF || app.contentResolver.persistedUriPermissions.any {
            it.uri.toString() == entry.scope.uri && it.isReadPermission
        })

    private fun sameDocument(entry: InventoryEntry): Boolean =
        inventory.currentDocument(entry)?.let { live ->
            live.copy(ownerPackage = entry.ownerPackage) == entry && !live.isDirectory
        } == true

    private fun sameKeeperMetadata(keeper: InventoryEntry): Boolean = when (keeper.id.kind) {
        SourceKind.MEDIA_STORE -> media.row(Uri.parse(keeper.id.uri))?.matches(keeper) == true
        SourceKind.SAF -> sameDocument(keeper)
        SourceKind.PREVIEW_CACHE -> false
    }

    private fun hasWrite(uri: Uri): Boolean =
        app.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED

    private fun originalReader() = AndroidAnalysisReader(app, CancellationSignal(), requireOriginalMedia = true)

    private fun mediaEntry(uri: Uri, row: MediaRow): InventoryEntry {
        val scope = AccessScope(SourceKind.MEDIA_STORE, uri.buildUpon()
            .path("/external/${uri.pathSegments[1]}/media").build().toString())
        return InventoryEntry(ObjectId(SourceKind.MEDIA_STORE, uri.toString()), scope,
            emptyList(), row.name, row.mime, row.size, row.modifiedMillis, false, row.path, null, row.canonicalKey)
    }

    private fun verifiedMedia(
        uri: Uri, evidence: MediaEvidence, expectedTrash: Boolean, reader: AndroidAnalysisReader,
    ): MediaRow? {
        val after = media.row(uri) ?: return null
        return after.takeIf {
            after.sameItem(evidence.row) && after.trashed == expectedTrash && after.modified > evidence.row.modified &&
                reader.digest(mediaEntry(uri, after)) == evidence.sha && media.row(uri) == after
        }
    }

    private fun begin(action: Action, evidence: MediaEvidence?) = finish(action, CleanupOutcome.APPLYING, evidence?.encode())

    private fun finish(action: Action, outcome: CleanupOutcome, evidence: String? = null, expiry: Long? = null) {
        dao.finish(action.id, outcome.name, evidence, expiry)
        action.status = outcome.name
        action.evidence = evidence
        action.expiresMillis = expiry
    }

    fun history(): List<Action> = dao.history()

    fun reconcile() {
        for (action in dao.unresolved()) {
            val outcome = CleanupOutcome.valueOf(action.status)
            val evidence = decode(action)
            val after = if (outcome != CleanupOutcome.WAITING && evidence != null)
                providerRead { verifiedMedia(Uri.parse(action.uri), evidence, action.kind == CleanupKind.TRASH.name,
                    originalReader()) } else null
            val next = recoverCleanup(outcome, after != null)
            if (next == CleanupOutcome.STATE_OBSERVED) {
                finish(action, next, MediaEvidence(requireNotNull(after), requireNotNull(evidence).sha).encode(), after.expiry)
            } else if (next != outcome) {
                finish(action, next, action.evidence)
            }
        }
    }

    private fun decode(action: Action): MediaEvidence? = try {
        action.evidence?.let(MediaEvidence::decode)
    } catch (_: JSONException) {
        null
    }

    private fun <T> providerRead(read: () -> T): T? = try {
        read()
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private companion object {
        // A second Activity can open the same Room journal while Android's permission UI is visible.
        val session = AtomicBoolean()
    }
}
