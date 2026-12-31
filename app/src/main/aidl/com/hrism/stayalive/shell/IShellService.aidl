package com.hrism.stayalive.shell;

import android.os.Bundle;

interface IShellService {
    /** Shizuku 保留事务号：解绑/进程退出时由 Shizuku 调用。 */
    void destroy() = 16777114;

    /** 以 shell 身份执行一条 /system/bin/sh -c 命令。 */
    Bundle exec(String command, int timeoutSeconds) = 1;

    /** 实验功能：为指定包创建一个隐藏 VirtualDisplay，返回 displayId。 */
    Bundle createVirtualDisplay(String packageName, String name, int width, int height, int dpi) = 2;

    /** 实验功能：在已创建的隐藏 VirtualDisplay 上启动目标 Activity。 */
    Bundle launchOnVirtualDisplay(String packageName, int displayId, String component, int timeoutSeconds) = 3;

    /** 实验功能：释放指定包的隐藏 VirtualDisplay。 */
    void releaseVirtualDisplay(String packageName) = 4;

    /** 实验功能：释放全部隐藏 VirtualDisplay。 */
    void releaseVirtualDisplays() = 5;
}
