package com.hrism.stayalive.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.hrism.stayalive.BuildConfig
import com.hrism.stayalive.data.KeepAliveMode
import com.hrism.stayalive.data.SettingsStore
import com.hrism.stayalive.data.WatchdogSnapshot
import com.hrism.stayalive.shell.GatewayState
import java.text.DateFormat
import java.util.Date

@Composable
fun SettingsScreen(
    state: UiState,
    onSetOpenStoppedDirectly: (Boolean) -> Unit,
    onSetDeepGuard: (Boolean) -> Unit,
    onSetKeepAliveMode: (KeepAliveMode) -> Unit,
    onSetPollIntervalSeconds: (Int) -> Unit,
    onSetVirtualDisplayGuard: (Boolean) -> Unit,
    onAddQuickTile: () -> Unit,
    onRetryPending: () -> Unit,
    onBannerRecheck: () -> Unit,
    onBannerAuthorize: () -> Unit,
    onBannerOpenShizuku: () -> Unit,
) {
    var showHelp by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val horizontalPadding = when {
            maxWidth < 600.dp -> 16.dp
            maxWidth < 840.dp -> 24.dp
            else -> 32.dp
        }

        androidx.compose.foundation.lazy.LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .imePadding(),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                end = horizontalPadding,
                top = 24.dp,
                bottom = 112.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            item {
                ShizukuSettingsState(
                    gateway = state.gateway,
                    onRecheck = onBannerRecheck,
                    onAuthorize = onBannerAuthorize,
                    onOpenShizuku = onBannerOpenShizuku,
                )
            }
            if (state.pendingRestores.isNotEmpty()) {
                item {
                    PendingRestoreCard(
                        state = state,
                        onRetry = onRetryPending,
                    )
                }
            }
            item {
                SettingsSection(
                    title = "保活模式",
                    trailing = {
                        Text(
                            text = if (state.keepAliveMode == KeepAliveMode.PERSISTENT) {
                                "当前：常驻开启"
                            } else {
                                "当前：临时开启"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                ) {
                    Column(
                        modifier = Modifier.selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        KeepAliveModeRow(
                            title = "临时开启",
                            description = "不保护自身；被划掉或进程被杀后停止全部保活并恢复系统设置。外部守护只负责清理后退出，不会拉回自己。",
                            selected = state.keepAliveMode == KeepAliveMode.TEMPORARY,
                            onClick = { onSetKeepAliveMode(KeepAliveMode.TEMPORARY) },
                        )
                        KeepAliveModeRow(
                            title = "常驻开启",
                            description = "被划掉或进程被杀时尝试拉回「常驻」继续看守目标；只要还有保活目标，就会持续自动拉起。",
                            selected = state.keepAliveMode == KeepAliveMode.PERSISTENT,
                            onClick = { onSetKeepAliveMode(KeepAliveMode.PERSISTENT) },
                        )
                    }
                }
            }
            item {
                SettingsSection(title = "保活行为") {
                    SettingsSwitchRow(
                        title = "未运行图标点击后直接打开应用",
                        description = "关闭时（默认）：点击未运行的图标只提示「当前未运行」。开启后：点击会尝试直接打开该应用。",
                        checked = state.openStoppedDirectly,
                        onCheckedChange = onSetOpenStoppedDirectly,
                    )
                    SettingsSwitchRow(
                        title = "深度守护",
                        description = "开启后持有唤醒锁，屏幕熄灭时仍按当前间隔（${state.pollIntervalSeconds} 秒）检查。会略增耗电。",
                        checked = state.deepGuard,
                        onCheckedChange = onSetDeepGuard,
                    )
                    PollIntervalSetting(
                        seconds = state.pollIntervalSeconds,
                        onSave = onSetPollIntervalSeconds,
                    )
                }
            }
            item {
                SettingsSection(title = "守护状态") {
                    WatchdogStatusContent(
                        watchdog = state.watchdog,
                        deepGuard = state.deepGuard,
                        mode = state.keepAliveMode,
                        pollIntervalSeconds = state.pollIntervalSeconds,
                    )
                }
            }
            item {
                SettingsSection(title = "快捷设置磁贴") {
                    Text(
                        text = "「常驻」磁贴会打开这个应用。自动添加需要 Shizuku 连接；也可以下拉通知栏 → 编辑磁贴 → 找到「常驻」手动添加。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val canAddTile = state.gateway is GatewayState.Ready && !state.tileAdding
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.tileAdding) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        FilledTonalButton(
                            onClick = onAddQuickTile,
                            enabled = canAddTile,
                        ) {
                            Text(if (state.tileAdding) "添加中…" else "添加到快捷设置")
                        }
                    }
                    if (state.gateway !is GatewayState.Ready) {
                        Text(
                            text = "当前 Shizuku 未连接，自动添加不可用。",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item {
                SettingsSection(title = "实验性") {
                    SettingsSwitchRow(
                        title = "虚拟屏前台（VirtualDisplay）",
                        description = "仅 Shizuku 可用时尝试：把目标启动到隐藏虚拟屏（不是投屏/镜像，画面不显示）。兼容性未知，可能增加耗电，失败会回退普通拉起；无 root 时仍受厂商后台限制，尚未在荣耀真机验证。",
                        checked = state.virtualDisplayGuard,
                        onCheckedChange = onSetVirtualDisplayGuard,
                    )
                }
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "使用说明",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { showHelp = true }) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "查看使用说明",
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            item {
                SettingsSection(title = "关于常驻") {
                    Text(
                        text = "版本 ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "在非 root 设备上通过 Shizuku 使用 appops、Doze 白名单和 standby bucket，并以前台服务看守已开启的应用。没有 Shizuku 时，只能使用应用库、首页展示与「未运行图标直接打开」开关。系统级保活受厂商省电策略和 Android 版本影响，无法保证 100% 不被清理。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "本应用以 GPL-3.0 许可证发布。命令行与产品思路参考了 NoMoreBackground（adil192）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (showHelp) {
            HelpDialog(onDismiss = { showHelp = false })
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
        content()
    }
}

@Composable
private fun ShizukuSettingsState(
    gateway: GatewayState,
    onRecheck: () -> Unit,
    onAuthorize: () -> Unit,
    onOpenShizuku: () -> Unit,
) {
    if (gateway is GatewayState.Ready) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Shizuku 已连接",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (gateway.version > 0) {
                        "服务版本 ${gateway.version}"
                    } else {
                        "特权通道可用"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onRecheck) { Text("重新检测") }
        }
    } else {
        ShizukuBanner(
            state = gateway,
            onRecheck = onRecheck,
            onAuthorize = onAuthorize,
            onOpenShizuku = onOpenShizuku,
        )
    }
}

@Composable
private fun PendingRestoreCard(
    state: UiState,
    onRetry: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "系统设置待恢复（${state.pendingRestores.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = "上次恢复失败，或当时 Shizuku 不可用。重新连接后点击重试，会按开启前记录的原值恢复 appops、Doze 白名单和 standby bucket。",
                style = MaterialTheme.typography.bodySmall,
            )
            state.pendingRestores.forEach { record ->
                Text(
                    text = "• ${record.label}（${record.packageName}）",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.pendingRestoring) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                val enabled = state.gateway is GatewayState.Ready && !state.pendingRestoring
                FilledTonalButton(
                    onClick = onRetry,
                    enabled = enabled,
                ) {
                    Text(if (state.pendingRestoring) "恢复中…" else "重试恢复")
                }
            }
            if (state.gateway !is GatewayState.Ready) {
                Text(
                    text = "当前 Shizuku 未连接，暂时无法重试。",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun PollIntervalSetting(
    seconds: Int,
    onSave: (Int) -> Unit,
) {
    var text by remember(seconds) { mutableStateOf(seconds.toString()) }
    var error by remember(seconds) { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current

    fun submit() {
        val parsed = text.toIntOrNull()
        if (parsed == null || !SettingsStore.isValidPollInterval(parsed)) {
            error = "请输入 ${SettingsStore.MIN_POLL_INTERVAL_SECONDS}–${SettingsStore.MAX_POLL_INTERVAL_SECONDS} 之间的整数秒。"
            return
        }
        error = null
        focusManager.clearFocus()
        text = parsed.toString()
        onSave(parsed)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "轮询间隔",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = "默认 ${SettingsStore.DEFAULT_POLL_INTERVAL_SECONDS} 秒，可填 ${SettingsStore.MIN_POLL_INTERVAL_SECONDS}–${SettingsStore.MAX_POLL_INTERVAL_SECONDS} 秒。保存后运行中的守护会立即采用新值；首页图标颜色仍每 2 秒刷新。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = text,
            onValueChange = { input ->
                text = input.filter { ch -> ch.isDigit() }.take(3)
                error = null
            },
            label = { Text("秒") },
            singleLine = true,
            isError = error != null,
            supportingText = {
                error?.let { message -> Text(message) }
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            FilledTonalButton(
                onClick = { submit() },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("保存")
            }
        }
    }
}

@Composable
private fun WatchdogStatusContent(
    watchdog: WatchdogSnapshot,
    deepGuard: Boolean,
    mode: KeepAliveMode,
    pollIntervalSeconds: Int,
) {
    val hasTargets = watchdog.activeCount > 0
    val status = if (hasTargets) {
        "守护服务运行中，正在看守 ${watchdog.activeCount} 个应用，每 $pollIntervalSeconds 秒检查一次。"
    } else {
        "守护服务未运行。开启任意应用的常驻后会自动启动。"
    }
    Text(
        text = status,
        style = MaterialTheme.typography.bodyMedium,
    )
    val modeLabel = if (mode == KeepAliveMode.PERSISTENT) "常驻开启" else "临时开启"
    val protectionProblem = hasTargets && when (mode) {
        KeepAliveMode.PERSISTENT -> !watchdog.selfActive || !watchdog.guardActive
        KeepAliveMode.TEMPORARY -> !watchdog.guardActive
    }
    Row(verticalAlignment = Alignment.Top) {
        if (protectionProblem) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = "保护未完全就绪",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = "模式：$modeLabel · 自身保护：${if (watchdog.selfActive) "已开启" else "未开启"} · 外部守护：${if (watchdog.guardActive) "运行中" else "未运行"}",
            style = MaterialTheme.typography.bodySmall,
            color = if (protectionProblem) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
    if (protectionProblem) {
        Text(
            text = if (mode == KeepAliveMode.PERSISTENT) {
                "常驻模式需要自身保护与外部守护同时就绪。"
            } else {
                "临时模式需要清理守护运行；临时模式不启用自身保护，这是正常的。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    watchdog.lastEvent?.takeIf { it.isNotBlank() }?.let { event ->
        Text(
            text = "最近事件：$event",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    watchdog.lastError?.takeIf { it.isNotBlank() }?.let { error ->
        Text(
            text = "最近错误：$error",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (watchdog.updatedAtMillis > 0L) {
        val time = DateFormat.getTimeInstance(DateFormat.MEDIUM)
            .format(Date(watchdog.updatedAtMillis))
        Text(
            text = "状态更新于 $time · 深度守护：${if (deepGuard) "开启" else "关闭"}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun KeepAliveModeRow(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton,
            )
            .semantics(mergeDescendants = true) {}
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            modifier = Modifier.clearAndSetSemantics {},
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.size(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .semantics(mergeDescendants = true) {}
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.size(2.dp))
            Text(
                text = description,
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

@Composable
private fun HelpDialog(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("使用说明") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "• 首页彩色图标 = 该应用当前有进程；灰白 = 没有进程。\n" +
                        "• 点彩色图标：开启常驻，外圈出现绿色圆角框。\n" +
                        "• 点绿色外框：取消常驻，并按开启前记录的值恢复系统设置。\n" +
                        "• 长按首页图标：从首页移除，同时取消常驻。\n" +
                        "• 添加应用：点首页右上角「+」，从应用库选择。\n" +
                        "• 自动拉起：在首页的「自动拉起」入口里，可以逐个关闭某个应用的自动拉起；关闭后不自动重启，但保活记录、绿框和系统设置都保留，手动重新开启后恢复。\n" +
                        "• 保活期间通知栏会出现常驻通知；点「停止保活」会停止全部目标，并恢复本应用和目标的系统设置。\n" +
                        "• 临时开启：本应用被划掉或进程被杀后，停止全部保活并清理，不拉回自身；常驻开启：被划掉后会尝试拉回本应用继续看守。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "虚拟屏前台是实验功能：用 Shizuku 尝试把目标启动到隐藏虚拟屏，让其 Activity 进入 resumed。它不是屏幕镜像或投屏，目标画面不会显示；它依赖 Shizuku 一直运行，无 root 时没有系统层防冻结或锁屏保活的保证，也不能绕过厂商后台限制。兼容性未知，可能增加耗电；失败时会回退普通拉起。尚未在荣耀真机验证。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "荣耀 / 华为手动放行（参考 Don't Kill My App）：\n" +
                        "1. 系统管家 > 设置：关闭智能省电 / 智能调优。\n" +
                        "2. 设置 > 电池 > 应用启动管理（部分版本在「应用」里）：关闭「全部自动管理」，把本应用、Shizuku 和目标应用设为「手动管理」，打开自启动、关联启动、后台活动。\n" +
                        "3. 设置里搜「电池优化」，切到所有应用，对上述应用选「不允许 / 不优化」。\n" +
                        "4. 最近任务里长按应用卡片尝试锁定。\n" +
                        "菜单名称会随 MagicOS / EMUI 版本变化，以设备实际显示为准。",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(
                    onClick = {
                        runCatching { uriHandler.openUri("https://dontkillmyapp.com/huawei") }
                    },
                ) {
                    Text("打开 Don't Kill My App 查看厂商设置")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}
