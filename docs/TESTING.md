# 测试

## 自动化测试

JVM 单元测试（`app/src/test`）：

- `ProcessParserTest`：数字 UID 与 `u0_a123` 格式、去重、异常行。
- `KeepAliveParsersTest`：appops 模式、Doze 白名单匹配、standby bucket 与恢复参数。
- `SelfGuardScriptBuilderTest`：临时模式先恢复再退出；常驻模式拉回自身且不恢复；签名随模式和记录变化；已白名单应用不被误删。
- `WatchdogPolicyTest`：轮询间隔 2–300 秒裁剪、唤醒锁超时、连续缺失计数、自动拉起开关与心跳新鲜度。
- `VirtualDisplayProtocolTest`：`am start` 成功输出、非零退出码、退出码 0 但仍打印 Error/Permission Denial、超时。

云构建中执行：`gradle :app:testDebugUnitTest`。也可本地用相同命令。

## 真机手测清单

准备：荣耀平板 GT Pro、Shizuku 已运行并授权、至少 2 个可保活的应用（例：聊天/下载类）。每项记录结果与系统版本。

1. Shizuku 状态：未安装（横幅+跳转安装）、未运行（横幅+打开 Shizuku）、未授权（请求授权）、已授权（可操作）。
2. 应用库：搜索“微信/游戏”等；选择应用后出现在首页；同名/卸载应用不会导致崩溃。
3. 首页状态：应用有进程 → 彩色；手动划掉或强行停止后 → 2 秒左右变黑白。
4. 点彩色图标：出现绿色圆角框、Snackbar 提示；用 `adb shell cmd appops get <pkg> RUN_ANY_IN_BACKGROUND`（或 Shizuku 终端）确认 allow；`dumpsys deviceidle whitelist` 含目标；`cmd activity get-standby-bucket <pkg>` 变为 active（原 bucket 为 20/30/40/45 时）。
5. 再点绿色外框：绿色框消失；上述三个系统值恢复为开启前数值（重新开启后用记录值核对）。
6. 长按：从首页移除并取消保活；再次添加后状态正确。
7. 未运行图标：默认只提示；在设置切换“直接打开”后点击能启动目标。
8. Shizuku 关闭/断开后点操作：出现可读错误、原始命令输出，不崩溃；“待恢复”可在设置重试。
9. 模式默认“临时开启”；开启一个目标后确认通知栏出现“常驻守护”通知；设置页确认“自身保护：未开启”；点“停止保活”→服务停止、应用取消、系统值恢复。
10. 临时模式：保持目标运行，把「常驻」从最近任务划掉 → 保活停止、系统设置恢复、通知消失；再次打开清掉旧首页保活记录。确认没有给自己加 appops / Doze 白名单 / standby 保护。
11. 常驻模式：开启目标，划掉「常驻」→ 自动拉回；目标继续保活。锁屏/灭屏一段时间后同样验证（外部守护每 2 秒看一次自身进程）。
12. 强杀进程测试：用 `am force-stop com.hrism.stayalive`（明确会停止应用）观察外部守护是否尝试拉回；再验证临时模式清理。注意强停会撤销 Shizuku 授权，重启 Shizuku 授权后重试。
13. 快捷设置磁贴：添加后点击能打开首页。
14. 外观：深/浅色、平板横竖屏、字体放大后首页网格与设置页可读且不截断；TalkBack 能读出图标内容描述与选中状态。
15. 检测间隔：设置改为 2 秒与 300 秒，确认通知/设置文案更新且守护循环按新间隔运行；2 秒检查下正常目标不误拉起。
16. 自动拉起开关：对某目标关闭自动拉起，划掉目标后确认不会自动 `am start`；绿框和系统保活设置保留，手动点击仍按“直接打开”设置工作；重新开启后恢复自动拉起。
17. 实验性虚拟屏：开启后确认自动拉起日志/提示为“已通过隐藏虚拟屏拉起”；检查目标 Activity 是否在隐藏屏上（`dumpsys activity activities` / `dumpsys display`）、主屏是否恢复正常；关闭开关或移除目标后确认虚拟屏释放；在失败设备上确认回退普通 `am start`，不整体保活失效。注意这是隐藏屏，不是投屏/镜像，屏幕上不应出现目标画面；无 root 时不要期待它绕过荣耀/华为后台清理。

## 当前验证结果

- [x] v1.1.0 JVM 单元测试与云端 debug/release 构建通过：GitHub Actions run [53015334290](https://github.com/Hrism37/stay-alive/actions/runs/53015334290)，结果 success（`Run unit tests`、`Assemble debug APK`、`Assemble release APK`、上传 artifacts 全部成功）
- [x] v1.1.0 release APK 签名校验：`apksigner verify --verbose --print-certs` 通过（APK Signature Scheme v2；证书 CN=Hrism37, O=StayAlive, C=CN）；SHA-256 `c83ff27e8bcb7657dd05378fe4cb9ece483d3409e51764d22dad0ebfed789039`
- [ ] 真机 Shizuku 手测（见上；当前 proot 环境没有 adb、无法访问 Android `/system/bin/cmd`，也没有 Shizuku 授权，无法执行安装与真机交互）
- [ ] 厂商后台限制（荣耀/华为）多轮划掉、灭屏、开机自启动实机验证
- [ ] 虚拟屏实验路径真机验证（隐藏 API 创建、显示、释放均未在设备上执行；云端编译通过不等于运行通过）

> 未完成的手测项目不要当作已验证；README 与发布说明里如实标注。
