<div align="center">

# 有余灵匣 · Youyu Lingxia

**收支有度，日日有余 —— 以精确记账为核心，集日期任务清单与强加密密码库于一体的纯本地 Android 应用**

[![Release](https://img.shields.io/github/v/release/muteyiny/youyu-lingxia?label=Release&color=2563EB&style=flat-square)](https://github.com/muteyiny/youyu-lingxia/releases)
[![License](https://img.shields.io/badge/License-Apache--2.0-0EA5E9?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--36)-10B981?style=flat-square)](apps/android/README.md)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2.10%20%C2%B7%20Compose-6366F1?style=flat-square)](apps/android/README.md)
[![Privacy](https://img.shields.io/badge/Data-100%25%20Local--First-059669?style=flat-square)](#隐私承诺与权限透明表)

[下载正式版 APK](https://github.com/muteyiny/youyu-lingxia/releases/latest) · [更新日志](CHANGELOG.md) · [架构与安全说明](docs/架构与安全说明.md) · [贡献指南](CONTRIBUTING.md)

</div>

---

## 项目简介

**有余灵匣** 是一款面向个人日常财务与数字生活管理的轻量级原生 Android 应用（正式包体积约 `2.2 MB`）。无服务器、无账号体系、无广告与遥测，所有账单、日历计划与密码条目均 100% 存储在设备本地。

界面采用自研 **流光模组（Aura-Bento Fusion）** 视觉语言打造，基于 Jetpack Compose 原生绘制多层光学玻璃材质、跟手物理手势与克制细腻的微动效，同时完整适配浅色、纯白、深色模式与全局「减弱动画」无障碍偏好。

---

## 核心功能亮点

### 1. 流光模组原生视觉与物理动效
- **光学厚玻璃四向资产卡组**：首页卡组融合多层冰透折射、菲涅尔斜向光泽、长虹柱面竖纹与双层镜面倒角边框；支持左右切换资金/信用卡组、上滑轮播、下拉展开详情及上拖平滑叠拢回收。
- **动态数据可视化**：统计页收支双折线支持错峰绘入动画、渐变面积雾带与点按弹簧磁吸游标（拖动 1:1 实时跟手）；分类环图采用**零偏移锁定底盘 + 垂直拔起水晶立体扇区**设计，选中高亮时下方图例与明细零跳动。
- **层级视差与跟手返回**：次级页面具备景深视差推入/返回过渡、左缘跟手侧滑返回与列表项微压缩反馈；内置 **冰川蓝、极光翠、星云紫、琥珀金、珊瑚樱** 5 套实时流光主题色。

### 2. 严谨整数分账务内核与资产闭环
- **零浮点误差**：全链路采用有范围约束的整数分（`Long`）存储与计算；每一笔新增、修改、余额校准与撤销均基于原子事务与修订历史，可追溯且可逆。
- **一体化 `+` 记账面板**：顶部常驻 `支出 | 收入 | 退款 | 还款` 四态无缝切换，内置高频支出分类快捷行与 20 枚精细重绘分类矢量图标（支持按账本自定义）。
- **专业财务语义**：
  - **原单退款**：可视化关联原支出记录并校验剩余可退额度，在退款实际到账期自动冲减对应分类净支出与预算；
  - **信用分期与还款试算**：双卡资金流向桥实时试算「还后余额 / 还后欠款 / 已结清 / 溢缴」状态，支持本期应还与一键还清快捷填入，还款本金与自有账户转账绝不重复计入收支；
  - **多账本与资产全生命周期**：支持多账本独立统计与商户默认分类规则记忆、周期预算、微信/支付宝账单（`.csv` / `.xlsx`）预览去重导入、CSV 导出、30 天回收站，以及资金/信用账户**双重确认安全删除**（支持迁移保留历史账单或连带清理关联流水）。

### 3. 三通道纯本地自动记账
- **支付通知识别**：本地监听微信支付、支付宝、京东白条、抖音月付动账通知。
- **支付与收款页面采集（可选）**：独立无障碍服务，仅在用户主动打开已支持的支付或收款详情页面时，在本机辅助补全金额、时间与交易号摘要。
- **离线银行动账短信识别（可选）**：纯离线解析主流银行消费、收入、退款与还款短信，自动提取卡尾号匹配账户；强拦截验证码与营销短信，**原始短信正文绝不落盘**。
- **待核对队列与跨应用悬浮确认**：观察记录与正式账单严格分离，支持可选开启的跨应用入账悬浮确认卡片（支持一键确认或即时撤销）。

### 4. 离线农历计划日历与桌面小组件
- **1900–2100 纯离线历法引擎**：无需联网即可计算农历日期、二十四节气与传统节日，支持自定义矢量纪念日标注。
- **双视图切换**：支持可打断上下翻页的全月日历视图，以及带离线合成机械微音效的 **3D 齿轮日期滚轮** 简约视图。
- **严谨跨日语义**：每日重复计划由规则定义与单日实例组成，完成昨日任务绝不误勾今日，历史未完成事项清晰留存；支持本地定时提醒与 Android 桌面小组件。

### 5. 平台级独立加密密码库与自动填充
- **高强度认证加密**：与普通账本完全隔离，采用 Android 平台 JCA `PBKDF2WithHmacSHA256`（**600,000 轮**）+ `AES-256-GCM`（含全头部 AAD 防篡改绑定）加密，支持可选 256 位高熵恢复码。
- **硬件级生物识别与窗口防护**：基于 `AndroidKeyStore` 逐次认证硬件密钥与 `BiometricPrompt.CryptoObject` 解锁；独立安全窗口全程启用 `FLAG_SECURE` 防截屏/防最近任务窥视，切后台或锁屏即刻锁定，复制密码后，应用在前台会于 30 秒到期时清理本次复制；若在后台到期，则在回到本应用时清理。
- **系统自动填充（`AutofillService`）**：支持原生应用（校验包名与 APK 签名证书 SHA-256）及受信浏览器规范化 HTTPS 域名自动填充。
- **模块化加密备份（`.yybook`）**：支持按模块勾选导出加密备份、恢复前内存试解预览、非空密码库源凭证独立复核，以及本机硬件加密还原点与失败整事务回滚。

---

## 隐私承诺与权限透明表

有余灵匣遵循最小权限与完全透明原则，**无任何后台静默联网行为**，所有可选权限未授予时均不影响核心手动记账、日历计划与密码库使用：

| 权限 / 系统服务 | 授权或启用方式 | 触发时机与用途边界 |
|---|---|---|
| `INTERNET` | 安装时自动授予 | 点击「设置 → 检查更新」后通过 HTTPS 查询 GitHub 正式版。选择「下载更新」后才下载对应的校验文件和安装包。请求不包含个人数据或设备标识。 |
| `REQUEST_INSTALL_PACKAGES` | 用户按需授权 | 校验通过后，可允许有余灵匣请求安装更新，最终由系统显示安装确认。 |
| 通知使用权 (`NotificationListenerService`) | 可选 | 仅在开启自动记账通知通道后，于本机提取四类正式支付渠道的动账通知生成待核对记录（保留 30 天，不上传） |
| 无障碍服务 (`AccessibilityService`) | 可选 | 仅用于独立可选的「页面采集」通道，在用户主动打开已支持的支付或收款详情页时辅助提取账单信息，不读取其他屏幕内容 |
| `RECEIVE_SMS` | 可选 | 仅在开启银行短信识别后，于本机离线解析银行动账短信；强过滤验证码与私人短信，原始短信正文不落盘 |
| `SYSTEM_ALERT_WINDOW` | 可选 | 仅用于在捕获新支付观察时展示跨应用悬浮入账确认卡片 |
| `USE_BIOMETRIC` / `AutofillService` | 可选 | 仅用于本机 `AndroidKeyStore` 生物识别解锁密码库，以及向用户明确绑定的应用/HTTPS 域名提供系统自动填充 |
| `POST_NOTIFICATIONS` | Android 13 及以上可选 | 显示计划、还款和每周备份提醒。系统可根据省电策略延后投递。 |

---

## 下载与校验

公开下载的版本和签名安装包见 [GitHub Releases](https://github.com/muteyiny/youyu-lingxia/releases)。

- **安装包文件**：`youyu-lingxia-v<版本号>.apk`（包名 `youyu.lingxia`，支持 Android 8.0 / API 26 及以上设备）
- **校验清单**：`SHA256SUMS.txt`

安装前可在终端校验安装包 SHA-256 摘要是否与 Release 页面一致：

```powershell
# Windows PowerShell
Get-FileHash .\youyu-lingxia-v1.0.2.apk -Algorithm SHA256
```

```bash
# macOS / Linux
shasum -a 256 -c SHA256SUMS.txt
```

---

## 从源码构建

### 环境要求

| 工具 / 组件 | 版本要求 |
|---|---|
| JDK | JDK 17+（字节码编译目标 JVM 17） |
| Android SDK | `minSdk 26` · `compileSdk 36` · `targetSdk 36` · `buildToolsVersion 36.0.0` |
| 构建工具链 | Gradle Wrapper `9.9.1` · Android Gradle Plugin `9.2.1` |
| 语言与核心库 | Kotlin `2.2.10` · Jetpack Compose BOM `2025.10.01` · Room `2.7.2` |

### 构建与测试命令

```bash
cd apps/android

# 1. 编译 Debug 安装包
./gradlew :app:assembleDebug

# 2. 运行主机单元测试套件（账务内核、数据库迁移、备份回滚、短信解析与 UI 交互回归）
./gradlew :app:testDebugUnitTest

# 3. 编译 R8 压缩混淆的 Release 安装包（需配置您自己的签名密钥，详见 apps/android/README.md）
./gradlew :app:assembleRelease
```

> Windows PowerShell 环境下请将 `./gradlew` 替换为 `.\gradlew.bat`。详细签名配置说明见 [Android 工程说明](apps/android/README.md)。

---

## 仓库目录结构

```text
youyu-lingxia/
├── apps/
│   └── android/                 # Android 原生工程（:app 主应用模块 + :fixture 自动填充测试夹具）
├── docs/
│   └── 架构与安全说明.md         # 账务内核不变量、本地自动记账机制与密码库加密设计详解
├── tests/
│   └── fixtures/                # 单元测试使用的纯虚构账单、数据库迁移与加密备份样本
├── CHANGELOG.md                 # 正式版发布说明
├── CONTRIBUTING.md              # 贡献指南与开发红线
├── THIRD_PARTY_NOTICES.md       # 第三方开源组件与素材许可声明
└── LICENSE                      # Apache License 2.0
```

---

## 开源协议与致谢

- 本项目主体源码基于 **[Apache License 2.0](LICENSE)** 协议开源。
- 运行时依赖的 AndroidX / Jetpack Compose / Kotlin 标准库组件及历史矢量图标素材许可归属，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 及安装包内置的开源许可页面（`设置 → 关于 → 开源许可`）。
