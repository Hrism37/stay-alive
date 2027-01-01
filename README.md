# 常驻 · StayAlive

为荣耀平板 GT Pro 做的 Android 应用：用 Shizuku 给选中的应用开启系统级保活，并让「常驻」在需要时保护自己。

> 非 root、仅通过 Shizuku 授权执行系统命令；不会绕过 Shizuku 授权，也不能保证在厂商强制清理下 100% 存活。请先读下方“限制”。

## 能做什么

- **首页**：展示已添加应用。当前有用户态进程 → 彩色图标；没有进程 → 黑白图标。界面每 2 秒刷新。
- **应用库**：读取可启动应用（图标、名称、包名、UID），支持搜索；点击加入首页。
- **开启保活**：点彩色图标，图标外圈出现绿色圆角框并提示；随后通过 Shizuku 执行：
  - `cmd appops set <pkg> RUN_ANY_IN_BACKGROUND allow`
  - `dumpsys deviceidle whitelist +<pkg>`
  - 必要时 `cmd activity set-standby-bucket <pkg> active`
- **恢复原值**：开启前记录 appops / Doze 白名单 / standby bucket；点绿色外框取消时按原值恢复。恢复失败保留“待恢复”记录，重启后自动重试。
- **未运行图标**：默认只弹 Snackbar 提示；可在设置里改为“直接打开应用”。
- **长按移除**：从首页移除，并取消该应用的保活。
- **自身保护**：仅在常驻开启时，给「常驻」自己也设置同样的系统级保护。
- **检测间隔**：守护循环默认每 5 秒检测一次，可在设置中改为 2–300 秒；修改后立即生效。间隔越短越灵敏，也越耗电。
- **自动拉起开关**：首页每个目标都可单独关闭“连续未运行后自动拉起”。关闭只跳过自动 `am start`，保活记录、绿框和系统级保活设置仍保留；手动点击未运行图标仍按原设置启动。
- **实验性隐藏虚拟屏**：设置中默认关闭。开启后自动拉起会先尝试把目标启动到 Shizuku shell 的隐藏 VirtualDisplay，失败则回退普通 `am start`。**这不是屏幕镜像/投屏**，虚拟屏上的画面不会显示出来；它只是让目标在后台拥有一个可运行的活动屏幕。尚未在荣耀真机验证，可能增加耗电或产生异常显示；也不能绕过下面说的厂商后台限制。
- **保活模式（全局）**：临时开启（默认）/ 常驻开启，详见下一节。
- **通知栏**：前台守护通知显示模式和应用数量，带「停止保活」按钮；点击后停止自身守护、停止自身保活、取消全部应用并恢复系统设置。
- **快捷设置磁贴**：在系统快捷设置中点击磁贴可打开「常驻」首页。
- **验证状态**：v1.1.0 的 JVM 单元测试、debug/release 云端构建和 APK 签名校验已通过（[run 53015334290](https://github.com/Hrism37/stay-alive/actions/runs/53015334290)）；真机 Shizuku 交互受当前环境无 ADB / Shizuku 限制尚未验证，清单见 `docs/TESTING.md`。
- **Shizuku 状态**：未安装 / 未运行 / 未授权 / 已连接都有横幅与处理入口；失败会展示命令和原始输出。

## 保活模式

| 模式 | 正常保活时 | 本应用被划掉 | 本应用进程被系统杀掉 |
| --- | --- | --- | --- |
| 临时开启（默认） | 只保护目标，前台服务看守；不保护自身 | 立即停止全部保活并恢复系统设置 | 仅做清理的外部 shell 守护恢复系统设置，留标记后退出，不拉回自身；下次打开「常驻」清掉陈旧记录 |
| 常驻开启 | 保护自身与目标，前台服务看守 | 尝试 `am start` 拉回自身并继续看守 | 外部 shell 守护尝试拉回自身，重叠看守继续 |

- 模式是**全局**设置，作用于全部保活目标；切换后守护在数秒内同步。
- 只有常驻开启且仍有保活目标时才保护自身；临时开启始终不给自己加系统级保护。
- 点击通知栏「停止保活」始终是“停止全部并恢复”。

## 使用步骤

1. 安装并启动 [Shizuku](https://shizuku.rikka.app/)（无线调试或 ADB 方式启动），并授权「常驻」。
2. 打开「常驻」，点右上角 `+` 进入应用库，添加要保活的应用。
3. 暂时不用保活时点通知栏的「停止保活」，或在首页点绿色外框逐个取消。长时间不使用时，不建议把系统“强行停止”用在「常驻」上。

首次开启保活时 Android 13+ 会请求通知权限；拒绝后前台服务通知可能不显示，但保活功能仍会尽量运行。请在系统设置中允许「常驻」通知。

## 荣耀 / 华为系统设置（参考 Don't Kill My App）

系统级保活只能解决 Android 标准层的应用待机、后台限制和 Doze 问题；荣耀 MagicOS / 华为 EMUI 还有厂商自己的应用启动管理和杀后台策略，需要用户手动放行。步骤参考 [Don't Kill My App 的 Huawei 页面](https://dontkillmyapp.com/huawei)（网站没有单独的 Honor 页面，EMUI 与 MagicOS 的菜单名称和路径可能随版本略有差异）：

1. 打开「系统管家 / 手机管家」，进入设置，关闭「智能省电 / 智能调优」类自动清理开关。
2. 打开「设置 → 电池 → 应用启动管理」（部分版本在「设置 → 应用」或「应用启动管理」里），关闭「全部自动管理」，把「常驻」、Shizuku 以及要保活的应用改为「手动管理」，并打开「自启动」「关联启动」「后台活动」。
3. 在设置中搜索「电池优化」，切到「所有应用」，把「常驻」、Shizuku 和目标应用设为「不允许」/「不优化」（不同版本措辞可能是「忽略电池优化」）。
4. 在最近任务里长按应用卡片，尝试锁定；部分 MagicOS 版本支持在卡片上下拉锁定。
5. 更老的 EMUI 还有「受保护的后台应用 / 锁屏后继续运行」等入口，以设备实际菜单为准。

不要用一键清理或系统的「强行停止」处理「常驻」和 Shizuku。Don't Kill My App 还提到 EMUI 9+ 的 PowerGenie 会清理不在系统白名单里的应用，极端情况下需要 ADB 处理系统组件；这属于高级且有副作用的操作，本项目不代为用户执行，也不建议普通用户卸载系统组件。

> 关于虚拟屏：公开项目 [VirtualStage](https://github.com/Linoleic/VirtualStage) 证明 Shizuku（无 root）下可以把应用放到隐藏 VirtualDisplay 冷启动/切换；但该项目的锁屏保活、防冻结、重拉守护明确要求 Root + LSPosed 注入系统服务，Shizuku 轻量模式不提供这些保护。因此本应用的虚拟屏只作为实验性补充，不能替代上面的厂商设置。Shizuku 停止或重启后，虚拟屏及其上的目标也需要重新创建。

## 依赖与权限

- Android 8.0+（`minSdk 26`），编译/目标 SDK 37。
- Shizuku（`dev.rikka.shizuku:api:13.1.5` + `provider`）。
- `QUERY_ALL_PACKAGES`：应用库列表；`FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` / `POST_NOTIFICATIONS`：守护通知；`WAKE_LOCK`：可选深度守护。
- 不申请网络权限；没有账号、服务器和遥测数据。

## 限制（请先看）

- 需要 Shizuku 正在运行且授权有效；Shizuku 重启后可能要重新授权。
- 系统设置里“强行停止”应用会清掉任务、撤销临时授权并使后台限制重新生效；不要对「常驻」强行停止。
- 厂商省电、自启动和后台管理可能拦截外部守护脚本、后台启动 Activity 或前台服务；荣耀/华为设备请按上面的「荣耀 / 华为系统设置」手动放行「常驻」、Shizuku 和目标应用。不同系统版本行为不同，不能保证 100% 存活。
- 自动拉起依赖 `am start` 和 Shizuku shell，用户当前正在使用其他应用时可能只把「常驻」带到后台或受到后台启动限制；行为以设备实测为准。
- 隐藏虚拟屏属于实验路径：依赖 `IDisplayManager` 等隐藏 API，兼容性随 Android/ROM 版本变化；创建或启动失败会回退普通拉起。它不是屏幕镜像，不会把目标画面投到主屏或小窗；虚拟屏上的目标对用户不可见，可能增加耗电或出现设备差异。无 root 时没有系统层防冻结/锁屏保活的保证，使用前请以真机实测确认收益。
- 编译版本 1.1.0 的核心逻辑有 JVM 单元测试和云端编译；真机 Shizuku 交互与虚拟屏路径仍需按 `docs/TESTING.md` 在设备上逐项确认。

## 云构建与下载

所有构建在 GitHub Actions 完成，不在手机本地编译：

- 工作流：[`.github/workflows/build.yml`](.github/workflows/build.yml)，推送 `main` 或手动触发。
- Secrets：`KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`（release 签名）。
- 构建产物：Actions 的 `app-debug` / `app-release` / `stayalive-apks` artifacts；v1.1.0 的签名包在 [Releases](https://github.com/Hrism37/stay-alive/releases/tag/v1.1.0)（`StayAlive-1.1.0-release.apk`，SHA-256 `c83ff27e8bcb7657dd05378fe4cb9ece483d3409e51764d22dad0ebfed789039`）。
- 本地构建说明见 [`docs/BUILD.md`](docs/BUILD.md)。

## 开发

- 架构与状态机：[`docs/DESIGN.md`](docs/DESIGN.md)
- 测试清单：[`docs/TESTING.md`](docs/TESTING.md)
- 待办与完成状态：[`PLAN.md`](PLAN.md)

## 致谢与许可

- 设计思路与系统命令参考 [NoMoreBackground](https://github.com/adil192/no_more_background)（GPL-3.0，作者 adil192）。本项目为其 Android 原生/Kotlin 方向的独立实现，并新增了常驻/临时模式与自身守护。
- Shizuku API 由 [RikkaW](https://github.com/RikkaApps/Shizuku-API) 提供。
- 本项目以 **GNU GPL v3.0** 发布，见 [`LICENSE`](LICENSE)。Copyright © 2026 Hrism37。
