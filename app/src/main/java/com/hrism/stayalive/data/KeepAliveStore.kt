package com.hrism.stayalive.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 开启常驻前的系统设置快照。active=false 且 restorePending=true 表示：
 * 守护已停止，但系统设置还没恢复完，需要重试。
 */
data class KeepAliveRecord(
    val packageName: String,
    val label: String,
    val originalAppOp: String,
    val wasWhitelisted: Boolean,
    val originalStandbyBucket: Int,
    val active: Boolean,
    val restorePending: Boolean,
    /** 自身保活记录（用于给「常驻」自己设置白名单等），不计入目标应用数量。 */
    val isSelf: Boolean = false,
)

enum class KeepAliveMode(val storageName: String) {
    TEMPORARY("temporary"),
    PERSISTENT("persistent");

    companion object {
        fun fromStorage(value: String?): KeepAliveMode =
            entries.firstOrNull { it.storageName == value } ?: TEMPORARY
    }
}

class KeepAliveStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<KeepAliveRecord> {
        val index = prefs.getStringSet(KEY_INDEX, emptySet()).orEmpty().toSet()
        return index.mapNotNull { readRecord(it) }.sortedBy { it.label }
    }

    @Synchronized
    fun get(packageName: String): KeepAliveRecord? = readRecord(packageName)

    @Synchronized
    fun put(record: KeepAliveRecord) {
        val index = prefs.getStringSet(KEY_INDEX, emptySet()).orEmpty().toMutableSet()
        index.add(record.packageName)
        prefs.edit()
            .putString(KEY_LABEL + record.packageName, record.label)
            .putString(KEY_APP_OP + record.packageName, record.originalAppOp)
            .putBoolean(KEY_WHITELISTED + record.packageName, record.wasWhitelisted)
            .putInt(KEY_BUCKET + record.packageName, record.originalStandbyBucket)
            .putBoolean(KEY_ACTIVE + record.packageName, record.active)
            .putBoolean(KEY_PENDING + record.packageName, record.restorePending)
            .putStringSet(KEY_INDEX, index)
            .commit()
    }

    @Synchronized
    fun remove(packageName: String) {
        val index = prefs.getStringSet(KEY_INDEX, emptySet()).orEmpty().toMutableSet()
        index.remove(packageName)
        prefs.edit()
            .remove(KEY_LABEL + packageName)
            .remove(KEY_APP_OP + packageName)
            .remove(KEY_WHITELISTED + packageName)
            .remove(KEY_BUCKET + packageName)
            .remove(KEY_ACTIVE + packageName)
            .remove(KEY_PENDING + packageName)
            .remove(KEY_SELF + packageName)
            .putStringSet(KEY_INDEX, index)
            .commit()
    }

    /** 临时模式被划掉后，外部守护会恢复系统设置并留下标记；重新打开 App 时清空陈旧记录。 */
    @Synchronized
    fun clear() {
        prefs.edit().clear().commit()
    }

    fun activeTargets(): List<KeepAliveRecord> =
        all().filter { !it.isSelf && it.active && !it.restorePending }

    fun activeSelf(): KeepAliveRecord? =
        getTargetSelf()?.takeIf { it.active && !it.restorePending }

    private fun getTargetSelf(): KeepAliveRecord? =
        all().firstOrNull { it.isSelf && it.packageName == selfPackageName }

    private var selfPackageName: String = ""

    fun setSelfPackageName(packageName: String) {
        selfPackageName = packageName
    }

    private fun readRecord(packageName: String): KeepAliveRecord? {
        if (!prefs.contains(KEY_ACTIVE + packageName)) return null
        return KeepAliveRecord(
            packageName = packageName,
            label = prefs.getString(KEY_LABEL + packageName, packageName) ?: packageName,
            originalAppOp = prefs.getString(KEY_APP_OP + packageName, "default") ?: "default",
            wasWhitelisted = prefs.getBoolean(KEY_WHITELISTED + packageName, false),
            originalStandbyBucket = prefs.getInt(KEY_BUCKET + packageName, -1),
            active = prefs.getBoolean(KEY_ACTIVE + packageName, false),
            restorePending = prefs.getBoolean(KEY_PENDING + packageName, false),
            isSelf = prefs.getBoolean(KEY_SELF + packageName, false),
        )
    }

    private companion object {
        const val PREFS = "stay_alive_keepalive"
        const val KEY_INDEX = "index"
        const val KEY_LABEL = "label."
        const val KEY_APP_OP = "appop."
        const val KEY_WHITELISTED = "whitelisted."
        const val KEY_BUCKET = "bucket."
        const val KEY_ACTIVE = "active."
        const val KEY_PENDING = "pending."
        const val KEY_SELF = "self."
    }
}

class PinnedStore(context: Context) {

    private val prefs = context.getSharedPreferences("stay_alive_home", Context.MODE_PRIVATE)

    fun load(): List<String> {
        val raw = prefs.getString(KEY_PINNED, "").orEmpty()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    fun save(packageNames: List<String>) {
        prefs.edit().putString(KEY_PINNED, packageNames.joinToString("\n")).apply()
    }

    private companion object {
        const val KEY_PINNED = "pinned"
    }
}

class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("stay_alive_settings", Context.MODE_PRIVATE)

    var openStoppedDirectly: Boolean
        get() = prefs.getBoolean(KEY_OPEN_STOPPED_DIRECTLY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_OPEN_STOPPED_DIRECTLY, value).apply()
        }

    var deepGuard: Boolean
        get() = prefs.getBoolean(KEY_DEEP_GUARD, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DEEP_GUARD, value).apply()
        }

    var keepAliveMode: KeepAliveMode
        get() = KeepAliveMode.fromStorage(prefs.getString(KEY_MODE, null))
        set(value) {
            prefs.edit().putString(KEY_MODE, value.storageName).apply()
        }

    private companion object {
        const val KEY_OPEN_STOPPED_DIRECTLY = "open_stopped_directly"
        const val KEY_DEEP_GUARD = "deep_guard"
        const val KEY_MODE = "keep_alive_mode"
    }
}

data class WatchdogSnapshot(
    val activeCount: Int = 0,
    val lastEvent: String? = null,
    val lastError: String? = null,
    val updatedAtMillis: Long = 0L,
    val mode: KeepAliveMode = KeepAliveMode.TEMPORARY,
    val selfActive: Boolean = false,
    val guardActive: Boolean = false,
)

class WatchdogStatus {
    private val _snapshot = MutableStateFlow(WatchdogSnapshot())
    val snapshot: StateFlow<WatchdogSnapshot> = _snapshot.asStateFlow()

    fun update(transform: (WatchdogSnapshot) -> WatchdogSnapshot) {
        _snapshot.update(transform)
    }
}
