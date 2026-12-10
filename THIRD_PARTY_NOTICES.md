# 第三方组件与素材声明（Third-Party Notices）

**有余灵匣（Youyu Lingxia）** 主体源码采用 **[Apache License 2.0](LICENSE)** 开源。本项目严格区分自研业务实现与第三方开源组件，所有依赖均通过 Gradle 锁文件固定版本并如实保留上游版权与许可证声明。

---

## 1. 随应用分发的运行时组件与图标声明

| 组件名称 | 锁定版本 / 来源 | 开源协议 | 用途与说明 |
|---|---|---|---|
| AndroidX Jetpack Compose / Material 3 | Compose BOM `2025.10.01`（UI / Foundation `1.9.4`，Material 3 `1.4.0`） | Apache-2.0 | 声明式原生界面与手势动画渲染，原样使用 |
| AndroidX Activity Compose | `1.11.0` | Apache-2.0 | Activity 容器、生命周期与系统权限/文件选择器桥接，原样使用 |
| AndroidX Room / SQLite | Room `2.7.2` / Bundled SQLite `2.5.1` | Apache-2.0 | 本地关系型数据库持久化、原子事务与 Schema 迁移，原样使用 |
| Kotlin 标准库与协程 | Kotlin `2.2.10` / `kotlinx.coroutines` | Apache-2.0 | Kotlin 语言运行时与异步并发调度，原样使用 |
| [IconPark](https://github.com/bytedance/IconPark)（历史图标声明） | `@icon-park/svg` `1.4.2` | Apache-2.0 | 早期迭代曾转换使用部分矢量图标，现行版本已完成全套界面与分类矢量图标统一重绘；为保持开源合规完整性，上游许可全文随 APK 保留于 [`LICENSE-IconPark.txt`](apps/android/app/src/main/assets/LICENSE-IconPark.txt) |

完整的运行时传递依赖列表随安装包内置于 [`runtime-components.txt`](apps/android/app/src/main/assets/runtime-components.txt)（应用内可通过「设置 → 关于 → 开源许可」离线查阅），精确依赖哈希锁定见 [`app/gradle.lockfile`](apps/android/app/gradle.lockfile) 与 [`fixture/gradle.lockfile`](apps/android/fixture/gradle.lockfile)。

---

## 2. 原创素材与系统平台能力

- **应用桌面图标**：自适应桌面图标及单色主题图标为本项目原创几何矢量绘制，不含第三方受版权保护素材。
- **平台密码学与系统服务**：密码库密钥派生与认证加密（`PBKDF2WithHmacSHA256`、`AES-256-GCM`、`SecureRandom`）、硬件密钥包装与生物识别（`AndroidKeyStore`、`BiometricPrompt`）及自动填充（`AutofillService`）均直接调用 Android 系统标准平台接口，未内嵌第三方密码学实现库。

---

## 3. 构建与主机测试工具（不随 APK 分发）

| 工具 / 库 | 锁定版本 | 开源协议 | 用途 |
|---|---|---|---|
| Gradle / Android Gradle Plugin | Gradle `9.9.1` / AGP `9.2.1` | Apache-2.0 | Android 工程编译、R8 压缩与打包 |
| JUnit 4 | `4.13.2` | EPL-1.0 | JVM 主机单元测试断言框架 |
| Robolectric | `4.16.1` | MIT | 主机离线 Android 框架与 Compose UI 交互回归测试 |
| Compose Screenshot Testing Plugin | `0.0.1-alpha15` | Apache-2.0 | 主机端界面预览布局渲染校验 |

## 离线日历数据

农历月长与公历 1900–2100 年的节气日期表由 [6tail/lunar-javascript 1.7.7](https://github.com/6tail/lunar-javascript) 离线生成。项目仅打包生成的日期数据。Copyright (c) 2018 6tail。[MIT 许可证](apps/android/app/src/main/assets/LICENSE-lunar-javascript.txt)。
