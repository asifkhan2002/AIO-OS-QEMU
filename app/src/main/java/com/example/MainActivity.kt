package com.example

import android.Manifest
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.AioOsViewModel
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.NewVmWizardScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VmDisplayScreen
import com.example.ui.theme.AioOsTheme
import java.util.Locale

private const val ROUTE_HOME = "home"
private const val ROUTE_LOGS = "logs"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_ABOUT = "about"
private const val ROUTE_WIZARD = "wizard"
private const val ROUTE_CONSOLE = "console/{vmId}"

private data class TopLevelTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: AioOsViewModel = viewModel(factory = AioOsViewModel.Factory)
            val prefs by vm.preferences.collectAsStateWithLifecycle()

            // Live runtime locale switching (English <-> Hindi) without Activity restart
            val baseConfig = LocalConfiguration.current
            val baseContext = LocalContext.current
            val targetLocale = remember(prefs.languageCode) {
                Locale.forLanguageTag(prefs.languageCode)
            }
            val localizedConfig = remember(baseConfig, targetLocale) {
                Configuration(baseConfig).apply { setLocale(targetLocale) }
            }
            val localizedContext = remember(baseContext, localizedConfig) {
                baseContext.createConfigurationContext(localizedConfig)
            }

            CompositionLocalProvider(
                LocalConfiguration provides localizedConfig,
                LocalResources provides localizedContext.resources,
                LocalActivityResultRegistryOwner provides this@MainActivity,
                LocalOnBackPressedDispatcherOwner provides this@MainActivity
            ) {
                AioOsTheme(themeMode = prefs.themeMode) {
                    AioOsRootApp(vm = vm)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AioOsRootApp(vm: AioOsViewModel) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: ROUTE_HOME

    val vms by vm.vms.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()
    val prefs by vm.preferences.collectAsStateWithLifecycle()
    val diagnostics by vm.diagnostics.collectAsStateWithLifecycle()
    val runtimeStatus by vm.runtimeStatus.collectAsStateWithLifecycle()
    val liveOutput by vm.liveOutput.collectAsStateWithLifecycle()
    val wizard by vm.wizard.collectAsStateWithLifecycle()
    val bannerMessage by vm.bannerMessage.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(bannerMessage) {
        val msg = bannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.clearBanner()
    }

    // Request POST_NOTIFICATIONS on Android 13+ when starting a VM foreground service
    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Gracefully continue either way */ }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val tabs = remember {
        listOf(
            TopLevelTab(ROUTE_HOME, R.string.nav_home, Icons.Rounded.Computer, Icons.Rounded.Computer),
            TopLevelTab(ROUTE_LOGS, R.string.nav_logs, Icons.Rounded.Terminal, Icons.Outlined.Terminal),
            TopLevelTab(ROUTE_SETTINGS, R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings),
            TopLevelTab(ROUTE_ABOUT, R.string.nav_about, Icons.Rounded.Info, Icons.Outlined.Info)
        )
    }
    val showTopLevelChrome = currentRoute in tabs.map { it.route }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        val navigateTab: (String) -> Unit = { route ->
            navController.navigate(route) {
                popUpTo(ROUTE_HOME) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }

        val navHostContent: @Composable (Modifier) -> Unit = { mod ->
            NavHost(
                navController = navController,
                startDestination = ROUTE_HOME,
                modifier = mod
            ) {
                composable(ROUTE_HOME) {
                    HomeScreen(
                        vms = vms,
                        diagnostics = diagnostics,
                        runtimeStatus = runtimeStatus,
                        onNewVm = {
                            vm.resetWizard()
                            navController.navigate(ROUTE_WIZARD)
                        },
                        onOpenVm = { id -> navController.navigate("console/$id") },
                        onStartVm = vm::startVm,
                        onStopVm = vm::stopVm,
                        onToggleBootMode = vm::toggleBootMode,
                        onDeleteVm = vm::deleteVm,
                        onRefreshDiagnostics = vm::refreshDiagnostics
                    )
                }
                composable(ROUTE_LOGS) {
                    LogsScreen(
                        logs = logs,
                        onExportLogs = vm::exportLogs,
                        onClearLogs = vm::clearLogs
                    )
                }
                composable(ROUTE_SETTINGS) {
                    SettingsScreen(
                        prefs = prefs,
                        diagnostics = diagnostics,
                        updateState = updateState,
                        onSetLanguage = vm::setLanguage,
                        onSetTheme = vm::setThemeMode,
                        onSetAudio = vm::setAudioEnabled,
                        onSetNetworking = vm::setNetworkingEnabled,
                        onSetKeepScreenOn = vm::setKeepScreenOn,
                        onSetPreferKvm = vm::setPreferKvm,
                        onSetVncFit = vm::setVncFit,
                        onSetUpdateRepo = vm::setUpdateRepo,
                        onSetAutoCheckUpdates = vm::setAutoCheckUpdates,
                        onCheckUpdates = { vm.checkForUpdates(manual = true) }
                    )
                }
                composable(ROUTE_ABOUT) {
                    AboutScreen(
                        diagnostics = diagnostics,
                        onDownloadSourceCode = vm::exportSourceZip
                    )
                }
                composable(ROUTE_WIZARD) {
                    NewVmWizardScreen(
                        wizard = wizard,
                        diagnostics = diagnostics,
                        onSelectProfile = vm::selectWizardProfile,
                        onUpdateWizard = vm::updateWizard,
                        onIsoPicked = vm::onIsoPicked,
                        onVerifySha256 = vm::verifyIsoSha256,
                        onFloppyPicked = vm::onFloppyPicked,
                        onCreateVm = {
                            vm.createVmFromWizard { newId ->
                                navController.navigate("console/$newId") {
                                    popUpTo(ROUTE_HOME)
                                }
                            }
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(
                    route = ROUTE_CONSOLE,
                    arguments = listOf(navArgument("vmId") { type = NavType.LongType })
                ) { entry ->
                    val vmId = entry.arguments?.getLong("vmId") ?: -1L
                    val targetVm by vm.observeVm(vmId).collectAsStateWithLifecycle(initialValue = null)
                    val snaps by vm.observeSnapshots(vmId).collectAsStateWithLifecycle(initialValue = emptyList())
                    VmDisplayScreen(
                        vm = targetVm,
                        snapshots = snaps,
                        runtimeStatus = runtimeStatus,
                        liveOutput = liveOutput,
                        keepScreenOn = prefs.keepScreenOn,
                        vncFit = prefs.vncScalingFit,
                        onStart = vm::startVm,
                        onStop = vm::stopVm,
                        onShutdown = vm::shutdownVm,
                        onSaveSnapshot = vm::createSnapshot,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (showTopLevelChrome) {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    text = when (currentRoute) {
                                        ROUTE_LOGS -> stringResource(R.string.logs_title)
                                        ROUTE_SETTINGS -> stringResource(R.string.settings_title)
                                        ROUTE_ABOUT -> stringResource(R.string.about_title)
                                        else -> stringResource(R.string.app_name)
                                    },
                                    style = MaterialTheme.typography.titleLarge
                                )
                                if (currentRoute == ROUTE_HOME) {
                                    Text(
                                        text = stringResource(R.string.home_subtitle),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background
                        )
                    )
                }
            },
            bottomBar = {
                if (showTopLevelChrome && !useRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        tabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            if (showTopLevelChrome && useRail) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        tabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) }
                            )
                        }
                    }
                    navHostContent(Modifier.weight(1f))
                }
            } else {
                navHostContent(
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
        }

        val release = updateState.availableRelease
        if (release != null) {
            AlertDialog(
                onDismissRequest = vm::dismissUpdateDialog,
                title = { Text(stringResource(R.string.update_dialog_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(
                                R.string.update_dialog_version,
                                BuildConfig.VERSION_NAME,
                                release.tagName
                            ),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = release.notes,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (updateState.downloading) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(
                                    R.string.update_dialog_downloading,
                                    (updateState.downloadProgress * 100f).toInt().coerceIn(0, 100)
                                ),
                                style = MaterialTheme.typography.labelMedium
                            )
                            LinearProgressIndicator(
                                progress = { updateState.downloadProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = vm::dismissUpdateDialog,
                        enabled = !updateState.downloading
                    ) {
                        Text(stringResource(R.string.update_dialog_later))
                    }
                },
                confirmButton = {
                    Button(
                        onClick = vm::downloadAndInstallUpdate,
                        enabled = !updateState.downloading
                    ) {
                        Text(stringResource(R.string.update_dialog_button))
                    }
                }
            )
        }
    }
}
