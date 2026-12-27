package com.hrism.stayalive.data

/**
 * 纯函数解析，便于在 JVM 单元测试中验证；不依赖 Android。
 */
object KeepAliveParsers {

    private val APP_OP_MODES = setOf("allow", "ignore", "deny", "default", "foreground")
    private val GUARDED_BUCKETS = setOf(20, 30, 40, 45)

    fun normalizeAppOpMode(raw: String?): String {
        val mode = raw?.trim()?.lowercase().orEmpty()
        return if (mode in APP_OP_MODES) mode else "default"
    }

    /** 从 `cmd appops get <pkg> RUN_ANY_IN_BACKGROUND` 输出里取模式；没有该 op 时返回 null。 */
    fun parseAppOp(stdout: String): String? {
        for (rawLine in stdout.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("RUN_ANY_IN_BACKGROUND:")) continue
            val after = line.substringAfter(':').trim()
            val mode = after.substringBefore(';').substringBefore(' ').trim().lowercase()
            if (mode in APP_OP_MODES) return mode
        }
        return null
    }

    fun isWhitelisted(output: String, packageName: String): Boolean {
        return output.lineSequence().any { line ->
            val tokens = line.trim().split(',')
            tokens.any { it.trim() == packageName }
        }
    }

    fun parseStandbyBucket(stdout: String): Int? {
        val token = stdout.trim().split(WHITESPACE).firstOrNull() ?: return null
        return token.toIntOrNull()
    }

    /**
     * 只把系统临时降低的 bucket 提升到 active；active、exempted 或未知值不碰。
     * 恢复时使用进入前记录的原始值。
     */
    fun shouldGuardBucket(bucket: Int?): Boolean = bucket != null && bucket in GUARDED_BUCKETS

    fun standbyBucketArgument(bucket: Int): String = when (bucket) {
        5 -> "exempted"
        10 -> "active"
        20 -> "working_set"
        30 -> "frequent"
        40 -> "rare"
        45 -> "restricted"
        50 -> "never"
        else -> bucket.toString()
    }

    private val WHITESPACE = Regex("\\s+")
}
