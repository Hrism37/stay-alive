# 常驻 · 开发计划与验收清单

> 用户要求：明早看到结果；其余细节不再逐项确认。本文件是随代码一起维护的待办源，最终随仓库一起发布。

## 产品目标

为荣耀平板 GT Pro 打造 Android 应用「常驻」：从应用库添加应用到首页；首页按进程是否运行显示彩色 / 灰白图标；点击彩色图标开启 Shizuku 系统级保活（圆角绿框 + 提示）；再点绿框取消；长按移除。只保留这一核心，代码开源（GPL-3.0），通过 GitHub Actions 云端编译 APK。

### 增量需求（2026-12-27 追加）

1. **保活模式**：常驻开启 / 临时开启。
2. **自身保活**：本应用在保活其他应用期间，也必须用 Shizuku 保活自己（appops、Doze 白名单、standby bucket 原值记录与恢复）。
3. **常驻语义**：本应用被从最近任务划掉、或进程消失时，借助外部守护重新拉回自己 / 重启自己，并由服务继续保活应用。
4. **临时语义**：本应用被划掉后停止，不再保活自身或应用；能恢复的系统设置尽量恢复。
5. **常驻通知**：保活期间通知栏持续显示；带「停止保活」按钮。
6. **停止保活**：按钮停止外部守护、停止自身保活、取消全部应用保活并恢复系统设置；Shizuku 不可用则先停守护并标记待恢复。
7. **设计规范**：遵循 `android-app-design` 与 `material-design-3-ui`：Material 3 语义 token、系统组件、窗口自适应、完整状态、无障碍、对比度、触摸目标与字号缩放。

### v1.1.0 增量（2027-01-01 定时任务）

1. 轮询间隔可配置（2–300 秒，默认 5 秒），设置里直接输入/调整。
2. 每个目标可单独关闭“连续未运行后自动拉起”，不影响其他应用或当前保活状态。
3. 调研并用 Shizuku UserService 实现隐藏 VirtualDisplay 自动拉起（实验性，可回退，默认关闭）。
4. 按更新后的 `android-app-design` / `material-design-3-ui` 视觉规范重构设置页：间距比例、字号层级、降低卡片嵌套、完整交互状态。

## 交互约定

- 首页：顶栏「常驻 / 添加应用 / 设置」；模式选择放在设置页的「保活模式」卡片（临时开启 / 常驻开启，默认临时开启），模式持久化。
- 彩色图标 = 进程运行中；灰白 = 未运行（不能只靠颜色传达，使用颜色 + 状态语义 + 文案）。
- 点彩色图标 → 立即开启系统级保活（沿用一次点击，不插入模式选择弹窗；模式是全局选择）。
- 点已保活应用（图标带绿色圆角框）→ 取消该应用的保活并恢复原值；全部取消后自动停止自身保活、外部守护与通知。
- 长按图标 → 从首页移除；若在保活则先恢复系统设置；Shizuku 不可用则立即停止守护并标记待恢复。
- 未运行图标点击：默认 Snackbar 提示；设置中可切换「直接打开」。
- 停止保活通知按钮：一次停止所有目标与自身；不强制结束正在前台使用的常驻界面，但停止一切守护。

## 架构

- `shell/`：`ShizukuShellGateway` + `ShellService`（Shizuku UserService 执行 shell）；业务层不直接依赖 Shizuku 包。
- `data/`：`KeepAliveStore` / `PinnedStore` / `SettingsStore`；`KeepAliveManager`（appops、Doze、standby 原值记录、校验、回滚、恢复）；`ProcessParser`；`KeepAliveParsers`。
- `service/KeepAliveService`：前台守护（按可配置间隔轮询，默认 5 秒；连续两次缺失才拉起；退避；自动拉起开关；实验性隐藏虚拟屏与回退）；负责通知、自身保活、外部守护同步、任务移除回调与停止保活。
- `data/SelfGuard.kt`（新增）：通过 Shizuku 启动独立 shell 守护；常驻模式的 enable 标志 + 进程存活检测 + `am start` 拉回；临时模式的清理脚本在原进程消失后恢复记录、写完成标记并退出。App 删除 enable 标志文件即可在 Shizuku 失联时让守护自行退出。守护文件位于应用外部私有目录。
- `ui/`：Compose M3：首页、应用库、设置、根界面、状态横幅、模式选择器；状态存于 `StayAliveViewModel`。

### 模式语义

- 模式是**全局**的：当前首页所有保活目标共用同一模式；切换后，运行中的服务会在下一轮把外部守护切换到新语义。
- 常驻：给自身设置系统级保护（appops / Doze / standby，记录原值），并启动外部 shell 守护；`onTaskRemoved` → 用 shell `am start` 重新打开自己；进程消失由外部守护重新拉起；重启后服务重新同步自身保护与目标看门狗。
- 临时：不给自身设置任何系统级保护，外部守护只负责清理（不拉起自身）；`onTaskRemoved` → 停止清理守护、取消全部目标保活（恢复原值）、停止服务；进程被直接杀掉时由清理守护恢复记录、写完成标记并退出；下次打开若发现清理标记，清空陈旧记录。
- 两种模式都会用 Shizuku 给目标应用设置 appops / Doze / standby，并以前台服务每 5 秒检查/拉起目标；区别仅在应用自身被划掉或被杀后的行为。
- 常驻守护的停止入口：通知「停止保活」、最后一项目标被取消、模式切到临时并触发划掉、手动移除全部目标。

## 关键限制

- 非 root 无法保证 100% 保活；厂商省电策略、用户强制停止、Shizuku 服务被系统冻结/停止时可能失效。
- 外部守护依赖 Shizuku 可用；守护脚本仅能执行 Shizuku shell 权限范围内的操作。
- `am start` 重新打开自己可能受系统后台启动限制，尤其在锁屏/深度休眠时；守护会重试并记录原始错误。
- 临时模式在进程被直接杀死时的清理依赖临时清理守护；若 Shizuku 也已不可用，可能留下系统设置残留，重新连接后在设置中重试恢复。
- 不声称在真机验证前通过对比度 / 裁切 / 字号缩放验收；云端构建只证明可编译，真机行为需实测记录。

## 待办

- [x] 调研 NoMoreBackground、Shizuku 命令与本机 KeepData 参考工程
- [x] 确认关键歧义并确定方案（应用内首页 + 磁贴、默认只提示、系统级保活、长按移除、发布信息、M3）
- [x] 建立工程骨架；复用 KeepData 的 Shizuku shell 网关与主题
- [x] Shizuku 授权、UserService 与 shell 命令执行层（未安装/未运行/未授权）
- [x] 应用库（可启动应用、图标、包名、UID、搜索，排除自身）与首页持久化
- [x] 进程检测与 UID 自检：运行中彩色、未运行黑白，2 秒刷新与错误处理
- [x] 点击彩色开启保活（appops/Doze/standby，记录原值）、再点取消、长按移除、未运行点击设置
- [x] Shizuku 状态横幅、设置页、错误原始输出、通知权限、快捷设置磁贴
- [x] 首页/设置/应用库/根界面主体和 M3 自适应、无障碍、深浅色、字号缩放布局；按两个设计技能复核
- [x] 【新增】保活模式：常驻开启 / 临时开启，全局选择、持久化，切换时同步自身保护与外部守护
- [x] 【新增】常驻模式下用 Shizuku 保活自身：记录原值并设置 appops/Doze/standby；停止或切到临时时恢复
- [x] 【新增】Shizuku 外部守护进程：常驻模式被划掉/进程消失→拉回自身并继续；临时模式→仅清理，恢复设置后停止并退出
- [x] 【新增】onTaskRemoved 语义：常驻→重新拉起；临时→停止全部并恢复；进程被杀由外部守护处理
- [x] 【新增】不可清除的前台通知：显示模式/应用数量，带「停止保活」按钮
- [x] 【新增】通知「停止保活」：停止外部守护、停止自身保活、取消全部应用保活并恢复系统设置（Shizuku 不可用则标记待恢复）
- [x] 【新增】临时模式被划掉后的清理标记：下次打开清空陈旧记录，避免误恢复守护
- [x] 补单元测试（进程解析、保活解析、外部守护脚本生成）与静态检查；未对 JVM 难测的 Service 状态机写 mock 测试
- [x] Gradle release 签名、GitHub Actions 云构建（testDebugUnitTest + debug/release）+ 上传 APK artifact
- [x] 生成签名密钥并用 gh api 配置 Secrets，创建公开仓库 Hrism37/stay-alive
- [x] 用 gh api 上传工程并检查完整；触发云构建；下载 APK 到 /sdcard/DSH/StayAlive/apk 并校验签名/大小
- [x] 尽量真机安装验证；当前环境没有 adb 且不能调用 Android cmd/Shizuku，已记录为未验证与原因
- [x] 完善 README、PLAN、DESIGN、BUILD、TESTING、LICENSE 与致谢；发布 v1.0.0 release 与签名 APK

### v1.1.0 待办

- [x] 设置页按更新后的视觉规范重构：间距比例、字号层级、降低卡片嵌套、整行可点与状态反馈
- [x] 轮询间隔改为 2–300 秒可配置，前台服务、唤醒锁和通知文案同步使用新间隔
- [x] 每个目标增加自动拉起开关（默认开启），首页可单独设置；关闭只跳过自动 `am start`
- [x] 调研 VirtualStage / pocketscreen 的隐藏 VirtualDisplay 路径，并确认本机设备可用的实现方式
- [x] 在 `ShellService` / AIDL / 网关中实现实验性虚拟屏创建、在隐藏屏上启动和释放；失败回退普通拉起，默认关闭
- [x] 增加 `WatchdogPolicyTest` 与 `VirtualDisplayProtocolTest`
- [x] GitHub Actions v1.1.0 单测、debug/release 构建与 APK 签名校验（run [53015334290](https://github.com/Hrism37/stay-alive/actions/runs/53015334290)）
- [ ] 真机验证（当前环境无 adb / Shizuku；需记录为未验证）
- [x] 更新 README / DESIGN / TESTING / PLAN 与发布 v1.1.0
- [x] 参考 Don't Kill My App 补充荣耀/华为手动放行步骤（系统管家、应用启动管理、电池优化、最近任务锁定），并在 App 使用说明和 README 中注明虚拟屏不是投屏、无 root 时不提供防冻结/锁屏保活
- [ ] 在荣耀平板 GT Pro 上实测虚拟屏路径（并对照普通 `am start` 比较被系统清理/冻结的频率）

## 已验证的结果

- GitHub Actions 最终代码构建（commit `e718103a91791afb5d94b1ed065fe34f4cd52587`，run [52037291674](https://github.com/Hrism37/stay-alive/actions/runs/52037291674)）：success；JVM 单测、debug/release 构建和 artifacts 上传全部成功。
- release APK：`StayAlive-1.0.0-release.apk`，9,431,596 字节；v2 签名通过（证书 CN=Hrism37, O=StayAlive, C=CN）；SHA-256 `cb89016dc4eaeb0204604e8d68b80179f54d7e35328685ab8eb5392b5a9d7fd6`。
- 真机：未验证（环境无 adb，无法访问 Android `cmd`，也没有 Shizuku 授权）；不要把云构建通过等同于 Shizuku 交互已通过。

### v1.1.0 验证结果

- GitHub Actions（commit `3130b1008cd5c612fe8ee536adaad2796a50caad`，run [53015334290](https://github.com/Hrism37/stay-alive/actions/runs/53015334290)）：success；JVM 单测、debug/release 构建和 artifacts 上传全部成功。
- release APK：`StayAlive-1.1.0-release.apk`，9,464,364 字节；v2 签名通过（证书 CN=Hrism37, O=StayAlive, C=CN）；SHA-256 `c83ff27e8bcb7657dd05378fe4cb9ece483d3409e51764d22dad0ebfed789039`。
- debug APK：`StayAlive-1.1.0-debug.apk`，13,511,778 字节；SHA-256 `ca7ecd7385f6a2e6d67956738aa895a52720163b74c360251fd14aa6d9781c81`。
- 本地 APK 位于 `/sdcard/DSH/StayAlive/apk/`，已校验签名并更新 `SHA256SUMS.txt`。
- 虚拟屏实验路径仅通过编译与纯函数测试，真机行为未验证。

## 完成定义

1. 代码在 GitHub 公开仓库，GPL-3.0 + 清晰致谢 NoMoreBackground。
2. GitHub Actions 从干净克隆成功编译并上传 release（及 debug）APK；自动签名测试通过。
3. APK 下载到用户指定目录；核对大小与 apksigner 结果。
4. 真机上至少验证安装、Shizuku 授权、进程彩色/灰白、点击绿框、取消、长按；模式、外部守护、通知按钮的真机行为如受环境限制，在文档中如实标注「未验证」和原因。
5. README / DESIGN / BUILD / TESTING / PLAN / LICENSE 完整。
