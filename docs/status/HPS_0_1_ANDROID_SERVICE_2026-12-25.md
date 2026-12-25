---
title: "HPS 0.1：赫普服务（Android 版）— 设置入口、本地账号、离线 HUG2 安装"
status: active
sys_version: 0.69.1
updated: 2026-12-25
owner: status
---

# HPS 0.1：赫普服务（Android 版）

> ⚠️ 0.1.0 真机启动闪退，已由 0.1.1 修复，见 [HPS 0.1.1](HPS_0_1_1_FIX_CRASH_2026-12-25.md)；交付请用 `dist/hepu-service-0.1.1.apk`。
> 对应规划：[ANDROID_HEPU_SERVICE_PLAN_2026-12-25.md](../planning/ANDROID_HEPU_SERVICE_PLAN_2026-12-25.md)（已确认：① 接受「账号类型」作为设置入口；② arm64 先用现成交叉编译器验证、TCC arm64 后补；③ 先做服务）。
> 平台口径：**Android 8.0（API 26）及以上可安装**（`minSdk 26`），`targetSdk 34`。

## 1. 本轮交付（M1 + M2）

| 项 | 内容 |
|---|---|
| 应用 | 名称「赫普服务」，包名 `org.hepu.service`，版本 `0.1.0`（versionCode 1） |
| 交付 APK | `android/hepu-service/dist/hepu-service-0.1.0.apk`（636,765 字节，v2 签名） |
| 源码 | `android/hepu-service/`（Kotlin + 原生 Android SDK，无第三方运行时依赖） |
| 设置入口 | 标准 `AccountAuthenticator`（accountType `org.hepu.service.local`，label「赫普」）→ 系统 设置 → 账号 / 添加账号 里可见；`SettingsCenterActivity` 同时声明 `APPLICATION_PREFERENCES`（系统「应用信息 → 应用内设置」入口） |
| 赫普设置中心 | 账号（添加本地账号 / 打开系统账号设置）、已安装应用、安装本地 HUG 包（SAF 选择文件）、开发者/第三方接入/社区（占位，明确“规划中”）、关于 |
| 本地账号 | `LoginActivity` 调 `AccountManager.addAccountExplicitly` 建本地账号（不上传、不要密码）；`HepuAccountAuthenticator` 支持 addAccount/getAuthToken(未开放)/updateCredentials/editProperties 等 |
| 离线安装 | `HugParser` 校验 HUG2（magic/version/header_size/abi_version/保留位/段越界/对齐/manifest CRC32/JSON/app_id/abi/ELF64/entry/资源记录/重名）；`HugInstaller` 安装到应用私有 `files/apps/<app_id>/`（staging → fsync → 原子替换 → `registry.tsv`），卸载默认保留 `files/cfg/<app_id>/` |
| 已装列表 | `AppListActivity`：列表、详情（app_id/版本/运行时/入口/内存/目录）、打开（明确提示运行层 v0.2 接入）、卸载（保留存档） |
| 示例包 | `android/hepu-service/samples/sample-hello.hug`（宿主 `tools/hug` 打包的 HUG2，`com.hepu.sample` 1.0.0，x86_64 静态 hello + 1 个资源） |

## 2. 验证（本机可做的都做了；真机未跑）

| 检查 | 结果 | 证据 |
|---|---|---|
| 构建 | `:app:assembleRelease` BUILD SUCCESSFUL | `/tmp/build.log` 现场；产物 `app-release.apk` |
| APK 清单 | `package name='org.hepu.service' versionName='0.1.0' sdkVersion:'26' targetSdkVersion:'34'`；launchable-activity `SettingsCenterActivity`；service `HepuAuthenticatorService`（exported，AccountAuthenticator intent-filter） | `evidence-hps-0-1-2026-12-25/aapt2-badging.txt`、`aapt2 dump xmltree` |
| 签名 | `apksigner verify --verbose`：Verifies，v2 scheme true；证书 `CN=HepuOS, O=HepuOS, C=CN`（项目开发 keystore，非 debug） | `evidence-hps-0-1-2026-12-25/apksigner-verify.txt` |
| 指纹 | `sha256 = da74c6a6371298eec0708372dd9e93cf136f7db5c6f1a93fb9c3595f05be7985` | `evidence-hps-0-1-2026-12-25/apk-sha256.txt` |
| HUG2 解析单测 | `HugParserTest` 5/5 PASS：解析真实 HUG2 样本（`com.hepu.sample` / 「赫普示例」/ `bin/hello` / x86_64 / `min_memory_mb=64` / 1 资源 / ELF 900320B）、拒绝非 HUG2、拒绝 manifest CRC 被改、拒绝截断包、路径与 app_id 安全 | `evidence-hps-0-1-2026-12-25/TEST-org.hepu.service.HugParserTest.xml` |

复现（宿主环境，见 §4）：

```bash
cd android/hepu-service
GRADLE=.../gradle-8.7/bin/gradle
$GRADLE --no-daemon :app:testReleaseUnitTest :app:assembleRelease
```

## 3. 未验证 / 边界（不得写成已完成）

1. **未在任何真机或模拟器上实际安装运行**：本机无 KVM、无 Android 模拟器镜像，也无连接的 adb 设备。因此以下均为“代码与静态校验通过、设备侧待验”：
   - 安装 APK 后 设置 → 账号 里是否如期显示「赫普」（依赖系统按 `AccountAuthenticator` 渲染）；
   - `LoginActivity` 创建账号、系统账号页展示；
   - SAF 选包 → `HugParser`/`HugInstaller` 在 Android 运行时（`filesDir`、`File.renameTo` 原子替换、`fd.sync`）的实际行为；
   - `HugInstaller` 没有 JVM 单测（依赖 `Context.filesDir`），只做了代码走查。
2. **HUG2 单包上限 64MB、单 ELF**：游戏/多文件包需要 HUG3（未做）。
3. **签名不验**：`signature` 字段只探测存在，不做 Ed25519 验签（后续 M5）。
4. **运行层未接**：点“打开”明确提示 v0.2 接入 arm64 运行层（M3）；当前 `hello`/游戏均不能在手机上运行。
5. **签名密钥**：`hepu-release.keystore`（口令 `hepu2026`）是项目开发签名，写在 build.gradle 里，仅内测分发用；正式发布前换正式密钥并离线保管。
6. 开发者/第三方接入/社区只是占位入口；在线商店（M4）未开始。

## 4. 构建环境（本机，供复现）

| 项 | 位置 / 做法 |
|---|---|
| JDK 17 | `/home/user/android-dev/jdk17`（Temurin 17.0.13） |
| Android SDK | `/home/user/android-sdk`（`platforms;android-34`、`build-tools;34.0.0`、`platform-tools`） |
| Gradle | `/home/user/android-dev/gradle-8.7`（AGP 8.5.2、Kotlin 1.9.24） |
| 证书 | 本机出网网关做 TLS 重签（`CN=alb-outbound-gateway CA`），JDK 默认 cacerts 不认 → 已导入副本 `/home/user/android-dev/jdk17-truststore.jks`，构建时传 `JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStore=... -Djavax.net.ssl.trustStorePassword=changeit"`；并把空值 `HTTP_PROXY/HTTPS_PROXY/...` 用 `env -u` 清掉（Java 工具解析空代理会报错） |

## 5. 下一步（M3）

1. 造一个 arm64 静态 `hello`（clang / aarch64-linux-musl gcc 交叉），并入 APK 的 native lib 目录或进程内加载器，验证真机/模拟器上可跑（避开 Android 10+ 的 W^X 限制）。
2. 再给一个原生图形程序接 Android Surface + 键鼠事件。
3. 有真机后按本文 §3 逐项补验，并把证据归档到 `docs/status/evidence-hps-*`。