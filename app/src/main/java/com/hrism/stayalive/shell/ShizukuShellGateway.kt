package com.hrism.stayalive.shell

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 全应用唯一的 Shizuku 封装层：
 * - UserService 绑定与重连（不用 pingBinder 当门禁，部分 Android 17 设备会假阴性）
 * - 统一 exec 入口（超时、异常兜底、原始错误保留）
 * - 状态探测与授权请求
 *
 * 业务层不得 import rikka.shizuku.*。
 */
class ShizukuShellGateway(private val context: Context) {

    private val _state = MutableStateFlow<GatewayState>(GatewayState.NotRunning)
    val state: StateFlow<GatewayState> = _state.asStateFlow()

    private val bindMutex = Mutex()

    @Volatile
    private var service: IShellService? = null

    @Volatile
    private var activeConnection: ServiceConnection? = null

    /** 最近一次绑定/调用的原始错误，附加到失败结果里便于排查。 */
    @Volatile
    private var lastError: String? = null

    private val userServiceArgs: Shizuku.UserServiceArgs =
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShellService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shell")
            .version(2)
            .debuggable(
                (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun refreshAsync() {
        scope.launch { refresh() }
    }

    /** ViewModel 清理时调用：取消内部协程并解绑 UserService。 */
    fun close() {
        runCatching { service?.releaseVirtualDisplays() }
        scope.cancel()
        activeConnection?.let { connection ->
            runCatching { Shizuku.unbindUserService(userServiceArgs, connection, true) }
        }
        activeConnection = null
        service = null
    }

    /**
     * 重新探测通道：真的去绑一次，用绑定结果作为唯一判据。
     */
    suspend fun refresh() {
        withContext(Dispatchers.IO) {
            if (!isShizukuInstalled(context)) {
                _state.value = GatewayState.NotInstalled
                return@withContext
            }
            val svc = service
            if (svc != null && svc.asBinder().isBinderAlive) {
                _state.value = GatewayState.Ready(safeVersion())
                return@withContext
            }
            ensureService(PROBE_TIMEOUT_MS)
        }
    }

    /** 请求 Shizuku 授权；结果通过 onResume 重新探测。 */
    fun requestPermission() {
        runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
            .onFailure { lastError = "请求授权失败: ${it.javaClass.simpleName}: ${it.message}" }
    }

    /**
     * 统一执行入口：任何 Shizuku 未就绪的情况都返回失败结果而不是抛异常。
     */
    suspend fun exec(command: String, timeoutMs: Long = DEFAULT_EXEC_TIMEOUT_MS): ShellResult =
        withContext(Dispatchers.IO) {
            val svc = ensureService()
                ?: return@withContext ShellResult(-1, "", describingFailure(), false)
            try {
                val seconds = ((timeoutMs + 999) / 1000).toInt().coerceIn(1, 120)
                val bundle = svc.exec(command, seconds)
                ShellResult(
                    exitCode = bundle.getInt(ShellService.KEY_EXIT_CODE, -1),
                    stdout = bundle.getString(ShellService.KEY_STDOUT).orEmpty(),
                    stderr = bundle.getString(ShellService.KEY_STDERR).orEmpty(),
                    timedOut = bundle.getBoolean(ShellService.KEY_TIMED_OUT, false)
                )
            } catch (t: Throwable) {
                service = null
                lastError = "Shizuku 通道异常: ${t.javaClass.simpleName}: ${t.message}"
                ShellResult(-1, "", lastError.orEmpty(), false)
            }
        }

    /**
     * 实验性虚拟屏：为某个目标包创建（或复用）隐藏 VirtualDisplay。
     * 失败时返回 ok=false，调用方必须回退到普通 am start。
     */
    suspend fun createVirtualDisplay(
        packageName: String,
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
    ): VirtualDisplayResult = withContext(Dispatchers.IO) {
        val svc = ensureService()
            ?: return@withContext VirtualDisplayResult(false, message = describingFailure())
        try {
            val bundle = svc.createVirtualDisplay(packageName, name, width, height, dpi)
            VirtualDisplayResult(
                ok = bundle.getBoolean(VirtualDisplayProtocol.KEY_OK, false),
                displayId = bundle.getInt(VirtualDisplayProtocol.KEY_DISPLAY_ID, -1),
                message = bundle.getString(VirtualDisplayProtocol.KEY_MESSAGE).orEmpty(),
            )
        } catch (t: Throwable) {
            service = null
            lastError = "创建虚拟屏通道异常: ${t.javaClass.simpleName}: ${t.message}"
            VirtualDisplayResult(false, message = lastError.orEmpty())
        }
    }

    suspend fun launchOnVirtualDisplay(
        packageName: String,
        displayId: Int,
        component: String,
        timeoutMs: Long = DEFAULT_EXEC_TIMEOUT_MS,
    ): ShellResult = withContext(Dispatchers.IO) {
        val svc = ensureService()
            ?: return@withContext ShellResult(-1, "", describingFailure(), false)
        try {
            val seconds = ((timeoutMs + 999) / 1000).toInt().coerceIn(1, 30)
            val bundle = svc.launchOnVirtualDisplay(packageName, displayId, component, seconds)
            val exitCode = bundle.getInt(VirtualDisplayProtocol.KEY_EXIT_CODE, -1)
            val stdout = bundle.getString(VirtualDisplayProtocol.KEY_STDOUT).orEmpty()
            val stderr = bundle.getString(VirtualDisplayProtocol.KEY_STDERR).orEmpty()
            val timedOut = bundle.getBoolean(VirtualDisplayProtocol.KEY_TIMED_OUT, false)
            if (!VirtualDisplayProtocol.isLaunchAccepted(exitCode, timedOut, stdout, stderr)) {
                ShellResult(
                    exitCode = -1,
                    stdout = stdout,
                    stderr = buildString {
                        append(stderr)
                        if (stderr.isNotBlank() && stdout.isNotBlank()) append("\n")
                        append(stdout)
                    }.ifBlank { "虚拟屏启动被系统拒绝" },
                    timedOut = timedOut,
                )
            } else {
                ShellResult(exitCode, stdout, stderr, timedOut)
            }
        } catch (t: Throwable) {
            service = null
            lastError = "虚拟屏启动通道异常: ${t.javaClass.simpleName}: ${t.message}"
            ShellResult(-1, "", lastError.orEmpty(), false)
        }
    }

    suspend fun releaseVirtualDisplay(packageName: String) {
        withContext(Dispatchers.IO) {
            val svc = service ?: return@withContext
            runCatching { svc.releaseVirtualDisplay(packageName) }
                .onFailure { lastError = "释放虚拟屏失败: ${it.javaClass.simpleName}: ${it.message}" }
        }
    }

    suspend fun releaseVirtualDisplays() {
        withContext(Dispatchers.IO) {
            val svc = service ?: return@withContext
            runCatching { svc.releaseVirtualDisplays() }
                .onFailure { lastError = "释放全部虚拟屏失败: ${it.javaClass.simpleName}: ${it.message}" }
        }
    }

    /** 服务停止时使用，不阻塞主线程。 */
    fun releaseVirtualDisplaysAsync() {
        scope.launch { releaseVirtualDisplays() }
    }

    private suspend fun ensureService(
        timeoutMs: Long = BIND_TIMEOUT_MS
    ): IShellService? = bindMutex.withLock {
        val current = service
        if (current != null && current.asBinder().isBinderAlive) return@withLock current
        service = null

        val latch = CountDownLatch(1)
        var bound: IShellService? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                bound = binder?.let { IShellService.Stub.asInterface(it) }
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }

            override fun onBindingDied(name: ComponentName?) {
                service = null
                _state.value = GatewayState.NotRunning
            }
        }
        activeConnection = connection
        try {
            Shizuku.bindUserService(userServiceArgs, connection)
            val connected = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            val svc = bound
            if (!connected || svc == null) {
                runCatching { Shizuku.unbindUserService(userServiceArgs, connection, true) }
                activeConnection = null
                _state.value = GatewayState.NotRunning
                lastError = "UserService 绑定超时（${timeoutMs / 1000}s 内未回调）"
                return@withLock null
            }
            service = svc
            lastError = null
            _state.value = GatewayState.Ready(safeVersion())
            svc
        } catch (t: Throwable) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, connection, true) }
            activeConnection = null
            val original = "${t.javaClass.simpleName}: ${t.message}"
            lastError = "绑定 UserService 失败（原始错误: $original）"
            _state.value = when {
                t is SecurityException -> GatewayState.PermissionDenied
                !isShizukuInstalled(context) -> GatewayState.NotInstalled
                else -> GatewayState.NotRunning
            }
            null
        }
    }

    private fun safeVersion(): Int = runCatching { Shizuku.getVersion() }.getOrDefault(-1)

    private fun describingState(): String = when (_state.value) {
        GatewayState.NotInstalled -> "没有找到 Shizuku 或 Sui 的安装包"
        GatewayState.NotRunning -> "连不上 Shizuku 服务（可能没启动，或无线调试已断开）"
        GatewayState.PermissionDenied -> "Shizuku 拒绝了本应用，需要到 Shizuku 应用里允许本应用"
        is GatewayState.Ready -> "Shizuku 通道连接失败（UserService 未能绑定），可尝试重新打开本应用"
    }

    private fun describingFailure(): String = buildString {
        append(describingState())
        lastError?.takeIf { it.isNotBlank() }?.let { append("；").append(it) }
    }

    companion object {
        const val PERMISSION_REQUEST_CODE = 1001
        private const val BIND_TIMEOUT_MS = 10_000L
        private const val PROBE_TIMEOUT_MS = 3_000L
        const val DEFAULT_EXEC_TIMEOUT_MS = 30_000L
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val SUI_PACKAGE = "rikka.sui"

        private fun isShizukuInstalled(context: Context): Boolean {
            val pm = context.packageManager
            return runCatching { pm.getPackageInfo(SHIZUKU_PACKAGE, 0); true }
                .getOrElse {
                    runCatching { pm.getPackageInfo(SUI_PACKAGE, 0); true }.getOrDefault(false)
                }
        }
    }
}
