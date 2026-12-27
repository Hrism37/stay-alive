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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
) {
    val resolvedPins = remember(state.pinned, appsByPackage) {
        state.pinned.mapNotNull { appsByPackage[it] }
    }
    var showProcessError by remember { mutableStateOf(false) }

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

    Box(modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 96.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 12.dp,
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
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Text(
            text = "彩色 = 运行中，灰白 = 未运行\n点彩色图标开启常驻 · 点绿框取消 · 长按移除",
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun ProcessErrorCard(
    message: String,
    onShowDetails: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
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
    busy: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val dark = isSystemInDarkTheme()
    val green = keepAliveGreen(dark)
    val shape = RoundedCornerShape(24.dp)
    val background = if (keepAlive) {
        green.copy(alpha = if (dark) 0.12f else 0.08f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val runningText = if (running) "运行中" else "未运行"
    val keepText = if (keepAlive) "常驻已开启，点击取消" else "点击开启常驻"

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
                .clip(RoundedCornerShape(16.dp)),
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
                .clip(RoundedCornerShape(16.dp))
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
