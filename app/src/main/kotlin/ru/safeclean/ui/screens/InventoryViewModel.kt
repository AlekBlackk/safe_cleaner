package ru.safeclean.ui.screens

import android.app.Application
import android.net.Uri
import android.os.CancellationSignal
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
import ru.safeclean.persistence.ScanPolicy
import ru.safeclean.storage.AppsReport
import ru.safeclean.storage.ScanAnalysis
import ru.safeclean.storage.SourceSelection
import java.io.IOException

internal data class InventoryState(
    val trees: List<String>, val mediaEnabled: Boolean, val fullMediaAccess: Boolean,
    val running: Boolean = false, val count: Int = 0, val result: InventoryResult? = null,
    val analysis: AnalysisResult? = null, val apps: AppsReport? = null,
    val error: String? = null,
)

internal class InventoryViewModel(application: Application) : AndroidViewModel(application) {
    private val sources = SourceSelection(application)
    private val scanner = ScanAnalysis(application)
    private var signal: CancellationSignal? = null
    private fun selection() = InventoryState(sources.trees.sorted(), sources.mediaEnabled, sources.fullMediaAccess())
    private val current = MutableStateFlow(selection())
    val state = current.asStateFlow()

    fun addTree(uri: Uri) {
        try {
            sources.addTree(uri)
            current.value = selection()
        } catch (_: SecurityException) {
            current.update { it.copy(error = "Не удалось сохранить доступ к папке. Выберите её ещё раз.") }
        }
    }

    fun removeTree(uri: String) {
        sources.removeTree(uri)
        current.value = selection()
    }

    fun setMedia(enabled: Boolean) {
        sources.mediaEnabled = enabled
        current.value = selection()
    }

    fun scan() {
        if (signal != null) return
        val scopes = sources.scopes()
        val cancellation = CancellationSignal()
        signal = cancellation
        current.value = selection().copy(running = true)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    scanner.run(scopes, cancellation) { count -> current.update { it.copy(count = count) } }
                }
                current.update { it.copy(count = result.inventory.uniqueEntries.size, result = result.inventory,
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
        if (signal != null) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ScanPolicy(getApplication()).protect(entry) }
            scan()
        }
    }

    fun cancel() {
        val active = signal ?: return
        // A remote provider can block cancel() even after the ViewModel's scope is cleared.
        Dispatchers.IO.asExecutor().execute(active::cancel)
    }
    override fun onCleared() { cancel() }
}
