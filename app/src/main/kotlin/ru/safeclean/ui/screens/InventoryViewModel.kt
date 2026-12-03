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
import kotlinx.coroutines.withContext
import ru.safeclean.core.InventoryResult
import ru.safeclean.core.AnalysisResult
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.AnalysisRules
import ru.safeclean.core.Exclusion
import ru.safeclean.core.Finding
import ru.safeclean.core.SourceKind
import ru.safeclean.core.ObjectId
import ru.safeclean.persistence.SafeCleanDatabase.Action
import ru.safeclean.persistence.ScanPolicy
import ru.safeclean.storage.ApplicationUsage
import ru.safeclean.storage.AppsReport
import ru.safeclean.storage.ScanPhase
import ru.safeclean.storage.ScanAnalysis
import ru.safeclean.storage.SourceSelection
import ru.safeclean.storage.CleanupItem
import ru.safeclean.storage.CleanupKind
import ru.safeclean.storage.CleanupOperations
import ru.safeclean.storage.PendingCleanup
import java.io.IOException

internal data class InventoryState(
    val trees: List<String>, val mediaEnabled: Boolean, val fullMediaAccess: Boolean,
    val running: Boolean = false, val count: Int = 0, val result: InventoryResult? = null,
    val analysis: AnalysisResult? = null, val apps: AppsReport? = null,
    val error: String? = null,
    val lastCompletedMillis: Long? = null,
    val phase: ScanPhase = ScanPhase.LISTING,
    val unavailableTrees: Set<String> = emptySet(),
)

internal data class CleanupState(
    val selected: Set<ObjectId> = emptySet(),
    val busy: Boolean = false,
    val history: List<Action> = emptyList(),
    val recent: List<Action> = emptyList(),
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
        lastCompletedMillis = scanPreferences.getLong("completed", 0).takeIf { it > 0 },
        unavailableTrees = sources.unavailableTrees(),
    )
    private val policyState = MutableStateFlow(PolicyState())
    val policy = policyState.asStateFlow()

    fun refreshSourceAccess() {
        current.update { it.copy(fullMediaAccess = sources.fullMediaAccess(), unavailableTrees = sources.unavailableTrees()) }
    }

    fun hasApplicationUsageAccess() = ApplicationUsage(getApplication()).hasAccess()

    suspend fun readApplicationUsage(signal: CancellationSignal) = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        val age = ScanPolicy(app).rules().oldDays
        ApplicationUsage(app).read(signal, age, System.currentTimeMillis())
    }

    fun refreshPolicy() {
        viewModelScope.launch { readPolicy() }
    }

    private suspend fun readPolicy() {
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
            try {
                withContext(Dispatchers.IO) { ScanPolicy(getApplication()).unprotect(id) }
                readPolicy()
                if (current.value.result != null) scan()
            } catch (_: android.database.sqlite.SQLiteException) {
                policyState.update { it.copy(failed = true) }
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

    fun scan() {
        if (signal != null || cleanupState.value.busy) return
        resetSelection()
        val scopes = sources.scopes()
        val cancellation = CancellationSignal()
        signal = cancellation
        current.value = selection().copy(running = true)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    scanner.run(scopes, cancellation, onPhase = { phase -> current.update { it.copy(phase = phase) } }) {
                        count -> current.update { it.copy(count = count) }
                    }
                }
                val completed = if (result.inventory.cancelled) current.value.lastCompletedMillis
                    else System.currentTimeMillis().also { scanPreferences.edit().putLong("completed", it).apply() }
                current.update { it.copy(count = result.inventory.uniqueEntries.size, result = result.inventory,
                    lastCompletedMillis = completed,
                    analysis = result.analysis, apps = result.apps) }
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

    fun protect(entry: InventoryEntry) {
        if (signal != null || cleanupState.value.busy) return
        resetSelection()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { ScanPolicy(getApplication()).protect(entry) }
                scan()
            } catch (_: android.database.sqlite.SQLiteException) {
                current.update { it.copy(error = "Не удалось сохранить исключение. Повторите попытку.") }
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

    fun availableOperation(finding: Finding) = operations.kind(finding)
    fun originalMediaAccess() = operations.originalMediaAccess()

    fun select(id: ObjectId, checked: Boolean) {
        if (signal != null || cleanupState.value.busy) return
        cleanupState.update { it.copy(selected = if (checked) it.selected + id else it.selected - id) }
    }

    fun plan(kind: CleanupKind): List<CleanupItem> {
        val snapshot = current.value
        return operations.plan(snapshot.analysis ?: return emptyList(), snapshot.result ?: return emptyList(),
            cleanupState.value.selected).filter { it.kind == kind }
    }

    fun confirm(kind: CleanupKind, displayed: List<CleanupItem>) {
        if (cleanupState.value.busy || signal != null || displayed.isEmpty() || displayed != plan(kind)) return
        startCleanup { operations.prepare(displayed, kind) }
    }

    fun restore(original: Action) {
        if (cleanupState.value.busy || signal != null) return
        startCleanup { operations.prepareRestore(original) }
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
                showHistory()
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
            showHistory()
        }
    }

    private suspend fun showHistory(showRecent: Boolean = true) {
        val records = withContext(Dispatchers.IO) { operations.history() }
        cleanupState.update { prior ->
            val lastId = prior.history.firstOrNull()?.id ?: 0L
            prior.copy(history = records, selected = emptySet(),
                recent = if (showRecent) records.takeWhile { it.id > lastId } else emptyList())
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
