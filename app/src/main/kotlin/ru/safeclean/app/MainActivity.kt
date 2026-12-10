package ru.safeclean.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.content.ActivityNotFoundException
import android.provider.Settings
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
import ru.safeclean.storage.SourceSelection
import ru.safeclean.ui.components.AppIcon
import ru.safeclean.ui.components.Glyph
import ru.safeclean.ui.screens.*
import ru.safeclean.ui.theme.SafeCleanTheme

private enum class Destination(val title: String, val icon: Glyph) {
    OVERVIEW("Обзор", Glyph.HOME), MEMORY("Память", Glyph.STORAGE), TRASH("Корзина", Glyph.TRASH),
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
                var focusRequest by rememberSaveable { mutableIntStateOf(0) }
                var trashFromWorkflow by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(openRecommendations, cleanup.busy) {
                    if (openRecommendations && !cleanup.busy) {
                        destination = Destination.OVERVIEW
                        page = ""
                        trashFromWorkflow = false
                        openRecommendations = false
                    }
                }
                val screens = rememberSaveableStateHolder()
                val snackbarHostState = remember { SnackbarHostState() }
                LaunchedEffect(cleanup.notice) {
                    val notice = cleanup.notice ?: return@LaunchedEffect
                    try {
                        val result = snackbarHostState.showSnackbar(
                            message = notice.message,
                            actionLabel = notice.actionLabel,
                            duration = SnackbarDuration.Short,
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            when (notice.destination) {
                                NoticeDestination.TRASH -> {
                                    trashFromWorkflow = page == "inventory"
                                    destination = Destination.TRASH
                                    page = ""
                                }
                                NoticeDestination.JOURNAL -> {
                                    page = "history"
                                }
                                null -> Unit
                            }
                        }
                    } finally {
                        inventory.dismissNotice(notice.id)
                    }
                }
                var originalAccess by remember { mutableStateOf(inventory.originalMediaAccess()) }
                var originalRationaleBefore by rememberSaveable { mutableStateOf(false) }
                val requestOriginals = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
                    originalAccess = inventory.originalMediaAccess()
                    if (allowed && page == "inventory") inventory.scan(preserveLocation = true)
                    if (allowed && destination == Destination.TRASH) inventory.refreshJournal()
                    if (!allowed && Build.VERSION.SDK_INT >= 29 && !originalRationaleBefore &&
                        !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_MEDIA_LOCATION)
                    ) {
                        try {
                            startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", packageName, null),
                                ),
                            )
                        } catch (_: ActivityNotFoundException) {
                        }
                    }
                }
                val openOriginalPermission: () -> Unit = {
                    if (Build.VERSION.SDK_INT >= 29) {
                        originalRationaleBefore = shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_MEDIA_LOCATION)
                        requestOriginals.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
                    }
                }
                var waitingForScanAccess by rememberSaveable { mutableStateOf(false) }
                val scanAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    if (waitingForScanAccess) {
                        waitingForScanAccess = false
                        inventory.startWithMediaAccess()
                    }
                }
                val storageAccess = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                    if (waitingForScanAccess) {
                        waitingForScanAccess = false
                        inventory.scan()
                    }
                }
                val requestStorage: () -> Unit = {
                    inventory.markStorageAccessOffered()
                    waitingForScanAccess = true
                    try {
                        storageAccess.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.fromParts("package", packageName, null)))
                    } catch (_: ActivityNotFoundException) {
                        waitingForScanAccess = false
                        inventory.scan()
                    }
                }
                val authorization = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
                    inventory.authorizationResult(it.resultCode == Activity.RESULT_OK)
                }
                LifecycleResumeEffect(Unit) {
                    inventory.refreshSourceAccess()
                    originalAccess = inventory.originalMediaAccess()
                    if (page.isEmpty() && destination == Destination.OVERVIEW) {
                        overview.refresh()
                    }
                    if (page.isEmpty() && destination == Destination.TRASH && !cleanup.busy) {
                        inventory.refreshJournal()
                    }
                    onPauseOrDispose { }
                }
                LaunchedEffect(destination, page) {
                    if (page.isEmpty() && destination == Destination.TRASH && !cleanup.busy) {
                        inventory.refreshJournal()
                    }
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
                        trashFromWorkflow -> {
                            trashFromWorkflow = false
                            destination = Destination.OVERVIEW
                            page = "inventory"
                        }
                        else -> destination = Destination.OVERVIEW
                    }
                }
                BackHandler(page.isNotEmpty() || destination != Destination.OVERVIEW) {
                    if (!cleanup.busy || page == "settings") back()
                }
                val openTrashFromWorkflow: () -> Unit = {
                    trashFromWorkflow = true
                    destination = Destination.TRASH
                    page = ""
                }
                val startScan: (Category?) -> Unit = { targetCategory ->
                    if (!cleanup.busy && !waitingForScanAccess) {
                        if (targetCategory != null) {
                            focusCategory = targetCategory
                            focusRequest++
                        } else if (!selection.running) {
                            focusCategory = null
                        }
                        page = "inventory"
                        if (!selection.running) {
                            if (inventory.shouldRequestStorageAccess()) requestStorage()
                            else if (Build.VERSION.SDK_INT < 30 && inventory.shouldRequestScanAccess()) {
                                waitingForScanAccess = true
                                scanAccess.launch(SourceSelection.mediaPermissions())
                            } else inventory.scan()
                        }
                    }
                }
                val check: () -> Unit = { startScan(null) }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val wide = maxWidth >= 600.dp
                    val topLevel = page.isEmpty()
                    val navigate: (Destination) -> Unit = {
                        trashFromWorkflow = false
                        destination = it
                    }
                    val navigationColors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer)
                    Scaffold(
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        topBar = {
                            TopAppBar(
                                title = { Text(when (page) {
                                    "inventory" -> if (selection.running) "Сканирование" else if (selection.result != null) "Результаты" else "Проверка"
                                    "settings" -> "Настройки"
                                    "history" -> "Журнал"
                                    "sources", "sources-settings" -> "Источники"
                                    else -> destination.title
                                }) },
                                navigationIcon = {
                                    if (!topLevel || trashFromWorkflow) {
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
                                    if (topLevel && destination == Destination.TRASH) {
                                        IconButton(onClick = { page = "history" }, enabled = !cleanup.busy) {
                                            AppIcon(Glyph.HISTORY, "Журнал операций")
                                        }
                                    }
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
                                        "inventory", "sources", "sources-settings" -> InventoryScreen(
                                            inventory, originalAccess, openOriginalPermission,
                                            openTrashFromWorkflow, back,
                                            sourcesOnly = page != "inventory", focusCategory = focusCategory,
                                            focusRequest = focusRequest,
                                            clearFocusCategory = { focusCategory = null },
                                            waitingForAccess = waitingForScanAccess, retry = check,
                                            requestStorage = requestStorage,
                                        )
                                        "history" -> JournalScreen(
                                            cleanup,
                                            inventory::clearHistory,
                                            openTrash = {
                                                destination = Destination.TRASH
                                                page = ""
                                            },
                                        )
                                        "settings" -> SettingsScreen(
                                            theme = theme,
                                            onTheme = { value ->
                                                theme = value
                                                preferences.edit().putString("theme", value).apply()
                                            },
                                            model = inventory,
                                            originalMediaAccess = originalAccess,
                                            requestOriginals = openOriginalPermission,
                                            openSources = { page = "sources-settings" },
                                        )
                                        else -> when (destination) {
                                            Destination.OVERVIEW -> OverviewScreen(
                                                volume = volume,
                                                refresh = overview::refresh,
                                                state = selection,
                                                cleanup = cleanup,
                                                openResults = { focusCategory = null; page = "inventory" },
                                                openCategory = { focusCategory = it; focusRequest++; page = "inventory" },
                                                scanCategory = { startScan(it) },
                                                openInventory = check,
                                                openSources = { page = "sources" },
                                                openTrash = { navigate(Destination.TRASH) },
                                            )
                                            Destination.MEMORY -> MemoryScreen(
                                                volume = volume,
                                                refreshVolume = overview::refresh,
                                                state = selection,
                                                cleanup = cleanup,
                                                model = inventory,
                                                openCategory = { focusCategory = it; focusRequest++; page = "inventory" },
                                                openTrash = { navigate(Destination.TRASH) },
                                                scan = check,
                                            )
                                            Destination.TRASH -> TrashScreen(
                                                cleanup, originalAccess, openOriginalPermission,
                                                inventory::restore, inventory::deleteTrashed,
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
