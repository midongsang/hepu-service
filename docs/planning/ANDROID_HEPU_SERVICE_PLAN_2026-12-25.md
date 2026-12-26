---
title: "赫普服务（Android 版）规划：账号、原生软件商店、开发者与社区"
status: active
sys_version: 0.69.1
updated: 2026-12-25
owner: planning
---

# 赫普服务（Android 版）规划

> 仓库：`github.com/midongsang/hepu-service`（独立仓库；Android 服务代码不放进 hepu-os 主仓库）。
> 定位：先于 HepuOS 桌面商店落地，把「像 Google Play 服务那样的一层」做成**普通安卓手机可安装的 APK**（下称「赫普服务」）。
> 目标一句话：用户在未 root 的安卓手机上装一个 APK，系统设置里的账号入口和独立设置中心能看到「赫普」；在应用内浏览、安装、运行**赫普原生工具链开发的软件与游戏**；并承载账号、开发者申请、第三方接入、社区。
> 关系：本文只定 Android 版产品与规划，不改 `ROADMAP.md` 的既有执行顺序；与 P3-2/C 系列并行，不抢主线。待确认后同步进 `ROADMAP.md` 与 `OPEN_BUGS.md`（有阻塞项时）。

## 1. 约束（先说清楚做不到什么）

| # | 约束 | 后果 | 我们的做法 |
|---|---|---|---|
| C1 | 不能 root、不能刷机、没有厂商系统签名 | **无法在系统设置顶级列表加一项**（截图里「Google」那种位置需要系统应用/定制 ROM） | 用 `AccountManager` 注册账号类型 → 设置里出现「账号 → 赫普」；设置 → 应用 → 赫普服务；桌面快捷方式 / 快捷设置磁贴 / 应用内「赫普设置中心」。不伪造系统设置项、不做假成功 |
| C2 | Android 10+ W^X：应用可写目录里的文件不能 `execve` | 下载到私有目录的 HUG 里的 ELF 不能直接执行 | ① 随 APK 打包在 native lib 目录的 `.so`/可执行文件；② 进程内加载执行（ELF 当数据读入，`memfd_create`+`execveat` 或自写加载器） |
| C3 | 手机是 arm64-v8a，赫普工具链当前只出 x86_64 静态 ELF | 现成的 HUG 包不能直接在手机上跑 | 路线 A：工具链加 arm64 目标，“尽量跑原生”；路线 B：APK 内置 x86_64 运行层兼容存量 HUG（后置） |
| C4 | Android 无 `/dev/fb0`、无 Xorg，应用受 seccomp 与沙箱限制 | 依赖 fbdev/X11/SDL 的原生程序要转接 | 安卓后端：窗口走 SurfaceView/Surface，输入走 MotionEvent/KeyEvent，音频走 AudioTrack；逐项按真实程序补 |
| C5 | 应用内装 APK 需要 `REQUEST_INSTALL_PACKAGES` 且逐次用户确认 | 不能静默装安卓 APK | 赫普服务分发的是 **HUG 包**（装到私有目录，不弹系统安装器）；装 APK 只作为后续可选 |

## 2. 产品结构（对照谷歌）

| 谷歌侧 | 赫普对应物 | 形态 |
|---|---|---|
| Google Play 服务（账号、系统能力） | **赫普服务 APK**：账号类型、设置中心、下载/更新服务、运行层 | Android APK，Kotlin + JNI |
| Google Play 商店（分发） | 应用/游戏列表、详情、下载、安装、更新、已装管理 | APK 内页面 |
| Play Console（开发者） | 开发者申请、控制台、上传、审核、上架 | APK 内申请 + Web 控制台 |
| Play Services SDK（第三方接入） | `hepu-sdk` AAR + AIDL 服务：账号、已装清单、触发安装、授权校验 | 随 APK 提供 |
| 社区 | 论坛/评价/反馈 | v0 用 WebView 嵌社区站，后做原生 |

APK 模块（v0 可先单 module，后续拆）：

- `:app` 设置中心、账号、启动入口
- `:store` 商店列表/详情/下载/更新
- `:runtime` 运行层（arm64 加载器 / x86_64 运行层）
- `:sdk` AIDL + AAR，第三方接入
- `:community` 社区（先 WebView）

## 3. 包格式：HUG 的安卓扩展

- 沿用 HUG2 的 header/manifest/资源结构，安卓侧需要的能力（多文件、目录树、压缩、>64MB 游戏包、32/64 混合、启动脚本）按 [LINUX_SOFTWARE_INSTALL_PLAN_2026-12-21.md](https://github.com/midongsang/hepu-os/blob/main/docs/planning/LINUX_SOFTWARE_INSTALL_PLAN_2026-12-21.md) 的 **HUG3** 推进，**不另造第二套格式**。
- 安卓新增/必须字段：`arch`（`arm64` / `x86_64`）、`runtime`（`native-arm64` / `native-x86_64-emu` / `native64-hepu`）、`min_android`、`permissions`、`icon`、`entry`、`category`、`requires`、`package_sha256`、`signature`（Ed25519 预留）。
- 安装位置：`/data/data/<pkg>/files/apps/<app_id>/` + `registry.tsv`（与 HepuOS 同一套目录语义），安装事务：staging → fsync → 原子替换 → 注册表；卸载保留 `/cfg` 等价目录（应用私有 `files/cfg/<app_id>/`）。
- 读取器用 Kotlin/JNI 实现；`hug` 继续是唯一打包工具，加 `--target android`。

## 4. 运行层（最难，决定“原生软件”能否落地）

### 4.1 路线 A（优先）：arm64 原生

目标：同一份 C 源码，赫普工具链能编出 `arm64` 静态 ELF，安卓服务直接加载运行。

| 阶段 | 内容 | 验收 |
|---|---|---|
| A1 | 用一个现成 arm64 交叉编译器（clang + musl arm64 sysroot，或 aarch64-linux-musl gcc）编 `hello` 为 arm64 静态 ELF；APK 运行时把它作为 native lib 打包并由加载器启动 | 真机/模拟器输出 `HELLO-NATIVE-OK`，无 root |
| A2 | 把 `hepu-cc`/`TCC` 目标扩展到 arm64（或 `hbuild` 增加 `--target android-arm64` 走交叉工具链），带 HepuOS 兼容的静态 musl 头文件 | 系统内/宿主 `hbuild build --target android-arm64` 产出 `hello.hug`，手机安装并运行 |
| A3 | 图形与输入转接：原生窗口程序对接 Android Surface + 键鼠事件（先做一版“单窗口全屏表面”，不做多窗口）；音频后接 | 一个原生 GUI 程序在手机上显示并响应点击/按键 |
| A4 | 运行层 API（JNI）收口：启动、退出、内存上限、崩溃捕获、日志回传 | 连续启动/退出 10 次无崩溃；崩溃有日志 |

要点：
- HepuOS 的 Linux ABI 兼容层意味着静态 musl ELF 走的是 Linux syscall；Android 内核也是 Linux，但有 seccomp 过滤（部分 syscall 被拦，如部分旧接口）。A1 先实测，缺失项登记。
- TCC 官方主线无成熟 arm64 后端：先用 clang/交叉 gcc 把产物跑通（A1/A2 前半），TCC arm64 评估单列，不阻塞。

### 4.2 路线 B（后置）：x86_64 运行层，兼容存量 HUG

- 把 `qemu-x86_64` 用户态作为 JNI 库编入 APK（GPLv3 兼容），不经 `execve`，在进程内加载 HUG 里的 ELF 运行。
- 显示：把运行层的帧缓冲按帧 blit 到 `SurfaceView`/`ANativeWindow`；输入反向注入；音频同 A3。
- 先只承诺兼容清单（hello → 一个 CLI 程序 → 一个简单 SDL/自绘游戏），不宣称“所有 HUG 都能跑”；商店里对每个应用标注 `android: yes/no/partial`。
- 风险：JNI 化工程量、W^X、性能（arm 手机上模拟 x86_64 慢）。

### 4.3 默认口径

- 商店只给标了可运行条目的应用“安装”按钮；不把 x86_64-only 包伪装成能跑。
- 先做 A，B 作为兼容层等 A 稳定后再评估；两者共用“运行层接口”。

## 5. 设置入口与「赫普设置中心」

- **账号**：`AccountManager` + `AbstractAccountAuthenticator`，account type `com.hepu.service`；加一个 `SyncAdapter`（哪怕先空同步）→ Android 设置 → 账号里出现「赫普」。
- **赫普设置中心**（应用内，仿截图的信息架构）：账号、已装应用与更新、下载与存储、开发者、社区、权限、数据与隐私、关于。
- **进入点**：桌面图标、Android 设置 → 应用 → 赫普服务 → 应用信息里的“应用内设置”、可选快捷设置磁贴（Quick Settings Tile）。
- 可选增强：`AppWidget`、通知通道里的“更新可用”；`usage stats` 类特殊权限只在确有功能需要时再申请。
- 明确不做：伪造系统一级设置项、静默自启动、后台弹窗等可能被判定为恶意的行为。

## 6. 账号与服务端（v0 可以先本地）

| 阶段 | 内容 |
|---|---|
| 本地模式（必备） | 无账号可安装本地 `.hug`、浏览已装、卸载、运行 |
| 在线 v0.5 | 账号（手机号/邮箱 + token）、设备注册、已装清单与更新检查、应用索引 JSON、包下载（签名 + SHA256 校验） |
| 在线 v1 | 开发者账号与上架审核、第三方接入的应用授权、社区账号打通 |

服务端建议：一架轻量自托管服务（PostgreSQL + 对象存储 + 单个 API 服务）；本文只定接口与字段，不绑定具体云。签名私钥离线保管（开发者签名 + 平台签名两层）。

## 7. 开发者与第三方接入、社区

- **开发者**：应用内「申请成为开发者」→ 填资料 → 服务端审核 → Web 控制台上传 HUG、填 listing → 自动校验（格式/签名/arch/runtime/兼容清单）→ 上架；应用内「我的开发者」看审核状态。
- **第三方接入**：APK 内导出 AIDL 服务 `com.hepu.service.IHepuService`（账号 token、已装清单查询、发起安装、打开应用、授权校验），加 AAR SDK 和自定义 permission（签名级校验），第三方的安卓 App 可直接调用。
- **社区**：v0 设置中心/商店里放社区入口，用 WebView 加载自建社区站（Discourse 或轻论坛），后续再做原生发帖/评论。

## 8. 里程碑与验收

| 阶段 | 交付 | 验收（真机或模拟器 + 日志/截屏） |
|---|---|---|
| M0 | 本规划冻结 + 关键决策（见 §10） | 用户确认；同步 `ROADMAP.md` |
| M1 | Android 构建环境（JDK + Android SDK + Gradle）与「赫普服务」壳 APK | 可安装；设置 → 账号 出现「赫普」；设置中心可开 |
| M2 | 离线 HUG 安装（本地文件选择 → 校验 → staging 安装 → 列表/详情/卸载） | 装一个 HUG、列表可见、卸载干净 |
| M3 | 运行层路线 A：arm64 `hello`（CLI）跑通，再一个原生图形程序上屏 | 手机关屏/旋转/后台返回后正常；崩溃有日志 |
| M4 | ~~在线商店（需服务端）~~ → **改为 M4-lite 静态应用源**：repo.json 索引 + HTTPS 静态源（GitHub Release 预置示例源）+ SHA-256 校验 + 更新（无服务器） | 断网/坏包/空间不足都有明确中文提示；详见 `M4_APP_SOURCE_DESIGN_2026-12-25.md` |
| M5 | 开发者申请、Web 控制台上传上架 | 一个真实包走完申请→上传→审核→上架→用户端可见可装 |
| M6 | 第三方 SDK + 社区接入 | 一个示例安卓 App 通过 AIDL 调起安装/查询 |
| M7（后） | x86_64 运行层兼容块 | 兼容清单内应用可跑，清单外明确拒绝 |

## 9. 风险与边界

1. **设置入口的预期管理**：没有 root/系统签名就只能在「账号」和「应用信息」里出现；宣传与引导必须按真实行为写。
2. **原生运行是最大变量**：A1 先花最小成本验证（编译一个 arm64 静态 ELF、在真机/模拟器上从 app 私有目录之外启动），再决定投入。
3. **Android seccomp/沙箱**：部分 syscall 缺失会让运行时崩溃；按 trace 逐项补，不预设“肯定能跑”。
4. **HUG3 未实现**：当前只有 HUG2（单 ELF64 + 资源、≤64MB）；M2 先按 HUG2 单文件包跑通，M3 起推进 HUG3。
5. **免责与版权**：游戏/软件内容需要开发者自证授权；未签名包默认警告，验签失败拒绝安装。
6. **不阻塞 HepuOS 主线**：Android 版是新增方向；需要内核/TCC 的改动回主线排期，不在本线私改。

## 10. 已确认的决策（M0，2026-12-25）

- ✅ 设置入口：接受「账号类型 + 赫普设置中心 + 应用内设置」方案（不 root，不做假系统入口）。
- ✅ arm64：先用现成交叉编译器（clang / aarch64-linux-musl gcc）验证，TCC arm64 后补。
- ✅ 第一版范围：**先做服务**（APK 壳 + 设置中心 + 本地账号 + 离线安装 HUG），在线商店放到 M4。
- ✅ 安卓版本下限：**Android 8.0（API 26）及以上均可安装**（`minSdk 26`，`targetSdk 34`）。

进度：M1 + M2 的 0.1.0 已完成（见 [HPS 0.1 状态](../status/HPS_0_1_ANDROID_SERVICE_2026-12-25.md)），真机首测发现启动闪退，0.1.1 修复并加 Robolectric 冒烟与闪退诊断页（见 [HPS 0.1.1 状态](../status/HPS_0_1_1_FIX_CRASH_2026-12-25.md)）；0.1.2 在设置中心加「赫普OS」卡片与主项目/镜像链接（见 [HPS 0.1.2 状态](../status/HPS_0_1_2_LINK_TO_HEPUOS_2026-12-25.md)）；0.1.3 按赫普 VI 规范（BRAND_GUIDE）重做外观与官方 HEPU 图标（见 [HPS 0.1.3 状态](../status/HPS_0_1_3_BRAND_UI_2026-12-25.md)、[设计落地说明](../DESIGN.md)）；0.1.4 新增通知栏快捷开关（TileService）与设置中心「系统里的位置」说明（见 [HPS 0.1.4 状态](../status/HPS_0_1_4_SYSTEM_ENTRY_2026-12-25.md)）；0.2.0 起进入 M3-A1：zig（aarch64-linux-musl 目标）交叉编出 arm64 静态 hello 与运行层加载器 libhpe_runner.so，新增 arm64 示例包 samples/sample-hello-arm64.hug、NativeRunner 与 RunActivity 运行页（见 [HPS 0.2.0 状态](../status/HPS_0_2_0_M3_A1_ARM64_RUNNER_2026-12-25.md)）；真机 0.2.0 结果：`libhpe_runner.so` 能从 native 库目录被 exec，但被运行程序的三种 exec 全被拒（EACCES）；0.2.1 在运行层加「进程内 ELF 装载」回退（execmem 探测 + 映射 PT_LOAD + 新栈/auxv + 跳 e_entry），见 [HPS 0.2.1 状态](../status/HPS_0_2_1_INPROC_LOADER_2026-12-25.md)；真机 0.2.1 结果：execmem 探测通过但跳转后 SIGSEGV（退出码 139），根因是加载器自身镜像也在 0x1000000，与 HUG 程序装载区间重叠被 MAP_FIXED 覆盖；0.2.2 把加载器改链 0x60000000（`-Wl,--image-base`），装载前查 /proc/self/maps 冲突即报错退出，装载放 fork 子进程并装崩溃处理器，见 [HPS 0.2.2 状态](../status/HPS_0_2_2_INPROC_BASE_CONFLICT_2026-12-25.md)；真机 0.2.2 结果：**成功**——`HELLO-NATIVE-OK`、退出码 0（华为 EMUI，内核 Linux 5.10.43 aarch64），M3-A1 完成；下一步 A2（工具链 --target android-arm64）/A3（图形上屏与输入）。

### 原始待确认项（已决，留档）

1. 第一版是否接受「账号类型」作为设置入口（不 root 的唯一正路），还是目标机型另有定制/预装渠道？
2. arm64 路线 A1 先用现成交叉编译器（clang/gcc）编 arm64 验证，TCC arm64 后补——是否同意？
3. 第一版范围：先做「APK 壳 + 设置中心 + 离线安装 HUG」（不联网），还是把在线商店一起做？

## 11. 关联文档（HepuOS 主仓库中的文档）

- [HUG 格式规范](https://github.com/midongsang/hepu-os/blob/main/docs/specs/HUG_FORMAT.md)
- [NATIVE_ABI](https://github.com/midongsang/hepu-os/blob/main/docs/specs/NATIVE_ABI.md)
- [原生工具链指南](https://github.com/midongsang/hepu-os/blob/main/docs/guides/NATIVE_SDK.md)
- [Linux 游戏与软件安装规范化](https://github.com/midongsang/hepu-os/blob/main/docs/planning/LINUX_SOFTWARE_INSTALL_PLAN_2026-12-21.md)（HUG3 / I0–I6）
- [原生工具链路线](https://github.com/midongsang/hepu-os/blob/main/docs/planning/NATIVE_TOOLCHAIN_ROADMAP_2026-12-16.md)（G1–G5）
- [路线图](https://github.com/midongsang/hepu-os/blob/main/docs/planning/ROADMAP.md)
A3 设计（2026-12-25 提出，待评审）：[A3 共享画布 + 输入环设计](A3_GFX_SHARED_CANVAS_DESIGN_2026-12-25.md) —— 共享文件（控制页 + 双缓冲帧存 + 64 条事件环）经 `HEPU_UX_SHM` 路径传给程序，程序侧 `hepu_ux.h` 纯 `mmap` 写像素，App 侧 `DisplayActivity` 轮询 `frame_seq` 贴图并写触摸/按键事件；里程碑 A3-1（SDK+示例+宿主模拟）→ A3-2（DisplayActivity+单测）→ A3-3（真机）。

A3 进度（2026-12-25）：A3-1 + A3-2 已做进 0.3.0（`hepu_ux.h/.c`、`hello_gfx`、`ux_host_sim` 宿主模拟通过、`UxSession`/`DisplayActivity` 接入、29 项单测通过），见 [HPS 0.3.0 状态](../status/HPS_0_3_0_M3_A3_SHARED_CANVAS_2026-12-25.md)；0.3.1 真机上屏+触摸跑通但 R/B 互换 → 0.3.2 像素格式改为按本机 Bitmap 内存序自动 RGBA8888/BGRA8888，**真机复测成功（赫普蓝/进化绿/浅灰/琥珀十字线正确，FRAME 335、EVENTS 110、TOUCH 521 1018）—— M3-A3 完成**，见 [HPS 0.3.2 状态](../status/HPS_0_3_2_COLOR_ORDER_2026-12-25.md)。

A2 进度（2026-12-25）：hepu-os 提交 `f14df23` 给 `hbuild` 加了 `--target android-arm64`（外部 zig 交叉编译 + `pack` 写 arm64 manifest/session），`hug` ELF 检查接受 aarch64；hepu-service 已用 `HugParser` 验证其产物 `samples/sample-hbuild-android.hug`，见 [HPS A2 状态](../status/HPS_A2_HBUILD_ANDROID_TARGET_2026-12-25.md)。真机运行待用户确认。

A4 进度（2026-12-25）：0.4.0 完成运行层收口——崩溃示例 `samples/sample-crash-arm64.hug`、日志回传 `RunLogStore`（`files/logs/<appId>.log`，RunActivity 显示已保存提示）、10 次连续启动/退出 + 10 次崩溃捕获宿主自测通过（`tools/native/stress-runner.sh`），见 [HPS 0.4.0 状态](../status/HPS_0_4_0_M3_A4_RUNNER_API_2026-12-25.md)；**真机复测成功（0.4.0 截图：崩溃退出码 139、signal 11 诊断、日志已保存提示），M3 全部闭环**；M4 因没有服务器改为静态应用源；0.6.0 = 国内镜像优先自动回退（gh-proxy → ghproxy → GitHub）+ 检查更新（update.json，Release `v0.6.0` 托管示例源与更新清单），见 [M4 设计](M4_APP_SOURCE_DESIGN_2026-12-25.md) 与 [HPS 0.6.0 状态](../status/HPS_0_6_0_MIRROR_AND_SELF_UPDATE_2026-12-25.md)；本机验证完成；真机已验证「检查更新=已是最新 0.6.0」与共享画布运行，商店列表截图与自更新下载安装待补验。
