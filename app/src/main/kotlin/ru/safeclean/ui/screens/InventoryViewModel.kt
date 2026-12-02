package ru.safeclean.ui.screens

import android.app.Application
import android.net.Uri
import android.os.CancellationSignal
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.safeclean.core.InventoryResult
import ru.safeclean.storage.InventoryScanner
import ru.safeclean.storage.SourceSelection

internal data class InventoryState(
    val trees: List<String>, val mediaEnabled: Boolean, val fullMediaAccess: Boolean,
    val running: Boolean = false, val count: Int = 0, val result: InventoryResult? = null,
    val error: String? = null,
)

internal class InventoryViewModel(application: Application) : AndroidViewModel(application) {
    private val sources = SourceSelection(application)
    private val scanner = InventoryScanner(application)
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
        if (scopes.isEmpty()) return
        val cancellation = CancellationSignal()
        signal = cancellation
        current.value = selection().copy(running = true)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    scanner.scan(scopes, cancellation) { count -> current.update { it.copy(count = count) } }
                }
                current.update { it.copy(running = false, count = result.entries.size, result = result) }
            } finally {
                signal = null
            }
        }
    }

    fun cancel() { signal?.cancel() }
    override fun onCleared() { cancel() }
}
