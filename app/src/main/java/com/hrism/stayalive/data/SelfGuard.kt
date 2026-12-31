package com.hrism.stayalive.data

import android.content.Context
import com.hrism.stayalive.MainActivity
import com.hrism.stayalive.shell.GatewayState
import com.hrism.stayalive.shell.ShizukuShellGateway
import com.hrism.stayalive.shell.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class SelfGuardResult(
    val ok: Boolean,
    val message: String,
    val detail: String = "",
)

/**
 * 守护文件放在应用自己的外部私有目录：本应用即使 Shizuku 断开也能删除 enable 标志，
 * 让外部 shell 守护在下一轮自行退出；shell 进程也能读取脚本和 enable 标志。
 */
object GuardFiles {
    private const val SCRIPT = "stayalive_guard.sh"
    private const val ENABLE = "stayalive_guard.enable"
    private const val HEARTBEAT = "stayalive_guard.heartbeat"
    private const val SIGNATURE = "stayalive_guard.signature"
    private const val DONE = "stayalive_cleanup.done"
    private const val PID = "stayalive_guard.pid"

    private fun file(context: Context, name: String): File? =
        context.getExternalFilesDir(null)?.let { File(it, name) }

    fun script(context: Context): File? = file(context, SCRIPT)
    fun enable(context: Context): File? = file(context, ENABLE)
    fun heartbeat(context: Context): File? = file(context, HEARTBEAT)
    fun signature(context: Context): File? = file(context, SIGNATURE)
    fun done(context: Context): File? = file(context, DONE)
    fun pid(context: Context): File? = file(context, PID)

    fun requestStop(context: Context) {
        runCatching { enable(context)?.delete() }
        runCatching { signature(context)?.delete() }
        runCatching { heartbeat(context)?.delete() }
    }

    fun hasCleanupMarker(context: Context): Boolean =
        runCatching { done(context)?.exists() == true }.getOrDefault(false)

    fun deleteCleanupMarker(context: Context) {
        runCatching { done(context)?.delete() }
    }

    /** 临时模式进程被杀后，外部守护已恢复原系统设置；下次打开清掉陈旧记录。 */
    fun consumeCleanupMarker(context: Context, store: KeepAliveStore) {
        if (!hasCleanupMarker(context)) return
        store.clear()
        deleteCleanupMarker(context)
        requestStop(context)
    }

    fun isFreshHeartbeat(context: Context, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val file = heartbeat(context) ?: return false
        return file.exists() &&
            WatchdogPolicy.isGuardHeartbeatFresh(file.lastModified(), nowMillis)
    }

    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    const val HEARTBEAT_STALE_MS = 30_000L
}

/**
 * 纯函数：生成外部守护脚本，便于 JVM 单测验证两种模式的清理与拉回逻辑。
 */
object SelfGuardScriptBuilder {

    fun cleanupCommands(records: List<KeepAliveRecord>): String = buildString {
        for (record in records) {
            val pkg = record.packageName
            append("  cmd appops set ").append(pkg)
                .append(" RUN_ANY_IN_BACKGROUND ")
                .append(KeepAliveParsers.normalizeAppOpMode(record.originalAppOp))
                .append(" >/dev/null 2>&1\n")
            if (!record.wasWhitelisted) {
                append("  dumpsys deviceidle whitelist -").append(pkg)
                    .append(" >/dev/null 2>&1\n")
            }
            if (record.originalStandbyBucket > 0) {
                append("  cmd activity set-standby-bucket ").append(pkg).append(' ')
                    .append(KeepAliveParsers.standbyBucketArgument(record.originalStandbyBucket))
                    .append(" >/dev/null 2>&1\n")
            }
        }
    }

    fun signature(mode: KeepAliveMode, records: List<KeepAliveRecord>): String = buildString {
        append(mode.storageName)
        for (record in records) {
            append('|').append(record.packageName)
                .append(':').append(record.originalAppOp)
                .append(':').append(record.wasWhitelisted)
                .append(':').append(record.originalStandbyBucket)
                .append(':').append(record.active)
                .append(':').append(record.restorePending)
                .append(':').append(record.isSelf)
        }
    }

    fun build(
        mode: KeepAliveMode,
        records: List<KeepAliveRecord>,
        selfPackage: String,
        activityName: String,
        enablePath: String,
        heartbeatPath: String,
        scriptPidPath: String,
        donePath: String,
    ): String {
        val q = GuardFiles::shellQuote
        val cleanup = cleanupCommands(records)
        return buildString {
            append("#!/system/bin/sh\n")
            append("ENABLE=").append(q(enablePath)).append('\n')
            append("HEARTBEAT=").append(q(heartbeatPath)).append('\n')
            append("PIDFILE=").append(q(scriptPidPath)).append('\n')
            append("DONE=").append(q(donePath)).append('\n')
            append("SELF_PKG=").append(q(selfPackage)).append('\n')
            append("ACTIVITY=").append(q(activityName)).append('\n')
            append("echo \$\$ > \"\$PIDFILE\"\n")
            append("while [ -f \"\$ENABLE\" ]; do\n")
            append("  date +%s > \"\$HEARTBEAT\" 2>/dev/null || touch \"\$HEARTBEAT\" 2>/dev/null\n")
            append("  if ! pidof \"\$SELF_PKG\" >/dev/null 2>&1; then\n")
            if (mode == KeepAliveMode.PERSISTENT) {
                append("    am start -n \"\$ACTIVITY\" >/dev/null 2>&1\n")
                append("    sleep 4\n")
            } else {
                if (cleanup.isNotEmpty()) append(cleanup)
                append("    printf 'done\\n' > \"\$DONE\" 2>/dev/null\n")
                append("    rm -f \"\$ENABLE\" \"\$PIDFILE\"\n")
                append("    exit 0\n")
            }
            append("  fi\n")
            append("  sleep 2\n")
            append("done\n")
            append("rm -f \"\$PIDFILE\"\n")
        }
    }
}

/**
 * 通过 Shizuku shell 启动的外部守护：
 * - 常驻：本应用进程消失后重新 am start 自己；失败下一轮继续重试。
 * - 临时：本应用进程消失后按记录恢复 appops/Doze/standby，写清理标记后退出。
 *
 * 守护脚本以 enable 标志文件为生命线。删除标志即使 Shizuku 断开也会令脚本自行退出。
 */
class SelfGuard(
    private val context: Context,
    private val gateway: ShizukuShellGateway,
    private val store: KeepAliveStore,
    private val settings: SettingsStore,
) {

    suspend fun sync(): SelfGuardResult = withContext(Dispatchers.IO) {
        val targets = store.activeTargets()
        if (targets.isEmpty()) return@withContext stop()
        if (gateway.state.value !is GatewayState.Ready) {
            return@withContext SelfGuardResult(false, "Shizuku 未连接，无法启动自身守护。")
        }

        val enableFile = GuardFiles.enable(context)
            ?: return@withContext SelfGuardResult(false, "外部私有目录不可用，无法启动自身守护。")
        val heartbeatFile = GuardFiles.heartbeat(context)
            ?: return@withContext SelfGuardResult(false, "外部私有目录不可用，无法启动自身守护。")
        val signatureFile = GuardFiles.signature(context)
            ?: return@withContext SelfGuardResult(false, "外部私有目录不可用，无法启动自身守护。")
        val scriptFile = GuardFiles.script(context)
            ?: return@withContext SelfGuardResult(false, "外部私有目录不可用，无法启动自身守护。")
        val pidFile = GuardFiles.pid(context)
            ?: return@withContext SelfGuardResult(false, "外部私有目录不可用，无法启动自身守护。")
        val doneFile = GuardFiles.done(context)
            ?: return@withContext SelfGuardResult(false, "外部私有目录不可用，无法启动自身守护。")

        val mode = settings.keepAliveMode
        val records = store.all()
        val signature = SelfGuardScriptBuilder.signature(mode, records)
        val sameScript = runCatching { signatureFile.readText() == signature }.getOrDefault(false)
        val fresh = GuardFiles.isFreshHeartbeat(context)
        if (enableFile.exists() && sameScript && fresh) {
            return@withContext SelfGuardResult(true, "自身守护运行中。")
        }

        runCatching { enableFile.delete() }
        stopOldProcess(pidFile)

        val script = SelfGuardScriptBuilder.build(
            mode = mode,
            records = records,
            selfPackage = context.packageName,
            activityName = "${context.packageName}/${MainActivity::class.java.name}",
            enablePath = enableFile.absolutePath,
            heartbeatPath = heartbeatFile.absolutePath,
            scriptPidPath = pidFile.absolutePath,
            donePath = doneFile.absolutePath,
        )
        runCatching { scriptFile.writeText(script) }
        runCatching { signatureFile.writeText(signature) }
        runCatching { heartbeatFile.delete() }
        runCatching { doneFile.delete() }
        runCatching { enableFile.writeText("1") }

        val command = "nohup sh " + GuardFiles.shellQuote(scriptFile.absolutePath) +
            " >/dev/null 2>&1 & sleep 1; " +
            "if [ -f " + GuardFiles.shellQuote(pidFile.absolutePath) + " ] && " +
            "kill -0 $(cat " + GuardFiles.shellQuote(pidFile.absolutePath) + ") 2>/dev/null; " +
            "then exit 0; else exit 1; fi"
        val result = runCatching {
            gateway.exec(command, START_TIMEOUT_MS)
        }.getOrNull()
        if (result == null || !result.ok) {
            runCatching { enableFile.delete() }
            runCatching { signatureFile.delete() }
            return@withContext SelfGuardResult(
                false,
                "无法启动自身守护。",
                guardFailure(command, result),
            )
        }
        SelfGuardResult(true, "自身守护已启动。")
    }

    suspend fun stop(): SelfGuardResult = withContext(Dispatchers.IO) {
        runCatching { GuardFiles.enable(context)?.delete() }
        runCatching { GuardFiles.signature(context)?.delete() }
        runCatching { GuardFiles.heartbeat(context)?.delete() }
        if (gateway.state.value is GatewayState.Ready) {
            stopOldProcess(GuardFiles.pid(context))
        }
        SelfGuardResult(true, "已请求停止自身守护。")
    }

    private suspend fun stopOldProcess(pidFile: File?) {
        if (gateway.state.value !is GatewayState.Ready) return
        val pid = runCatching {
            pidFile?.takeIf { it.exists() }?.readText()?.trim()
        }.getOrNull()?.toLongOrNull()
        val pidPath = pidFile?.absolutePath ?: return
        val command = if (pid != null) {
            "kill $pid 2>/dev/null; rm -f " + GuardFiles.shellQuote(pidPath)
        } else {
            "rm -f " + GuardFiles.shellQuote(pidPath)
        }
        runCatching { gateway.exec(command, STOP_TIMEOUT_MS) }
    }

    private fun guardFailure(command: String, result: ShellResult?): String {
        if (result == null) return "命令：$command\n\nShizuku 执行异常（没有返回结果）。"
        return buildString {
            append("命令：").append(command).append('\n')
            append("结果：").append(if (result.timedOut) "超时" else "失败")
                .append("（exit=").append(result.exitCode).append("）")
            if (result.stdout.isNotBlank()) append("\nstdout:\n").append(result.stdout.trim())
            if (result.stderr.isNotBlank()) append("\nstderr:\n").append(result.stderr.trim())
        }
    }

    private companion object {
        const val START_TIMEOUT_MS = 10_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
