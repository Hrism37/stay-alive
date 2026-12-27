package com.hrism.stayalive

import android.app.Application
import com.hrism.stayalive.data.KeepAliveStore
import com.hrism.stayalive.data.PinnedStore
import com.hrism.stayalive.data.GuardFiles
import com.hrism.stayalive.data.SettingsStore
import com.hrism.stayalive.data.WatchdogStatus
import com.hrism.stayalive.shell.ShizukuShellGateway
import rikka.shizuku.Shizuku

class StayAliveApp : Application() {

    lateinit var gateway: ShizukuShellGateway
        private set
    lateinit var keepAliveStore: KeepAliveStore
        private set
    lateinit var pinnedStore: PinnedStore
        private set
    lateinit var settingsStore: SettingsStore
        private set
    val watchdogStatus = WatchdogStatus()

    override fun onCreate() {
        super.onCreate()
        gateway = ShizukuShellGateway(this)
        keepAliveStore = KeepAliveStore(this)
        pinnedStore = PinnedStore(this)
        settingsStore = SettingsStore(this)
        keepAliveStore.setSelfPackageName(packageName)
        // 临时模式下进程被系统杀掉后，外部守护已恢复系统设置并留下标记；下次进程启动时清掉陈旧记录。
        runCatching { GuardFiles.consumeCleanupMarker(this, keepAliveStore) }

        // Shizuku 在未运行时 addRequestPermissionResultListener 可能抛异常，授权请求的结果仍由 onResume 兜底。
        runCatching {
            Shizuku.addRequestPermissionResultListener { requestCode, _ ->
                if (requestCode == ShizukuShellGateway.PERMISSION_REQUEST_CODE) {
                    gateway.refreshAsync()
                }
            }
        }
    }
}
