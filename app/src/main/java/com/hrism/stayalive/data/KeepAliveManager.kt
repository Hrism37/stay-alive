package com.hrism.stayalive.data

import android.content.Context
import com.hrism.stayalive.shell.GatewayState
import com.hrism.stayalive.shell.ShizukuShellGateway
import com.hrism.stayalive.shell.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class KeepAliveResult(
    val ok: Boolean,
    val message: String,
    val detail: String = "",
)

private data class RestoreOutcome(
    val ok: Boolean,
    val detail: String = "",
)

/**
 * 系统级保活：进入前记录 appops / Doze 白名单 / standby bucket 的原值，开启时逐项修改，
 * 取消或失败时逐项恢复。看门狗只负责重新拉起，不直接改这些系统设置。
 */
class KeepAliveManager(
    private val gateway: ShizukuShellGateway,
    private val store: KeepAliveStore,
    private val context: Context,
) {

    suspend fun enable(
        packageName: String,
        label: String,
        launchComponent: String,
        isSelf: Boolean = false,
    ): KeepAliveResult = withContext(Dispatchers.IO) {
        if (gateway.state.value !is GatewayState.Ready) {
            return@withContext KeepAliveResult(false, "Shizuku 未连接，无法开启常驻。")
        }

        val existing = store.get(packageName)
        if (existing != null) {
            if (existing.active && !existing.restorePending) {
                return@withContext KeepAliveResult(true, "「$label」已在常驻中。")
            }
            val restored = restoreRecord(existing)
            if (!restored.ok) {
                return@withContext KeepAliveResult(
                    false,
                    "上次的保活设置还没有恢复，暂时不能重新开启。",
                    restored.detail,
                )
            }
            store.remove(packageName)
        }

        val appOpReadCommand = "cmd appops get $packageName RUN_ANY_IN_BACKGROUND"
        val appOpRead = shell(appOpReadCommand)
        if (!appOpRead.ok) {
            return@withContext KeepAliveResult(
                false,
                "读取后台运行权限失败，未做任何修改。",
                formatFailure(appOpReadCommand, appOpRead),
            )
        }
        val originalAppOp = KeepAliveParsers.normalizeAppOpMode(
            KeepAliveParsers.parseAppOp(appOpRead.stdout),
        )

        val whitelistRead = shell("dumpsys deviceidle whitelist")
        if (!whitelistRead.ok) {
            return@withContext KeepAliveResult(
                false,
                "读取 Doze 白名单失败，未做任何修改。",
                formatFailure("dumpsys deviceidle whitelist", whitelistRead),
            )
        }
        val alreadyWhitelisted = KeepAliveParsers.isWhitelisted(whitelistRead.stdout, packageName)

        val bucketRead = shell("cmd activity get-standby-bucket $packageName")
        val originalBucket = if (bucketRead.ok) {
            KeepAliveParsers.parseStandbyBucket(bucketRead.stdout)
        } else {
            null
        }
        // 只在系统临时把应用降到 working set 及以下时把它拉回 active；active / exempted 不碰。
        val guardedBucket = originalBucket?.takeIf { KeepAliveParsers.shouldGuardBucket(it) }

        val record = KeepAliveRecord(
            packageName = packageName,
            label = label,
            originalAppOp = originalAppOp,
            wasWhitelisted = alreadyWhitelisted,
            originalStandbyBucket = guardedBucket ?: -1,
            active = true,
            restorePending = false,
            isSelf = isSelf,
        )
        store.put(record)

        val commands = buildList {
            add("cmd appops set $packageName RUN_ANY_IN_BACKGROUND allow")
            if (!alreadyWhitelisted) add("dumpsys deviceidle whitelist +$packageName")
            if (guardedBucket != null) add("cmd activity set-standby-bucket $packageName active")
        }

        val failures = StringBuilder()
        for (command in commands) {
            val result = shell(command)
            if (!result.ok) {
                failures.append(formatFailure(command, result)).append('\n')
                break
            }
        }

        if (failures.isNotEmpty()) {
            return@withContext rollbackAfterFailure(
                record = record,
                label = label,
                detail = failures.toString(),
                headline = "开启「$label」失败",
            )
        }

        val verifyErrors = verifyEnabled(packageName, guardedBucket != null)
        if (verifyErrors.isNotEmpty()) {
            return@withContext rollbackAfterFailure(
                record = record,
                label = label,
                detail = verifyErrors.joinToString("\n\n"),
                headline = "开启「$label」后校验失败",
            )
        }

        KeepAliveResult(true, "「$label」已开启常驻。")
    }

    suspend fun disable(packageName: String): KeepAliveResult = withContext(Dispatchers.IO) {
        val record = store.get(packageName)
            ?: return@withContext KeepAliveResult(true, "已取消常驻。")
        if (gateway.state.value !is GatewayState.Ready) {
            return@withContext KeepAliveResult(
                false,
                "Shizuku 未连接，无法恢复「${record.label}」的系统设置；常驻保持不变。",
            )
        }
        val restored = restoreRecord(record)
        if (restored.ok) {
            store.remove(packageName)
            return@withContext KeepAliveResult(
                true,
                "已取消「${record.label}」的常驻，系统设置已恢复。",
            )
        }
        store.put(record.copy(active = false, restorePending = true))
        KeepAliveResult(
            false,
            "已停止「${record.label}」的守护，但系统设置恢复未完成，原始值已保留。",
            restored.detail,
        )
    }

    /**
     * 只要有目标应用处于保活状态，就给「常驻」自己设置同样的系统级保护。
     * 自身保护失败不回滚目标应用；看门狗会继续重试并在通知/设置中暴露错误。
     */
    suspend fun ensureSelfKeepAlive(): KeepAliveResult = withContext(Dispatchers.IO) {
        if (store.activeTargets().isEmpty()) {
            return@withContext KeepAliveResult(true, "没有需要保活的应用，不需要保护自身。")
        }
        val selfPackage = context.packageName
        val existing = store.get(selfPackage)
        if (existing != null && existing.active && !existing.restorePending) {
            return@withContext KeepAliveResult(true, "自身保护已开启。")
        }
        enable(
            packageName = selfPackage,
            label = SELF_LABEL,
            launchComponent = "",
            isSelf = true,
        )
    }

    suspend fun stopSelfKeepAlive(): KeepAliveResult = withContext(Dispatchers.IO) {
        val selfPackage = context.packageName
        val record = store.get(selfPackage)
            ?: return@withContext KeepAliveResult(true, "自身保护已停止。")
        if (gateway.state.value !is GatewayState.Ready) {
            markInactive(selfPackage)
            return@withContext KeepAliveResult(
                false,
                "Shizuku 未连接，已停止自身守护，系统设置标记为待恢复。",
            )
        }
        val restored = restoreRecord(record)
        if (restored.ok) {
            store.remove(selfPackage)
            return@withContext KeepAliveResult(true, "自身保护已停止，系统设置已恢复。")
        }
        store.put(record.copy(active = false, restorePending = true))
        KeepAliveResult(
            false,
            "自身保护已停止，但系统设置恢复未完成，原始值已保留。",
            restored.detail,
        )
    }

    /**
     * 停止所有目标与自身：用于通知「停止保活」和临时模式被划掉。
     * 即使 Shizuku 断开，也会先把 active 标记为待恢复并停止守护，避免继续自动拉起。
     */
    suspend fun stopAll(): KeepAliveResult = withContext(Dispatchers.IO) {
        val records = store.all().sortedBy { it.isSelf }
        if (records.isEmpty()) {
            return@withContext KeepAliveResult(true, "没有需要停止的保活。")
        }
        if (gateway.state.value !is GatewayState.Ready) {
            records.forEach { markInactive(it.packageName) }
            return@withContext KeepAliveResult(
                false,
                "Shizuku 未连接，已停止全部守护并标记系统设置待恢复。",
            )
        }

        val failures = mutableListOf<Pair<String, KeepAliveResult>>()
        for (record in records) {
            if (!record.active && !record.restorePending) continue
            val result = if (record.active) {
                disable(record.packageName)
            } else {
                retryPending(record.packageName)
            }
            if (!result.ok) failures += record.label to result
        }
        // 如果执行过程中 Shizuku 断开，disable() 会直接返回且保持 active；这里兜底。
        store.all().filter { it.active }.forEach { markInactive(it.packageName) }

        if (failures.isEmpty()) {
            KeepAliveResult(true, "已停止全部保活，系统设置已恢复。")
        } else {
            KeepAliveResult(
                false,
                "已停止全部守护，但有 ${failures.size} 项系统设置尚未恢复。",
                failures.joinToString("\n\n") { (label, result) ->
                    "「$label」${result.message}" +
                        if (result.detail.isNotBlank()) "\n${result.detail.trim()}" else ""
                },
            )
        }
    }

    /**
     * 长按移除时如果 Shizuku 不可用：立即停止守护，但把设置恢复留到 Shizuku 重新连接后。
     */
    fun markInactive(packageName: String): KeepAliveRecord? {
        val record = store.get(packageName) ?: return null
        if (!record.active && !record.restorePending) return null
        val updated = record.copy(active = false, restorePending = true)
        store.put(updated)
        return updated
    }

    suspend fun retryPending(packageName: String): KeepAliveResult = withContext(Dispatchers.IO) {
        val record = store.get(packageName)
            ?: return@withContext KeepAliveResult(true, "没有需要恢复的记录。")
        if (!isPackageInstalled(packageName)) {
            store.remove(packageName)
            return@withContext KeepAliveResult(
                true,
                "应用已卸载，已删除「${record.label}」的保活记录。",
            )
        }
        if (gateway.state.value !is GatewayState.Ready) {
            return@withContext KeepAliveResult(
                false,
                "Shizuku 未连接，暂时无法恢复「${record.label}」的系统设置。",
            )
        }
        val restored = restoreRecord(record)
        if (restored.ok) {
            store.remove(packageName)
            return@withContext KeepAliveResult(
                true,
                "已恢复「${record.label}」的原始系统设置。",
            )
        }
        store.put(record.copy(active = false, restorePending = true))
        KeepAliveResult(
            false,
            "「${record.label}」的系统设置恢复失败，原始值已保留。",
            restored.detail,
        )
    }

    private suspend fun rollbackAfterFailure(
        record: KeepAliveRecord,
        label: String,
        detail: String,
        headline: String,
    ): KeepAliveResult {
        val restored = restoreRecord(record)
        if (restored.ok) {
            store.remove(record.packageName)
            return KeepAliveResult(
                false,
                "$headline，已恢复原来的系统设置。",
                detail.trim(),
            )
        }
        store.put(record.copy(active = false, restorePending = true))
        return KeepAliveResult(
            false,
            "$headline，且回滚未完成；原始值已保留，可在设置中重试恢复。",
            listOf(detail.trim(), restored.detail).filter { it.isNotBlank() }
                .joinToString("\n\n"),
        )
    }

    private suspend fun verifyEnabled(packageName: String, shouldVerifyBucket: Boolean): List<String> {
        val errors = mutableListOf<String>()

        val appOpCommand = "cmd appops get $packageName RUN_ANY_IN_BACKGROUND"
        val appOp = shell(appOpCommand)
        if (!appOp.ok) {
            errors += formatFailure(appOpCommand, appOp)
        } else {
            val actual = KeepAliveParsers.normalizeAppOpMode(
                KeepAliveParsers.parseAppOp(appOp.stdout),
            )
            if (actual != "allow") {
                errors += "appops 校验失败：期望 allow，实际 $actual\n\n${formatOutput(appOp)}"
            }
        }

        val whitelist = shell("dumpsys deviceidle whitelist")
        if (!whitelist.ok) {
            errors += formatFailure("dumpsys deviceidle whitelist", whitelist)
        } else if (!KeepAliveParsers.isWhitelisted(whitelist.stdout, packageName)) {
            errors += "Doze 白名单校验失败：输出里仍没有 $packageName\n\n${formatOutput(whitelist)}"
        }

        if (shouldVerifyBucket) {
            val bucketCommand = "cmd activity get-standby-bucket $packageName"
            val bucket = shell(bucketCommand)
            if (!bucket.ok) {
                errors += formatFailure(bucketCommand, bucket)
            } else if (KeepAliveParsers.parseStandbyBucket(bucket.stdout) != 10) {
                errors += "standby bucket 校验失败：期望 10 (active)，实际为 " +
                    "${bucket.stdout.trim().ifEmpty { "空" }}\n\n${formatOutput(bucket)}"
            }
        }

        return errors
    }

    private suspend fun restoreRecord(record: KeepAliveRecord): RestoreOutcome {
        if (!isPackageInstalled(record.packageName)) {
            return RestoreOutcome(ok = true)
        }

        val failures = StringBuilder()
        val packageName = record.packageName
        val expectedAppOp = KeepAliveParsers.normalizeAppOpMode(record.originalAppOp)
        val appOpSetCommand =
            "cmd appops set $packageName RUN_ANY_IN_BACKGROUND $expectedAppOp"
        val appOpSet = shell(appOpSetCommand)
        if (!appOpSet.ok) {
            failures.append(formatFailure(appOpSetCommand, appOpSet)).append('\n')
        }

        val appOpGetCommand = "cmd appops get $packageName RUN_ANY_IN_BACKGROUND"
        val appOpGet = shell(appOpGetCommand)
        if (!appOpGet.ok) {
            failures.append(formatFailure(appOpGetCommand, appOpGet)).append('\n')
        } else {
            val actual = KeepAliveParsers.normalizeAppOpMode(
                KeepAliveParsers.parseAppOp(appOpGet.stdout),
            )
            if (actual != expectedAppOp) {
                failures.append(
                    "appops 恢复校验失败：期望 $expectedAppOp，实际 $actual\n\n" +
                        formatOutput(appOpGet),
                ).append('\n')
            }
        }

        if (!record.wasWhitelisted) {
            val removeCommand = "dumpsys deviceidle whitelist -$packageName"
            val remove = shell(removeCommand)
            if (!remove.ok) {
                failures.append(formatFailure(removeCommand, remove)).append('\n')
            }
            val whitelist = shell("dumpsys deviceidle whitelist")
            if (!whitelist.ok) {
                failures.append(
                    formatFailure("dumpsys deviceidle whitelist", whitelist),
                ).append('\n')
            } else if (KeepAliveParsers.isWhitelisted(whitelist.stdout, packageName)) {
                failures.append(
                    "Doze 白名单恢复校验失败：输出中仍包含 $packageName\n\n" +
                        formatOutput(whitelist),
                ).append('\n')
            }
        }

        if (record.originalStandbyBucket > 0) {
            val restoreCommand = "cmd activity set-standby-bucket $packageName " +
                KeepAliveParsers.standbyBucketArgument(record.originalStandbyBucket)
            val restore = shell(restoreCommand)
            if (!restore.ok) {
                failures.append(formatFailure(restoreCommand, restore)).append('\n')
            }
            val bucketReadCommand = "cmd activity get-standby-bucket $packageName"
            val bucketRead = shell(bucketReadCommand)
            if (!bucketRead.ok) {
                failures.append(formatFailure(bucketReadCommand, bucketRead)).append('\n')
            } else {
                val actual = KeepAliveParsers.parseStandbyBucket(bucketRead.stdout)
                if (actual != record.originalStandbyBucket) {
                    failures.append(
                        "standby bucket 恢复校验失败：期望 ${record.originalStandbyBucket}，" +
                            "实际 ${actual ?: "无法解析"}\n\n${formatOutput(bucketRead)}",
                    ).append('\n')
                }
            }
        }

        return RestoreOutcome(ok = failures.isEmpty(), detail = failures.toString().trim())
    }

    private fun isPackageInstalled(packageName: String): Boolean =
        runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.isSuccess

    private suspend fun shell(command: String): ShellResult =
        runCatching { gateway.exec(command, COMMAND_TIMEOUT_MS) }.getOrElse { error ->
            ShellResult(-1, "", "执行异常 ${error.javaClass.simpleName}: ${error.message}", false)
        }

    private fun formatFailure(command: String, result: ShellResult): String = buildString {
        append("命令：").append(command).append('\n')
        append(if (result.timedOut) "结果：超时（exit=${result.exitCode}）" else "结果：失败（exit=${result.exitCode}）")
        if (result.stdout.isNotBlank()) {
            append("\nstdout:\n").append(clipOutput(result.stdout))
        }
        if (result.stderr.isNotBlank()) {
            append("\nstderr:\n").append(clipOutput(result.stderr))
        }
        if (result.stdout.isBlank() && result.stderr.isBlank()) {
            append("\n（stdout 和 stderr 均为空）")
        }
    }

    private fun formatOutput(result: ShellResult): String = buildString {
        append("stdout:\n").append(clipOutput(result.stdout.ifEmpty { "（空）" }))
        if (result.stderr.isNotBlank()) {
            append("\nstderr:\n").append(clipOutput(result.stderr))
        }
    }

    private fun clipOutput(text: String): String {
        if (text.length <= MAX_OUTPUT_CHARS) return text
        return text.take(MAX_OUTPUT_CHARS) +
            "\n…（输出过长，已截断；共 ${text.length} 字符）"
    }

    private companion object {
        const val COMMAND_TIMEOUT_MS = 15_000L
        const val MAX_OUTPUT_CHARS = 6_000
        const val SELF_LABEL = "常驻自身"
    }
}
