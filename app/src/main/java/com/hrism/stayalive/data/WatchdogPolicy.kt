package com.hrism.stayalive.data

/**
 * 看门狗中不依赖 Android 的规则，便于 JVM 单测覆盖间隔、唤醒锁和自动拉起语义。
 * 外部 shell 守护自身每 2 秒写心跳，与应用轮询间隔无关；心跳过期阈值必须明显大于
 * 这个 2 秒节拍，避免较长轮询间隔被误判成守护失联。
 */
object WatchdogPolicy {

    const val MISSES_BEFORE_LAUNCH = 2
    const val GUARD_HEARTBEAT_INTERVAL_MS = 2_000L
    private const val MIN_WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 1000L
    private const val WAKE_LOCK_SLACK_MS = 30_000L

    fun pollIntervalMillis(intervalSeconds: Int): Long =
        SettingsStore.clampPollInterval(intervalSeconds) * 1000L

    /** 深度守护需要在等待下一轮期间继续持有唤醒锁，超时略长于当前轮询间隔。 */
    fun wakeLockTimeoutMillis(intervalSeconds: Int): Long =
        maxOf(MIN_WAKE_LOCK_TIMEOUT_MS, pollIntervalMillis(intervalSeconds) + WAKE_LOCK_SLACK_MS)

    /**
     * 关闭自动拉起时完全不累计缺失次数；重新开启后从新一轮开始重新观察，
     * 不会因为旧计数而在下一轮立刻拉起。
     */
    fun shouldCountMiss(autoRelaunch: Boolean, running: Boolean): Boolean =
        autoRelaunch && !running

    fun shouldLaunch(autoRelaunch: Boolean, running: Boolean, misses: Int): Boolean =
        autoRelaunch && !running && misses >= MISSES_BEFORE_LAUNCH

    fun isGuardHeartbeatFresh(lastModifiedMillis: Long, nowMillis: Long): Boolean {
        val age = nowMillis - lastModifiedMillis
        return age in 0..GuardFiles.HEARTBEAT_STALE_MS
    }
}
