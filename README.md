# 赫普服务（Android 版，HPS）

> **赫普OS（HepuOS）** — 从固件开始写的 32/64 位 x86 操作系统，不基于 Linux。
>
> - 主项目：[github.com/midongsang/hepu-os](https://github.com/midongsang/hepu-os)
> - 最新 UEFI 镜像：[hepu64_uefi.img](https://github.com/midongsang/hepu-os/releases/latest/download/hepu64_uefi.img)（[Releases](https://github.com/midongsang/hepu-os/releases)）
> - 讨论区：[GitHub Discussions](https://github.com/midongsang/hepu-os/discussions)
>
> 本仓库是赫普OS 的**安卓端配套服务**：在普通未 root 的 Android 8.0+ 手机上提供账号入口、设置中心与 HUG 安装，用于分发**赫普OS 原生工具链**开发的软件与游戏。应用内「赫普服务」→ 赫普OS 卡片同样可以跳到上述链接。

装到普通未 root 安卓手机（Android 8.0 / API 26 及以上）上的「赫普服务」APK：提供系统设置里的账号入口（`AccountAuthenticator`）、赫普设置中心、本地账号，以及 HUG2 安装包的离线安装/卸载。另提供通知栏快捷开关（用户在通知栏「编辑」里添加后一点打开设置中心）。

> 关于「设置一级入口」：Android 不允许普通应用把条目加到系统「设置」一级列表（那里的「Google」是系统预留给 GMS 的），所以本应用在系统里的正式入口是 **设置 → 账号 → 赫普**、设置 → 应用 → 赫普服务，以及通知栏快捷开关。

- 规划：`docs/planning/ANDROID_HEPU_SERVICE_PLAN_2026-12-25.md`
- 当前状态与证据：`docs/status/HPS_0_1_ANDROID_SERVICE_2026-12-25.md`、`docs/status/evidence-hps-0-1-2026-12-25/`
- 交付物：`dist/hepu-service-0.6.0.apk`（0.6.0：应用源改为**国内镜像优先自动回退**——gh-proxy.com → ghproxy.net → github.com，包/更新清单跟随同一镜像，失败逐条提示并自动换下一个；设置中心「关于」新增**检查更新**，经 `update.json` 下载新版 APK 并 SHA-256 校验后交给系统安装器；示例源随 GitHub Release `v0.6.0` 发布；**本机单测 59 项通过 + 三条镜像路径免登录校验通过；真机已验证：设置中心「检查更新」显示「已是最新版本（0.6.0）」、共享画布运行正常（FRAME 975 / TOUCH 558 26）；商店列表与自更新安装流程待补验**）；上一版 `dist/hepu-service-0.5.1.apk`（0.5.1：仅 HTTPS 静态源 + GitHub Release 示例源，被 0.6.0 取代）；`dist/hepu-service-0.5.0.apk`（含本地仓库，已弃用）
- 0.6.0 状态与证据：`docs/status/HPS_0_6_0_MIRROR_AND_SELF_UPDATE_2026-12-25.md`、`docs/status/evidence-hps-0-6-0-2026-12-25/`
- 0.5.1 状态与证据：`docs/status/HPS_0_5_1_M4_HTTPS_ONLY_2026-12-25.md`、`docs/status/evidence-hps-0-5-1-2026-12-25/`；0.5.0（历史）：`HPS_0_5_0_M4_APP_SOURCE_2026-12-25.md`；设计 `docs/planning/M4_APP_SOURCE_DESIGN_2026-12-25.md`
- 0.4.0 状态与证据：`docs/status/HPS_0_4_0_M3_A4_RUNNER_API_2026-12-25.md`、`docs/status/evidence-hps-0-4-0-2026-12-25/`
- M3-A2 状态与证据（hepu-os `hbuild --target android-arm64`）：`docs/status/HPS_A2_HBUILD_ANDROID_TARGET_2026-12-25.md`、`docs/status/evidence-hps-a2-2026-12-25/`
- 0.3.2 状态与证据：`docs/status/HPS_0_3_2_COLOR_ORDER_2026-12-25.md`、`docs/status/evidence-hps-0-3-2-2026-12-25/`
- 0.3.1 状态与证据：`docs/status/HPS_0_3_1_UX_ENOENT_2026-12-25.md`、`docs/status/evidence-hps-0-3-1-2026-12-25/`
- 0.3.0 状态与证据：`docs/status/HPS_0_3_0_M3_A3_SHARED_CANVAS_2026-12-25.md`、`docs/status/evidence-hps-0-3-0-2026-12-25/`；设计：`docs/planning/A3_GFX_SHARED_CANVAS_DESIGN_2026-12-25.md`
- 0.2.2 状态与证据：`docs/status/HPS_0_2_2_INPROC_BASE_CONFLICT_2026-12-25.md`、`docs/status/evidence-hps-0-2-2-2026-12-25/`
- 0.2.0 状态与证据：`docs/status/HPS_0_2_0_M3_A1_ARM64_RUNNER_2026-12-25.md`、`docs/status/evidence-hps-0-2-0-2026-12-25/`
- 外观设计：`docs/DESIGN.md`（依据 hepu-os `BRAND_GUIDE.md` + `VISUAL_SPEC.md` 量阶）
- 0.1.0 已知问题：启动即崩（attr id 当 drawable 用），见 `docs/status/HPS_0_1_1_FIX_CRASH_2026-12-25.md`
- 示例安装包：`samples/sample-hello.hug`（x86_64，HUG2，`com.hepu.sample` 1.0.0，手机上只能装不能跑）；`samples/sample-hello-arm64.hug`（arm64，`com.hepu.sample.arm64` 1.0.0，**0.2.0 起可在 arm64 手机上「运行」**）；`samples/sample-crash-arm64.hug`（`com.hepu.sample.crash`，故意 SIGSEGV，**真机验证崩溃捕获与日志回传成功**）；`samples/sample-hbuild-android.hug`（hepu-os `hbuild pack --target android-arm64` 交叉构建的 CLI 示例，`com.hepu.helloandroid`，**M3-A2 产物，真机已验证：`HELLO-ANDROID-OK Linux aarch64`、退出码 0、106 ms**）；`samples/sample-gfx-arm64.hug`（arm64，`com.hepu.sample.gfx` 1.0.0，`session=display`，**0.3.2 起共享画布全屏显示 + 触摸真机验证成功**；须与 0.3.2 APK 配套）

## 目录

```
app/src/main/java/org/hepu/service/
  SettingsCenterActivity.kt   赫普设置中心（桌面入口；卡片列表：账号/系统里的位置/服务/赫普OS/关于）
  HepuTileService.kt          通知栏快捷开关（用户在通知栏编辑里添加后，一点打开设置中心）
  LoginActivity.kt            创建本地账号（AccountManager.addAccountExplicitly）
  HepuAccountAuthenticator.kt / HepuAuthenticatorService.kt  系统账号类型（设置→账号里出现「赫普」）
  AppListActivity.kt          已安装应用列表/详情/卸载
  HugParser.kt                HUG2 解析与校验（与 tools/hug/hug.c 对齐）
  HugInstaller.kt             安装事务：staging→fsync→原子替换→registry.tsv；卸载保留 cfg
  HepuApp.kt / CrashActivity.kt  全局闪退兜底：写 crash_last.txt + 弹堆栈页（可复制）
  NativeRunner.kt              arm64 运行层宿主封装：命令 libhpe_runner.so <elf>、收输出/退出码/超时、翻译 125/126/超时
  RunActivity.kt               运行结果页（运行成功/失败原因 + 程序输出）
app/src/main/jniLibs/arm64-v8a/libhpe_runner.so   arm64 运行层加载器（静态 ELF，由 tools/native/build-native.sh 生成）
tools/native/                hello_arm64.c、hepu_runner.c、manifest-hello-arm64.json、build-native.sh（zig 交叉编译）
tools/hug/hug.c              HUG 打包工具（复制自 hepu-os，本地改动：接受 AArch64 ELF）
app/src/test/java/org/hepu/service/HugParserTest.kt     JVM 单测（HUG2 解析 8 项，含 arm64 样本/未知架构/声明不一致）
app/src/test/java/org/hepu/service/RenderScreenshotTest.kt  Robolectric 原生图形渲染截图（4 项）
app/src/test/java/org/hepu/service/ActivitySmokeTest.kt  Robolectric 启动冒烟（10 项，sdk=26）
```

## 构建

原生产物（`samples/sample-hello-arm64.hug` 与 `app/src/main/jniLibs/arm64-v8a/libhpe_runner.so`）已提交；要重新生成：`bash tools/native/build-native.sh`（需宿主机 gcc + zig，`ZIG=` 可指定 zig 路径）。

APK 宿主机需 JDK 17、Android SDK（platform android-34、build-tools 34.0.0）、Gradle 8.7：

```bash
ANDROID_HOME=<sdk> gradle --no-daemon :app:testReleaseUnitTest :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

签名用 `hepu-release.keystore`（开发密钥，口令 `hepu2026`，见 `app/build.gradle`），正式发布前替换。

## 当前不做（见状态文档 §3）

运行层：M3-A1 完成（arm64 CLI 程序经 `libhpe_runner.so` 进程内装载运行并回显输出，真机验证）；M3-A2 完成（hepu-os `hbuild --target android-arm64` 交叉构建 → HUG → 真机运行，`HELLO-ANDROID-OK Linux aarch64`）；M3-A3 完成（共享画布/输入：0.3.2 真机验证成功——色条/点阵文字/琥珀十字线正确、FRAME/EVENTS/TOUCH 持续更新）；M3 验收（含崩溃日志、后台/关屏生命周期）真机闭环；M4-lite 静态应用源已实现（0.6.0：仅 HTTPS 静态源，预置源国内镜像自动回退，设置中心可检查并安装自身更新，无服务器；真机已验证检查更新提示与共享画布运行，商店列表截图与「发现新版本→下载安装」待补验）；未做：音频、包内 Ed25519 验签、自动更新检查、开发者/第三方接入/社区（需要服务端的部分继续搁置）。
