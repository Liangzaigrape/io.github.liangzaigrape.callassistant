<div align="center">

# 接听助手 · CallAssistant

**为小米 HyperOS 打造的自动接听 / 自动免提 Xposed 模块**

[![LSPosed](https://img.shields.io/badge/LSPosed_API-102-2ECC71?style=flat-square&logo=android&logoColor=white)](https://github.com/LSPosed/LSPosed)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Compose-1.13-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![miuix](https://img.shields.io/badge/miuix-0.9.5--rc06-FF6A00?style=flat-square)](https://github.com/compose-miuix-ui/miuix)
[![DexKit](https://img.shields.io/badge/DexKit-2.3.1-3DDC84?style=flat-square)](https://github.com/LuckyPray/DexKit)
[![License](https://img.shields.io/badge/License-Apache_2.0-D22128?style=flat-square)](LICENSE)

</div>

---

## 😤 为什么会有这个项目

先说句实在话：**HyperOS 4 至今没有原生支持「接通后自动免提」**。

这对年轻用户也许无所谓，但对**相当一部分老年用户是真的用不了**：

- 手抖、听力衰退、反应慢 → 听不见铃响，来电直接被系统按掉
- 行动不便 → 没办法把手机凑到耳边接听，也没法按免提键
- 家属不在身边 → 需要手机能"自己接、自己开免提"，让老人能隔着房间说话

系统原生设置里**确实有一个「自动接听」的开关**（藏在「通话助手 / 电话」这类设置项里，需要翻找才能发现），
所以自动接听本身不算缺失，HyperOS 也确实做了这个考虑。但**接通后自动免提**就完全没有原生选项了 ——
「手机放桌上、隔空说话」这个最常见的免手接听场景，在系统里始终没能闭环。

**这个项目就是来补这个洞的**：一个轻量、无广告、不联网的 Xposed 模块，装上之后来电自动接听、自动开免提，
**不折腾任何系统设置**，长按接听、拒接这些原生操作也照常可用。

> 顺便说一句：小米把「关怀模式」「极简模式」做得挺好，锁屏大字、超级小字体都挺实用，
> 但就是**偏偏在"接通后自动开免提"这件事上不给一个开关**。这真的有点说不过去。

---

## ✨ 功能

| 功能 | 说明 |
|------|------|
| 🔔 **自动接听来电** | 来电响铃后按设定延迟自动接听，延迟可按**毫秒**自定义（0 ~ 600000 ms） |
| 🔊 **接听自动免提** | 接通后自动切换到扬声器（免提）模式，**实际生效**（真扩音，非仅图标变化），适合放桌上免手接听 |
| 🔄 **一键生效** | App 内提供「重启电话界面」按钮，root 授权后自动结束 InCallUI 进程使配置立即生效 |
| 📊 **运行状态可视化** | 显示 Root 授权状态、LSPosed 服务连接状态、模块已注入的进程列表 |
| ⚙️ **毫秒级延迟自定义** | 输入框直接填毫秒数，另有 1000 / 2000 / 3000 / 5000 快捷预设 |
| 🧩 **跨版本动态适配** | 用 DexKit 按**字符串特征**（而非类名/方法名）定位混淆方法，HyperOS 升级后仍可适配 |
| 🎨 **MIUI 风格界面** | 基于 [miuix](https://github.com/compose-miuix-ui/miuix) 0.9.5 构建，契合系统观感 |

### 界面预览

功能开关与毫秒级延迟自定义均使用 miuix 组件绘制，横向留有符合 MIUI 观感的边距。

---

## 📱 测试环境

以下是作者**实际测试通过**的环境（自动接听 + 自动免提全链路验证）：

| 项目 | 版本 |
|------|------|
| 设备 | **小米 17 Pro Max**（代号 `popsicle`，型号 2509FPN0BC） |
| 系统 | **Android 17**（SDK 37） |
| 厂商系统 | **HyperOS OS4.0.10.0.XPBCNXM**（OS 4.0） |
| Root | **ResuKISU v4.2.0-rc3**（KernelSU 分支，管理器包名 `com.resukisu.resukisu`） |
| 框架 | **LSPosed 2.2.3**（由 Zygisk Next 承载） |
| Xposed API | **102**（`io.github.libxposed:api:102.0.0`） |
| 构建 | AGP 9.5.3 / Gradle 9.6.0 / Kotlin 2.5.0 / JDK 21 |
| UI | miuix 0.9.5-rc06 + Compose 1.13 |
| 解析 | DexKit 2.3.1 |

> ⚠️ **测试范围说明**：以上验证**仅由作者一人、在自己这一台设备上完成**。
> 其他机型与 HyperOS 版本**未经验证**，详见 [🧪 测试情况](#-测试情况)。

### 作用域

```
com.android.incallui
```

即小米/HyperOS 的**通话界面服务**（系统应用，位于 `/product/priv-app/InCallUI`）。

---

## 📦 安装

1. 从源码构建或获取 APK，安装到手机
2. 在 **LSPosed** 中启用本模块，并**勾选 `InCallUI`** 作用域
3. 打开 App，按需开启「自动接听来电」「接听时自动免提」，设置延迟毫秒数
4. 点击「重启电话界面使修改生效」（需 Root）

> ⚠️ **重要**：改动配置后必须让 `InCallUI` 进程重载才能生效。
> 点击 App 内的「重启电话界面使修改生效」即可，无需重启手机。
>
> ⚠️ **请勿用 `adb shell am force-stop com.android.incallui`**：
> 这会把应用标记为 `stopped` 状态，导致系统不再绑定 `InCallService`，
> **来电时接听界面会完全不弹出**。本模块内部使用的是 `kill -9` + `cmd package unstop` 的安全组合。

### 从源码构建

```bash
git clone https://github.com/Liangzaigrape/io.github.liangzaigrape.callassistant.git
cd CallAssistant

# 配置 SDK 路径
cp local.properties.sample local.properties
# 编辑 local.properties 填入 sdk.dir

# 配置正式签名（可选；不配置则回退到 debug 签名）
cp keystore.properties.sample keystore.properties
# 编辑 keystore.properties 填入自己的密钥库信息

# 若无法直连 dl.google.com，在 gradle.properties 中设置：
#   useChinaMirror=true

./gradlew :app:assembleRelease
```

产物位于 `app/build/outputs/apk/release/app-release.apk`。

> 仓库中的 Release 产物已使用正式签名。若你自行构建并希望覆盖升级，请使用**同一把密钥**，
> 否则 Android 会拒绝安装。请妥善备份自己的 `.jks` 与密码 —— 丢失将无法再发布可覆盖升级的版本。

---

## 🔧 技术实现

### Hook 目标

| 类 | 方法 | 作用 |
|---|---|---|
| `com.android.incallui.CallList` | `onCallAdded(Call)` | 来电事件入口 |
| `com.android.incallui.TelecomAdapter` | `answerCall(String, int)` | 执行接听 |
| `com.android.incallui.TelecomAdapter` | `setAudioRoute(int)` | **真正下发音频路由请求**（开启免提的关键） |
| `com.android.incallui.AnswerPresenter` | `onAnswer(int)` | 手动接听回调（用于自动免提） |
| `com.android.incallui.AudioModeProvider` | `setAudioMode(int)` | 同步 InCallUI 内部状态与 UI 图标 |
| `com.android.incallui.Call` | `setAutoSpeaker(boolean)` | 免提兜底路径 |
| `com.android.incallui.callbutton.CallButtonPresenter` | `onSpeakerClick()` | 观察 hook：缓存真实实例以复用手动点击路径 |

### DexKit 动态适配

HyperOS 的 InCallUI 存在混淆，且不同版本方法名可能变化。因此本模块**不硬编码**方法名，
而是用**字符串特征**让 DexKit 在运行时反查目标：

| 特征字符串 | 定位目标 |
|---|---|
| `"error answerCall, call not in call list: "` | `TelecomAdapter.answerCall` |
| `"setAudioRoute, audio route no change"` | `TelecomAdapter.setAudioRoute` |
| `"AnswerPresenter.onAnswer"` | `AnswerPresenter.onAnswer` |

同时保留**直接反射**作为首选路径（更快），DexKit 仅作兜底 —— 兼顾速度与跨版本适应性。

### 跨进程配置共享

App 进程与 `InCallUI` 进程是两个进程，通过 **LSPosed Remote Preferences**（`callassistant_config`）
共享配置，无需任何额外权限，也不需要 root 写文件。

### 开启免提的正确路径

免提看着简单，实则有个隐蔽的坑：**只调 `setAudioMode` 是不够的**。

`AudioModeProvider.setAudioMode(ROUTE_SPEAKER)` 只会更新 InCallUI 的**内部状态**，
并不会真正把音频路由请求下发给系统 Telecom 层：

```
setAudioMode(8) → speakerChange: true        ← UI 图标亮了
                → （无 TelecomAdapter.setAudioRoute）
Telecom: pM_USER_SWITCH_BASELINE_ROUTE        ← 只发了「基线路由」，底层仍在听筒
```

而用户手动点免提按钮时的完整链路是：

```
CallButtonPresenter.onSpeakerClick()
  → setAudioMode(8)          → speakerChange: true
  → TelecomAdapter.setAudioRoute(8)
  → Telecom: pM_USER_SWITCH_SPEAKER            ← 真正切到扬声器 ✓
```

所以本模块的免提实现是**显式调用 `TelecomAdapter.setAudioRoute(ROUTE_SPEAKER)`**，
让 Telecom 真正发出 `pM_USER_SWITCH_SPEAKER`，再同步 `setAudioMode` 保证 UI 图标一致。

配套的两点：

- **时机**：接听刚完成时通话状态尚未同步，InCallUI 内部的 `isAudio()` 判断会返回 false，
  免提请求被静默丢弃。因此改为轮询等待 telecom 层 `state == ACTIVE` 再触发，失败最多重试 12 次。
- **兜底**：hook `CallButtonPresenter.onSpeakerClick` 缓存真实实例，
  用户手动点过一次后，自动免提可直接复用这条完全相同的路径。

---

## 🙏 致谢

本项目离不开以下开源项目的付出：

| 项目 | 用途 |
|---|---|
| [LSPosed](https://github.com/LSPosed/LSPosed) | Xposed 框架本体，提供现代 API（API 102） |
| [libxposed/api](https://github.com/libxposed/api) | 模块 API 与 Hook 拦截器模型 |
| [libxposed/service](https://github.com/libxposed/service) | 模块与框架间的服务通信、Remote Preferences |
| [DexKit](https://github.com/LuckyPray/DexKit) | 运行时 dex 反混淆，字符串特征定位混淆方法 |
| [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix) | MIUI 风格 Compose 组件库 |
| [Jetpack Compose](https://developer.android.com/jetpack/compose) | UI 框架 |
| [Kotlin](https://kotlinlang.org) | 语言 |
| [Gradle](https://gradle.org) / [AGP](https://developer.android.com/build) | 构建工具链 |

---

## 🤖 辅助开发的模型

**本项目从零到一的全部代码，均由 AI 模型编写完成。**

开发过程没有手写一行 Kotlin —— 从项目骨架搭建、DexKit 查询语句设计、dex 结构逆向分析，
到 Gradle / AGP / Kotlin 工具链的版本冲突排查、现场 logcat 排障与 bug 修复，
以及最后的功能验证与开源发布，全部由 AI 模型完成。作者（人类）承担的是**需求定义、
测试验证与最终决策**。

整个项目由两个模型接力完成：

| 模型 | 承担阶段 |
|---|---|
| **GLM-5.3**（智谱 AI） | 环境与设备探测、依赖版本调研与选型、项目骨架搭建、初版构建打通 |
| **MiniMax-M3.1-Flash**（MiniMax） | DexKit 动态适配与 Hook 实现、dex 结构逆向、跨进程配置共享、现场排障迭代、正式签名与开源发布 |

两个模型具体负责的工作：

- 逆向分析 `InCallUI.apk` 的 dex 结构，定位 hook 目标与字符串特征
- DexKit 查询语句的设计与调试
- libxposed API 102 的 Hook 拦截器与 Remote Preferences 集成
- Gradle / AGP / Kotlin 工具链的版本冲突排查（AGP 9 内置 Kotlin 与 miuix 的 Kotlin 2.5 元数据兼容问题）
- miuix 组件 API 的适配
- 现场 logcat 排障与 bug 修复

---

## 🧪 测试情况

> **本项目仅由作者一人在自己的设备上测试通过。**

- 测试设备：**小米 17 Pro Max**（`popsicle`），Android 17 / HyperOS OS4.0.10.0
- 测试方式：作者用另一部手机实际拨打、接听，逐项验证自动接听、自动免提、延迟配置与作用域重启
- 测试范围：**仅限作者本人这一台设备、这一套系统版本**

**尚未覆盖的场景**（欢迎 issue 反馈）：

- 其他机型 / 其他 HyperOS 版本（InCallUI 内部结构可能不同）
- 运营商 VoLTE / 视频通话 / 来电转移等特殊链路
- 双卡同时来电、弱网/无 SIM 卡状态
- 通话中被第三方应用抢占音频路由

由于本项目依赖系统内部类与方法（通过 DexKit 特征定位），**跨版本/跨机型的兼容性无法保证**。
遇到问题时请附上 `adb logcat -s CallAssistant` 的日志，便于定位。

---

## 📄 开源协议

本项目基于 **Apache License 2.0** 开源，详见 [LICENSE](LICENSE)；
第三方组件的归属声明见 [NOTICE](NOTICE)。

你可以在遵守协议的前提下自由使用、修改、分发本项目，包括商业用途。
协议要求的保留版权声明与变更说明，以及 `NOTICE` 文件的传递义务，请一并遵守。

> ⚠️ 本项目通过 Xposed 框架修改系统应用行为，属于"折腾"范畴，
> 请自行评估风险，**不建议在主力机上使用未经充分测试的版本**。
> 使用本项目造成的一切后果由使用者自行承担，与作者及上述开源项目无关。

---

## 📄 说明

- 本项目**完全由 AI 模型编写**，作者负责需求定义、实机测试与最终决策；**测试仅由作者一人在自己的一台设备上完成**
- 本项目**完全离线**，不收集任何数据，不含任何统计/广告代码
- 不修改任何系统分区文件，所有行为都在内存中通过 Hook 完成
- 与小米官方无关，非官方项目
