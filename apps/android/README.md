# 有余灵匣 Android 工程说明

本目录包含 **有余灵匣（Youyu Lingxia）** Android 主应用模块（`:app`）以及用于系统自动填充回归测试的独立虚构表单模块（`:fixture`）。

## 构建工具链与基线规格

| 项目 | 锁定版本 / 规格 |
|---|---|
| 应用包名与版本 | `youyu.lingxia` · `versionName 1.0.0` (`versionCode 63`) |
| Gradle / AGP | Gradle Wrapper `9.9.1` · Android Gradle Plugin `9.2.1` |
| JDK / 字节码目标 | JDK 17+（编译字节码目标 JVM 17） |
| Kotlin / Compose | Kotlin `2.2.10` · Compose BOM `2025.10.01` · Material 3 `1.4.0` |
| 本地持久化 | AndroidX Room `2.7.2`（Schema 版本 `29`，模块化加密备份格式 `14`） |
| Android SDK | `minSdk 26` · `compileSdk 36` · `targetSdk 36` · `buildToolsVersion 36.0.0` |

## 常用构建与测试命令

在 `apps/android` 目录下执行（Windows PowerShell 请将 `./gradlew` 替换为 `.\gradlew.bat`）：

```bash
# 编译主应用 Debug APK（输出至 app/build/outputs/apk/debug/app-debug.apk）
./gradlew :app:assembleDebug

# 编译自动填充测试夹具 APK
./gradlew :fixture:assembleDebug

# 运行主机单元测试（JVM + Robolectric，覆盖账务规则、数据库迁移、备份恢复、短信解析与 UI 回归）
./gradlew :app:testDebugUnitTest

# 编译 R8 压缩与资源收缩的 Release APK（输出至 app/build/outputs/apk/release/app-release.apk）
./gradlew :app:assembleRelease
```

### Release 签名配置说明

`:app:assembleRelease` 需要提供您自己的 Android 签名密钥配置（严禁将私钥文件提交至 Git 仓库），支持以下任一方式：

1. **环境变量方式**：设置 `YOUYU_RELEASE_STORE_FILE`、`YOUYU_RELEASE_STORE_PASSWORD`、`YOUYU_RELEASE_KEY_ALIAS`、`YOUYU_RELEASE_KEY_PASSWORD`；
2. **本地属性文件方式**：在仓库根目录创建已被 `.gitignore` 忽略的 `.local/release/signing.properties`，填入 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`。

如需在本地固定 Debug 签名以方便跨次构建覆盖安装，可将自定义调试密钥置于 `.local/android-user/debug.keystore`；未放置时自动回退至标准 Android Debug 签名。

## 依赖锁定与相关文档

- Gradle 依赖锁文件：[app/gradle.lockfile](app/gradle.lockfile) · [fixture/gradle.lockfile](fixture/gradle.lockfile)
- Room Schema 历史快照：[app/schemas/](app/schemas/)
- 架构与密码学安全细节：[架构与安全说明](../../docs/架构与安全说明.md)
- 第三方开源组件声明：[THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)
