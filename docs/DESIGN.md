# 设计

## 模块

| 模块 | 路径 | 职责 |
| --- | --- | --- |
| Shizuku 网关 | `app/src/main/java/com/hrism/stayalive/shell/` | 绑定 Shizuku 提供的 `UserService`，执行 shell，管理未安装/未运行/未授权/已连接状态 |
| 数据 | `app/src/main/java/com/hrism/stayalive/data/` | 应用列表、进程 UID 解析、保活记录/设置、保活命令与校验、外部守护脚本 |
| 守护服务 | `app/src/main/java/com/hrism/stayalive/service/KeepAliveService.kt` | 前台服务；按可配置间隔循环检测、拉起失败目标、常驻模式启用自身保护与外部守护、临时模式启用清理守护、通知 |
| 运行时 | `service/WatchdogRuntime.kt` | 启动/停止服务；有任意记录就保证服务会执行收尾 |
| 界面 | `ui/` | Compose Material 3：首页网格、应用库、设置、Shizuku 横幅、Snackbar 和错误对话框 |
| 入口 | `MainActivity.kt`、`service/QuickTileService.kt` | 单 Activity 界面与快捷设置磁贴 |

## 数据与状态

- `PinnedStore`：SharedPreferences `stay_alive_home`，每行一个包名，保持添加顺序（首页按添加顺序显示）。
- `KeepAliveStore`：SharedPreferences `stay_alive_keepalive`，每个包存 label、原始 appops、是否白名单、原始 standby bucket、active、restorePending、isSelf，另存索引集合。
  - `active=true` 且 `restorePending=false` 是“正在保活”。
  - 自身记录有 `isSelf=true`，不计入首页目标/通知数量，但参与外部守护清理。
  - `clear()` 只在临时模式外部守护留下 `stayalive_cleanup.done` 标记后、下次打开时调用。
- `SettingsStore`：`open_stopped_directly`、`deep_guard`、`keep_alive_mode`（默认 `TEMPORARY`）、`poll_interval_seconds`（2–300，默认 5）、`virtual_display_guard`（默认关闭）。
- `KeepAliveRecord` 新增 `autoRelaunch`（默认 true）：只控制持续未运行后是否自动拉起，不影响保活记录和系统级设置。
- `WatchdogStatus`：应用内 StateFlow 快照（activeCount、mode、selfActive、guardActive、lastEvent、lastError），用于设置页状态和事件展示。

## 进程检测

1. 通过 Shizuku 执行 `ps -A -o UID,NAME 2>/dev/null || ps -A`，解析所有 UID 到 `ProcessParser`。优先数字 UID，必要时把 `u0_a123` 转换成 `userId*100000+10000+appId`。
2. 读 `LauncherApp.uid` 与所有目标 UID；某个 UID 在进程集合中即“有进程”。应用库只列可启动应用，但 UID 可能对应多进程，任一进程存在即彩色。
3. 自身 UID 必须出现在进程集合中，否则视为数据异常，避免用空集合把所有应用显示为“未运行”。
4. 首页显示状态由 `UiState.runningPackages` 与 `keepAlivePackages` 决定；设置页与通知提示不能替代真实的进程集合。

## 开启/恢复到原值

`KeepAliveManager.enable(record)` 先读当前值：

- appops：`cmd appops get <pkg> RUN_ANY_IN_BACKGROUND`，允许模式为 allow/ignore/deny/default/foreground。
- Doze：`dumpsys deviceidle whitelist` 按包名精确匹配。
- standby：`cmd activity get-standby-bucket <pkg>`；仅当 bucket 为 20/30/40/45 时设为 active，否则不改。原值保存以便恢复。

写入后用同样命令读取校验。恢复时按记录：
- appops 设置回记录值；
- 原本不在白名单 → `dumpsys deviceidle whitelist -<pkg>`，原本已在白名单则保留；
- 原 bucket > 0 时按 `exempted/active/working_set/frequent/rare/restricted/never` 或数字恢复。

失败时保留 `restorePending=true`，前台服务下一轮或用户点“重试恢复”继续。`stopAll()` 优先逐个恢复目标与自身，Shizuku 不可用时把这些记录标为待恢复而非丢弃。

## 前台守护循环（默认 5 秒，可配置 2–300 秒）

1. 启动：`startForeground()` 显示通知（模式/数量/停止保活），获取可选 `PARTIAL_WAKE_LOCK`（仅 `deepGuard=true`）。
2. 读取 `activeTargets()`；为空 → `stopSelfAndGuard()`：先 `selfGuard.stop()`，再取消自身保活，更新快照后停止服务；若本服务持有虚拟屏，一并释放。
3. 否则：
   - 常驻模式：`manager.ensureSelfKeepAlive()` 给自身设置白名单等，`selfGuard.sync()` 启动/更新可拉回自身的外部守护；
   - 临时模式：先 `manager.stopSelfKeepAlive()` 清理切换模式前可能残留的自身保护，`selfGuard.sync()` 只启动清理守护，不给自身设置保护、不拉回自身；
   - 读取 UID 进程集合；
   - 对每个目标连续 2 次看不到则尝试拉起；`autoRelaunch=false` 的目标跳过本轮自动拉起；失败/退避：5s → 最大 60s，最多 5 级；
   - 通知和 `WatchdogStatus` 更新。
4. `onTaskRemoved()`：
   - 临时模式：`requestStopAll("临时模式：任务被划掉…")`；清理守护只恢复系统设置，不拉回自身；
   - 常驻模式且有目标：`am start` 自身 + `selfGuard.sync()`；无目标：只同步外部守护（随后循环会停止）。
5. 通知动作 `ACTION_STOP_ALL`：`requestStopAll("通知栏「停止保活」")`，先停外部守护，再恢复全部，最后停止服务。

`WatchdogRuntime.sync()` 只按“存储中是否还有任何记录”决定启动/停止：只要还有 self 记录、活跃记录或 restorePending，服务就有机会执行收尾；不能因为目标刚取消就直接 `stopService`。

## 实验性隐藏虚拟屏（默认关闭）

- 入口：`SettingsScreen` 的“实验性 / 虚拟屏前台（VirtualDisplay）”；设置全局开关，默认关闭。
- 自动拉起目标前，若开关打开且未处于退避期，`KeepAliveService.launchApp()` 先调用 `ShizukuShellGateway.createVirtualDisplay(packageName, name, 720, 1280, 320)`，再用 `launchOnVirtualDisplay()` 在隐藏屏上执行 `am start --display <id> --user 0 -n <component> -f 0x18000000`。
- `VirtualDisplayHost` 运行在 shell uid 的 UserService 里，每个包一个隐藏 VirtualDisplay；通过反射调用隐藏 `IDisplayManager.createVirtualDisplay(VirtualDisplayConfig, IVirtualDisplayCallback, IMediaProjection, String)`，显式传包名 `com.android.shell`，与调用 uid 匹配。使用 `ImageReader` 消费帧，避免帧缓冲阻塞；尝试多组 VirtualDisplay flags，失败则返回错误。
- 创建或启动失败时记录 5 分钟退避，释放该包虚拟屏并回退普通 `am start`；关闭开关、目标移除、全部停止或服务销毁时释放虚拟屏。
- AIDL `IShellService` 升为 version 2 并新增 `createVirtualDisplay`、`launchOnVirtualDisplay`、`releaseVirtualDisplay`、`releaseVirtualDisplays`；`ShizukuShellGateway` 同步升级 UserService version 与 Bundle 协议，`VirtualDisplayProtocol` 负责识别 `am start` 退出码为 0 但 stdout/stderr 含 Error/Permission Denial 的失败。
- 这条路径依赖 Android 14+ 的 `VirtualDisplayConfig` 与不同 ROM 的隐藏 API 策略，尚未真机验证；目标在隐藏屏上运行意味着它不出现在主屏，行为需以实测为准。
- 调研结论（2027-01-01）：隐藏 VirtualDisplay 思路有公开项目印证（[VirtualStage](https://github.com/Linoleic/VirtualStage) 的 Shizuku lite 模式支持虚拟屏 stage / 冷启动，[TriGuard-VScreen](https://github.com/mahirushinna/TriGuard-VScreen) 等也使用同一思路），但 VirtualStage 在无 root 的 lite 模式下明确不提供锁屏保活、防冻结、重拉守护，这些能力要求 Root + LSPosed 注入 `system_server`。因此本功能定位为实验性补充：它不是投屏/屏幕镜像，无 root 时没有系统层防冻结/锁屏保活保证，不能替代荣耀/华为的应用启动管理、电池优化与系统管家设置（参考 [Don't Kill My App](https://dontkillmyapp.com/huawei)），收益必须真机验证。

## 外部 shell 守护（Shizuku）

- 脚本位置：`Context.getExternalFilesDir(null)/stayalive_guard.sh`，同目录存 enable / heartbeat / signature / done / pid 文件。
- `SelfGuard.sync()` 在以下任一变化时重建脚本并重启守护：
  - 模式变化；
  - 任何记录（含自身）的字段变化，生成签名不同；
  - 心跳超过 30 秒不新鲜。
- 退出机制：删除 `stayalive_guard.enable` 后脚本最多再过 2 秒退出。应用即使 Shizuku 断开也能删 enable。`stop()` 删除 enable 并在 Shizuku 可用时杀掉旧 pid。
- 脚本每 2 秒：
  - 写心跳；
  - `pidof "$SELF_PKG"` 检查「常驻」进程；
  - **PERSISTENT**：进程消失 → `am start -n "$ACTIVITY"`，`sleep 4`；下一轮继续；
  - **TEMPORARY**：进程消失 → 对构建时记录的所有包恢复系统设置（appops / whitelist / standby），写 done 标记，删 enable / pid，退出。
- 临时模式清理后，本应用下次启动会看到 `stayalive_cleanup.done` 并 `KeepAliveStore.clear()` 后删除标记；避免旧记录误把已经是默认状态的应用重新当成“开启”。

### 并发与竞态

- `KeepAliveService` 在单一协程作用域内串行运行守护循环与停止任务；`KeepAliveStore` 读写使用 `@Synchronized`，快照通过 StateFlow 更新。
- `stopJob` 存在时阻止新的停止任务；循环退出后 `performStopAll` 才恢复，避免一边 loop 一边 stop。
- 临时模式外部清理守护与应用内 `onTaskRemoved` 都可能执行清理：两者都是幂等的“设置回原值”，不依赖顺序；清理后 enable 被删，另一路最多重复写入相同值。清理守护不拉回自身。
- 若模式在外部守护执行清理时被切换，`signature` 变化会让下一轮前台服务重启外部守护；极小窗口内仍可能按旧模式清理一次，这是当前实现的已知限制。

## 界面

- Material 3 动态配色（Android 12+），深/浅色；顶部栏 + 单 Activity Compose。
- 首页使用自适应网格：图标外圈绿色圆角框（选中/正在保活）；彩色/黑白用颜色矩阵 + alpha 就地区分；每项带语义描述（应用名、运行/未运行、保活中）和长按操作。
- 应用库、设置页都是 LazyColumn 列表；错误在对话框内可选中复制；Snackbar 用于短反馈。
- 触控目标 ≥ 48dp；字体放大和横竖屏依赖系统默认排版；未在小折叠屏做专门调整。

## 已知风险

- 非 root Shizuku 无法阻止用户在系统设置“强行停止”；强停会撤销 Shizuku 授权并使守护失效。
- 后台 Activity 启动限制、省电模式、ROM 自启动管理可能阻止 `am start`；请以设备实测为准。
- 外部脚本依赖应用外部私有目录路径可被 shell 读取；不同 ROM/存储挂载可能有差异；失败会显示原始命令。
- 当前没有真机执行结果；制造版本与 Shizuku 版本组合下需要通过 `docs/TESTING.md` 审核。
