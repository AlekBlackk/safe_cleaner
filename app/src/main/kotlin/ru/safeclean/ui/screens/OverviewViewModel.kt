package ru.safeclean.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.safeclean.core.StorageCapacity
import ru.safeclean.storage.readInternalVolume
import java.io.IOException

internal sealed interface VolumeState {
    data object Loading : VolumeState
    data class Ready(val capacity: StorageCapacity) : VolumeState
    data object Unavailable : VolumeState
}

internal class OverviewViewModel(application: Application) : AndroidViewModel(application) {
    private val current = MutableStateFlow<VolumeState>(VolumeState.Loading)
    val state = current.asStateFlow()

    init { refresh() }

    fun refresh() {
        if (current.value !is VolumeState.Ready) {
            current.value = VolumeState.Loading
        }
        viewModelScope.launch {
            current.value = withContext(Dispatchers.IO) {
                try {
                    VolumeState.Ready(readInternalVolume(getApplication()))
                } catch (_: IOException) {
                    VolumeState.Unavailable
                } catch (_: SecurityException) {
                    VolumeState.Unavailable
                }
            }
        }
    }
}
