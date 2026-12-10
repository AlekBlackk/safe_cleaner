package ru.safeclean.ui.screens

import android.app.Application
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ru.safeclean.core.InventoryResult
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.AnalysisResult
import ru.safeclean.core.AnalysisRules
import ru.safeclean.core.Exclusion
import ru.safeclean.core.Finding
import ru.safeclean.core.CleanupOutcome
import ru.safeclean.core.Category
import ru.safeclean.core.SafetyLevel
import ru.safeclean.core.SourceKind
import ru.safeclean.core.ObjectId
import ru.safeclean.core.StorageCapacity
import ru.safeclean.core.chooseDuplicateKeeper
import ru.safeclean.persistence.SafeCleanDatabase.Action
import ru.safeclean.persistence.ScanPolicy
import ru.safeclean.storage.ApplicationUsage
import ru.safeclean.storage.StorageBreakdown
import ru.safeclean.storage.ScanPhase
import ru.safeclean.storage.ScanAnalysis
import ru.safeclean.storage.SourceSelection
import ru.safeclean.storage.CleanupItem
import ru.safeclean.storage.CleanupKind
import ru.safeclean.storage.CleanupOperations
import ru.safeclean.storage.PendingCleanup
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

internal data class InventoryState(
    val trees: List<String>, val mediaEnabled: Boolean, val fullMediaAccess: Boolean,
    val fullStorageAccess: Boolean = false,
    val running: Boolean = false, val count: Int = 0, val result: InventoryResult? = null,
    val preserveLocationOnScan: Boolean = false,
    val analysis: AnalysisResult? = null,
    val error: String? = null,
    val lastCompletedMillis: Long? = null,
    val startedAt: Long = 0,
    val durationMillis: Long? = null,
    val expectedEnd: Long? = null,
    val phase: ScanPhase = ScanPhase.LISTING,
    val phaseCompleted: Int = 0,
    val phaseTotal: Int? = null,
    val unavailableTrees: Set<String> = emptySet(),
    val savedSummary: OverviewFindingsSummary? = null,
)

internal enum class NoticeDestination { TRASH, JOURNAL }

internal data class CleanupNotice(
    val id: Long,
    val message: String,
    val actionLabel: String? = null,
    val destination: NoticeDestination? = null,
)

private val nextNoticeId = AtomicLong(1L)

internal fun buildCleanupNotice(rows: List<Action>): CleanupNotice? {
    if (rows.isEmpty()) return null
    val id = nextNoticeId.getAndIncrement()
    val singleTarget = rows.size == 1
    val file = if (singleTarget) "файл" else "файлы"
    if (rows.all { it.status == CleanupOutcome.DENIED.name }) {
        val unchanged = if (singleTarget) "файл не изменён" else "файлы не изменены"
        return CleanupNotice(id, "Доступ не выдан, $unchanged")
    }
    val kinds = rows.map { CleanupKind.valueOf(it.kind) }
    if (kinds.all { it == CleanupKind.RESTORE }) {
        val restored = rows.count { it.status == CleanupOutcome.SUCCESS.name }
        val skipped = rows.size - restored
        return when {
            restored == rows.size -> CleanupNotice(id, "Восстановлено: $restored")
            restored > 0 -> CleanupNotice(id, "Восстановлено: $restored · Пропущено: $skipped", "Журнал", NoticeDestination.JOURNAL)
            rows.all { it.status == CleanupOutcome.CONFLICT.name } -> {
                val conflict = if (singleTarget) "исходное имя занято" else "исходные имена заняты"
                CleanupNotice(id, "Не удалось восстановить: $conflict", "Журнал", NoticeDestination.JOURNAL)
            }
            else -> CleanupNotice(id, "Не удалось восстановить $file", "Журнал", NoticeDestination.JOURNAL)
        }
    }
    if (kinds.all { it.isPermanentDeletion() }) {
        val observed = rows.count { it.status == CleanupOutcome.STATE_OBSERVED.name }
        val deleted = rows.count { it.status == CleanupOutcome.SUCCESS.name } + observed
        val skipped = rows.size - deleted
        val summary = if (observed > 0) "Удалено из корзины: $deleted" else "Удалено навсегда: $deleted"
        return when {
            skipped == 0 && observed == 0 -> CleanupNotice(id, summary)
            skipped == 0 -> CleanupNotice(id, summary, "Журнал", NoticeDestination.JOURNAL)
            deleted > 0 -> CleanupNotice(id, "$summary · Пропущено: $skipped", "Журнал", NoticeDestination.JOURNAL)
            else -> CleanupNotice(id, "Не удалось удалить $file", "Журнал", NoticeDestination.JOURNAL)
        }
    }
    if (kinds.all { it == CleanupKind.CLEAR_PREVIEW }) {
        val cleared = rows.count { it.status == CleanupOutcome.SUCCESS.name }
        val skipped = rows.size - cleared
        val clearedLabel = clearedPreviewsMessage(cleared)
        return when {
            cleared == rows.size -> CleanupNotice(id, clearedLabel)
            cleared > 0 -> CleanupNotice(id, "$clearedLabel · Пропущено: $skipped", "Журнал", NoticeDestination.JOURNAL)
            else -> CleanupNotice(
                id,
                if (singleTarget) "Не удалось очистить эскиз" else "Не удалось очистить эскизы",
                "Журнал",
                NoticeDestination.JOURNAL,
            )
        }
    }
    val trashed = rows.count {
        (it.kind == CleanupKind.TRASH.name || it.kind == CleanupKind.TRASH_FILE.name) &&
            it.status == CleanupOutcome.SUCCESS.name
    }
    val clearedPreviews = rows.count {
        it.kind == CleanupKind.CLEAR_PREVIEW.name && it.status == CleanupOutcome.SUCCESS.name
    }
    val skipped = rows.size - trashed - clearedPreviews
    val clearedLabel = clearedPreviewsMessage(clearedPreviews)
    return when {
        trashed > 0 && clearedPreviews == 0 && skipped == 0 ->
            CleanupNotice(id, "Перемещено в корзину: $trashed", "В корзину", NoticeDestination.TRASH)
        trashed > 0 && clearedPreviews == 0 ->
            CleanupNotice(id, "В корзине: $trashed · Пропущено: $skipped", "В корзину", NoticeDestination.TRASH)
        trashed > 0 && skipped == 0 ->
            CleanupNotice(id, "В корзине: $trashed · $clearedLabel", "В корзину", NoticeDestination.TRASH)
        trashed > 0 -> {
            val previewSummary = if (clearedPreviews == 1) clearedLabel else "Эскизы: $clearedPreviews"
            CleanupNotice(id, "В корзине: $trashed · $previewSummary · Пропущено: $skipped", "В корзину", NoticeDestination.TRASH)
        }
        clearedPreviews > 0 ->
            CleanupNotice(id, "$clearedLabel · Пропущено: $skipped", "Журнал", NoticeDestination.JOURNAL)
        else -> CleanupNotice(id, "Не удалось переместить $file", "Журнал", NoticeDestination.JOURNAL)
    }
}

private fun clearedPreviewsMessage(count: Int): String =
    if (count == 1) "Эскиз очищен" else "Эскизы очищены: $count"

internal data class CleanupState(
    val selected: Set<ObjectId> = emptySet(),
    val busy: Boolean = false,
    val history: List<Action> = emptyList(),
    val recent: List<Action> = emptyList(),
    val notice: CleanupNotice? = null,
    val authorization: IntentSenderRequest? = null,
    val error: String? = null,
)

internal data class PolicyState(
    val rules: AnalysisRules? = null,
    val exclusions: List<LocatedExclusion> = emptyList(),
    val failed: Boolean = false,
)

internal data class LocatedExclusion(val exclusion: Exclusion, val name: String, val location: String)

internal class InventoryViewModel(application: Application) : AndroidViewModel(application) {
    private val sources = SourceSelection(application)
    private val scanner = ScanAnalysis(application)
    private var signal: CancellationSignal? = null
    private val scanPreferences = application.getSharedPreferences("scan_summary", Application.MODE_PRIVATE)
    private fun selection() = InventoryState(
        sources.trees.sorted(), sources.mediaEnabled, sources.fullMediaAccess(),
        fullStorageAccess = sources.fullStorageAccess(),
        lastCompletedMillis = scanPreferences.getLong("completed", 0).takeIf { it > 0 },
        unavailableTrees = sources.unavailableTrees(),
        savedSummary = decodeOverviewSummary(scanPreferences.getString("overview_summary", null)),
    )
    private val policyMutex = Mutex()
    private val policyState = MutableStateFlow(PolicyState())
    val policy = policyState.asStateFlow()

    fun refreshSourceAccess() {
        current.update { it.copy(fullMediaAccess = sources.fullMediaAccess(), fullStorageAccess = sources.fullStorageAccess(), unavailableTrees = sources.unavailableTrees()) }
    }

    fun hasApplicationUsageAccess() = ApplicationUsage(getApplication()).hasAccess()

    suspend fun readApplicationUsage(signal: CancellationSignal) = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        val age = policyMutex.withLock { ScanPolicy(app).rules().oldDays }
        ApplicationUsage(app).read(signal, age, System.currentTimeMillis())
    }

    suspend fun readStorageBreakdown(capacity: StorageCapacity, signal: CancellationSignal): StorageBreakdown? =
        withContext(Dispatchers.IO) {
            ru.safeclean.storage.readStorageBreakdown(getApplication(), capacity, signal)
        }

    fun refreshPolicy() {
        viewModelScope.launch { readPolicy() }
    }

    private suspend fun readPolicy() = policyMutex.withLock { readPolicyLocked() }

    private suspend fun readPolicyLocked() {
        policyState.value = withContext(Dispatchers.IO) {
            try {
                val policy = ScanPolicy(getApplication())
                PolicyState(policy.rules(), policy.exclusions().map(::locateExclusion))
            } catch (_: android.database.sqlite.SQLiteException) {
                PolicyState(failed = true)
            }
        }
    }

    private fun locateExclusion(entry: Exclusion): LocatedExclusion {
        if (entry.id.kind == SourceKind.PREVIEW_CACHE)
            return LocatedExclusion(entry, "Эскиз SafeClean", "Локальные эскизы SafeClean")
        val uri = Uri.parse(entry.id.uri)
        if (entry.id.kind == SourceKind.SHARED_STORAGE) {
            val path = uri.path.orEmpty()
            return LocatedExclusion(entry, path.substringAfterLast('/'), path.substringBeforeLast('/'))
        }
        val media = entry.id.kind == SourceKind.MEDIA_STORE
        val fallback = if (media) "Медиатека Android" else "Выбранная папка"
        val known = current.value.result?.entries?.firstOrNull { it.id == entry.id }
        if (known != null) return LocatedExclusion(entry, known.name, known.locationLabel())
        val name = if (media) MediaStore.MediaColumns.DISPLAY_NAME else DocumentsContract.Document.COLUMN_DISPLAY_NAME
        val hasRelativePath = media && android.os.Build.VERSION.SDK_INT >= 29
        val columns = if (hasRelativePath) arrayOf(name, MediaStore.MediaColumns.RELATIVE_PATH) else arrayOf(name)
        try {
            getApplication<Application>().contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val displayName = cursor.getString(0)?.takeIf(String::isNotBlank)
                    val path = if (hasRelativePath) cursor.getString(1)?.trimEnd('/')?.takeIf(String::isNotBlank) else null
                    if (displayName != null) return LocatedExclusion(entry, displayName, path ?: fallback)
                }
            }
        } catch (_: RuntimeException) {
            // Access may have been revoked or a document provider may no longer be present.
        }
        val document = if (media) null else runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        return LocatedExclusion(entry, document?.substringAfterLast('/') ?: "Имя недоступно",
            document?.substringBeforeLast('/', "")?.takeIf(String::isNotBlank) ?: fallback)
    }

    fun unprotect(id: ObjectId) {
        if (signal != null || cleanupState.value.busy) return
        viewModelScope.launch {
            var shouldRescan = false
            policyMutex.withLock {
                if (signal != null || cleanupState.value.busy) return@withLock
                try {
                    withContext(Dispatchers.IO) { ScanPolicy(getApplication()).unprotect(id) }
                    readPolicyLocked()
                    shouldRescan = current.value.result != null
                } catch (_: android.database.sqlite.SQLiteException) {
                    policyState.update { it.copy(failed = true) }
                }
            }
            if (shouldRescan) scan()
        }
    }

    fun updateRules(oldDays: Int? = null, largeBytes: Long? = null) {
        if (signal != null || cleanupState.value.busy) return
        viewModelScope.launch {
            policyMutex.withLock {
                if (signal != null || cleanupState.value.busy) return@withLock
                try {
                    val base = policyState.value.rules
                        ?: withContext(Dispatchers.IO) { ScanPolicy(getApplication()).rules() }
                    val targetOldDays = oldDays ?: base.oldDays
                    val targetLargeBytes = largeBytes ?: base.largeBytes
                    val updated = withContext(Dispatchers.IO) {
                        ScanPolicy(getApplication()).updateRules(targetOldDays, targetLargeBytes)
                    }
                    policyState.update { it.copy(rules = updated, failed = false) }
                } catch (_: android.database.sqlite.SQLiteException) {
                    policyState.update { it.copy(failed = true) }
                }
            }
        }
    }
    private val current = MutableStateFlow(selection())
    val state = current.asStateFlow()
    private val operations = CleanupOperations(application)
    private val cleanupState = MutableStateFlow(CleanupState())
    val cleanup = cleanupState.asStateFlow()
    private var pending: PendingCleanup? = null
    private var ownsCleanupSession = false

    init { refreshJournal() }

    fun refreshJournal() {
        if (cleanupState.value.busy) return
        cleanupState.update { it.copy(busy = true) }
        ownsCleanupSession = operations.reserveSession()
        runCleanup {
            if (ownsCleanupSession) withContext(Dispatchers.IO) { operations.reconcile() }
            showHistory(showRecent = false)
        }
    }

    fun addTree(uri: Uri) {
        if (cleanupState.value.busy) return
        try {
            sources.addTree(uri)
            current.value = selection()
            resetSelection()
        } catch (_: SecurityException) {
            current.update { it.copy(error = "Не удалось сохранить доступ к папке. Выберите её ещё раз.") }
        }
    }

    fun removeTree(uri: String) {
        if (cleanupState.value.busy) return
        sources.removeTree(uri)
        current.value = selection()
        resetSelection()
    }

    fun setMedia(enabled: Boolean) {
        if (cleanupState.value.busy) return
        sources.mediaEnabled = enabled
        current.value = selection()
        resetSelection()
    }

    fun shouldRequestScanAccess() = !sources.mediaConfigured
    fun shouldRequestStorageAccess() = android.os.Build.VERSION.SDK_INT >= 30 &&
        !sources.fullStorageAccess() && !sources.storageAccessOffered

    fun markStorageAccessOffered() { sources.storageAccessOffered = true }

    fun startWithMediaAccess(preserveLocation: Boolean = false) {
        setMedia(true)
        scan(preserveLocation)
    }

    fun scan(preserveLocation: Boolean = false) {
        if (signal != null || cleanupState.value.busy) return
        resetSelection()
        val scopes = sources.scopes(includeShared = true)
        val cancellation = CancellationSignal()
        signal = cancellation
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val access = sources.backgroundSources()
        val scopeKey = listOf(
            scopes.map { "${it.kind.name}:${it.uri}" }.sorted(),
            access.readable.map { it.uri }.sorted(),
            access.mediaPermissions.sorted(),
            access.originalMediaAccess,
        ).hashCode()
        val previousDuration = scanPreferences.getLong("duration", 0)
            .takeIf { it > 0 && scanPreferences.getInt("duration_scope", 0) == scopeKey }
        val historicalEnd = previousDuration?.let { startedAt + it }
        current.value = selection().copy(running = true, startedAt = startedAt, expectedEnd = historicalEnd,
            preserveLocationOnScan = preserveLocation)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    scanner.run(scopes, cancellation,
                        onPhase = { phase ->
                            current.update {
                                it.copy(phase = phase, phaseCompleted = 0, phaseTotal = null,
                                    expectedEnd = historicalEnd.takeIf { phase == ScanPhase.LISTING })
                            }
                        },
                        onPhaseProgress = { completed, total ->
                            current.update { it.copy(phaseCompleted = completed, phaseTotal = total) }
                        },
                        onSnapshotEstimate = { remaining ->
                            current.update { it.copy(expectedEnd = android.os.SystemClock.elapsedRealtime() + remaining) }
                        },
                        onProgress = { count -> current.update { it.copy(count = count) } },
                    )
                }
                val completed = if (result.inventory.cancelled) current.value.lastCompletedMillis
                    else System.currentTimeMillis()
                val duration = android.os.SystemClock.elapsedRealtime() - startedAt
                val persistedSummary = if (result.inventory.cancelled) null
                    else buildOverviewFindingsSummary(result.inventory, result.analysis)
                if (!result.inventory.cancelled && completed != null && persistedSummary != null) {
                    scanPreferences.edit()
                        .putLong("completed", completed)
                        .putLong("duration", duration)
                        .putInt("duration_scope", scopeKey)
                        .putString("overview_summary", encodeOverviewSummary(persistedSummary))
                        .apply()
                }
                current.update {
                    it.copy(
                        durationMillis = duration,
                        count = result.inventory.uniqueEntries.size,
                        result = result.inventory,
                        lastCompletedMillis = completed,
                        analysis = result.analysis,
                        savedSummary = persistedSummary ?: it.savedSummary,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                current.update { it.copy(error = "Не удалось завершить чтение. Повторите сканирование.") }
            } catch (failure: RuntimeException) {
                if (getApplication<Application>().applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
                    android.util.Log.w("SafeCleanScan", "${failure.javaClass.simpleName} at ${failure.stackTrace.take(5).joinToString()}")
                current.update { it.copy(error = "Сканирование прервано. Проверьте доступ к источникам и повторите.") }
            } finally {
                signal = null
                current.update { it.copy(running = false) }
            }
        }
    }

    fun cancel() {
        val active = signal ?: return
        // A remote provider can block cancel() even after the ViewModel's scope is cleared.
        Dispatchers.IO.asExecutor().execute(active::cancel)
    }
    override fun onCleared() {
        cancel()
        if (pending != null) {
            pending = null
            releaseCleanupSession()
        }
    }

    fun availableOperation(entry: InventoryEntry, finding: Finding?, mediaObservations: List<InventoryEntry>) =
        operations.kind(finding ?: entry.manualFinding(), mediaObservations)

    fun canDeleteMediaPermanently(entry: InventoryEntry, finding: Finding?, mediaObservations: List<InventoryEntry>) =
        operations.permanentMediaKind(finding ?: entry.manualFinding(), mediaObservations) != null

    fun recommendsCleanup(finding: Finding, mediaObservations: List<InventoryEntry>): Boolean =
        operations.recommendedKind(finding, mediaObservations) != null
    fun originalMediaAccess() = operations.originalMediaAccess()
    fun hasFullMediaPermission(entry: InventoryEntry) = sources.hasFullMediaPermission(entry)

    fun select(id: ObjectId, checked: Boolean) {
        if (signal != null || cleanupState.value.busy) return
        cleanupState.update { it.copy(selected = if (checked) it.selected + id else it.selected - id) }
    }

    fun clearSelection() {
        if (cleanupState.value.busy) return
        cleanupState.update { it.copy(selected = emptySet()) }
    }

    fun canChooseDuplicateKeeper(id: ObjectId): Boolean = keeperChange(id) != null

    fun keepDuplicate(id: ObjectId): String? {
        if (signal != null || cleanupState.value.busy) return null
        val (report, previousKeeperKey) = keeperChange(id) ?: return null
        cleanupState.update { it.copy(selected = it.selected - id) }
        current.update { it.copy(analysis = report) }
        return previousKeeperKey
    }

    private fun keeperChange(id: ObjectId): Pair<AnalysisResult, String>? {
        val state = current.value
        val report = state.analysis ?: return null
        val inventory = state.result ?: return null
        val keeper = report.findings.firstOrNull { it.entry.id == id }?.duplicate?.keeper ?: return null
        val updated = chooseDuplicateKeeper(report, inventory, id) ?: return null
        if (operations.plan(updated, inventory, setOf(keeper.id)).none { !it.manual }) return null
        return updated to keeper.observationKey
    }

    fun trashPlan(selected: Set<ObjectId> = cleanupState.value.selected): List<CleanupItem> {
        val snapshot = current.value
        val inventory = snapshot.result ?: return emptyList()
        val report = snapshot.analysis ?: AnalysisResult(
            inventory.uniqueEntries.filter { it.id in selected }.map { it.manualFinding() },
            rulesVersion = 0,
        )
        return operations.trashPlan(report, inventory, selected)
    }

    fun plan(kind: CleanupKind, selected: Set<ObjectId> = cleanupState.value.selected): List<CleanupItem> {
        val snapshot = current.value
        val inventory = snapshot.result ?: return emptyList()
        val report = snapshot.analysis ?: AnalysisResult(inventory.uniqueEntries.filter { it.id in selected }
            .map { it.manualFinding() }, rulesVersion = 0)
        return operations.plan(report, inventory, selected, permanentMedia = kind == CleanupKind.DELETE_MEDIA)
            .filter { it.kind == kind }
    }

    private fun InventoryEntry.manualFinding() = Finding(this, Category.UNKNOWN, SafetyLevel.REVIEW, "")

    fun confirmTrash(displayed: List<CleanupItem>, singleFile: ObjectId? = null) {
        val selected = singleFile?.let(::setOf) ?: cleanupState.value.selected
        if (cleanupState.value.busy || signal != null || displayed.isEmpty() || displayed != trashPlan(selected)) return
        startCleanup { operations.prepareBatch(displayed) }
    }

    fun confirm(kind: CleanupKind, displayed: List<CleanupItem>, singleFile: ObjectId? = null) {
        val selected = singleFile?.let(::setOf) ?: cleanupState.value.selected
        if (cleanupState.value.busy || signal != null || displayed.isEmpty() || displayed != plan(kind, selected)) return
        startCleanup { operations.prepare(displayed, kind) }
    }

    fun restore(originals: List<Action>) {
        if (cleanupState.value.busy || signal != null || originals.isEmpty()) return
        startCleanup { operations.prepareRestoreBatch(originals) }
    }

    fun restore(original: Action) = restore(listOf(original))

    fun deleteTrashed(originals: List<Action>) {
        if (cleanupState.value.busy || signal != null || originals.isEmpty()) return
        startCleanup { operations.prepareDeleteTrashedBatch(originals) }
    }

    fun deleteTrashed(original: Action) = deleteTrashed(listOf(original))

    fun clearHistory() {
        if (cleanupState.value.busy || signal != null) return
        if (!operations.reserveSession()) {
            cleanupState.update { it.copy(error = "Другая операция очистки ещё выполняется.") }
            return
        }
        ownsCleanupSession = true
        cleanupState.update { it.copy(busy = true, error = null) }
        runCleanup {
            withContext(Dispatchers.IO) { operations.clearFinishedHistory() }
            showHistory(showRecent = false)
        }
    }

    fun dismissNotice(id: Long) {
        cleanupState.update { state -> if (state.notice?.id == id) state.copy(notice = null) else state }
    }

    private fun startCleanup(prepare: () -> PendingCleanup) {
        if (!operations.reserveSession()) {
            cleanupState.update { it.copy(error = "Другая операция очистки ещё выполняется.") }
            return
        }
        ownsCleanupSession = true
        cleanupState.update { it.copy(busy = true, error = null) }
        runCleanup {
            val prepared = withContext(Dispatchers.IO) { prepare() }
            if (prepared.authorization != null) {
                pending = prepared
                cleanupState.update {
                    it.copy(authorization = IntentSenderRequest.Builder(prepared.authorization.intentSender).build())
                }
            } else {
                withContext(Dispatchers.IO) { operations.complete(prepared, approved = true) }
                removeDeletedEntries(prepared)
                showHistory(completed = prepared)
            }
        }
    }

    fun authorizationLaunched() {
        cleanupState.update { it.copy(authorization = null) }
    }

    fun authorizationResult(approved: Boolean) {
        val active = pending ?: return
        pending = null
        runCleanup {
            withContext(Dispatchers.IO) { operations.complete(active, approved) }
            removeDeletedEntries(active)
            showHistory(completed = active)
        }
    }

    private fun removeDeletedEntries(completed: PendingCleanup) {
        val deletedKeys = completed.targets.mapNotNull { target ->
            target.item?.takeIf {
                it.kind.removesInventoryEntry() &&
                    target.action.status == CleanupOutcome.SUCCESS.name
            }?.entry?.observationKey
        }.toSet()
        val mediaRecordKeys = completed.targets.mapNotNull { target ->
            target.item?.takeIf {
                it.kind == CleanupKind.DELETE_MEDIA && target.action.status == CleanupOutcome.STATE_OBSERVED.name
            }?.entry?.observationKey
        }.toSet()
        val affectedKeys = deletedKeys + mediaRecordKeys
        if (affectedKeys.isEmpty()) return
        current.update { state ->
            val previousEntries = state.result?.entries.orEmpty()
            val removed = previousEntries.filter {
                it.observationKey in deletedKeys ||
                    it.observationKey in mediaRecordKeys && it.id.kind == SourceKind.MEDIA_STORE
            }.mapTo(hashSetOf()) { it.id }
            val inventory = state.result?.copy(entries = previousEntries.filter { it.id !in removed })
            val retainedAliases = inventory?.uniqueEntries.orEmpty()
                .filter { it.observationKey in mediaRecordKeys }.associateBy { it.observationKey }
            state.copy(
                result = inventory,
                analysis = state.analysis?.let { analysis ->
                    val remaining = analysis.findings.mapNotNull { finding ->
                        val key = finding.entry.observationKey
                        when {
                            key in deletedKeys -> null
                            key in mediaRecordKeys -> retainedAliases[key]?.manualFinding()
                            else -> finding
                        }
                    }
                    val keepers = remaining.mapNotNullTo(hashSetOf()) { finding ->
                        finding.duplicate?.keeper?.observationKey?.takeUnless { it in affectedKeys }
                    }
                    analysis.copy(findings = remaining.map { finding ->
                        val lostDuplicate = finding.duplicate?.keeper?.observationKey in affectedKeys
                        val lostSimilar = finding.similarTo in removed
                        val orphanKeeper = finding.category == Category.KEEPER && finding.entry.observationKey !in keepers
                        if (!lostDuplicate && !lostSimilar && !orphanKeeper) return@map finding
                        val lostCategory = finding.category in setOf(Category.EXACT_COPY, Category.SIMILAR_IMAGE, Category.KEEPER)
                        finding.copy(
                            category = if (lostCategory) Category.UNKNOWN else finding.category,
                            duplicate = finding.duplicate.takeUnless { lostDuplicate },
                            similarTo = finding.similarTo.takeUnless { lostSimilar },
                            explanation = if (lostCategory) "" else finding.explanation,
                        )
                    })
                },
            )
        }
        val snapshot = current.value
        val updatedInventory = snapshot.result
        if (updatedInventory != null && !updatedInventory.cancelled) {
            val updatedSummary = buildOverviewFindingsSummary(updatedInventory, snapshot.analysis)
            scanPreferences.edit().putString("overview_summary", encodeOverviewSummary(updatedSummary)).apply()
            current.update { it.copy(savedSummary = updatedSummary) }
        }
    }

    private suspend fun showHistory(showRecent: Boolean = true, completed: PendingCleanup? = null) {
        val records = withContext(Dispatchers.IO) { operations.history() }
        cleanupState.update { prior ->
            val lastId = prior.history.firstOrNull()?.id ?: 0L
            val recent = if (showRecent) records.takeWhile { it.id > lastId } else emptyList()
            val noticeRows = if (completed != null) recent.filter { it.id in completed.actionIds } else recent
            val handled = recent.map { ObjectId(SourceKind.valueOf(it.source), it.uri) }.toSet()
            val notice = if (showRecent && noticeRows.isNotEmpty()) buildCleanupNotice(noticeRows) else prior.notice
            prior.copy(
                history = records,
                selected = prior.selected - handled - completed?.selectionIds.orEmpty(),
                recent = recent,
                notice = notice,
            )
        }
    }

    private fun runCleanup(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                cleanupState.update { it.copy(error = "Не удалось завершить операцию. Проверьте историю после перезапуска.") }
            } finally {
                if (pending == null) {
                    releaseCleanupSession()
                    cleanupState.update { it.copy(busy = false) }
                }
            }
        }
    }

    private fun releaseCleanupSession() {
        if (ownsCleanupSession) {
            ownsCleanupSession = false
            operations.releaseSession()
        }
    }

    private fun resetSelection() = cleanupState.update { it.copy(selected = emptySet(), recent = emptyList()) }
}
