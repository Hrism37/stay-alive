package com.hrism.stayalive.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StayAliveRoot(viewModel: StayAliveViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<UiEvent.Dialog?>(null) }
    val appsByPackage = remember(state.library) {
        state.library.associateBy { appInfo -> appInfo.packageName }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onNotificationPermissionResult(granted)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is UiEvent.Snackbar -> {
                    snackbarScope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            message = event.message,
                            withDismissAction = true,
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
                is UiEvent.Dialog -> dialog = event
                UiEvent.RequestNotificationPermission -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(
                            Manifest.permission.POST_NOTIFICATIONS,
                        )
                    }
                }
            }
        }
    }

    BackHandler(enabled = state.screen != AppScreen.HOME && dialog == null) {
        viewModel.navigateHome()
    }

    dialog?.let { currentDialog ->
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(currentDialog.title) },
            text = {
                SelectionContainer(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = currentDialog.body,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = if (currentDialog.monospace) {
                            FontFamily.Monospace
                        } else {
                            FontFamily.Default
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { dialog = null }) {
                    Text("关闭")
                }
            },
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            StayAliveTopBar(
                screen = state.screen,
                onNavigateHome = viewModel::navigateHome,
                onOpenLibrary = viewModel::openLibrary,
                onOpenSettings = viewModel::openSettings,
            )
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState)
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (state.screen) {
                AppScreen.HOME -> HomeScreen(
                    state = state,
                    appsByPackage = appsByPackage,
                    onTileClick = viewModel::onTileClick,
                    onTileLongClick = viewModel::onTileLongClick,
                    onBannerRecheck = viewModel::recheckGateway,
                    onBannerAuthorize = viewModel::requestShizukuPermission,
                    onBannerOpenShizuku = { openShizukuOrDownload(context) },
                    onAddApps = viewModel::openLibrary,
                    onRetryApps = viewModel::loadApps,
                    onSetAutoRelaunch = viewModel::setAutoRelaunch,
                )

                AppScreen.LIBRARY -> LibraryScreen(
                    state = state,
                    onQueryChange = viewModel::setLibraryQuery,
                    onPick = viewModel::pickApp,
                    onRetry = viewModel::loadApps,
                )

                AppScreen.SETTINGS -> SettingsScreen(
                    state = state,
                    onSetOpenStoppedDirectly = viewModel::setOpenStoppedDirectly,
                    onSetDeepGuard = viewModel::setDeepGuard,
                    onSetKeepAliveMode = viewModel::setKeepAliveMode,
                    onSetPollIntervalSeconds = viewModel::setPollIntervalSeconds,
                    onSetVirtualDisplayGuard = viewModel::setVirtualDisplayGuard,
                    onAddQuickTile = viewModel::addQuickTile,
                    onRetryPending = viewModel::retryPending,
                    onBannerRecheck = viewModel::recheckGateway,
                    onBannerAuthorize = viewModel::requestShizukuPermission,
                    onBannerOpenShizuku = { openShizukuOrDownload(context) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StayAliveTopBar(
    screen: AppScreen,
    onNavigateHome: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    TopAppBar(
        title = {
            Text(
                text = when (screen) {
                    AppScreen.HOME -> "常驻"
                    AppScreen.LIBRARY -> "添加应用"
                    AppScreen.SETTINGS -> "设置"
                },
                style = MaterialTheme.typography.titleLarge,
            )
        },
        navigationIcon = {
            if (screen != AppScreen.HOME) {
                IconButton(onClick = onNavigateHome) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "返回",
                    )
                }
            }
        },
        actions = {
            if (screen == AppScreen.HOME) {
                IconButton(onClick = onOpenLibrary) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "添加应用",
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "设置",
                    )
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.background,
        ),
    )
}

private fun openShizukuOrDownload(context: Context) {
    val pm = context.packageManager
    val appIntent = pm.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        ?: pm.getLaunchIntentForPackage("rikka.sui")
    if (appIntent != null) {
        val started = runCatching {
            context.startActivity(appIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (started) return
    }
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
