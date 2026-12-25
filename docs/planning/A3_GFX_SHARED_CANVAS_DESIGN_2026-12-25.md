---
title: "M3-A3 设计：共享画布（共享帧缓冲 + 输入环）—— 让 HUG 原生程序在安卓手机上上屏与响应触摸/按键"
status: proposed
date: 2026-12-25
owner: planning
related:
  - docs/planning/ANDROID_HEPU_SERVICE_PLAN_2026-12-25.md
  - docs/status/HPS_0_2_2_INPROC_BASE_CONFLICT_2026-12-25.md
---

# M3-A3 设计：共享画布 + 输入

## 1. 目标与不做的事

**目标**：赫普工具链产出的 arm64 静态 musl ELF（HUG2 包），在 0.2.2 已验证的「进程内装载」运行层下，能把画面画到手机屏幕上，并收到触摸/返回键等输入。先做一个最小、可验证的闭环：`hello_gfx.hug` 全屏显示彩条 + 文字 + 跟随手指的十字线，按返回退出。

**不做（留给后续）**：GPU/硬件加速、多窗口、音频、软键盘输入法、CJK 字体渲染（SDK 只带 5×7 ASCII 点阵）、横竖屏自适应、性能优化到 60fps 以上。

**核心选择：共享内存文件 + 纯内存写，不新增任何系统调用、不依赖特权。**
程序只做 `open/mmap(MAP_SHARED)` 后直接读写像素与事件环——这在安卓「进程内装载」下可行，在赫普OS 上也只需把「共享缓冲区」由内核换成普通文件映射，同一份 `hepu_ux.h` 两边可用。

## 2. 总体结构

```
┌──────────────────────── 安卓 App 进程（org.hepu.service）────────────────────────┐
│ DisplayActivity                                                                    │
│   ├─ SurfaceView / 自定义 View ── 显示（把 Bitmap 贴到 View）                        │
│   ├─ 共享文件  files/ux/<app_id>.shm（4096B 控制页 + fb[0] + fb[1]）── mmap ──┐    │
│   ├─ 轮询线程/Handler(8ms)：看 ctrl.frame_seq → 变了 → 拷 fb[front] → Bitmap │    │
│   ├─ onTouchEvent / dispatchKeyEvent → 写事件环 ctrl.ev[]（in_head++）        │    │
│   └─ ProcessBuilder: libhpe_runner.so <elf>   env: HEPU_UX_SHM=<shm 路径>     │    │
└──────────────────────────────────────────────────────────────────────────────┼────┘
                                                                               │ mmap MAP_SHARED
┌──────────────────── 加载器子进程（libhpe_runner.so，进程内装载）──────────────┼────┐
│  hepu-runner → fork → 装载 HUG 的 hello_gfx → 跳 e_entry                      │    │
│  hello_gfx 用 hepu_ux.h：open(getenv("HEPU_UX_SHM")) → mmap → 画 fb[back] →  │◀───┘
│  present（front=back, frame_seq++）→ poll 事件环 → 循环                        │
└──────────────────────────────────────────────────────────────────────────────────┘
```

为什么不是 fd 传递：Java 的 `ProcessBuilder` 不能把 fd 传给子进程；`/proc/<app_pid>/fd/N` 又要过 ptrace 可读写检查（非调试应用可能被拒）。普通共享文件用路径传递，零假设、零权限。若实测拷贝/写回成为瓶颈，v2 再换 ashmem/memfd + 抽象 Unix socket 传 fd（`SCM_RIGHTS`），对程序侧接口不变。

## 3. 共享文件布局（小端）

```
偏移 0                     4096 字节        hepu_ux_ctrl_t（控制页）
偏移 4096                  stride*height    fb[0]
偏移 4096 + stride*height  stride*height    fb[1]
```

- 像素格式 `format = 1`（RGBA8888，**2026-12-25 0.3.2 勘误**：原写 XRGB8888/字 `0xAARRGGBB`，真机 0.3.0 实测 R/B 互换——安卓 `Bitmap(ARGB_8888).copyPixelsFromBuffer` 的 Skia 内存序是 **R,G,B,A**）：内存字节序 R,G,B,A，32 位小端字 = `0xAABBGGRR`，程序用 `HEPU_UX_RGBA(r,g,b)` 生成；**A 忽略**（App 端 `Bitmap.setHasAlpha(false)`）。`copyPixelsFromBuffer` 直拷。
- `stride = width * 4`（v1 不做行对齐填充）。
- 默认 `width × height` = 显示 View 的像素尺寸（1:1，不做缩放）；App 端 `drawBitmap` 以 1:1 贴到 View（若 View 尺寸变化则重设画布并重启程序）。

### 3.1 控制页 `hepu_ux_ctrl_t`（全部 4 字节对齐的无符号 32 位字）

```c
#define HEPU_UX_MAGIC   0x31585548u   /* "HUX1" 小端 */
#define HEPU_UX_VERSION 1u
#define HEPU_UX_EV_CAP  64

struct hepu_ux_event {          /* 16 字节 */
    uint16_t type;              /* 1=TOUCH_DOWN 2=TOUCH_MOVE 3=TOUCH_UP 4=TOUCH_CANCEL 5=KEY_DOWN 6=KEY_UP */
    uint16_t code;              /* 触摸为 0；按键 v1 直接透传 Android keyCode，后续映射赫普键值 */
    int32_t  x, y;              /* 画布坐标（已按 View 尺寸换算） */
    uint32_t seq;               /* 事件序号（从 1 递增） */
};

struct hepu_ux_ctrl {
    uint32_t magic;             /* HEPU_UX_MAGIC */
    uint32_t version;           /* HEPU_UX_VERSION */
    uint32_t width, height, stride, format;   /* format=1 XRGB8888 */
    uint32_t fb_offset[2];      /* fb[0]=4096, fb[1]=4096+stride*height */
    volatile uint32_t front;       /* 0/1：App 应显示的缓冲；由程序在 present 时写 */
    volatile uint32_t frame_seq;   /* present 计数（release 递增）；App 以此判断新帧 */
    volatile uint32_t quit;        /* App 置 1 → 请程序尽快退出（返回键/切后台/销毁） */
    volatile uint32_t in_head;     /* 事件环生产者位置（App 写，单调递增） */
    volatile uint32_t in_tail;     /* 事件环消费者位置（程序写，单调递增） */
    uint32_t reserved[2];
    struct hepu_ux_event ev[HEPU_UX_EV_CAP];
    uint8_t  pad[4096 - 60 - 16*HEPU_UX_EV_CAP];   /* 15 个字=60B 头 + 64×16B 事件 = 1084B → 补 3012B 到 4096 */
};
```

**双缓冲与发布协议**

- 程序始终画 `back = 1 - front`；画完调用 `present`：`front = back; __atomic_fetch_add(&frame_seq, 1, __ATOMIC_RELEASE);`
- App 轮询线程：`__atomic_load(&frame_seq, ACQUIRE)` 变了 → 读 `front` → 把 `fb[front]` 整块拷进 `Bitmap` → `view.invalidate()`。单缓冲会有撕裂，双缓冲免锁不撕裂（最多多显示一帧）。
- 轮询节奏：`Handler.postDelayed(…, 8ms)`（约 120Hz 检查，实际帧率由程序 present 频率决定）；App 在前台才轮询。

**事件环**

- 容量 64，`in_head - in_tail` 为未读条数；满（=64）时 App 丢弃最旧或直接丢弃新事件（v1：丢新事件，避免覆盖未读）。
- 程序侧 `hepu_ux_poll()`：`tail != head` 则读出 `ev[tail % CAP]` 并 `tail++`（`__ATOMIC_ACQUIRE`/`RELEASE`）。
- `seq` 由 App 写，便于丢事件检测。
- App 端对齐 32 位 `ByteBuffer.getInt/putInt` 读写（页缓存跨进程一致；字段为对齐字，不追求 Java 内存模型级别保证，v1 可接受）。

## 4. 程序侧 SDK（`tools/sdk/hepu_ux.h` + `hepu_ux.c`，无依赖，musl 静态可编）

```c
typedef struct hepu_ux hepu_ux_t;

hepu_ux_t *hepu_ux_open(void);                  /* 读 env HEPU_UX_SHM → open → mmap；校验 magic/version/几何；失败返回 NULL */
uint32_t  *hepu_ux_begin(hepu_ux_t *ux);        /* 返回后台缓冲（画这里） */
void       hepu_ux_present(hepu_ux_t *ux);      /* 发布一帧 */
int        hepu_ux_poll(hepu_ux_t *ux, struct hepu_ux_event *ev);  /* 有事件返回 1 */
int        hepu_ux_should_quit(hepu_ux_t *ux);  /* ctrl->quit != 0 */
uint32_t   hepu_ux_width(const hepu_ux_t *ux);
uint32_t   hepu_ux_height(const hepu_ux_t *ux);
void       hepu_ux_close(hepu_ux_t *ux);

/* 极简绘制助手（纯 CPU 写像素，SDK 自带） */
void hepu_ux_fill_rect(hepu_ux_t *ux, uint32_t *fb, int x, int y, int w, int h, uint32_t argb);
void hepu_ux_draw_text5x7(hepu_ux_t *ux, uint32_t *fb, int x, int y, const char *ascii, uint32_t argb, int scale);
```

约定：
- 程序判断自己是否在图形会话：`getenv("HEPU_UX_SHM") != NULL`，否则退回纯文字（RunActivity）。
- 程序应当每帧至少调一次 `hepu_ux_poll`（或在等输入），并把 `hepu_ux_should_quit` 纳入退出条件；App 在 `quit` 后 1.5s 仍未退出则 `destroy()` 子进程。
- HUG manifest 约定：`"session": "display"` 表示图形会话应用（0.2.x 的示例都是 `"none"`）。App 的「运行」：`session == "display"` → `DisplayActivity`，否则 `RunActivity`。

## 5. 示例程序 `hello_gfx`（`tools/native/hello_gfx.c`，`samples/sample-gfx-arm64.hug`）

- `app_id: com.hepu.sample.gfx`，`session: "display"`，`target_arch: ["arm64"]`，`min_memory_mb: 64`。
- 画面：背景三色条（赫普蓝 `#1A365D` / 进化绿 `#00C9A7` / 浅灰 `#F5F7FA`）+ 左上角 5×7 点阵文字 `HEPU GFX OK`、`frame N`、`touch x,y`、`size WxH`；手指按下/移动处画一个 30px 十字线（`TOUCH_DOWN/MOVE/UP` 更新位置）。
- 运行 `HEPU_GFX_SECONDS`（默认 30 秒）或 `quit` 或返回键后正常退出 0；每帧 `usleep(16000)` 约 60 次/秒 present（v1 不测帧率，先看能否显示）。
- 输出仍打印 `HELLO-GFX-OK frames=…` 到 stdout（App 在后台读走管道，避免写满阻塞）。

## 6. App 侧改动（0.3.0）

| 文件 | 改动 |
|---|---|
| `NativeRunner.kt` | 抽出「启动」：`start(context, elf, env: Map<String,String>) → RunningProcess`（含 stdout/stderr 收集线程、`waitFor(timeout)`、`destroy()`）；`run()` 改为基于它。增加 `runWithEnv`。 |
| `UxSession.kt`（新） | 共享文件创建/映射（`RandomAccessFile.setLength` + `FileChannel.map(READ_WRITE)`）、`ByteBuffer` 读写 ctrl、写事件、读 `frame_seq/front/quit`、`copyFrame(bitmap)`。纯 JVM 可测（本机单测直接对文件 mmap 验证协议）。 |
| `DisplayActivity.kt`（新） | 全屏 `SurfaceView` 或自绘 `View`；`onCreate`：建 UxSession → 起 `start(elf, env("HEPU_UX_SHM"→path))` → 每 8ms 轮询拷贝帧 → `invalidate()`；`onTouchEvent`/`dispatchKeyEvent` → `uxSession.pushEvent`；返回键/`onDestroy`：`ctrl.quit=1`，1.5s 后 `destroy`；进程退出后 `finish()`（异常退出则带着日志跳到 `RunActivity` 显示）。 |
| `AppListActivity.kt` | 详情显示 `session`；`session == "display"` 时按钮「运行」进 `DisplayActivity`，否则进 `RunActivity`。 |
| `AndroidManifest.xml` | 注册 `DisplayActivity`（`exported=false`，`theme=HepuTheme`，`configChanges` 让旋转时不重建 v1 可不加，最小化处理：锁竖屏 `screenOrientation="portrait"`）。 |

## 7. 安全与边界

- `UxSession` 只创建/映射 `filesDir/ux/<app_id>.shm`（app_id 已过 `HugParser` 校验）；程序拿到的只是这个路径；`hepu_ux_open` 校验 `magic/version/几何` 与文件大小，不合法拒绝。
- 程序崩溃：加载器的崩溃处理器照旧把 `signal/pc` 打到 stderr；`DisplayActivity` 结束后把这些日志交给 `RunActivity` 展示，便于真机反馈。
- 程序无限循环不退出：App `destroy()`；返回键总是能退出（App 自己判断，程序不配合也会被结束）。
- `copyFrame` 的整帧拷贝：1080×2400×4 ≈ 10MB/帧，`Bitmap.copyPixelsFromBuffer` 预计 3–6ms，v1 可接受；实测慢再考虑 ashmem + JNI `ANativeWindow`。

## 8. 验证计划

**本机（不需真机）**
1. `UxSession` 单测（JVM，真实文件）：建会话 → 断言文件大小/ctrl 字段；模拟「程序」在同一文件上写像素 + `present`（`front` 切换、`frame_seq++`）→ App 侧 `copyFrame` 到 Bitmap → 断言像素；写事件环 → 「程序」读回；`quit` 置位可读。Robolectric 渲染一张「DisplayActivity 收到帧后」的截图作外观证据。
2. `hepu_ux.c` 宿主自测：x86_64 musl 版 `hello_gfx` + `tools/native/ux_host_sim.c`（创建 shm、跑 runner、按 `frame_seq` 读 `fb[front]` 存 PPM，并注入几条触摸事件）→ 用 Python/PIL 把 PPM 读回核对色块与十字位置。这是**不依赖真机**地验证“程序真的在前台缓冲画对了”。
3. `hug pack` + `hug verify` 出 `samples/sample-gfx-arm64.hug`；单测解析（arch=arm64、session=display）。

**真机（用户）**
- 装 0.3.0 → 「安装本地 HUG 包」选 `sample-gfx-arm64.hug` → 「已安装应用」点它 →「运行」→ 期望：全屏三色条 + `HEPU GFX OK` 文字，手指划动时十字线跟随，`frame N` 在跳；返回键退出回到应用。
- 失败时：若黑屏但有日志（程序崩溃/超时），页面会带 `hepu-runner[inproc]` 诊断；若画面错位/花屏，核对 `width/height/stride` 与 View 尺寸。

## 9. 里程碑拆分

| 步 | 内容 | 产出 |
|---|---|---|
| A3-1 | `hepu_ux.h/.c` + `hello_gfx.c` + 宿主 `ux_host_sim.c` + 打包出 `sample-gfx-arm64.hug` | 本机 PPM 证据 |
| A3-2 | `UxSession` + `NativeRunner.start` + `DisplayActivity` + AppList/Manifest 接入 + 单测/Robolectric 渲染 | APK 0.3.0 |
| A3-3 | 真机验证；按反馈修（撕裂/慢/坐标/按键） | 真机截图 |
| A3-4（后） | 性能：ashmem/memfd + SCM_RIGHTS、ANativeWindow 直写；CJK 点阵字体包；横屏/旋转 | — |

## 10. 风险

| 风险 | 说明 | 对策 |
|---|---|---|
| 共享文件写回/页缓存性能 | 1080×2400 双缓冲 21MB 在 /data 上的 mmap 写入 + 写回 | 先测；不行改 ashmem/memfd（接口不变，只换 App 侧映射与传参） |
| 大屏高分辨率内存 | 2×10.4MB + Bitmap 10.4MB ≈ 31MB | v1 画布默认 View 像素尺寸；可加 `display.width` 上限（≤720 宽时按比例缩） |
| 无 GPU 时 `drawBitmap` 慢 | 1080p 每帧整图上传 | v1 接受；后续 `SurfaceView.lockCanvas` + `drawBitmap` 或 `ANativeWindow` |
| 程序不响应 quit | 死循环 | App `destroy()` 子进程 |
| 安卓按键与赫普键值不同 | 输入法/组合键 | v1 透传 Android keyCode，仅支持返回键/音量键等；后续映射表 |