package ru.safeclean.app

import android.app.Activity
import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.safeclean.ui.screens.OverviewScreen
import ru.safeclean.ui.screens.OverviewViewModel
import ru.safeclean.ui.screens.InventoryViewModel
import ru.safeclean.ui.screens.InventoryScreen
import ru.safeclean.ui.screens.CleanupHistory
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
                val cleanup by inventory.cleanup.collectAsStateWithLifecycle()
                var scanning by rememberSaveable { mutableStateOf(false) }
                var showHistory by rememberSaveable { mutableStateOf(false) }
                var originalAccess by remember { mutableStateOf(inventory.originalMediaAccess()) }
                val requestOriginals = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
                    originalAccess = inventory.originalMediaAccess()
                    if (allowed) {
                        if (showHistory) inventory.refreshJournal()
                        else if (scanning) inventory.scan()
                    }
                }
                val openOriginalPermission: () -> Unit = {
                    if (Build.VERSION.SDK_INT >= 30) requestOriginals.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
                }
                val authorization = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
                    inventory.authorizationResult(it.resultCode == Activity.RESULT_OK)
                }
                LaunchedEffect(cleanup.authorization) {
                    val request = cleanup.authorization ?: return@LaunchedEffect
                    inventory.authorizationLaunched()
                    try {
                        authorization.launch(request)
                    } catch (_: RuntimeException) {
                        inventory.authorizationResult(false)
                    }
                }
                if (showHistory) CleanupHistory(cleanup, originalAccess, openOriginalPermission, inventory::restore) {
                    showHistory = false
                }
                else if (scanning) InventoryScreen(inventory, originalAccess, openOriginalPermission,
                    openHistory = { showHistory = true }) { scanning = false }
                else OverviewScreen(volume, overview::refresh,
                    selection.trees.size + (if (selection.mediaEnabled) 1 else 0),
                    openHistory = { showHistory = true }) { scanning = true }
            }
        }
    }
}
