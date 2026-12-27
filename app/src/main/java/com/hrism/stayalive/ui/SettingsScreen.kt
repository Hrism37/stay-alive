package com.hrism.stayalive.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hrism.stayalive.BuildConfig
import com.hrism.stayalive.data.KeepAliveMode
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
    onAddQuickTile: () -> Unit,
    onRetryPending: () -> Unit,
    onBannerRecheck: () -> Unit,
    onBannerAuthorize: () -> Unit,
    onBannerOpenShizuku: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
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
            SettingsCard(title = "保活模式") {
                Column(
                    modifier = Modifier.selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    KeepAliveModeRow(
                        title = "临时开启",
                        description = "不保护自身。被从最近任务划掉或进程被杀时，停止全部保活并恢复系统设置；若进程是被系统直接杀掉，仅做清理的外部守护会完成恢复后退出，不会拉回自身。",
                        selected = state.keepAliveMode == KeepAliveMode.TEMPORARY,
                        onClick = { onSetKeepAliveMode(KeepAliveMode.TEMPORARY) },
                    )
                    KeepAliveModeRow(
                        title = "常驻开启",
                        description = "被划掉或进程被杀时，尝试重新拉起「常驻」继续看守目标；只要仍有保活目标，就会持续自动拉起。",
                        selected = state.keepAliveMode == KeepAliveMode.PERSISTENT,
                        onClick = { onSetKeepAliveMode(KeepAliveMode.PERSISTENT) },
                    )
                }
                Text(
                    text = "当前为${if (state.keepAliveMode == KeepAliveMode.PERSISTENT) "常驻开启" else "临时开启"}。模式是全局设置，切换后作用于全部保活目标；运行中的守护会在数秒内同步。两种模式都只守护已开启的应用；临时开启不给自己加系统级保护，且不会拉回自身；常驻开启会保护自身并在被划掉后拉回。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            SettingsCard(title = "保活行为") {
                SettingsSwitchRow(
                    title = "未运行图标点击后直接打开应用",
                    description = "关闭时（默认）：点击未运行的图标只提示「当前未运行」。开启后：点击会尝试直接打开该应用。",
                    checked = state.openStoppedDirectly,
                    onCheckedChange = onSetOpenStoppedDirectly,
                )
                SettingsSwitchRow(
                    title = "深度守护",
                    description = "有常驻应用时，守护服务持有唤醒锁，屏幕熄灭后仍每 5 秒检查。会略增耗电，默认开启。",
                    checked = state.deepGuard,
                    onCheckedChange = onSetDeepGuard,
                )
            }
        }
        item {
            SettingsCard(title = "守护状态") {
                WatchdogStatusContent(
                    watchdog = state.watchdog,
                    deepGuard = state.deepGuard,
                    mode = state.keepAliveMode,
                )
            }
        }
        item {
            SettingsCard(title = "快捷设置磁贴") {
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
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            SettingsCard(title = "怎么用") {
                Text(
                    text = "• 首页彩色图标 = 该应用当前有进程；灰白 = 没有进程。\n" +
                        "• 点彩色图标：开启常驻，外圈出现绿色圆角框。\n" +
                        "• 点绿色外框：取消常驻，并按开启前记录的值恢复系统设置。\n" +
                        "• 长按首页图标：从首页移除，同时取消常驻。\n" +
                        "• 添加应用：点首页右上角「+」，从应用库选择。\n" +
                        "• 保活期间通知栏会出现常驻通知；点「停止保活」会停止全部目标，并恢复本应用和目标的系统设置。\n" +
                        "• 临时开启：本应用被划掉或进程被杀后，停止全部保活并清理，不拉回自身；常驻开启：被划掉后会尝试拉回本应用继续看守。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            SettingsCard(title = "关于常驻") {
                Text(
                    text = "版本 ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "本应用在非 root 设备上通过 Shizuku 使用系统级 appops、Doze 白名单和 standby bucket，并以前台服务看守已开启的应用。常驻开启时，它也会给「常驻」自己设置同样的保护，并启动一个外部 shell 守护在自身消失时拉回；临时开启时不保护自身，外部守护只负责进程被杀后的清理。没有 Shizuku 时，只能使用应用库、首页展示与「未运行图标直接打开」开关。\n\n" +
                        "系统级保活会受到厂商省电策略、Android 版本和系统限制影响，无法保证 100% 不被清理。\n\n" +
                        "本应用以 GPL-3.0 许可证发布。命令行与产品思路参考了 NoMoreBackground。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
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
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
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
        shape = RoundedCornerShape(20.dp),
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
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
private fun WatchdogStatusContent(
    watchdog: WatchdogSnapshot,
    deepGuard: Boolean,
    mode: KeepAliveMode,
) {
    val status = if (watchdog.activeCount > 0) {
        "守护服务运行中，正在看守 ${watchdog.activeCount} 个应用。"
    } else {
        "守护服务未运行。开启任意应用的常驻后会自动启动。"
    }
    Text(
        text = status,
        style = MaterialTheme.typography.bodyMedium,
    )
    val modeLabel = if (mode == KeepAliveMode.PERSISTENT) "常驻开启" else "临时开启"
    Text(
        text = "模式：$modeLabel · 自身保护：${if (watchdog.selfActive) "已开启" else "未开启"} · 外部守护：${if (watchdog.guardActive) "运行中" else "未运行"}",
        style = MaterialTheme.typography.bodySmall,
        color = if (watchdog.activeCount > 0 && (!watchdog.selfActive || !watchdog.guardActive)) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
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
            style = MaterialTheme.typography.labelSmall,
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
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton,
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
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
private fun SettingsCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            content()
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
        modifier = Modifier.fillMaxWidth(),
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
            onCheckedChange = onCheckedChange,
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}
