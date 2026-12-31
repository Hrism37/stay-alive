package com.hrism.stayalive.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hrism.stayalive.R
import com.hrism.stayalive.data.LauncherApp
import com.hrism.stayalive.ui.theme.keepAliveGreen

@Composable
fun HomeScreen(
    state: UiState,
    appsByPackage: Map<String, LauncherApp>,
    onTileClick: (LauncherApp) -> Unit,
    onTileLongClick: (LauncherApp) -> Unit,
    onBannerRecheck: () -> Unit,
    onBannerAuthorize: () -> Unit,
    onBannerOpenShizuku: () -> Unit,
    onAddApps: () -> Unit,
    onRetryApps: () -> Unit,
    onSetAutoRelaunch: (String, Boolean) -> Unit,
) {
    val resolvedPins = remember(state.pinned, appsByPackage) {
        state.pinned.mapNotNull { appsByPackage[it] }
    }
    var showProcessError by remember { mutableStateOf(false) }
    var showAutoRelaunchDialog by remember { mutableStateOf(false) }

    if (showProcessError) {
        AlertDialog(
            onDismissRequest = { showProcessError = false },
            title = { Text("读取进程状态失败") },
            text = {
                SelectionContainer {
                    Text(
                        text = state.processErrorDetail ?: state.processError ?: "没有更多信息",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showProcessError = false }) {
                    Text("关闭")
                }
            },
        )
    }
    if (showAutoRelaunchDialog) {
        AutoRelaunchDialog(
            apps = resolvedPins.filter { appInfo -> appInfo.packageName in state.keepAlivePackages },
            autoRelaunchPackages = state.autoRelaunchPackages,
            onToggle = onSetAutoRelaunch,
            onDismiss = { showAutoRelaunchDialog = false },
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val horizontalPadding = when {
            maxWidth < 600.dp -> 16.dp
            maxWidth < 840.dp -> 24.dp
            else -> 32.dp
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 96.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                end = horizontalPadding,
                top = 24.dp,
                bottom = 120.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ShizukuBanner(
                        state = state.gateway,
                        onRecheck = onBannerRecheck,
                        onAuthorize = onBannerAuthorize,
                        onOpenShizuku = onBannerOpenShizuku,
                    )
                    if (resolvedPins.isNotEmpty()) {
                        HomeHint()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "首页应用",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { showAutoRelaunchDialog = true }) {
                                Text("自动拉起")
                            }
                        }
                    }
                    state.processError?.let { message ->
                        ProcessErrorCard(
                            message = message,
                            onShowDetails = { showProcessError = true },
                        )
                    }
                }
            }

            when {
                resolvedPins.isNotEmpty() -> {
                    items(
                        items = resolvedPins,
                        key = { appInfo -> appInfo.packageName },
                    ) { appInfo ->
                        AppTile(
                            appInfo = appInfo,
                            running = appInfo.uid in state.runningUids,
                            keepAlive = appInfo.packageName in state.keepAlivePackages,
                            autoRelaunch = appInfo.packageName in state.autoRelaunchPackages,
                            busy = appInfo.packageName in state.busyPackages,
                            onClick = { onTileClick(appInfo) },
                            onLongClick = { onTileLongClick(appInfo) },
                        )
                    }
                }

                state.appsLoading -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        LoadingState()
                    }
                }

                state.libraryError != null || state.pinned.isNotEmpty() -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        LoadErrorState(
                            message = state.libraryError
                                ?: "应用列表为空，无法在首页显示已保存的应用。",
                            onRetry = onRetryApps,
                        )
                    }
                }

                else -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyHome(onAddApps = onAddApps)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHint() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = Icons.Default.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "彩色 = 运行中，灰白 = 未运行\n点彩色图标开启常驻 · 点绿框取消 · 长按移除",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProcessErrorCard(
    message: String,
    onShowDetails: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "读取进程状态失败",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onShowDetails,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Text("详情")
            }
        }
    }
}

@Composable
private fun LoadingState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 72.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(strokeWidth = 3.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            text = "正在读取应用列表…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LoadErrorState(
    message: String,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Default.Warning,
            contentDescription = null,
            modifier = Modifier.size(40.dp),
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = "无法显示首页应用",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        FilledTonalButton(onClick = onRetry) {
            Text("重试")
        }
    }
}

@Composable
private fun EmptyHome(onAddApps: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier.size(96.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "首页还是空的",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "从应用库挑选应用放到这里。只读取图标和名称，不会读取应用内数据。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        FilledTonalButton(onClick = onAddApps) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("从应用库添加")
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "下拉通知栏的「常驻」磁贴也可以回到这个页面。",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(
    appInfo: LauncherApp,
    running: Boolean,
    keepAlive: Boolean,
    autoRelaunch: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val dark = isSystemInDarkTheme()
    val green = keepAliveGreen(dark)
    val shape = MaterialTheme.shapes.extraLarge
    val background = if (keepAlive) {
        green.copy(alpha = if (dark) 0.12f else 0.08f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val runningText = if (running) "运行中" else "未运行"
    val keepText = when {
        !keepAlive -> "点击开启常驻"
        autoRelaunch -> "常驻已开启，点击取消"
        else -> "常驻已开启，自动拉起已关闭，点击取消"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(86.dp)
                .clip(shape)
                .background(background)
                .then(
                    if (keepAlive) {
                        Modifier.border(BorderStroke(2.5.dp, green), shape)
                    } else {
                        Modifier
                    },
                )
                .combinedClickable(
                    enabled = !busy,
                    onClickLabel = if (keepAlive) "取消常驻「${appInfo.label}」" else "操作「${appInfo.label}」",
                    onLongClickLabel = "从首页移除「${appInfo.label}」",
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .semantics {
                    contentDescription = appInfo.label
                    stateDescription = "$runningText，$keepText"
                },
            contentAlignment = Alignment.Center,
        ) {
            AppTileIcon(
                app = appInfo,
                grayscale = !running,
                size = 64.dp,
            )
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = appInfo.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (running) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun AppTileIcon(
    app: LauncherApp,
    grayscale: Boolean,
    size: androidx.compose.ui.unit.Dp,
) {
    val bitmap: ImageBitmap? = app.icon
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(MaterialTheme.shapes.large),
            colorFilter = if (grayscale) {
                ColorFilter.colorMatrix(
                    ColorMatrix().apply { setToSaturation(0f) },
                )
            } else {
                null
            },
        )
    } else {
        val colors = MaterialTheme.colorScheme
        Box(
            modifier = Modifier
                .size(size)
                .clip(MaterialTheme.shapes.large)
                .background(
                    if (grayscale) colors.surfaceVariant else colors.primaryContainer,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = app.label.take(1).uppercase(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (grayscale) colors.onSurfaceVariant else colors.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun AutoRelaunchDialog(
    apps: List<LauncherApp>,
    autoRelaunchPackages: Set<String>,
    onToggle: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自动拉起") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "逐个决定目标进程消失后是否自动拉起。关闭不会取消常驻：保活记录、绿框和系统设置都会保留，通知栏会显示已关闭的数量。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (apps.isEmpty()) {
                    Text(
                        text = "还没有开启常驻的首页应用。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                apps.forEach { appInfo ->
                    val checked = appInfo.packageName in autoRelaunchPackages
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .toggleable(
                                value = checked,
                                role = Role.Switch,
                                onValueChange = { enabled ->
                                    onToggle(appInfo.packageName, enabled)
                                },
                            )
                            .semantics(mergeDescendants = true) {}
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = appInfo.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = if (checked) {
                                    "进程消失后自动拉起"
                                } else {
                                    "已关闭自动拉起，保留常驻"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = checked,
                            onCheckedChange = null,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        },
    )
}
