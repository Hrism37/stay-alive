package com.hrism.stayalive.shell

/** 统一特权通道状态；界面只依赖它，不直接碰 Shizuku。 */
sealed interface GatewayState {
    data object NotInstalled : GatewayState
    data object NotRunning : GatewayState
    data object PermissionDenied : GatewayState
    /**
     * 通道已可用。注意：**不再代表 pingBinder 成功**。
     * 部分 Android 17 设备上 pingBinder()/getVersion() 会误报不可用，但只要
     * UserService 能绑定并返回结果，就说明通道真的通。version 只做展示。
     */
    data class Ready(val version: Int = -1) : GatewayState
}

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean
) {
    val ok: Boolean get() = exitCode == 0 && !timedOut
}

data class VirtualDisplayResult(
    val ok: Boolean,
    val displayId: Int = -1,
    val message: String = "",
)
