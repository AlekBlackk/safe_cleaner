package ru.safeclean.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.safeclean.background.BackgroundChecks
import ru.safeclean.background.BackgroundNotifications
import ru.safeclean.core.Category
import ru.safeclean.ui.components.AppIcon
import ru.safeclean.ui.components.Glyph
import ru.safeclean.ui.screens.*
import ru.safeclean.ui.theme.SafeCleanTheme

private enum class Destination(val title: String, val icon: Glyph) {
    OVERVIEW("Обзор", Glyph.HOME), MEMORY("Память", Glyph.STORAGE), HISTORY("История", Glyph.HISTORY),
}

class MainActivity : ComponentActivity() {
    private val overview: OverviewViewModel by viewModels()
    private val inventory: InventoryViewModel by viewModels()
    private var openRecommendations by mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == BackgroundNotifications.OPEN_RECOMMENDATIONS) openRecommendations = true
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openRecommendations = savedInstanceState == null &&
            intent.action == BackgroundNotifications.OPEN_RECOMMENDATIONS
        BackgroundChecks(this).reconcile()
        enableEdgeToEdge()
        val preferences = getSharedPreferences("appearance", MODE_PRIVATE)
        setContent {
            var theme by remember { mutableStateOf(preferences.getString("theme", "Системная") ?: "Системная") }
            val dark = when (theme) {
                "Светлая" -> false
                "Тёмная" -> true
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                val status = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = status, navigationBarStyle = status)
            }
            SafeCleanTheme(dark) {
                val volume by overview.state.collectAsStateWithLifecycle()
                val selection by inventory.state.collectAsStateWithLifecycle()
                val cleanup by inventory.cleanup.collectAsStateWithLifecycle()
                var destination by rememberSaveable { mutableStateOf(Destination.OVERVIEW) }
                var page by rememberSaveable { mutableStateOf("") }
                var focusCategory by rememberSaveable { mutableStateOf<Category?>(null) }
                var historyFromWorkflow by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(openRecommendations, cleanup.busy) {
                    if (openRecommendations && !cleanup.busy) {
                        destination = Destination.OVERVIEW
                        page = ""
                        historyFromWorkflow = false
                        openRecommendations = false
                    }
                }
                val screens = rememberSaveableStateHolder()
                var originalAccess by remember { mutableStateOf(inventory.originalMediaAccess()) }
                val requestOriginals = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
                    originalAccess = inventory.originalMediaAccess()
                    if (allowed && page == "inventory") inventory.scan()
                    if (allowed && destination == Destination.HISTORY) inventory.refreshJournal()
                }
                val openOriginalPermission: () -> Unit = {
                    if (Build.VERSION.SDK_INT >= 29) requestOriginals.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
                }
                val authorization = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
                    inventory.authorizationResult(it.resultCode == Activity.RESULT_OK)
                }
                LifecycleResumeEffect(Unit) {
                    inventory.refreshSourceAccess()
                    originalAccess = inventory.originalMediaAccess()
                    onPauseOrDispose { }
                }
                LaunchedEffect(cleanup.recent) {
                    if (cleanup.recent.isNotEmpty()) overview.refresh()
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
                val back: () -> Unit = {
                    when {
                        page == "sources-settings" -> page = "settings"
                        page.isNotEmpty() -> page = ""
                        historyFromWorkflow -> {
                            historyFromWorkflow = false
                            destination = Destination.OVERVIEW
                            page = "inventory"
                        }
                        else -> destination = Destination.OVERVIEW
                    }
                }
                BackHandler(page.isNotEmpty() || destination != Destination.OVERVIEW) {
                    if (page != "trash" || !cleanup.busy) back()
                }
                val openHistory: () -> Unit = {
                    historyFromWorkflow = true
                    destination = Destination.HISTORY
                    page = ""
                }
                val openTrashFromWorkflow: () -> Unit = {
                    openHistory()
                    page = "trash"
                }
                val check: () -> Unit = {
                    focusCategory = null
                    page = "inventory"
                    if (!selection.running && (selection.result != null || selection.trees.isNotEmpty() || selection.mediaEnabled)) {
                        inventory.scan()
                    }
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val wide = maxWidth >= 600.dp
                    val topLevel = page.isEmpty()
                    val navigate: (Destination) -> Unit = {
                        historyFromWorkflow = false
                        destination = it
                    }
                    val navigationColors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer)
                    Scaffold(
                        topBar = {
                            TopAppBar(
                                title = { Text(when (page) {
                                    "inventory" -> if (selection.running) "Сканирование" else if (selection.result != null) "Результаты" else "Источники"
                                    "settings" -> "Настройки"
                                    "trash" -> "Корзина"
                                    "sources-settings", "sources-overview" -> "Источники"
                                    else -> destination.title
                                }) },
                                navigationIcon = {
                                    if (!topLevel || historyFromWorkflow) {
                                        IconButton(onClick = { onBackPressedDispatcher.onBackPressed() }, enabled = !cleanup.busy || page == "settings") {
                                            AppIcon(Glyph.BACK, "Назад")
                                        }
                                    } else {
                                        Icon(painterResource(R.drawable.ic_safeclean), null,
                                            Modifier.padding(start = 20.dp, end = 12.dp).size(28.dp),
                                            tint = Color.Unspecified)
                                    }
                                },
                                actions = {
                                    if (topLevel) IconButton(onClick = { page = "settings" }) {
                                        AppIcon(Glyph.SETTINGS, "Настройки")
                                    }
                                },
                                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                            )
                        },
                        bottomBar = {
                            if (topLevel && !wide) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                                Destination.entries.forEach { tab ->
                                    NavigationBarItem(destination == tab, { navigate(tab) },
                                        icon = { AppIcon(tab.icon) }, label = { Text(tab.title) }, colors = navigationColors)
                                }
                            }
                        },
                    ) { padding ->
                        Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                            if (topLevel && wide) NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                                Destination.entries.forEach { tab ->
                                    NavigationRailItem(destination == tab, { navigate(tab) },
                                        icon = { AppIcon(tab.icon) }, label = { Text(tab.title) })
                                }
                            }
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                screens.SaveableStateProvider(if (topLevel) destination.name else page) {
                                    when (page) {
                                        "inventory", "sources-settings", "sources-overview" -> InventoryScreen(
                                            inventory, originalAccess, openOriginalPermission, openHistory,
                                            openTrashFromWorkflow, back,
                                            sourcesOnly = page != "inventory", focusCategory = focusCategory,
                                        )
                                        "trash" -> CleanupHistory(
                                            cleanup, originalAccess, openOriginalPermission, inventory::restore, showTrash = true,
                                        )
                                        "settings" -> SettingsScreen(theme, { value ->
                                            theme = value
                                            preferences.edit().putString("theme", value).apply()
                                        }, inventory, { page = "sources-settings" })
                                        else -> when (destination) {
                                            Destination.OVERVIEW -> OverviewScreen(volume, overview::refresh, selection,
                                                { navigate(Destination.MEMORY) }, { page = "sources-overview" },
                                                { focusCategory = null; page = "inventory" }, check)
                                            Destination.MEMORY -> MemoryScreen(volume, selection, inventory,
                                                { focusCategory = it; page = "inventory" }, check)
                                            Destination.HISTORY -> CleanupHistory(
                                                cleanup, originalAccess, openOriginalPermission, inventory::restore,
                                                openTrash = { page = "trash" },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
