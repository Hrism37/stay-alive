# 构建

本项目只在 GitHub Actions 上做完整构建与签名，手机端不跑大型 Gradle 编译。

## 云端（推荐）

1. 将改动推到 `main`（或手动触发 Actions → `build` → Run workflow）。
2. 工作流使用：
   - JDK 17
   - Android SDK `platforms;android-37.2`、`build-tools;37.0.0`、`platform-tools`
   - Gradle 9.9.3（`gradle/actions/setup-gradle@v4`）
3. 需要以下仓库 Secrets（Settings → Secrets and variables → Actions）：

| Secret | 内容 |
| --- | --- |
| `KEYSTORE_BASE64` | `base64 -w0 release.jks` 的输出 |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | 签名别名（当前为 `stayalive`） |
| `KEY_PASSWORD` | key 密码 |

4. Workflow 依次跑 `testDebugUnitTest`、`assembleDebug`，恢复 keystore 后 `assembleRelease`；上传 debug、release 及合并 artifact。任何一步失败，本次构建即失败。

## 本地构建（可选）

环境：JDK 17、Android SDK 37.2、Gradle 9.9.3。仓库没有提交 Gradle wrapper，所以需要系统提供 `gradle`。

```sh
export ANDROID_HOME=/path/to/android-sdk
export KEYSTORE_PATH="$PWD/keys/release.jks"
export KEYSTORE_PASSWORD='…'
export KEY_ALIAS='stayalive'
export KEY_PASSWORD='…'
gradle :app:testDebugUnitTest :app:assembleRelease --no-daemon
```

也可以用根目录的 `keystore.properties`（已在 `.gitignore` 中）：

```properties
storeFile=/absolute/path/release.jks
storePassword=...
keyAlias=stayalive
keyPassword=...
```

`app/build.gradle.kts` 优先读 `keystore.properties`，再读环境变量。不要提交任何签名文件或密码。

## 产物

- Debug：`app/build/outputs/apk/debug/*.apk`
- Release：`app/build/outputs/apk/release/*.apk`
- CI artifact：`app-debug`、`app-release`、`stayalive-apks`

本地签名文件保存位置（不随仓库发布）：`keys/release.jks` 与 `keys/keystore.properties`；请妥善备份，丢失后无法用同一签名升级已安装版本。
