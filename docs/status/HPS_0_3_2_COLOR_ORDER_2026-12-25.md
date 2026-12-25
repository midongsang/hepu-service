# HPS 0.3.2 · 修复共享画布 R/B 互换（像素格式改为按本机 Bitmap 内存序自动 RGBA8888/BGRA8888）—— 待真机复测

- 日期：2026-12-25
- 版本：0.3.2（versionCode 11）
- 证据目录：`docs/status/evidence-hps-0-3-2-2026-12-25/`
- 状态：**真机复测成功（华为 EMUI，0.3.2 + 新 sample-gfx-arm64.hug）—— M3-A3 共享画布/输入真机完成**；截图 `evidence-hps-0-3-2-2026-12-25/real-device-0.3.2-success.png`。

## 1. 真机进展（0.3.1，华为 EMUI，截图 `real-device-0.3.1-display-color-swap.png`）
**上屏与输入已经跑通**：全屏三色条 + 点阵文字正常显示，`FRAME 129` 在跳、`EVENTS 61` 说明触摸事件持续被程序消费、`TOUCH 513 719` 与十字线跟着手指走、`SIZE 720X1350`（720 宽上限等比缩放生效）。
**问题**：颜色错位——赫普蓝 `#1A365D` 显示成棕色（≈ #5D361A）、进化绿 `#00C9A7` 显示成黄绿（≈ #A7C900）、琥珀十字线显示成青色：**R 与 B 互换**。

## 2. 根因
安卓 `Bitmap(ARGB_8888).copyPixelsFromBuffer()` 的 Skia 内存字节序在这台真机上是 **R,G,B,A**（Skia RGBA_8888）。
0.3.0/0.3.1 的帧缓冲按「字 `0xFFRRGGBB` 小端存储 = 内存 B,G,R,A」写，App 又原样 `copyPixelsFromBuffer`，于是 R/B 被对调。
之前的单测用 Robolectric 渲染，而 Robolectric（Android 14 jar，宿主 x86_64）的 `copyPixelsFromBuffer` 按 B,G,R,A 解释——与真机相反，所以本机测试没暴露（同一份像素写入 Robolectric 得原色、真机得换色）；宿主模拟器 `ux_host_sim` 的 PPM 读取同样按 B,G,R,A 解字，也掩盖了问题。

## 3. 修复（0.3.2）
不假设设备内存序，**由 App 实测决定并写进 `ctrl.format`**：
- `ctrl.format = 1` → **RGBA8888**（内存 R,G,B,A，小端字 `0xAABBGGRR`）；`= 2` → **BGRA8888**（内存 B,G,R,A，小端字 `0xAARRGGBB`）。
- `UxSession.detectFormat()`：把 4 字节 `[0x11,0x22,0x33,0xFF]` 用 `copyPixelsFromBuffer` 拷进 1×1 ARGB_8888 Bitmap，再 `getPixel`：`0xFF112233` → RGBA8888；`0xFF332211` → BGRA8888。探测走的就是显示用的同一条 API，真机实测得 1，Robolectric 得 2，各自自洽。
- 程序侧 `hepu_ux.h`：`hepu_ux_color(ux, r, g, b)` 按 `ux->format` 生成像素字；`HEPU_UX_RGBA` 宏保留为格式 1 下的字；`hepu_ux_open` 只接受 format 1/2。
- `hello_gfx.c`：六个颜色常量改用 `hepu_ux_color()` 生成；结尾打印 `format=N`。
- `ux_host_sim.c`：模拟器以 format 1（RGBA8888）建画布，PPM 取色按字 `0xAABBGGRR` 正确解出 R,G,B；校验仍比对 ARGB（赫普蓝 `0xFF1A365D`、琥珀 `0xFFFFB300`）。
- `UxSessionTest` / `RenderScreenshotTest`：像素字按 `session.format` 编码，期望 `Bitmap.getPixel` 得到正确 ARGB（若再互换会失败）。
- 设计文档像素格式一节已勘误（`docs/planning/A3_GFX_SHARED_CANVAS_DESIGN_2026-12-25.md` §3）。

## 4. 本机验证
- 宿主模拟：`UX-HOST-SIM OK` —— 75 帧、事件 3/3、首帧 (5,5) ARGB=0xFF1A365D（赫普蓝；帧缓冲字 0xFF5D361A）、触摸帧 (200,450) ARGB=0xFFFFB300（琥珀）。
- 单测 30/30：`ActivitySmokeTest` 10、`HugParserTest` 9、`RenderScreenshotTest` 5、`UxSessionTest` 6（含格式探测自洽的像素拷贝断言）。
- 产物：`dist/hepu-service-0.3.2.apk`（versionCode 11 / 0.3.2；sha256 见 `sha256.txt`）；示例包已重打：`samples/sample-gfx-arm64.hug`（**需与 0.3.2 APK 一起更新**，旧 0.3.1 包里的 hello_gfx 颜色字仍是错的）。

## 5. 真机复测步骤
1. 安装 `dist/hepu-service-0.3.2.apk`。
2. 把新的 `samples/sample-gfx-arm64.hug` 传到手机 →「安装本地 HUG 包」覆盖安装「赫普示例 · 共享画布」。
3. 「运行」→ 期望：三色条为 **深蓝 #1A365D / 青绿 #00C9A7 / 浅灰**，十字线为**琥珀色**，其余与 0.3.1 一致（帧计数、事件计数、触摸坐标）。
4. 若仍有异常请截图发回（运行页诊断会带 `format=N` 的 stdout 输出）。

## 6. 真机复测结果（0.3.2，华为 EMUI，截图 `real-device-0.3.2-success.png`）
- 颜色正确：赫普蓝 `#1A365D`（深蓝）/ 进化绿 `#00C9A7`（青绿）/ 浅灰 `#F5F7FA`；十字线琥珀色；左上白色点阵文字 `HEPU GFX OK`。
- `FRAME 335`、`EVENTS 110`、`TOUCH 521 1018`、`SIZE 720X1350`：帧在跳、触摸事件持续被程序消费、坐标随手指更新，十字线画在对应位置（浅灰区右中）。
- 结论：M3-A3（共享画布 = 共享帧缓冲双缓冲 + 输入事件环 + hepu_ux SDK）在未 root 普通安卓手机上**真机跑通**；0.3.0 ENOENT、0.3.1 R/B 互换两个真机问题均已修复并归档。
