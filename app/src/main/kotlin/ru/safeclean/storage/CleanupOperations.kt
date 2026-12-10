package ru.safeclean.storage

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.CancellationSignal
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import org.json.JSONException
import ru.safeclean.core.*
import ru.safeclean.persistence.SafeCleanDatabase
import ru.safeclean.persistence.SafeCleanDatabase.Action
import ru.safeclean.persistence.ScanPolicy
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal enum class CleanupKind { TRASH, TRASH_FILE, CLEAR_PREVIEW, RESTORE, DELETE_FILE, DELETE_MEDIA }

private const val SHARED_TRASH_RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1_000

private val TRASH_LIFECYCLE_KINDS = setOf(
    CleanupKind.TRASH.name,
    CleanupKind.TRASH_FILE.name,
    CleanupKind.RESTORE.name,
    CleanupKind.DELETE_MEDIA.name,
    CleanupKind.DELETE_FILE.name,
)

private val DELETE_KINDS = setOf(
    CleanupKind.DELETE_MEDIA.name,
    CleanupKind.DELETE_FILE.name,
)

private val TRASH_MUTATION_KINDS = setOf(
    CleanupKind.RESTORE.name,
    CleanupKind.DELETE_FILE.name,
    CleanupKind.DELETE_MEDIA.name,
)

private val CONFIRMED_STATUSES = setOf(
    CleanupOutcome.SUCCESS.name,
    CleanupOutcome.STATE_OBSERVED.name,
)

private val UNRESOLVED_STATUSES = setOf(
    CleanupOutcome.WAITING.name,
    CleanupOutcome.APPLYING.name,
    CleanupOutcome.UNCERTAIN.name,
)

private val PENDING_DELETE_STATUSES = setOf(
    CleanupOutcome.APPLYING.name,
    CleanupOutcome.UNCERTAIN.name,
)

internal fun Action.decodeFileTrashEvidence(): FileTrashEvidence? = evidence?.let(FileTrashEvidence::decode)

internal fun Action.isRestorableTrash(now: Long = System.currentTimeMillis()): Boolean {
    if (status != CleanupOutcome.SUCCESS.name && status != CleanupOutcome.STATE_OBSERVED.name) return false
    return when (kind) {
        CleanupKind.TRASH.name -> evidence != null && (expiresMillis ?: Long.MAX_VALUE) > now
        CleanupKind.TRASH_FILE.name -> decodeFileTrashEvidence() != null
        else -> false
    }
}

internal fun Action.requiresOriginalMediaAccess(): Boolean =
    if (kind == CleanupKind.TRASH_FILE.name) false
    else decodeMediaEvidence()?.let { it.sha != null } ?: true

internal data class TrashSnapshot(
    val items: List<Action>,
    val unresolvedDeletes: Int,
)

private fun Action.trashKey(): String = "$source:$uri"

private fun confirmedTrashRows(history: List<Action>, now: Long): List<Action> =
    history
        .filter { it.status in CONFIRMED_STATUSES && it.kind in TRASH_LIFECYCLE_KINDS }
        .groupBy { it.trashKey() }
        .values
        .map { rows -> rows.maxBy { it.id } }
        .filter { it.isRestorableTrash(now) }
        .sortedByDescending { it.id }

internal fun activeTrashSnapshot(
    history: List<Action>,
    now: Long = System.currentTimeMillis(),
): TrashSnapshot {
    val confirmedTrash = confirmedTrashRows(history, now)
    val pendingDeletes = history
        .filter { it.kind in DELETE_KINDS && it.status in PENDING_DELETE_STATUSES }
        .groupBy { it.trashKey() }
        .mapValues { (_, rows) -> rows.maxBy { it.id } }
    val activeItems = confirmedTrash.filter { row ->
        (pendingDeletes[row.trashKey()]?.id ?: 0L) < row.id
    }
    return TrashSnapshot(
        items = activeItems,
        unresolvedDeletes = confirmedTrash.size - activeItems.size,
    )
}

internal fun clearableHistoryIds(
    history: List<Action>,
    now: Long = System.currentTimeMillis(),
): List<Long> {
    val protectedIds = confirmedTrashRows(history, now).mapTo(hashSetOf()) { it.id }
    history.filter { it.status in UNRESOLVED_STATUSES }.mapTo(protectedIds) { it.id }
    return history.filter { it.id !in protectedIds }.map { it.id }
}

internal fun observeActiveMediaTrash(
    current: MediaRow?,
    hasReadPermission: Boolean,
    exists: Boolean?,
): CleanupKind? = when {
    current != null -> if (!current.trashed) CleanupKind.RESTORE else null
    hasReadPermission && exists == false -> CleanupKind.DELETE_MEDIA
    else -> null
}

internal fun shouldAutoDeleteExpiredSharedTrash(
    row: Action,
    history: List<Action>,
    now: Long,
): Boolean {
    if (row.kind != CleanupKind.TRASH_FILE.name) return false
    if ((row.expiresMillis ?: Long.MAX_VALUE) > now) return false
    val key = row.trashKey()
    return history.none {
        it.id > row.id &&
            it.kind == CleanupKind.DELETE_FILE.name &&
            it.status == CleanupOutcome.CHANGED.name &&
            it.trashKey() == key
    }
}

private fun Action.decodeMediaEvidence(): MediaEvidence? = try {
    evidence?.let(MediaEvidence::decode)
} catch (_: JSONException) {
    null
}

internal data class CleanupItem(
    val finding: Finding,
    val kind: CleanupKind,
    val observations: List<InventoryEntry>,
    val manual: Boolean = false,
    val selectedEntry: InventoryEntry = finding.entry,
) {
    val entry get() = finding.entry
    val selectionId get() = selectedEntry.id
    val hash get() = finding.duplicate?.sha256 ?: requireNotNull(finding.cleanupSnapshot).sha256
}

internal data class PendingCleanup(
    val targets: List<CleanupTarget>,
    val authorization: PendingIntent?,
    val selectionIds: Set<ObjectId> = targets.mapNotNullTo(mutableSetOf()) { it.item?.selectionId },
    val actionIds: Set<Long> = targets.mapTo(mutableSetOf()) { it.action.id },
)

internal data class CleanupTarget(
    val action: Action,
    val item: CleanupItem?,
    val media: MediaEvidence?,
    val fileTrash: FileTrashEvidence? = null,
    val manualSnapshot: ContentSnapshot? = null,
    val manualMediaStamp: FileStamp? = null,
    val preparationFailure: CleanupOutcome? = null,
)

internal fun directDeletionReady(finding: Finding): Boolean =
    isDirectDeletionCandidate(finding) && if (finding.category == Category.EXACT_COPY) {
        // MediaStore observations may be incomplete with limited media permission.
        !finding.entry.hasMediaMimeType()
    } else finding.cleanupSnapshot != null

internal class CleanupOperations(
    private val app: Context,
    private val dao: SafeCleanDatabase.CleanupDao = SafeCleanDatabase.open(app).cleanup(),
) {
    private val sources = SourceSelection(app)
    private val policy = ScanPolicy(app)
    private val inventory = InventoryScanner(app)
    private val media = MediaTrash(app)
    private val shared = SharedStorage(app)

    fun reserveSession() = session.compareAndSet(false, true)
    fun releaseSession() { session.set(false) }

    fun originalMediaAccess() = sources.originalMediaAccess()

    fun kind(finding: Finding, observations: List<InventoryEntry> = emptyList()): CleanupKind? =
        recommendedKind(finding, observations) ?: manualKind(finding, observations)

    fun recommendedKind(finding: Finding, observations: List<InventoryEntry> = emptyList()): CleanupKind? {
        val entry = finding.entry
        if (finding.level == SafetyLevel.PROTECTED || entry.isDirectory ||
            (finding.duplicate == null && finding.cleanupSnapshot == null)) return null
        return when (entry.id.kind) {
            SourceKind.MEDIA_STORE -> CleanupKind.TRASH.takeIf {
                originalMediaAccess() && media.canTarget(Uri.parse(entry.id.uri))
            }
            SourceKind.SAF -> null
            SourceKind.SHARED_STORAGE -> CleanupKind.TRASH_FILE.takeIf {
                directDeletionReady(finding) && shared.canDelete(entry) &&
                    observations.none { it.id.kind == SourceKind.MEDIA_STORE }
            }
            SourceKind.PREVIEW_CACHE -> CleanupKind.CLEAR_PREVIEW.takeIf { finding.category == Category.PREVIEW_CACHE }
        }
    }

    fun manualKind(finding: Finding, observations: List<InventoryEntry>): CleanupKind? =
        manualTarget(finding.entry, observations)?.first

    fun permanentMediaKind(finding: Finding, observations: List<InventoryEntry>): CleanupKind? =
        CleanupKind.DELETE_MEDIA.takeIf { manualTarget(finding.entry, observations)?.first == CleanupKind.TRASH }

    private fun manualTarget(
        entry: InventoryEntry, observations: List<InventoryEntry>,
    ): Pair<CleanupKind, InventoryEntry>? {
        if (entry.isDirectory || entry.id.kind !in setOf(SourceKind.SHARED_STORAGE, SourceKind.MEDIA_STORE)) return null
        if (entry.id.kind == SourceKind.SHARED_STORAGE && entry.observedFileStamp == null) return null
        if (entry.id.kind == SourceKind.MEDIA_STORE && entry.observedMediaGeneration == null) return null
        val size = entry.sizeBytes ?: return null
        val modified = entry.modifiedMillis ?: return null
        val aliases = (listOf(entry) + observations).distinctBy { it.id }
            .filter { it.observationKey == entry.observationKey }
        fun matchesSelection(alias: InventoryEntry): Boolean =
            !alias.isDirectory && alias.name == entry.name && alias.sizeBytes == size &&
                alias.modifiedMillis?.div(1_000) == modified / 1_000

        val indexed = aliases.filter { it.id.kind == SourceKind.MEDIA_STORE }
        if (indexed.isNotEmpty()) {
            val target = indexed.singleOrNull()?.takeIf {
                it.observedMediaGeneration != null && matchesSelection(it) && media.canTarget(Uri.parse(it.id.uri))
            } ?: return null
            val directory = target.relativePath?.trimEnd('/') ?: return null
            if ('/' in target.name || !visibleSharedPath(listOf(directory, target.name).joinToString("/").trimStart('/')))
                return null
            return CleanupKind.TRASH to target
        }
        if (!shared.canDelete(entry)) return null
        return CleanupKind.TRASH_FILE to entry
    }

    fun trashPlan(report: AnalysisResult, inventory: InventoryResult, selected: Set<ObjectId>): List<CleanupItem> =
        plan(report, inventory, selected, permanentMedia = false)

    fun plan(
        report: AnalysisResult, inventory: InventoryResult, selected: Set<ObjectId>, permanentMedia: Boolean = false,
    ): List<CleanupItem> {
        val observations = inventory.entries.groupBy { it.observationKey }
        val recommended = if (permanentMedia) emptySet() else selectedForCleanup(report.findings, selected).toSet()
        return report.findings.filter { it.entry.id in selected }.distinctBy { it.entry.observationKey }.mapNotNull { finding ->
            val entry = finding.entry
            val aliases = observations[entry.observationKey].orEmpty()
            if (finding in recommended) {
                recommendedKind(finding, aliases)?.let { return@mapNotNull CleanupItem(finding, it, aliases) }
            }
            val (manualOperation, target) = manualTarget(entry, aliases) ?: return@mapNotNull null
            if (permanentMedia && manualOperation != CleanupKind.TRASH) return@mapNotNull null
            CleanupItem(finding.copy(entry = target, duplicate = null, cleanupSnapshot = null),
                if (permanentMedia) CleanupKind.DELETE_MEDIA else manualOperation,
                aliases, manual = true, selectedEntry = entry)
        }
    }

    fun prepare(items: List<CleanupItem>, kind: CleanupKind): PendingCleanup {
        items.forEach { require(it.kind == kind) }
        return prepareBatch(items)
    }

    fun prepareBatch(items: List<CleanupItem>): PendingCleanup {
        val targets = items.map { item ->
            val action = Action().apply {
                kind = item.kind.name
                uri = item.entry.id.uri
                name = item.entry.name
                sizeBytes = item.entry.sizeBytes ?: 0
                source = item.entry.id.kind.name
                createdMillis = System.currentTimeMillis()
                status = CleanupOutcome.WAITING.name
            }
            if (item.manual) return@map prepareManual(action, item)
            val evidence = if (item.kind == CleanupKind.TRASH) providerRead {
                media.row(Uri.parse(action.uri))?.takeIf { it.matches(item.entry) }
                    ?.let { MediaEvidence(it, item.hash) }
            } else null
            CleanupTarget(action, item, evidence)
        }
        return recordAndRequestBatch(targets)
    }

    private fun prepareManual(action: Action, item: CleanupItem): CleanupTarget {
        val entry = item.entry
        fun rejected(status: CleanupOutcome) = CleanupTarget(action, item, null, preparationFailure = status)
        if (!active(entry)) return rejected(CleanupOutcome.DENIED)
        val reader = manualReader()
        manualAliasFailure(item, reader)?.let { return rejected(it) }
        if (item.kind == CleanupKind.TRASH || item.kind == CleanupKind.DELETE_MEDIA) {
            val uri = Uri.parse(action.uri)
            val row = providerRead { media.row(uri) } ?: return rejected(CleanupOutcome.UNAVAILABLE)
            val observed = entry.observedMediaGeneration ?: return rejected(CleanupOutcome.UNAVAILABLE)
            if (!row.matches(entry) || observed != MediaGeneration(row.version, row.added, row.modified))
                return rejected(CleanupOutcome.CHANGED)
            val stamp = reader.currentStamp(entry) ?: return rejected(CleanupOutcome.UNAVAILABLE)
            if (stamp.size != row.size || providerRead { media.row(uri) } != row)
                return rejected(CleanupOutcome.CHANGED)
            return CleanupTarget(action, item, MediaEvidence(row, null), manualMediaStamp = stamp)
        }
        if (!shared.canDelete(entry)) return rejected(CleanupOutcome.DENIED)
        val observed = entry.observedFileStamp ?: return rejected(CleanupOutcome.UNAVAILABLE)
        val before = reader.currentStamp(entry) ?: return rejected(CleanupOutcome.UNAVAILABLE)
        if (!entry.matchesSharedStamp(before) || observed != before) return rejected(CleanupOutcome.CHANGED)
        val snapshot = reader.contentSnapshot(entry) ?: return rejected(CleanupOutcome.UNAVAILABLE)
        if (snapshot.stamp != before) return rejected(CleanupOutcome.CHANGED)
        return CleanupTarget(action, item, null, manualSnapshot = snapshot)
    }

    fun prepareRestore(original: Action): PendingCleanup {
        require(original.isRestorableTrash())
        return prepareRestoreBatch(listOf(original))
    }

    fun prepareRestoreBatch(originals: List<Action>): PendingCleanup {
        val targets = originals.map { original ->
            val action = Action().apply {
                kind = CleanupKind.RESTORE.name
                source = original.source
                uri = original.uri
                name = original.name
                sizeBytes = original.sizeBytes
                createdMillis = System.currentTimeMillis()
                status = CleanupOutcome.WAITING.name
            }
            when (original.source) {
                SourceKind.SHARED_STORAGE.name -> {
                    val journal = dao.find(original.id)
                    val fileEvidence = journal?.takeIf {
                        it.isRestorableTrash() &&
                            it.kind == CleanupKind.TRASH_FILE.name &&
                            it.source == SourceKind.SHARED_STORAGE.name &&
                            it.uri == original.uri &&
                            it.name == original.name &&
                            it.sizeBytes == original.sizeBytes &&
                            it.evidence == original.evidence
                    }?.decodeFileTrashEvidence()
                    if (fileEvidence == null) {
                        CleanupTarget(action, null, null, preparationFailure = CleanupOutcome.UNAVAILABLE)
                    } else {
                        CleanupTarget(action, null, null, fileTrash = fileEvidence)
                    }
                }
                SourceKind.MEDIA_STORE.name -> {
                    val evidence = original.takeIf { it.isRestorableTrash() }?.decodeMediaEvidence()
                    val uri = Uri.parse(original.uri)
                    val expected = evidence?.takeIf { it.row.trashed && hasMediaReadMode(it) && media.canTarget(uri) }
                    CleanupTarget(action, null, expected)
                }
                else -> CleanupTarget(action, null, null, preparationFailure = CleanupOutcome.UNAVAILABLE)
            }
        }
        return recordAndRequestBatch(targets)
    }

    fun prepareDeleteTrashed(original: Action): PendingCleanup =
        prepareDeleteTrashedBatch(listOf(original))

    fun prepareDeleteTrashedBatch(originals: List<Action>): PendingCleanup {
        val targets = originals.map { original ->
            val deleteKind = when (original.source) {
                SourceKind.SHARED_STORAGE.name -> CleanupKind.DELETE_FILE
                else -> CleanupKind.DELETE_MEDIA
            }
            val action = Action().apply {
                kind = deleteKind.name
                source = original.source
                uri = original.uri
                name = original.name
                sizeBytes = original.sizeBytes
                createdMillis = System.currentTimeMillis()
                status = CleanupOutcome.WAITING.name
            }
            val journal = dao.find(original.id)
            when (original.source) {
                SourceKind.SHARED_STORAGE.name -> {
                    val fileEvidence = journal?.takeIf {
                        it.isRestorableTrash() &&
                            it.kind == CleanupKind.TRASH_FILE.name &&
                            it.source == SourceKind.SHARED_STORAGE.name &&
                            it.uri == original.uri &&
                            it.name == original.name &&
                            it.sizeBytes == original.sizeBytes &&
                            it.evidence == original.evidence
                    }?.decodeFileTrashEvidence()
                    when {
                        fileEvidence == null ->
                            CleanupTarget(action, null, null, preparationFailure = CleanupOutcome.UNAVAILABLE)
                        !shared.hasAccess() ->
                            CleanupTarget(action, null, null, preparationFailure = CleanupOutcome.DENIED)
                        !shared.trashVolumeAvailable(fileEvidence) ->
                            CleanupTarget(action, null, null, preparationFailure = CleanupOutcome.UNAVAILABLE)
                        !shared.trashedFilePresent(fileEvidence) ->
                            CleanupTarget(action, null, null, preparationFailure = CleanupOutcome.CHANGED)
                        else ->
                            CleanupTarget(action, null, null, fileTrash = fileEvidence)
                    }
                }
                SourceKind.MEDIA_STORE.name -> {
                    val uri = Uri.parse(action.uri)
                    val evidence = journal?.takeIf {
                        it.isRestorableTrash() && it.source == SourceKind.MEDIA_STORE.name &&
                            it.uri == original.uri && it.name == original.name && it.sizeBytes == original.sizeBytes &&
                            it.evidence == original.evidence
                    }?.decodeMediaEvidence()
                    when {
                        evidence == null || !evidence.row.trashed || !media.canTarget(uri) ->
                            CleanupTarget(action, null, null, preparationFailure = CleanupOutcome.UNAVAILABLE)
                        else -> {
                            val current = providerRead { media.row(uri) }
                            if (current == null || !current.matchesTrashedJournal(evidence.row)) {
                                CleanupTarget(action, null, null, preparationFailure = CleanupOutcome.CHANGED)
                            } else {
                                val stamp = manualReader().currentStamp(mediaEntry(uri, current))
                                if (stamp == null || stamp.size != current.size || providerRead { media.row(uri) } != current)
                                    CleanupTarget(action, null, null, preparationFailure = CleanupOutcome.CHANGED)
                                else CleanupTarget(action, null, evidence.copy(row = current), manualMediaStamp = stamp)
                            }
                        }
                    }
                }
                else -> CleanupTarget(action, null, null, preparationFailure = CleanupOutcome.UNAVAILABLE)
            }
        }
        return recordAndRequestBatch(targets)
    }

    private fun CleanupTarget.requiresMediaAuthorization(): Boolean = when (CleanupKind.valueOf(action.kind)) {
        CleanupKind.TRASH, CleanupKind.DELETE_MEDIA -> true
        CleanupKind.RESTORE -> action.source == SourceKind.MEDIA_STORE.name
        CleanupKind.TRASH_FILE, CleanupKind.CLEAR_PREVIEW, CleanupKind.DELETE_FILE -> false
    }

    private fun recordAndRequestBatch(targets: List<CleanupTarget>): PendingCleanup {
        val rows = targets.map { it.action }
        val ids = dao.record(rows)
        rows.zip(ids).forEach { (row, id) -> row.id = id }
        val actionIds = ids.toSet()
        targets.forEach { target -> target.preparationFailure?.let { finish(target.action, it) } }
        if (targets.any {
                it.preparationFailure == CleanupOutcome.CHANGED && it.action.kind in TRASH_MUTATION_KINDS
            }) {
            reconcileActiveTrash(System.currentTimeMillis(), autoDeleteExpired = false)
        }
        val selectionIds = targets.mapNotNullTo(mutableSetOf()) { it.item?.selectionId }
        val waiting = targets.filter { it.preparationFailure == null }
        val mediaTargets = mutableListOf<CleanupTarget>()
        val directTargets = mutableListOf<CleanupTarget>()
        for (target in waiting) {
            if (target.requiresMediaAuthorization()) {
                if (target.media != null) {
                    mediaTargets += target
                } else {
                    finish(target.action, CleanupOutcome.UNAVAILABLE)
                }
            } else {
                directTargets += target
            }
        }
        if (mediaTargets.isEmpty()) return PendingCleanup(directTargets, null, selectionIds, actionIds)
        // Android consent grants write access. It does not change the files while the dialog is open.
        val request = providerRead { media.request(mediaTargets.map { Uri.parse(it.action.uri) }) }
        if (request == null) {
            mediaTargets.forEach { finish(it.action, CleanupOutcome.UNAVAILABLE) }
            return PendingCleanup(directTargets, null, selectionIds, actionIds)
        }
        return PendingCleanup(mediaTargets + directTargets, request, selectionIds, actionIds)
    }

    fun complete(pending: PendingCleanup, approved: Boolean) {
        for (target in pending.targets) {
            val action = target.action
            if (action.status != CleanupOutcome.WAITING.name) continue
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
        if (pending.targets.any {
                it.action.status == CleanupOutcome.CHANGED.name && it.action.kind in TRASH_MUTATION_KINDS
            }) {
            reconcileActiveTrash(System.currentTimeMillis(), autoDeleteExpired = false)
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
        if (item?.manual == true) return applyManual(target, item, uri)
        if (kind == CleanupKind.RESTORE && action.source == SourceKind.SHARED_STORAGE.name) {
            val fileEvidence = target.fileTrash ?: return CleanupOutcome.UNAVAILABLE
            return shared.restoreTrashed(fileEvidence) {
                beginFile(action, fileEvidence)
                true
            }
        }
        if (kind == CleanupKind.DELETE_FILE && item == null) {
            val fileEvidence = target.fileTrash ?: return CleanupOutcome.UNAVAILABLE
            return shared.deleteTrashed(fileEvidence) {
                beginFile(action, fileEvidence)
                true
            }
        }
        val writesMedia = kind == CleanupKind.TRASH ||
            (kind == CleanupKind.RESTORE && action.source == SourceKind.MEDIA_STORE.name)
        if (kind == CleanupKind.DELETE_MEDIA) {
            if (!hasWrite(uri) || evidence == null) return CleanupOutcome.DENIED
            require(item == null && evidence.row.trashed)
            return deleteMedia(action, uri, evidence, mediaEntry(uri, evidence.row),
                requireNotNull(target.manualMediaStamp), manualReader())
        }
        if (writesMedia && (!hasWrite(uri) || evidence == null || !hasMediaReadMode(evidence)))
            return CleanupOutcome.DENIED
        val reader = originalReader()
        if (item == null) {
            require(kind == CleanupKind.RESTORE && evidence != null)
            return restore(target, uri, evidence, reader)
        }

        val entry = item.entry
        if ((kind == CleanupKind.DELETE_FILE || kind == CleanupKind.TRASH_FILE) &&
            (!directDeletionReady(item.finding) || !shared.canDelete(entry) ||
                item.observations.any { it.id.kind == SourceKind.MEDIA_STORE })) return CleanupOutcome.DENIED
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
            if (kind != CleanupKind.DELETE_FILE && kind != CleanupKind.TRASH_FILE &&
                reader.contentSnapshot(entry) != expected) return CleanupOutcome.CHANGED
            expected.stamp
        }
        return policy.withExclusions { exclusions ->
            if (duplicate != null) {
                validateCopy(item.finding, item.observations, exclusions, pair)?.let { return@withExclusions it }
            } else if (ProtectionIndex(item.observations, exclusions).reason(entry) != null) {
                return@withExclusions CleanupOutcome.PROTECTED
            }
            if (!active(entry) || (keeper != null && !active(keeper)) ||
                (writesMedia && (!hasWrite(uri) || !originalMediaAccess())))
                return@withExclusions CleanupOutcome.DENIED
            if (duplicate != null && (!sameKeeperMetadata(duplicate.keeper) ||
                    !reader.sameCurrentFile(duplicate.keeper, duplicate.keeperStamp ?: return@withExclusions CleanupOutcome.CHANGED)))
                return@withExclusions CleanupOutcome.CHANGED
            if (writesMedia && !reader.sameCurrentFile(entry, candidateStamp))
                return@withExclusions CleanupOutcome.CHANGED
            when (kind) {
                CleanupKind.TRASH -> mutateMedia(action, uri, requireNotNull(evidence), true, reader)
                CleanupKind.TRASH_FILE -> trashSharedFile(action, entry, candidateStamp, item.hash) {
                    duplicate == null || sameKeeperMetadata(duplicate.keeper) &&
                        reader.sameCurrentFile(duplicate.keeper, requireNotNull(duplicate.keeperStamp))
                }
                CleanupKind.CLEAR_PREVIEW -> LocalPreviews(app).deleteCurrent(entry) {
                    if (!reader.sameCurrentFile(entry, candidateStamp)) false
                    else {
                        begin(action, null)
                        true
                    }
                }
                CleanupKind.DELETE_FILE -> shared.deleteCurrent(entry, candidateStamp, item.hash) {
                    begin(action, null)
                    duplicate == null || sameKeeperMetadata(duplicate.keeper) &&
                        reader.sameCurrentFile(duplicate.keeper, requireNotNull(duplicate.keeperStamp))
                }
                CleanupKind.RESTORE, CleanupKind.DELETE_MEDIA -> error("Media action has a separate validation path")
            }
        }
    }

    private fun applyManual(target: CleanupTarget, item: CleanupItem, uri: Uri): CleanupOutcome? {
        val entry = item.entry
        val action = target.action
        if (!active(entry)) return CleanupOutcome.DENIED
        val reader = manualReader()
        manualAliasFailure(item, reader)?.let { return it }
        if (item.kind == CleanupKind.TRASH_FILE) {
            val snapshot = requireNotNull(target.manualSnapshot)
            return trashSharedFile(action, entry, snapshot.stamp, snapshot.sha256)
        }
        if (item.kind == CleanupKind.DELETE_FILE) {
            val snapshot = requireNotNull(target.manualSnapshot)
            return shared.deleteCurrent(entry, snapshot.stamp, snapshot.sha256) {
                begin(action, null)
                true
            }
        }
        if (!hasWrite(uri)) return CleanupOutcome.DENIED
        val evidence = requireNotNull(target.media)
        val stamp = requireNotNull(target.manualMediaStamp)
        if (item.kind == CleanupKind.DELETE_MEDIA) return deleteMedia(action, uri, evidence, entry, stamp, reader)
        if (media.row(uri) != evidence.row ||
            !reader.sameCurrentFile(entry, stamp)) return CleanupOutcome.CHANGED
        return mutateMedia(action, uri, evidence, true, reader)
    }

    private fun trashSharedFile(
        action: Action,
        entry: InventoryEntry,
        expected: FileStamp,
        sha256: String,
        beforeApplying: () -> Boolean = { true },
    ): CleanupOutcome? {
        val pendingEvidence = shared.pendingTrashEvidence(entry, action.id, expected, sha256)
            ?: return CleanupOutcome.DENIED
        val (outcome, finalEvidence) = shared.trashCurrent(entry, action.id, expected, sha256) {
            if (!beforeApplying()) {
                false
            } else {
                beginFile(action, pendingEvidence)
                true
            }
        }
        if (outcome == CleanupOutcome.SUCCESS && finalEvidence != null) {
            finish(
                action,
                CleanupOutcome.SUCCESS,
                finalEvidence.encode(),
                action.createdMillis + SHARED_TRASH_RETENTION_MILLIS,
            )
            return null
        }
        return outcome
    }

    private fun manualAliasFailure(item: CleanupItem, reader: AndroidAnalysisReader): CleanupOutcome? {
        val selected = item.selectedEntry
        val sharedObservation = when {
            selected.id != item.entry.id -> selected
            item.kind == CleanupKind.DELETE_MEDIA -> item.observations.firstOrNull {
                it.id.kind == SourceKind.SHARED_STORAGE && it.observationKey == selected.observationKey &&
                    it.observedFileStamp != null
            }
            else -> null
        } ?: return null
        if (!active(sharedObservation)) return CleanupOutcome.DENIED
        val observed = sharedObservation.observedFileStamp ?: return CleanupOutcome.UNAVAILABLE
        return CleanupOutcome.CHANGED.takeUnless { reader.sameCurrentFile(sharedObservation, observed) }
    }

    private fun restore(
        target: CleanupTarget, uri: Uri, evidence: MediaEvidence, reader: AndroidAnalysisReader,
    ): CleanupOutcome? {
        val action = target.action
        val row = media.row(uri)?.takeIf { it.matchesTrashedJournal(evidence.row) } ?: return CleanupOutcome.CHANGED
        val entry = mediaEntry(uri, row)
        val manualReader = manualReader()
        val stamp = if (evidence.sha == null) {
            manualReader.currentStamp(entry)?.takeIf { it.size == row.size }
        } else {
            reader.contentSnapshot(entry)?.takeIf { it.sha256 == evidence.sha }?.stamp
        }
        if (media.row(uri) != row || stamp == null)
            return CleanupOutcome.CHANGED
        val current = evidence.copy(row = row)
        return policy.withExclusions { exclusions ->
            if (!hasWrite(uri) || !hasMediaReadMode(evidence)) return@withExclusions CleanupOutcome.DENIED
            if (evidence.sha != null && ProtectionIndex(listOf(entry), exclusions).exactCopyReason(entry) != null)
                return@withExclusions CleanupOutcome.PROTECTED
            val currentReader = if (evidence.sha == null) manualReader else reader
            if (media.row(uri) != row || !currentReader.sameCurrentFile(entry, stamp))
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

    private fun deleteMedia(
        action: Action, uri: Uri, evidence: MediaEvidence, entry: InventoryEntry, expected: FileStamp,
        reader: AndroidAnalysisReader,
    ): CleanupOutcome {
        return reader.withCurrentMediaFile(entry, expected) { fd, linksBefore ->
            if (!hasWrite(uri)) return@withCurrentMediaFile CleanupOutcome.DENIED
            if (media.row(uri) != evidence.row) return@withCurrentMediaFile CleanupOutcome.CHANGED
            begin(action, evidence)
            if (Os.fstat(fd.fileDescriptor).regularStamp() != expected)
                return@withCurrentMediaFile CleanupOutcome.CHANGED
            if (!media.delete(uri, evidence.row)) return@withCurrentMediaFile CleanupOutcome.UNCERTAIN
            // MediaProvider may remove the row even when unlink fails. A descriptor with
            // zero links before deletion could already be a detached copy from the provider.
            val unlinked = linksBefore > 0 && try {
                val stat = Os.fstat(fd.fileDescriptor)
                val after = stat.regularStamp()
                stat.st_nlink == 0L && after?.identity == expected.identity && after.size == expected.size
            } catch (_: ErrnoException) {
                false
            }
            if (unlinked) CleanupOutcome.SUCCESS else CleanupOutcome.STATE_OBSERVED
        } ?: CleanupOutcome.CHANGED
    }

    private fun active(entry: InventoryEntry): Boolean = entry.id.kind == SourceKind.PREVIEW_CACHE ||
        entry.scope in sources.scopes(includeShared = entry.id.kind == SourceKind.SHARED_STORAGE) &&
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
        SourceKind.SHARED_STORAGE -> shared.canDelete(keeper)
        SourceKind.PREVIEW_CACHE -> false
    }

    private fun hasWrite(uri: Uri): Boolean =
        app.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED

    private fun originalReader() = AndroidAnalysisReader(app, CancellationSignal(), requireOriginalMedia = true)

    private fun manualReader() = AndroidAnalysisReader(app, CancellationSignal(), acceptOriginalMediaFormat = true)

    private fun hasMediaReadMode(evidence: MediaEvidence): Boolean =
        evidence.sha == null || originalMediaAccess()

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
                (if (evidence.sha == null) after.modifiedMillis == evidence.row.modifiedMillis
                else reader.digest(mediaEntry(uri, after)) == evidence.sha) && media.row(uri) == after
        }
    }

    private fun begin(action: Action, evidence: MediaEvidence?) = finish(action, CleanupOutcome.APPLYING, evidence?.encode())

    private fun beginFile(action: Action, evidence: FileTrashEvidence) =
        finish(action, CleanupOutcome.APPLYING, evidence.encode())

    private fun finish(action: Action, outcome: CleanupOutcome, evidence: String? = null, expiry: Long? = null) {
        dao.finish(action.id, outcome.name, evidence, expiry)
        action.status = outcome.name
        action.evidence = evidence
        action.expiresMillis = expiry
    }

    fun history(): List<Action> = dao.history()

    fun clearFinishedHistory() {
        val ids = clearableHistoryIds(dao.history())
        if (ids.isNotEmpty()) dao.deleteByIds(ids)
    }

    fun reconcile(now: Long = System.currentTimeMillis()) {
        for (action in dao.unresolved()) {
            val outcome = CleanupOutcome.valueOf(action.status)
            if (action.source == SourceKind.SHARED_STORAGE.name) {
                val fileEvidence = action.decodeFileTrashEvidence()
                val verified = outcome != CleanupOutcome.WAITING &&
                    fileEvidence != null &&
                    shared.trashVolumeAvailable(fileEvidence) &&
                    when (action.kind) {
                        CleanupKind.TRASH_FILE.name ->
                            shared.trashedFilePresent(fileEvidence) && !shared.originalFilePresent(fileEvidence)
                        CleanupKind.RESTORE.name ->
                            !shared.trashedFilePresent(fileEvidence) && shared.originalFilePresent(fileEvidence)
                        CleanupKind.DELETE_FILE.name ->
                            !shared.trashedFilePresent(fileEvidence)
                        else -> false
                    }
                val next = recoverCleanup(outcome, verified)
                if (next == CleanupOutcome.STATE_OBSERVED && fileEvidence != null) {
                    val expiry = if (action.kind == CleanupKind.TRASH_FILE.name) {
                        action.createdMillis + SHARED_TRASH_RETENTION_MILLIS
                    } else {
                        null
                    }
                    finish(action, next, fileEvidence.encode(), expiry)
                } else if (next != outcome) {
                    finish(action, next, action.evidence)
                }
                continue
            }
            val evidence = action.decodeMediaEvidence()
            val after = if (outcome != CleanupOutcome.WAITING && evidence != null &&
                (action.kind == CleanupKind.TRASH.name || action.kind == CleanupKind.RESTORE.name))
                providerRead { verifiedMedia(Uri.parse(action.uri), evidence, action.kind == CleanupKind.TRASH.name,
                    originalReader()) } else null
            val next = recoverCleanup(outcome, after != null)
            if (next == CleanupOutcome.STATE_OBSERVED) {
                finish(action, next, MediaEvidence(requireNotNull(after), requireNotNull(evidence).sha).encode(), after.expiry)
            } else if (next != outcome) {
                finish(action, next, action.evidence)
            }
        }
        reconcileActiveTrash(now, autoDeleteExpired = true)
    }

    private fun reconcileActiveTrash(now: Long, autoDeleteExpired: Boolean) {
        val history = dao.history()
        for (row in activeTrashSnapshot(history, now).items) {
            when (row.kind) {
                CleanupKind.TRASH_FILE.name -> reconcileActiveSharedTrashRow(row, history, now, autoDeleteExpired)
                CleanupKind.TRASH.name -> reconcileActiveMediaTrashRow(row, now)
            }
        }
    }

    private fun reconcileActiveSharedTrashRow(
        row: Action,
        history: List<Action>,
        now: Long,
        autoDeleteExpired: Boolean,
    ) {
        val fileEvidence = row.decodeFileTrashEvidence() ?: return
        if (!shared.trashVolumeAvailable(fileEvidence)) return
        if (!shared.trashedFilePresent(fileEvidence)) {
            val observed = Action().apply {
                kind = CleanupKind.DELETE_FILE.name
                source = row.source
                uri = row.uri
                name = row.name
                sizeBytes = row.sizeBytes
                createdMillis = now
                status = CleanupOutcome.STATE_OBSERVED.name
                evidence = row.evidence
            }
            dao.record(listOf(observed))
        } else if (autoDeleteExpired && shouldAutoDeleteExpiredSharedTrash(row, history, now)) {
            val expiredAction = Action().apply {
                kind = CleanupKind.DELETE_FILE.name
                source = row.source
                uri = row.uri
                name = row.name
                sizeBytes = row.sizeBytes
                createdMillis = now
                status = CleanupOutcome.WAITING.name
                evidence = row.evidence
            }
            expiredAction.id = dao.record(listOf(expiredAction)).single()
            val result = try {
                shared.deleteTrashed(fileEvidence) {
                    beginFile(expiredAction, fileEvidence)
                    true
                }
            } catch (_: SecurityException) {
                if (expiredAction.status == CleanupOutcome.APPLYING.name) CleanupOutcome.UNCERTAIN else CleanupOutcome.DENIED
            } catch (_: IOException) {
                failureStatus(expiredAction)
            } catch (_: RuntimeException) {
                failureStatus(expiredAction)
            }
            finish(expiredAction, result, expiredAction.evidence)
        }
    }

    private fun reconcileActiveMediaTrashRow(row: Action, now: Long) {
        if (row.source != SourceKind.MEDIA_STORE.name) return
        val mediaEvidence = row.decodeMediaEvidence() ?: return
        val mediaUri = Uri.parse(row.uri)
        if (!media.canTarget(mediaUri)) return
        val current = providerRead { media.row(mediaUri) }
        val hasReadPermission = app.checkSelfPermission(mediaReadPermission(mediaUri)) == PackageManager.PERMISSION_GRANTED
        val exists = if (current == null && hasReadPermission) providerRead { media.exists(mediaUri) } else null
        when (observeActiveMediaTrash(current, hasReadPermission, exists)) {
            CleanupKind.RESTORE -> {
                val observed = Action().apply {
                    kind = CleanupKind.RESTORE.name
                    source = row.source
                    uri = row.uri
                    name = row.name
                    sizeBytes = row.sizeBytes
                    createdMillis = now
                    status = CleanupOutcome.STATE_OBSERVED.name
                    evidence = MediaEvidence(requireNotNull(current), mediaEvidence.sha).encode()
                }
                dao.record(listOf(observed))
            }
            CleanupKind.DELETE_MEDIA -> {
                val observed = Action().apply {
                    kind = CleanupKind.DELETE_MEDIA.name
                    source = row.source
                    uri = row.uri
                    name = row.name
                    sizeBytes = row.sizeBytes
                    createdMillis = now
                    status = CleanupOutcome.STATE_OBSERVED.name
                    evidence = row.evidence
                }
                dao.record(listOf(observed))
            }
            else -> Unit
        }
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
