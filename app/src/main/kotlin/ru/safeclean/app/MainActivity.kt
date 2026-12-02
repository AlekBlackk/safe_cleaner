package ru.safeclean.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.safeclean.ui.screens.OverviewScreen
import ru.safeclean.ui.screens.OverviewViewModel
import ru.safeclean.ui.screens.InventoryViewModel
import ru.safeclean.ui.screens.InventoryScreen
import ru.safeclean.ui.theme.SafeCleanTheme

class MainActivity : ComponentActivity() {
    private val overview: OverviewViewModel by viewModels()
    private val inventory: InventoryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SafeCleanTheme {
                val volume by overview.state.collectAsStateWithLifecycle()
                val selection by inventory.state.collectAsStateWithLifecycle()
                var scanning by rememberSaveable { mutableStateOf(false) }
                if (scanning) InventoryScreen(inventory) { scanning = false }
                else OverviewScreen(volume, overview::refresh,
                    selection.trees.size + (if (selection.mediaEnabled) 1 else 0)) { scanning = true }
            }
        }
    }
}
