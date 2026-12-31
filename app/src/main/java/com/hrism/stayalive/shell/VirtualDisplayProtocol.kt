package com.hrism.stayalive.shell

/**
 * ShellService 与主应用之间传递实验性 VirtualDisplay 结果的键和纯判断。
 * 这些判断不依赖 Android，便于单测覆盖 am start 的失败识别。
 */
object VirtualDisplayProtocol {
    const val KEY_OK = "ok"
    const val KEY_DISPLAY_ID = "displayId"
    const val KEY_MESSAGE = "message"
    const val KEY_EXIT_CODE = "exitCode"
    const val KEY_STDOUT = "stdout"
    const val KEY_STDERR = "stderr"
    const val KEY_TIMED_OUT = "timedOut"

    /** shell 身份调用隐藏 display 服务时使用的包名，必须和调用 uid 匹配。 */
    const val SHELL_PACKAGE = "com.android.shell"

    private val ERROR_PATTERN = Regex(
        "(?im)^\\s*(?:Error:|Exception\\b|java\\.lang\\.[A-Za-z]|SecurityException\\b|Permission Denial\\b)"
    )

    /**
     * am start 有时退出码为 0 但仍打印 Error/Exception；只要识别到就视为启动失败，
     * 这样虚拟屏路径可以安全回退到普通拉起。
     */
    fun isLaunchAccepted(
        exitCode: Int,
        timedOut: Boolean,
        stdout: String,
        stderr: String,
    ): Boolean {
        if (timedOut || exitCode != 0) return false
        val combined = stdout + "\n" + stderr
        return !ERROR_PATTERN.containsMatchIn(combined)
    }
}
