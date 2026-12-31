package com.hrism.stayalive.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.service.quicksettings.TileService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hrism.stayalive.StayAliveApp
import com.hrism.stayalive.data.AppRepository
import com.hrism.stayalive.data.KeepAliveManager
import com.hrism.stayalive.data.KeepAliveMode
import com.hrism.stayalive.data.KeepAliveResult
import com.hrism.stayalive.data.LauncherApp
import com.hrism.stayalive.data.ProcessParser
import com.hrism.stayalive.data.SettingsStore
import com.hrism.stayalive.data.WatchdogSnapshot
import com.hrism.stayalive.service.QuickTileService
import com.hrism.stayalive.service.WatchdogRuntime
import com.hrism.stayalive.shell.GatewayState
import com.hrism.stayalive.shell.ShellResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class AppScreen { HOME, LIBRARY, SETTINGS }

data class UiState(
    val screen: AppScreen = AppScreen.HOME,
    val gateway: GatewayState = GatewayState.NotRunning,
    val library: List<LauncherApp> = emptyList(),
    val appsLoading: Boolean = true,
    val libraryError: String? = null,
    val pinned: List<String> = emptyList(),
    val libraryQuery: String = "",
    val runningUids: Set<Int> = emptySet(),
    val processError: String? = null,
    val processErrorDetail: String? = null,
    val keepAlivePackages: Set<String> = emptySet(),
    val autoRelaunchPackages: Set<String> = emptySet(),
    val pendingRestores: List<com.hrism.stayalive.data.KeepAliveRecord> = emptyList(),
    val busyPackages: Set<String> = emptySet(),
    val openStoppedDirectly: Boolean = false,
    val deepGuard: Boolean = true,
    val keepAliveMode: KeepAliveMode = KeepAliveMode.TEMPORARY,
    val pollIntervalSeconds: Int = SettingsStore.DEFAULT_POLL_INTERVAL_SECONDS,
    val virtualDisplayGuard: Boolean = false,
    val watchdog: WatchdogSnapshot = WatchdogSnapshot(),
    val tileAdding: Boolean = false,
    val pendingRestoring: Boolean = false,
)

sealed interface UiEvent {
    data class Snackbar(val message: String) : UiEvent
    data class Dialog(
        val title: String,
        val body: String,
        val monospace: Boolean = false,
    ) : UiEvent
    data object RequestNotificationPermission : UiEvent
}

class StayAliveViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as StayAliveApp
    private val gateway = app.gateway
    private val keepAliveStore = app.keepAliveStore
    private val pinnedStore = app.pinnedStore
    private val settingsStore = app.settingsStore
    private val manager = KeepAliveManager(gateway, keepAliveStore, app)

    private val initialRecords = keepAliveStore.all()
    private val _uiState = MutableStateFlow(
        UiState(
            gateway = gateway.state.value,
            pinned = pinnedStore.load(),
            keepAlivePackages = initialRecords
                .filter { it.active && !it.restorePending }
                .mapTo(mutableSetOf()) { it.packageName },
            autoRelaunchPackages = initialRecords
                .filter { it.active && !it.restorePending && it.autoRelaunch }
                .mapTo(mutableSetOf()) { it.packageName },
            pendingRestores = initialRecords.filter { it.restorePending },
            openStoppedDirectly = settingsStore.openStoppedDirectly,
            deepGuard = settingsStore.deepGuard,
            keepAliveMode = settingsStore.keepAliveMode,
            pollIntervalSeconds = settingsStore.pollIntervalSeconds,
            virtualDisplayGuard = settingsStore.virtualDisplayGuard,
            watchdog = app.watchdogStatus.snapshot.value,
        ),
    )
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events: Flow<UiEvent> = _events.receiveAsFlow()

    private var pollJob: Job? = null
    private var lastGatewayProbeAt = 0L
    private var notificationPermissionAsked = false

    init {
        viewModelScope.launch {
            gateway.state.collect { gatewayState ->
                _uiState.update {
                    it.copy(
                        gateway = gatewayState,
                        runningUids = if (gatewayState is GatewayState.Ready) {
                            it.runningUids
                        } else {
                            emptySet()
                        },
                        processError = if (gatewayState is GatewayState.Ready) {
                            it.processError
                        } else {
                            null
                        },
                        processErrorDetail = if (gatewayState is GatewayState.Ready) {
                            it.processErrorDetail
                        } else {
                            null
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            app.watchdogStatus.snapshot.collect { snapshot ->
                _uiState.update { it.copy(watchdog = snapshot) }
            }
        }
        performLoadApps()
    }

    fun onUiVisible() {
        lastGatewayProbeAt = SystemClock.elapsedRealtime()
        viewModelScope.launch { gateway.refresh() }
        startPolling()
        refreshKeepAliveState()
        syncWatchdog(showError = false)
        if (keepAliveStore.all().any { it.active && !it.restorePending }) {
            maybeRequestNotificationPermission()
        }
    }

    fun onUiHidden() {
        pollJob?.cancel()
        pollJob = null
    }

    fun recheckGateway() {
        lastGatewayProbeAt = 0L
        viewModelScope.launch { gateway.refresh() }
    }

    fun requestShizukuPermission() {
        gateway.requestPermission()
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        if (!granted) {
            sendSnackbar("未授予通知权限：守护仍会运行，但可能看不到状态通知。")
        }
    }

    fun openLibrary() {
        _uiState.update { it.copy(screen = AppScreen.LIBRARY, libraryQuery = "") }
        loadApps()
    }

    fun openSettings() {
        _uiState.update { it.copy(screen = AppScreen.SETTINGS) }
        refreshKeepAliveState()
    }

    fun navigateHome() {
        _uiState.update { it.copy(screen = AppScreen.HOME) }
        refreshKeepAliveState()
    }

    fun setLibraryQuery(query: String) {
        _uiState.update { it.copy(libraryQuery = query) }
    }

    fun loadApps() {
        if (_uiState.value.appsLoading) return
        _uiState.update { it.copy(appsLoading = true, libraryError = null) }
        performLoadApps()
    }

    private fun performLoadApps() {
        viewModelScope.launch {
            val loaded = runCatching { AppRepository.load(app) }
            loaded.onSuccess { apps ->
                val installed = apps.mapTo(mutableSetOf()) { it.packageName }
                val currentPins = _uiState.value.pinned
                // 应用列表为空通常是查询异常，不主动删除用户首页配置。
                val newPins = if (apps.isNotEmpty()) {
                    currentPins.filter { it in installed }
                } else {
                    currentPins
                }
                if (newPins != currentPins) {
                    pinnedStore.save(newPins)
                }
                val missing = currentPins - newPins.toSet()
                _uiState.update {
                    it.copy(
                        library = apps,
                        appsLoading = false,
                        libraryError = null,
                        pinned = newPins,
                    )
                }
                if (missing.isNotEmpty()) {
                    for (packageName in missing) {
                        manager.retryPending(packageName)
                    }
                    refreshKeepAliveState()
                    syncWatchdog(showError = false)
                }
            }.onFailure { error ->
                val message =
                    "读取已安装应用失败：${error.javaClass.simpleName}: ${error.message}"
                _uiState.update {
                    it.copy(appsLoading = false, libraryError = message)
                }
                if (_uiState.value.library.isEmpty()) {
                    sendSnackbar("读取应用列表失败")
                }
            }
        }
    }

    fun pickApp(appInfo: LauncherApp) {
        val current = _uiState.value
        if (appInfo.packageName in current.pinned) {
            _uiState.update { it.copy(screen = AppScreen.HOME) }
            sendSnackbar("「${appInfo.label}」已在首页。")
            return
        }
        val newPins = current.pinned + appInfo.packageName
        pinnedStore.save(newPins)
        _uiState.update {
            it.copy(screen = AppScreen.HOME, pinned = newPins)
        }
        sendSnackbar("已添加「${appInfo.label}」到首页。")
    }

    fun onTileClick(appInfo: LauncherApp) {
        val current = _uiState.value
        val packageName = appInfo.packageName
        if (packageName in current.busyPackages) return

        val record = keepAliveStore.get(packageName)
        val active = record?.active == true && record.restorePending == false
        if (active) {
            cancelKeepAlive(appInfo)
            return
        }
        if (appInfo.uid in current.runningUids) {
            enableKeepAlive(appInfo)
            return
        }
        if (current.openStoppedDirectly) {
            tryOpenApp(appInfo)?.let { reason ->
                sendSnackbar("无法打开「${appInfo.label}」：$reason")
            }
        } else {
            sendSnackbar("「${appInfo.label}」当前未运行。已运行的彩色图标可以点开常驻。")
        }
    }

    fun onTileLongClick(appInfo: LauncherApp) {
        val current = _uiState.value
        val packageName = appInfo.packageName
        if (packageName in current.busyPackages) return
        if (packageName !in current.pinned) return

        val record = keepAliveStore.get(packageName)
        val hadPendingOrActive = record != null && (record.active || record.restorePending)

        // 先移除首页项，给长按一个即时的视觉结果。
        val newPins = current.pinned - packageName
        pinnedStore.save(newPins)
        _uiState.update { it.copy(pinned = newPins) }

        if (!hadPendingOrActive || record == null) {
            sendSnackbar("已从首页移除「${appInfo.label}」。")
            return
        }

        if (gateway.state.value !is GatewayState.Ready) {
            manager.markInactive(packageName)
            refreshKeepAliveState()
            syncWatchdog(showError = false)
            sendSnackbar(
                "已从首页移除「${appInfo.label}」，但 Shizuku 未连接，系统设置尚未恢复。" +
                    "重新连接后可在设置中重试。",
            )
            return
        }

        if (!addBusy(packageName)) return
        viewModelScope.launch {
            val result = manager.disable(packageName)
            removeBusy(packageName)
            refreshKeepAliveState()
            syncWatchdog(showError = false)
            if (result.ok) {
                sendSnackbar("已从首页移除「${appInfo.label}」，并取消常驻。")
            } else {
                sendDialog("移除完成，但系统设置恢复未完成", combinedDetail(result), monospace = true)
            }
        }
    }

    fun setOpenStoppedDirectly(enabled: Boolean) {
        settingsStore.openStoppedDirectly = enabled
        _uiState.update { it.copy(openStoppedDirectly = enabled) }
    }

    fun setDeepGuard(enabled: Boolean) {
        settingsStore.deepGuard = enabled
        _uiState.update { it.copy(deepGuard = enabled) }
    }

    fun setPollIntervalSeconds(seconds: Int) {
        if (!SettingsStore.isValidPollInterval(seconds)) {
            sendSnackbar(
                "轮询间隔必须在 ${SettingsStore.MIN_POLL_INTERVAL_SECONDS}–" +
                    "${SettingsStore.MAX_POLL_INTERVAL_SECONDS} 秒之间。",
            )
            return
        }
        val previous = settingsStore.pollIntervalSeconds
        settingsStore.pollIntervalSeconds = seconds
        _uiState.update { it.copy(pollIntervalSeconds = seconds) }
        if (previous == seconds) {
            sendSnackbar("轮询间隔已经是 ${seconds} 秒。")
            return
        }
        val wake = WatchdogRuntime.reschedule(app)
        if (wake.isSuccess) {
            sendSnackbar("轮询间隔已保存为 ${seconds} 秒，运行中的守护会立即采用新值。")
        } else {
            sendSnackbar("轮询间隔已保存为 ${seconds} 秒；守护当前未运行，下次启动时生效。")
        }
    }

    fun setAutoRelaunch(packageName: String, enabled: Boolean) {
        val record = keepAliveStore.get(packageName) ?: return
        if (!record.active || record.restorePending) return
        if (record.autoRelaunch == enabled) return
        keepAliveStore.put(record.copy(autoRelaunch = enabled))
        refreshKeepAliveState()
        if (enabled) {
            sendSnackbar("已开启「${record.label}」的自动拉起。")
        } else {
            sendSnackbar("已关闭「${record.label}」的自动拉起；保活记录、绿框和系统设置保留。")
        }
    }

    fun setVirtualDisplayGuard(enabled: Boolean) {
        if (_uiState.value.virtualDisplayGuard == enabled) return
        settingsStore.virtualDisplayGuard = enabled
        _uiState.update { it.copy(virtualDisplayGuard = enabled) }
        WatchdogRuntime.reschedule(app)
        sendSnackbar(
            if (enabled) {
                "虚拟屏实验已开启；下次需要拉起时会先尝试创建虚拟屏。"
            } else {
                "虚拟屏实验已关闭；后续恢复使用普通拉起。"
            },
        )
    }

    /**
     * 切换保活模式。两种模式都为「常驻」自己设置系统级保护；区别只在于本应用被划掉/进程被杀后，
     * 是拉回自己继续看守（常驻），还是停止全部保活并恢复系统设置（临时）。
     * 前台守护每轮都会读取设置并同步外部 shell 守护，切换后数秒内生效。
     */
    fun setKeepAliveMode(mode: KeepAliveMode) {
        if (_uiState.value.keepAliveMode == mode) return
        settingsStore.keepAliveMode = mode
        _uiState.update { it.copy(keepAliveMode = mode) }
        app.watchdogStatus.update {
            it.copy(mode = mode, updatedAtMillis = System.currentTimeMillis())
        }
        syncWatchdog(showError = false)
        sendSnackbar("已切换为${mode.displayName()}，守护将在数秒内同步。")
    }

    fun modeDisplayName(mode: KeepAliveMode): String = mode.displayName()

    fun addQuickTile() {
        if (_uiState.value.tileAdding) return
        if (gateway.state.value !is GatewayState.Ready) {
            sendSnackbar("需要 Shizuku 连接才能自动添加磁贴；也可以手动在快捷设置编辑页添加「常驻」。")
            return
        }
        _uiState.update { it.copy(tileAdding = true) }
        viewModelScope.launch {
            val component = ComponentName(app, QuickTileService::class.java)
            val command = "cmd statusbar add-tile ${component.flattenToString()}"
            val result = runCatching { gateway.exec(command, QUICK_TILE_TIMEOUT_MS) }.getOrNull()
            _uiState.update { it.copy(tileAdding = false) }
            if (result != null && result.ok) {
                runCatching { TileService.requestListeningState(app, component) }
                sendSnackbar("已把「常驻」加入快捷设置。")
            } else {
                val detail = if (result == null) {
                    "调用 Shizuku 时发生异常（没有返回结果）。"
                } else {
                    "结果：${if (result.timedOut) "超时" else "失败"}（exit=${result.exitCode}）\n" +
                        rawOutput(result)
                }
                sendDialog(
                    title = "添加磁贴失败",
                    body = "命令：$command\n\n$detail\n\n" +
                        "也可以下拉通知栏 → 编辑磁贴 → 找到「常驻」手动添加。",
                    monospace = true,
                )
            }
        }
    }

    fun retryPending() {
        if (_uiState.value.pendingRestoring) return
        val pending = keepAliveStore.all().filter { it.restorePending }
        if (pending.isEmpty()) return
        if (gateway.state.value !is GatewayState.Ready) {
            sendSnackbar("Shizuku 未连接，暂时无法恢复系统设置。")
            return
        }
        _uiState.update { it.copy(pendingRestoring = true) }
        viewModelScope.launch {
            val failures = mutableListOf<Pair<String, KeepAliveResult>>()
            var handled = 0
            for (record in pending) {
                val result = manager.retryPending(record.packageName)
                if (result.ok) handled++ else failures += record.label to result
            }
            _uiState.update { it.copy(pendingRestoring = false) }
            refreshKeepAliveState()
            syncWatchdog(showError = false)
            if (failures.isEmpty()) {
                sendSnackbar("已处理 $handled 个待恢复项。")
            } else {
                sendDialog(
                    title = "系统设置尚未全部恢复",
                    body = failures.joinToString("\n\n") { (label, result) ->
                        "「$label」\n${result.message}" +
                            if (result.detail.isNotBlank()) "\n\n${result.detail}" else ""
                    },
                    monospace = true,
                )
            }
        }
    }

    private fun enableKeepAlive(appInfo: LauncherApp) {
        if (gateway.state.value !is GatewayState.Ready) {
            sendSnackbar("Shizuku 未连接，无法开启常驻。请先完成授权。")
            return
        }
        if (!addBusy(appInfo.packageName)) return
        viewModelScope.launch {
            val result = manager.enable(
                packageName = appInfo.packageName,
                label = appInfo.label,
                launchComponent = appInfo.launchComponent,
            )
            removeBusy(appInfo.packageName)
            refreshKeepAliveState()
            if (result.ok) {
                val sync = syncWatchdog(showError = false)
                if (sync.isFailure) {
                    val error = sync.exceptionOrNull()
                    val reason = error?.message ?: error?.javaClass?.simpleName ?: "未知错误"
                    sendSnackbar("「${appInfo.label}」的系统级保活已设置，但守护服务启动失败：$reason")
                } else {
                    sendSnackbar(result.message)
                }
                maybeRequestNotificationPermission()
            } else {
                sendDialog("开启常驻失败", combinedDetail(result), monospace = true)
            }
        }
    }

    private fun cancelKeepAlive(appInfo: LauncherApp) {
        if (gateway.state.value !is GatewayState.Ready) {
            sendSnackbar("Shizuku 未连接，无法恢复系统设置；常驻保持不变。")
            return
        }
        if (!addBusy(appInfo.packageName)) return
        viewModelScope.launch {
            val result = manager.disable(appInfo.packageName)
            removeBusy(appInfo.packageName)
            refreshKeepAliveState()
            syncWatchdog(showError = false)
            if (result.ok) {
                sendSnackbar(result.message)
            } else {
                sendDialog("取消常驻未完成", combinedDetail(result), monospace = true)
            }
        }
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            while (isActive) {
                pollProcessesOnce()
                delay(PROCESS_POLL_MS)
            }
        }
    }

    private suspend fun pollProcessesOnce() {
        refreshKeepAliveState()
        if (gateway.state.value !is GatewayState.Ready) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastGatewayProbeAt >= GATEWAY_RETRY_MS) {
                lastGatewayProbeAt = now
                gateway.refresh()
            }
            return
        }

        val result = runCatching {
            gateway.exec(ProcessParser.UID_PS_COMMAND, PROCESS_TIMEOUT_MS)
        }.getOrNull()
        if (result == null) {
            _uiState.update {
                it.copy(
                    processError = "读取进程状态时发生异常",
                    processErrorDetail = "调用 Shizuku 时发生异常（没有返回结果）。",
                )
            }
            return
        }
        if (!result.ok) {
            _uiState.update {
                it.copy(
                    processError = shortProcessFailure(result),
                    processErrorDetail = "命令：${ProcessParser.UID_PS_COMMAND}\n\n" + rawOutput(result),
                )
            }
            return
        }
        val uids = ProcessParser.parseUids(result.stdout)
        if (uids.isEmpty() || !uids.contains(android.os.Process.myUid())) {
            _uiState.update {
                it.copy(
                    processError = "无法解析进程列表，请检查 Shizuku 的输出",
                    processErrorDetail = "命令：${ProcessParser.UID_PS_COMMAND}\n" +
                        "解析出的 UID 数量：${uids.size}\n\n" + rawOutput(result),
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                runningUids = uids,
                processError = null,
                processErrorDetail = null,
            )
        }
    }

    private fun shortProcessFailure(result: ShellResult): String {
        val detail = result.stderr.trim().ifEmpty { result.stdout.trim() }
        return buildString {
            append(if (result.timedOut) "读取进程超时" else "读取进程失败（exit=${result.exitCode}）")
            if (detail.isNotEmpty()) append("：").append(detail.take(200))
        }
    }

    private fun refreshKeepAliveState() {
        val records = keepAliveStore.all()
        _uiState.update {
            it.copy(
                keepAlivePackages = records
                    .filter { record -> record.active && !record.restorePending && !record.isSelf }
                    .mapTo(mutableSetOf()) { record -> record.packageName },
                autoRelaunchPackages = records
                    .filter { record ->
                        record.active && !record.restorePending && !record.isSelf && record.autoRelaunch
                    }
                    .mapTo(mutableSetOf()) { record -> record.packageName },
                pendingRestores = records.filter { record -> record.restorePending },
            )
        }
    }

    private fun syncWatchdog(showError: Boolean): Result<Unit> {
        val result = WatchdogRuntime.sync(app)
        result.onFailure { error ->
            val message = "守护服务启动失败：${error.message ?: error.javaClass.simpleName}"
            app.watchdogStatus.update {
                it.copy(lastError = message, updatedAtMillis = System.currentTimeMillis())
            }
            if (showError) sendSnackbar(message)
        }
        return result
    }

    private fun tryOpenApp(appInfo: LauncherApp): String? {
        val intent = app.packageManager.getLaunchIntentForPackage(appInfo.packageName)
            ?: return "系统没有返回可启动界面"
        return runCatching {
            app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.exceptionOrNull()?.let { error ->
            error.message ?: error.javaClass.simpleName
        }
    }

    private fun addBusy(packageName: String): Boolean {
        val current = _uiState.value
        if (packageName in current.busyPackages) return false
        _uiState.value = current.copy(busyPackages = current.busyPackages + packageName)
        return true
    }

    private fun removeBusy(packageName: String) {
        _uiState.update { it.copy(busyPackages = it.busyPackages - packageName) }
    }

    private fun maybeRequestNotificationPermission() {
        if (notificationPermissionAsked) return
        notificationPermissionAsked = true
        _events.trySend(UiEvent.RequestNotificationPermission)
    }

    private fun sendSnackbar(message: String) {
        _events.trySend(UiEvent.Snackbar(message))
    }

    private suspend fun sendDialog(
        title: String,
        body: String,
        monospace: Boolean,
    ) {
        _events.send(UiEvent.Dialog(title, body, monospace))
    }

    private fun combinedDetail(result: KeepAliveResult): String =
        if (result.detail.isBlank()) result.message
        else "${result.message}\n\n${result.detail}"

    private fun rawOutput(result: ShellResult): String = buildString {
        if (result.stdout.isNotBlank()) {
            append("stdout:\n").append(result.stdout.trim().take(RAW_OUTPUT_LIMIT)).append('\n')
        }
        if (result.stderr.isNotBlank()) {
            append("stderr:\n").append(result.stderr.trim().take(RAW_OUTPUT_LIMIT))
        }
        if (isBlank()) append("（stdout 和 stderr 均为空）")
    }

    private companion object {
        const val PROCESS_POLL_MS = 2_000L
        const val GATEWAY_RETRY_MS = 5_000L
        const val PROCESS_TIMEOUT_MS = 8_000L
        const val QUICK_TILE_TIMEOUT_MS = 10_000L
        const val RAW_OUTPUT_LIMIT = 6_000
    }
}

private fun KeepAliveMode.displayName(): String = when (this) {
    KeepAliveMode.TEMPORARY -> "临时开启"
    KeepAliveMode.PERSISTENT -> "常驻开启"
}
