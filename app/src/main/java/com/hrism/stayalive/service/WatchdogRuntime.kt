package com.hrism.stayalive.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.hrism.stayalive.StayAliveApp

object WatchdogRuntime {

    fun start(context: Context): Result<Unit> = runCatching {
        val appContext = context.applicationContext
        ContextCompat.startForegroundService(
            appContext,
            Intent(appContext, KeepAliveService::class.java),
        )
    }

    fun stop(context: Context) {
        val appContext = context.applicationContext
        appContext.stopService(Intent(appContext, KeepAliveService::class.java))
    }

    /**
     * 只要还有保活记录（活跃、自身保护、或待恢复），就确保前台守护运行，
     * 让它完成自身守护同步与清理；记录全部清空后才直接停止服务。
     * 不能在最后一个目标刚取消时就 stopService，否则会绕过自身保护/外部守护的收尾。
     */
    fun sync(context: Context): Result<Unit> {
        val appContext = context.applicationContext
        val app = appContext as? StayAliveApp ?: return Result.failure(
            IllegalStateException("无法取得应用状态"),
        )
        val hasActive = app.keepAliveStore.all().isNotEmpty()
        return if (hasActive) start(appContext) else {
            stop(appContext)
            Result.success(Unit)
        }
    }
}
