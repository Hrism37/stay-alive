package com.hrism.stayalive.data

/**
 * 解析 ps 输出，收集当前存在用户态进程的 UID 集合。
 * 先用 `ps -A -o UID,NAME`（toybox 输出数字 UID），老设备不识别 -o 时退回 `ps -A`（USER 列是 u0_a123）。
 */
object ProcessParser {

    const val UID_PS_COMMAND = "ps -A -o UID,NAME 2>/dev/null || ps -A"

    private val UID_NAME_TOKEN = Regex("^u(\\d+)_a(\\d+)$")

    fun parseUids(output: String): Set<Int> {
        val result = mutableSetOf<Int>()
        for (rawLine in output.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val token = line.split(WHITESPACE, limit = 2).first()
            parseUidToken(token)?.let { result.add(it) }
        }
        return result
    }

    internal fun parseUidToken(token: String): Int? {
        token.toIntOrNull()?.let { return it }
        val match = UID_NAME_TOKEN.matchEntire(token) ?: return null
        val userId = match.groupValues[1].toIntOrNull() ?: return null
        val appId = match.groupValues[2].toIntOrNull() ?: return null
        return userId * 100_000 + 10_000 + appId
    }

    private val WHITESPACE = Regex("\\s+")
}
