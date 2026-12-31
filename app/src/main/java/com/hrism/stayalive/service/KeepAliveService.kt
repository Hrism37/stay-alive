package com.hrism.stayalive.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.hrism.stayalive.MainActivity
import com.hrism.stayalive.R
import com.hrism.stayalive.StayAliveApp
import com.hrism.stayalive.data.KeepAliveManager
import com.hrism.stayalive.data.KeepAliveMode
import com.hrism.stayalive.data.KeepAliveRecord
import com.hrism.stayalive.data.KeepAliveResult
import com.hrism.stayalive.data.ProcessParser
import com.hrism.stayalive.data.SelfGuard
import com.hrism.stayalive.data.WatchdogPolicy
import com.hrism.stayalive.data.WatchdogSnapshot
import com.hrism.stayalive.shell.ShellResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

/**
 * 前台守护服务：按设置的间隔（默认 5 秒）用 Shizuku 看进程，连续两次看不到目标应用时尝试用 am start 拉起。
 * 它不直接修改保活系统设置；那些值由 KeepAliveManager 在用户点击时一次性设置。
 * 同时负责自身保护（appops / Doze / standby）与外部 shell 守护的启动和模式同步：
 * - 常驻模式：自身被从最近任务划掉或进程被杀时，外部守护重新 am start 自己。
 * - 临时模式：任务被划掉或进程被杀时，停止全部保活并恢复系统设置。
 */
class KeepAliveService : Service() {

    private val app: StayAliveApp
        get() = application as StayAliveApp

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null
    private var stopJob: Job? = null
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)

    private val guardStates = mutableMapOf<String, AppGuardState>()
    private val manager: KeepAliveManager by lazy {
        KeepAliveManager(app.gateway, app.keepAliveStore, applicationContext)
    }
    private val selfGuard: SelfGuard by lazy {
        SelfGuard(app, app.gateway, app.keepAliveStore, app.settingsStore)
    }
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotificationText: String? = null
    @Volatile
    private var virtualDisplaysActive = false
    @Volatile
    private var virtualRetryAtElapsed = 0L
    private val virtualPackages = mutableSetOf<String>()

    private data class LaunchOutcome(
        val result: ShellResult,
        val viaVirtualDisplay: Boolean,
    )

    private data class AppGuardState(
        val misses: Int = 0,
        val failures: Int = 0,
        val nextAttemptAt: Long = 0L,
    )

    private sealed interface ProcessRead {
        data class Success(val uids: Set<Int>) : ProcessRead
        data class Failure(val message: String) : ProcessRead
    }

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification("正在检查应用状态…")
        try {
            startForeground(NOTIFICATION_ID, notification)
        } catch (error: RuntimeException) {
            app.watchdogStatus.update {
                it.copy(
                    lastError = "前台守护启动失败：${error.javaClass.simpleName}: ${error.message}",
                    updatedAtMillis = System.currentTimeMillis(),
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_STOP_ALL) {
            requestStopAll("通知栏「停止保活」")
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESCHEDULE) {
            // 设置变化时立刻打断当前等待，让新的轮询间隔马上生效。
            wakeChannel.trySend(Unit)
        }

        if (stopJob?.isActive != true && loopJob?.isActive != true) {
            loopJob = scope.launch { runLoop() }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        val mode = app.settingsStore.keepAliveMode
        if (mode == KeepAliveMode.TEMPORARY) {
            // 临时模式：被划掉就全部停止，不再尝试拉回自己或目标。
            requestStopAll("临时模式：任务被划掉，已停止全部保活")
        } else if (app.keepAliveStore.activeTargets().isNotEmpty()) {
            // 常驻模式：任务被移除但进程可能还活着；先显式拉回任务。
            app.watchdogStatus.update {
                it.copy(
                    mode = mode,
                    lastEvent = "常驻模式：任务被划掉，正在拉回「常驻」",
                    updatedAtMillis = System.currentTimeMillis(),
                )
            }
            val command = "am start -n ${app.packageName}/${MainActivity::class.java.name}"
            scope.launch {
                runCatching { app.gateway.exec(command, LAUNCH_TIMEOUT_MS) }
                val result = runCatching { selfGuard.sync() }.getOrNull()
                app.watchdogStatus.update {
                    it.copy(
                        mode = mode,
                        guardActive = result?.ok == true,
                        lastError = if (result != null && !result.ok) {
                            "拉回自身后，自身守护同步失败：${result.message}"
                        } else {
                            it.lastError
                        },
                        updatedAtMillis = System.currentTimeMillis(),
                    )
                }
            }
        } else {
            // 没有目标仍在守护时，只需照常清理自身保护。
            // runLoop 每轮也会检查；这里主动同步一次减少残留时间。
            scope.launch { selfGuard.sync() }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (virtualDisplaysActive) app.gateway.releaseVirtualDisplaysAsync()
        loopJob?.cancel()
        stopJob?.cancel()
        scope.cancel()
        releaseWakeLock()
        lastNotificationText = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun requestStopAll(reason: String) {
        if (stopJob?.isActive == true) return
        loopJob?.cancel()
        stopJob = scope.launch {
            loopJob?.join()
            performStopAll(reason)
        }
    }

    /** 通知栏「停止保活」/ 临时模式任务被划掉：先撤掉外部守护，再恢复所有系统设置。 */
    private suspend fun performStopAll(reason: String) {
        releaseVirtualDisplaysQuietly()
        // 先删除外部守护的 enable 标志并结束其进程，避免恢复期间被拉回或再次清理。
        val guardResult = runCatching { selfGuard.stop() }.getOrNull()
        val result = runCatching { manager.stopAll() }.getOrElse { error ->
            KeepAliveResult(
                false,
                "停止全部保活时发生异常：${error.javaClass.simpleName}: ${error.message}",
            )
        }
        val combined = buildString {
            append(reason).append("：").append(result.message)
            if (!result.detail.isNullOrBlank()) append("\n").append(result.detail!!.trim())
        }
        app.watchdogStatus.update {
            it.copy(
                activeCount = 0,
                mode = app.settingsStore.keepAliveMode,
                selfActive = false,
                guardActive = false,
                lastEvent = combined,
                lastError = if (result.ok) null else combined,
                updatedAtMillis = System.currentTimeMillis(),
            )
        }
        guardResult?.let { stopped ->
            if (!stopped.ok) {
                app.watchdogStatus.update {
                    it.copy(
                        lastError = "停止自身守护时出现问题：${stopped.message}" +
                            if (stopped.detail.isNotBlank()) "\n${stopped.detail.trim()}" else "",
                        updatedAtMillis = System.currentTimeMillis(),
                    )
                }
            }
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private suspend fun runLoop() {
        while (currentCoroutineContext().isActive) {
            try {
                val activeRecords = app.keepAliveStore.activeTargets()
                if (activeRecords.isEmpty()) {
                    stopSelfAndGuard()
                    return
                }

                val intervalMs = WatchdogPolicy.pollIntervalMillis(
                    app.settingsStore.pollIntervalSeconds,
                )
                updateWakeLock(
                    shouldHold = app.settingsStore.deepGuard,
                    intervalMs = intervalMs,
                )
                val activePackages = activeRecords.mapTo(mutableSetOf()) { it.packageName }
                guardStates.keys.retainAll(activePackages)
                if (!app.settingsStore.virtualDisplayGuard && virtualDisplaysActive) {
                    releaseVirtualDisplaysQuietly()
                } else if (virtualDisplaysActive) {
                    val removed = virtualPackages - activePackages
                    if (removed.isNotEmpty()) {
                        for (packageName in removed) {
                            runCatching { app.gateway.releaseVirtualDisplay(packageName) }
                        }
                        virtualPackages.removeAll(removed)
                        if (virtualPackages.isEmpty()) virtualDisplaysActive = false
                    }
                }

                var lastFailure: String? = null

                val mode = app.settingsStore.keepAliveMode
                val selfActive: Boolean
                val guardActive: Boolean

                if (mode == KeepAliveMode.PERSISTENT) {
                    // 1. 常驻模式：给「常驻」自己设置系统级保护。
                    val selfResult = manager.ensureSelfKeepAlive()
                    if (!selfResult.ok) {
                        lastFailure = listOfNotNull(
                            lastFailure,
                            "自身保护失败：${selfResult.message}" +
                                if (selfResult.detail.isNotBlank()) {
                                    "\n${selfResult.detail.trim()}"
                                } else {
                                    ""
                                },
                        ).joinToString("\n")
                    }
                    selfActive = app.keepAliveStore.activeSelf() != null

                    // 2. 同步外部 shell 守护：自身消失时拉回自己，稍后服务继续拉起目标。
                    val guardResult = selfGuard.sync()
                    if (!guardResult.ok) {
                        lastFailure = listOfNotNull(
                            lastFailure,
                            "自身守护失败：${guardResult.message}" +
                                if (guardResult.detail.isNotBlank()) {
                                    "\n${guardResult.detail.trim()}"
                                } else {
                                    ""
                                },
                        ).joinToString("\n")
                    }
                    guardActive = guardResult.ok
                } else {
                    // 临时模式不给自己加任何系统级保护。外部守护仅做清理：
                    // 自身进程消失时它恢复全部目标/自身的系统设置并退出，不会拉回自己。
                    val converted = runCatching { manager.stopSelfKeepAlive() }.getOrNull()
                    if (converted != null && !converted.ok) {
                        lastFailure = listOfNotNull(lastFailure, converted.message).joinToString("\n")
                    }
                    val guardResult = selfGuard.sync()
                    if (!guardResult.ok) {
                        lastFailure = listOfNotNull(
                            lastFailure,
                            "清理守护失败：${guardResult.message}" +
                                if (guardResult.detail.isNotBlank()) {
                                    "\n${guardResult.detail.trim()}"
                                } else {
                                    ""
                                },
                        ).joinToString("\n")
                    }
                    guardActive = guardResult.ok
                    selfActive = false
                }

                // 3. 检查目标应用的进程。
                val processRead = readProcessUids()
                when (processRead) {
                    is ProcessRead.Failure -> {
                        val message = listOfNotNull(
                            lastFailure,
                            "进程检测失败：${processRead.message}",
                        ).joinToString("\n")
                        app.watchdogStatus.update {
                            it.copy(
                                activeCount = activeRecords.size,
                                mode = app.settingsStore.keepAliveMode,
                                selfActive = selfActive,
                                guardActive = guardActive,
                                lastError = message,
                                updatedAtMillis = System.currentTimeMillis(),
                            )
                        }
                        updateNotification(message)
                        waitForNextPoll(intervalMs)
                        continue
                    }
                    is ProcessRead.Success -> Unit
                }
                val runningUids = (processRead as ProcessRead.Success).uids
                val now = SystemClock.elapsedRealtime()
                var launchFailure: String? = null
                var launchedSomething = false
                var allRunning = true

                for (record in activeRecords) {
                    val packageName = record.packageName
                    val uid = uidForPackage(packageName)
                    if (uid == null) {
                        // 应用被卸载：清理记录，不再白白拉起。
                        manager.retryPending(packageName)
                        guardStates.remove(packageName)
                        continue
                    }

                    if (runningUids.contains(uid)) {
                        guardStates.remove(packageName)
                        continue
                    }
                    if (!record.autoRelaunch) {
                        // 关闭自动拉起时保留保活记录、绿框和系统设置，只跳过拉起。
                        guardStates.remove(packageName)
                        continue
                    }

                    allRunning = false
                    val state = guardStates[packageName] ?: AppGuardState()
                    if (now < state.nextAttemptAt) continue
                    val misses = state.misses + 1
                    if (!WatchdogPolicy.shouldLaunch(
                            autoRelaunch = record.autoRelaunch,
                            running = false,
                            misses = misses,
                        )
                    ) {
                        guardStates[packageName] = state.copy(misses = misses)
                        continue
                    }

                    val launch = launchApp(packageName)
                    if (launch.result.ok) {
                        launchedSomething = true
                        guardStates[packageName] = AppGuardState(
                            nextAttemptAt = now + LAUNCH_GRACE_MS,
                        )
                        app.watchdogStatus.update {
                            it.copy(
                                lastEvent = if (launch.viaVirtualDisplay) {
                                    "已通过隐藏虚拟屏拉起「${record.label}」"
                                } else {
                                    "已自动拉起「${record.label}」"
                                },
                                updatedAtMillis = System.currentTimeMillis(),
                            )
                        }
                    } else {
                        val failures = min(state.failures + 1, MAX_FAILURE_LEVEL)
                        val backoff = backoffMillis(failures)
                        launchFailure = "自动拉起「${record.label}」失败：" +
                            shortFailure(launch.result) + "；${backoff / 1000} 秒后重试"
                        guardStates[packageName] = AppGuardState(
                            misses = 0,
                            failures = failures,
                            nextAttemptAt = now + backoff,
                        )
                    }
                }

                val previous = app.watchdogStatus.snapshot.value
                val resolvedError = lastFailure ?: when {
                    launchFailure != null -> launchFailure
                    launchedSomething || allRunning -> null
                    else -> previous.lastError
                }
                app.watchdogStatus.update {
                    it.copy(
                        activeCount = activeRecords.size,
                        mode = app.settingsStore.keepAliveMode,
                        selfActive = selfActive,
                        guardActive = guardActive,
                        lastError = resolvedError,
                        updatedAtMillis = System.currentTimeMillis(),
                    )
                }

                val notificationText = when {
                    resolvedError != null -> resolvedError
                    launchedSomething -> "已自动拉起一个应用"
                    else -> defaultNotificationText()
                }
                updateNotification(notificationText)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = "守护循环异常：${error.javaClass.simpleName}: ${error.message}"
                app.watchdogStatus.update {
                    it.copy(
                        lastError = message,
                        updatedAtMillis = System.currentTimeMillis(),
                    )
                }
                runCatching { updateNotification(message) }
            }

            waitForNextPoll(intervalMsForCurrentLoop())
        }
    }

    private fun intervalMsForCurrentLoop(): Long = WatchdogPolicy.pollIntervalMillis(
        app.settingsStore.pollIntervalSeconds,
    )

    private suspend fun waitForNextPoll(intervalMs: Long) {
        withTimeoutOrNull(intervalMs) { wakeChannel.receive() }
    }

    /** 没有目标应用后：撤掉外部守护并恢复自身系统设置，然后停止服务。 */
    private suspend fun stopSelfAndGuard() {
        runCatching { selfGuard.stop() }
        val result = runCatching { manager.stopSelfKeepAlive() }.getOrElse { error ->
            KeepAliveResult(
                false,
                "停止自身保护时发生异常：${error.javaClass.simpleName}: ${error.message}",
            )
        }
        app.watchdogStatus.update {
            it.copy(
                activeCount = 0,
                mode = app.settingsStore.keepAliveMode,
                selfActive = false,
                guardActive = false,
                lastEvent = "没有需要守护的应用，已停止自身守护。",
                lastError = if (result.ok) null else buildString {
                    append(result.message)
                    if (result.detail.isNotBlank()) append("\n").append(result.detail.trim())
                },
                updatedAtMillis = System.currentTimeMillis(),
            )
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private suspend fun readProcessUids(): ProcessRead {
        val result = runCatching {
            app.gateway.exec(ProcessParser.UID_PS_COMMAND, PROCESS_TIMEOUT_MS)
        }.getOrElse { error ->
            return ProcessRead.Failure(
                "Shizuku 执行异常 ${error.javaClass.simpleName}: ${error.message}",
            )
        }
        if (!result.ok) return ProcessRead.Failure(shortFailure(result))
        val uids = ProcessParser.parseUids(result.stdout)
        // 自身进程一定在 ps 里；解析不到就说明输出格式/命令有问题，绝不能当成“所有应用都退出了”。
        if (uids.isEmpty() || !uids.contains(android.os.Process.myUid())) {
            return ProcessRead.Failure("无法解析进程列表（输出长度 ${result.stdout.length}）")
        }
        return ProcessRead.Success(uids)
    }

    private suspend fun launchApp(packageName: String): LaunchOutcome {
        val pm = applicationContext.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(packageName)
        val component = launchIntent?.component
            ?: return LaunchOutcome(
                ShellResult(-1, "", "没有可启动的 Launcher Activity", false),
                viaVirtualDisplay = false,
            )

        if (app.settingsStore.virtualDisplayGuard &&
            SystemClock.elapsedRealtime() >= virtualRetryAtElapsed
        ) {
            val virtualResult = tryLaunchOnVirtualDisplay(packageName, component.flattenToString())
            if (virtualResult.ok) {
                virtualDisplaysActive = true
                virtualPackages.add(packageName)
                return LaunchOutcome(virtualResult, viaVirtualDisplay = true)
            }
            virtualRetryAtElapsed = SystemClock.elapsedRealtime() + VIRTUAL_RETRY_BACKOFF_MS
            runCatching { app.gateway.releaseVirtualDisplay(packageName) }
            virtualPackages.remove(packageName)
            if (virtualPackages.isEmpty()) virtualDisplaysActive = false
        }

        val command = "am start -n ${component.flattenToString()}"
        val result = runCatching {
            app.gateway.exec(command, LAUNCH_TIMEOUT_MS)
        }.getOrElse { error ->
            ShellResult(-1, "", "执行异常 ${error.javaClass.simpleName}: ${error.message}", false)
        }
        return LaunchOutcome(result, viaVirtualDisplay = false)
    }

    private suspend fun tryLaunchOnVirtualDisplay(
        packageName: String,
        component: String,
    ): ShellResult {
        val created = app.gateway.createVirtualDisplay(
            packageName = packageName,
            name = "StayAlive-$packageName",
            width = VIRTUAL_DISPLAY_WIDTH,
            height = VIRTUAL_DISPLAY_HEIGHT,
            dpi = VIRTUAL_DISPLAY_DPI,
        )
        if (!created.ok || created.displayId <= 0) {
            return ShellResult(
                -1,
                "",
                created.message.ifBlank { "创建虚拟屏失败" },
                false,
            )
        }
        return app.gateway.launchOnVirtualDisplay(
            packageName = packageName,
            displayId = created.displayId,
            component = component,
            timeoutMs = VIRTUAL_LAUNCH_TIMEOUT_MS,
        )
    }

    private suspend fun releaseVirtualDisplaysQuietly() {
        if (virtualDisplaysActive || virtualPackages.isNotEmpty()) {
            runCatching { app.gateway.releaseVirtualDisplays() }
        }
        virtualDisplaysActive = false
        virtualPackages.clear()
        virtualRetryAtElapsed = 0L
    }

    private fun uidForPackage(packageName: String): Int? = runCatching {
        applicationContext.packageManager.getApplicationInfo(packageName, 0).uid
    }.getOrNull()

    private fun updateWakeLock(shouldHold: Boolean, intervalMs: Long) {
        if (shouldHold) {
            val lock = wakeLock ?: run {
                val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
                powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "StayAlive:watchdog",
                ).apply {
                    setReferenceCounted(false)
                    wakeLock = this
                }
            }
            // 非引用计数锁；每轮重新获取会把超时往后顺延，避免两分钟到期后出现空档。
            lock.acquire(WatchdogPolicy.wakeLockTimeoutMillis((intervalMs / 1000L).toInt()))
        } else {
            releaseWakeLock()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { lock ->
            runCatching {
                if (lock.isHeld) lock.release()
            }
        }
    }

    private fun defaultNotificationText(): String {
        val targets = app.keepAliveStore.activeTargets()
        val disabled = targets.count { !it.autoRelaunch }
        val suffix = if (disabled > 0) "（$disabled 个已关闭自动拉起）" else ""
        return when (app.settingsStore.keepAliveMode) {
            KeepAliveMode.TEMPORARY -> "临时模式 · 正在看守 ${targets.size} 个应用$suffix"
            KeepAliveMode.PERSISTENT -> "常驻模式 · 正在看守 ${targets.size} 个应用$suffix"
        }
    }

    private fun buildNotification(detail: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, KeepAliveService::class.java).apply {
            action = ACTION_STOP_ALL
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val count = app.keepAliveStore.activeTargets().size
        val modeLabel = when (app.settingsStore.keepAliveMode) {
            KeepAliveMode.TEMPORARY -> "临时"
            KeepAliveMode.PERSISTENT -> "常驻"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("常驻守护 · $count 个应用（$modeLabel）")
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(pendingIntent)
            .addAction(R.drawable.ic_notification, "停止保活", stopPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(detail: String) {
        val key = listOf(
            app.keepAliveStore.activeTargets().size,
            app.settingsStore.keepAliveMode.storageName,
            detail,
        ).joinToString("|")
        if (key == lastNotificationText) return
        lastNotificationText = key
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(detail))
    }

    private fun shortFailure(result: ShellResult): String {
        val output = result.stderr.trim().ifEmpty { result.stdout.trim() }
        return buildString {
            append("exit=").append(result.exitCode)
            if (result.timedOut) append(" 超时")
            if (output.isNotEmpty()) append(" ").append(output.take(MAX_NOTIFICATION_OUTPUT))
        }
    }

    private fun backoffMillis(failures: Int): Long {
        val exponent = (failures - 1).coerceIn(0, 4)
        return min(MAX_BACKOFF_MS, BASE_BACKOFF_MS shl exponent)
    }

    companion object {
        const val CHANNEL_ID = "stay_alive_watchdog"
        const val NOTIFICATION_ID = 42
        const val ACTION_STOP_ALL = "com.hrism.stayalive.action.STOP_ALL"
        const val ACTION_RESCHEDULE = "com.hrism.stayalive.action.RESCHEDULE"
        private const val REQUEST_STOP = 43
        private const val PROCESS_TIMEOUT_MS = 8_000L
        private const val LAUNCH_TIMEOUT_MS = 10_000L
        private const val VIRTUAL_LAUNCH_TIMEOUT_MS = 10_000L
        private const val VIRTUAL_DISPLAY_WIDTH = 720
        private const val VIRTUAL_DISPLAY_HEIGHT = 1280
        private const val VIRTUAL_DISPLAY_DPI = 320
        private const val VIRTUAL_RETRY_BACKOFF_MS = 5 * 60 * 1000L
        private const val LAUNCH_GRACE_MS = 5_000L
        private const val BASE_BACKOFF_MS = 5_000L
        private const val MAX_BACKOFF_MS = 60_000L
        private const val MAX_FAILURE_LEVEL = 5
        private const val MAX_NOTIFICATION_OUTPUT = 120

        fun createChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "常驻守护",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "显示常驻守护的运行状态，并提供「停止保活」按钮"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }
}
