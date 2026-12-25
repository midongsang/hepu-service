# HPS 0.3.0 · M3-A3 共享画布（共享帧缓冲 + 输入事件环）—— 待真机验证

- 日期：2026-12-25
- 版本：0.3.0（versionCode 9）
- 设计：`docs/planning/A3_GFX_SHARED_CANVAS_DESIGN_2026-12-25.md`
- 证据目录：`docs/status/evidence-hps-0-3-0-2026-12-25/`
- 状态：**本机验证通过（宿主模拟 + 29 项单测）；真机未验证**——等用户装 0.3.0 + `sample-gfx-arm64.hug` 反馈截图。

## 1. 做了什么（A3-1 + A3-2）

| 文件 | 内容 |
|---|---|
| `tools/sdk/hepu_ux.h` / `.c` | 程序侧 SDK：`hepu_ux_open/begin/present/poll/should_quit/close` + `fill_rect` + `draw_text5x7`（纯 C，无依赖）。共享文件布局：4096B 控制页（`magic="HUX1"`、版本、宽高、stride、format=XRGB8888、fb_offset[2]、front、frame_seq、quit、in_head、in_tail、ev[64]）+ fb[0] + fb[1]。 |
| `tools/native/hello_gfx.c` | 示例：三色条（赫普蓝/进化绿/浅灰）+ 点阵文字（`HEPU GFX OK`、`FRAME n`、`SIZE WxH`、`EVENTS n`、`TOUCH x,y`）+ 跟随触摸的琥珀色十字线；`HEPU_GFX_SECONDS` 默认 30 秒；结束打印 `HELLO-GFX-OK frames=… events=… size=…`。 |
| `tools/native/manifest-gfx-arm64.json` | `com.hepu.sample.gfx` 1.0.0，entry `bin/hello_gfx`，`session=display`，`target_arch=["arm64"]`。 |
| `tools/native/ux_host_sim.c` | 宿主模拟器：建共享文件 → 起宿主版加载器进程内装载宿主版 hello_gfx → 按 `frame_seq` 抓前台缓冲存 PPM → 中途注入 TOUCH_DOWN/MOVE/UP → 校验像素与退出码。 |
| `tools/native/verify-ux-host.sh` | 编宿主产物（zig x86_64-linux-musl 版 hello_gfx、gcc 版加载器、ux_host_sim）并运行，输出到证据目录。 |
| `tools/native/build-native.sh` | 加步骤：arm64 编 hello_gfx → 打 `samples/sample-gfx-arm64.hug` → 跑宿主模拟。 |
| `app/.../UxSession.kt` | App 侧共享画布：`files/ux/<appId>.shm` 建文件 + `FileChannel.map`；`frameSeq()/front()/copyFrontToBitmap()/pushEvent()/requestQuit()/pendingEvents()`；`canvasSize()` 宽度上限 720 等比缩放；Bitmap ARGB_8888 + `setHasAlpha(false)`（XRGB 的 A 忽略）。 |
| `app/.../DisplayActivity.kt` | 全屏画布页：加载完成 → 建 UxSession → `NativeRunner.launch(env={HEPU_UX_SHM: …})` → 每 8ms 轮询 `frame_seq` 变化就拷前台缓冲并 `invalidate()` → 触摸映射成画布坐标写事件环 → 按键（除返回）透传 Android keyCode → 返回键 `quit`，1.5 秒不退则 `destroy()` → 异常退出/启动失败带着输出跳 `RunActivity`。`onPause` 停轮询、`onResume` 继续。 |
| `app/.../NativeRunner.kt` | 抽出 `launch(context, elf, args, env) → Launch(RunningProcess?, RunResult?)`，`RunningProcess` 提供 `isAlive/exitCodeOrNull/output/waitFor/destroy/joinReader`；`run()` 改为基于它；新增 `describeExit(exit)`。 |
| `app/.../RunActivity.kt` | 支持 `EXTRA_RESULT_*`：从 DisplayActivity 跳来直接显示已收集的失败结果，不重跑。 |
| `app/.../AppListActivity.kt` | 详情「运行」：`session == "display"` → `DisplayActivity`（带 name/elf/app_id），否则 `RunActivity`。 |
| `AndroidManifest.xml` | 注册 `DisplayActivity`（exported=false，竖屏锁定，configChanges 防重建）。 |

## 2. 本机验证（已通过）

### 2.1 宿主模拟：`evidence/ux-host-sim.txt`
- 画布 360×640 XRGB8888（stride 1440），共享文件 4096 + 2×921600 字节。
- 加载器（gcc 宿主版，`HEPU_RUNNER_FORCE_INPROC=1`）进程内装载宿主版 hello_gfx（zig x86_64-linux-musl 静态、`-no-pie`）。
- 结果：`UX-HOST-SIM OK` — exit=0，frame_seq 前进 75 帧，注入 3 条事件全部被程序消费（in_tail=3/3），首帧像素 (5,5)=`0xFF1A365D`（赫普蓝），触摸帧 (200,450)=`0xFFFFB300`（琥珀十字线中心）；程序 stdout：`HELLO-GFX-OK frames=75 events=3 size=360x640`、`last-touch=200,450`。
- 抓帧：`snap-first.ppm/png`、`snap-touch.ppm/png`（已人眼核对：三色条、点阵文字 `HEPU GFX OK / FRAME 20 / SIZE 360X640 / EVENTS 2 / HEPUOS SHARED CANVAS / TOUCH 200 50 / TAP OR DRAG ON SCREEN`、十字线在 (200,450)）。

### 2.2 单测：29/29 通过（TEST-*.xml 已归档）
- `UxSessionTest` 5：控制页头与文件尺寸、程序 present 后台缓冲后 App 拷到正确前台缓冲（含干扰色验证）、App 写事件环（type/code/x/y/seq）与程序推进 tail、环满丢新不覆盖、quit 标志与 `canvasSize()`。
- `HugParserTest` 9（新增 1）：解析 `sample-gfx-arm64.hug` — appId `com.hepu.sample.gfx`、arch arm64、session display、ELF > 10KB。
- `RenderScreenshotTest` 5（新增 1）：`ux-frame.png` — UxSession 前台缓冲经 `copyFrontToBitmap` 渲染（Robolectric 原生图形）。
- `ActivitySmokeTest` 10：原有页面冒烟未回归。

### 2.3 产物
- APK：`dist/hepu-service-0.3.0.apk`（versionCode 9 / versionName 0.3.0，含 `classes.dex` + `lib/arm64-v8a/libhpe_runner.so` 64168B，v2 签名校验见 `apksigner-verify.txt`；sha256 见 `apk-sha256.txt`）。
- 示例包：`samples/sample-gfx-arm64.hug`（50096B，ELF 49736B，arm64 静态；sha256 见 `hug-sha256.txt`），`hug verify` 通过。

## 3. 真机验证步骤（待用户）

1. 安装 `dist/hepu-service-0.3.0.apk`（覆盖安装即可）。
2. 把 `samples/sample-gfx-arm64.hug` 传到手机 → 赫普服务 →「安装本地 HUG 包」选它 →「已安装应用」里出现「赫普示例 · 共享画布」。
3. 点它 →「运行」→ 期望：全屏三色条（蓝/绿/浅灰）+ 左上白色点阵文字 `HEPU GFX OK / FRAME n / SIZE WxH / EVENTS n`，绿色条中央 `HEPUOS SHARED CANVAS`，手指按下滑动时琥珀色十字线跟随、`TOUCH x,y` 变化，`FRAME n` 在跳；约 30 秒后自动退出回列表；按返回键立即退出。
4. 异常时：若黑屏/崩溃会跳到「运行 · 赫普示例 · 共享画布」输出页显示 `hepu-runner` 诊断（信号/退出码）——请截图发回。

## 4. 已知限制 / 下一步
- 画布宽度上限 720 等比缩放（1080×2400 → 720×1600，双缓冲 9.2MB + Bitmap 4.6MB）；全屏 `View` 拉伸贴图。
- 文件型共享内存（/data mmap）未在真机测帧率；若慢/写回重，A3-4 换 ashmem/memfd + SCM_RIGHTS 或 `ANativeWindow` 直写（程序侧接口不变）。
- 返回键=请求退出（不把 BACK 作为 KEY 事件传给程序）；软键盘/输入法、音频、横屏未做。
