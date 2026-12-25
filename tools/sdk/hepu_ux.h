/*
 * 赫普服务 · 共享画布程序侧 SDK（M3-A3）
 *
 * 约定见 docs/planning/A3_GFX_SHARED_CANVAS_DESIGN_2026-12-25.md：
 *   - 共享文件（4096B 控制页 + fb[0] + fb[1]）的路径由环境变量 HEPU_UX_SHM 传入；
 *   - 程序只做 open + mmap(MAP_SHARED)，直接往后台缓冲写 RGBA8888 像素
 *     （内存字节 R,G,B,A；32 位小端字 = 0xAABBGGRR，用 HEPU_UX_RGBA(r,g,b) 生成；A 忽略）；
 *   - hepu_ux_present() 切换 front 并递增 frame_seq，App 侧据此贴图；
 *   - 触摸/按键事件由 App 写入控制页里的事件环，程序用 hepu_ux_poll() 取。
 * 头文件与实现均为纯 C（无 libc 之外的依赖），musl 静态与 glibc 宿主都能编。
 */
#ifndef HEPU_UX_H
#define HEPU_UX_H

#include <stdint.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

#define HEPU_UX_MAGIC            0x31585548u /* "HUX1" 小端 */
#define HEPU_UX_VERSION          1u
/* 像素格式（由 App 按本机 Bitmap 的实际内存序写入 ctrl.format，程序用 hepu_ux_color() 生成颜色即可）：
 *   1 = RGBA8888：内存字节序 R,G,B,A（小端字 0xAABBGGRR）——0.3.1 真机（华为 EMUI）实测就是这个序，
 *       原 0.3.0 直接写 0xFFRRGGBB 导致 R/B 互换（蓝变棕、琥珀变青）；
 *   2 = BGRA8888：内存字节序 B,G,R,A（小端字 0xAARRGGBB）——部分老设备/模拟器的 Skia 内存序。 */
#define HEPU_UX_FORMAT_RGBA8888  1u
#define HEPU_UX_FORMAT_BGRA8888  2u
#define HEPU_UX_CTRL_SIZE        4096u
#define HEPU_UX_EV_CAP           64u

/* 事件类型 */
#define HEPU_UX_EV_TOUCH_DOWN    1
#define HEPU_UX_EV_TOUCH_MOVE    2
#define HEPU_UX_EV_TOUCH_UP      3
#define HEPU_UX_EV_TOUCH_CANCEL  4
#define HEPU_UX_EV_KEY_DOWN      5
#define HEPU_UX_EV_KEY_UP        6

struct hepu_ux_event {          /* 16 字节 */
    uint16_t type;
    uint16_t code;              /* 触摸为 0；按键 v1 透传 Android keyCode */
    int32_t  x, y;              /* 画布坐标（像素） */
    uint32_t seq;               /* 事件序号（从 1 递增） */
};

struct hepu_ux_ctrl {           /* 4096 字节：先 15 个字（60B），再 64 条事件，再补零到 4096 */
    uint32_t magic;
    uint32_t version;
    uint32_t width, height, stride, format;
    uint32_t fb_offset[2];
    volatile uint32_t front;       /* 0/1：当前可显示缓冲 */
    volatile uint32_t frame_seq;   /* present 计数 */
    volatile uint32_t quit;        /* 1 = 请程序退出 */
    volatile uint32_t in_head;     /* 事件环生产者位置（App 写） */
    volatile uint32_t in_tail;     /* 事件环消费者位置（程序写） */
    uint32_t reserved[2];
    struct hepu_ux_event ev[HEPU_UX_EV_CAP];
    uint8_t  pad[HEPU_UX_CTRL_SIZE - 60u - 16u * HEPU_UX_EV_CAP];
};

#if defined(__STDC_VERSION__) && __STDC_VERSION__ >= 201112L
_Static_assert(sizeof(struct hepu_ux_event) == 16, "hepu_ux_event must be 16 bytes");
_Static_assert(sizeof(struct hepu_ux_ctrl) == HEPU_UX_CTRL_SIZE, "hepu_ux_ctrl must be 4096 bytes");
#endif

/* 颜色：按 R,G,B 书写，返回格式 1（RGBA8888）下的像素字（0xAABBGGRR） */
#define HEPU_UX_RGBA(r, g, b) ((uint32_t)(0xFF000000u | ((uint32_t)(b) << 16) | ((uint32_t)(g) << 8) | (uint32_t)(r)))

typedef struct hepu_ux {
    int       fd;
    uint8_t  *base;          /* mmap 起始地址 */
    size_t    size;          /* 映射长度 */
    struct hepu_ux_ctrl *ctrl;
    uint32_t  width, height, stride;
    uint32_t  format;        /* 1=RGBA8888, 2=BGRA8888（来自 ctrl.format） */
    uint32_t  back;          /* 当前正在画的后台缓冲下标 */
} hepu_ux_t;

/* 按画布像素格式把 R,G,B 变成要写进帧缓冲的 32 位字（A 恒为 0xFF，App 端忽略 A） */
static inline uint32_t hepu_ux_color(const hepu_ux_t *ux, uint32_t r, uint32_t g, uint32_t b)
{
    if (ux->format == HEPU_UX_FORMAT_RGBA8888)
        return 0xFF000000u | ((b & 0xFFu) << 16) | ((g & 0xFFu) << 8) | (r & 0xFFu);
    return 0xFF000000u | ((r & 0xFFu) << 16) | ((g & 0xFFu) << 8) | (b & 0xFFu);
}

/* 打开共享画布（读 HEPU_UX_SHM 并校验 magic/version/几何）。失败返回 NULL。 */
hepu_ux_t *hepu_ux_open(void);

/* 返回后台缓冲地址（程序往这里画 width*height 个 RGBA8888 像素，stride=width*4；颜色用 HEPU_UX_RGBA） */
uint32_t  *hepu_ux_begin(hepu_ux_t *ux);

/* 发布一帧：front = back，frame_seq++ */
void       hepu_ux_present(hepu_ux_t *ux);

/* 取一条输入事件：有返回 1（可连续调用直到返回 0） */
int        hepu_ux_poll(hepu_ux_t *ux, struct hepu_ux_event *out);

/* App 请求退出（quit 置 1）返回非 0 */
int        hepu_ux_should_quit(hepu_ux_t *ux);

static inline uint32_t hepu_ux_width(const hepu_ux_t *ux)  { return ux->width; }
static inline uint32_t hepu_ux_height(const hepu_ux_t *ux) { return ux->height; }
static inline uint32_t hepu_ux_stride(const hepu_ux_t *ux) { return ux->stride; }
static inline uint32_t hepu_ux_format(const hepu_ux_t *ux) { return ux->format; }

void       hepu_ux_close(hepu_ux_t *ux);

/* 极简绘制助手：填充矩形 / 5x7 ASCII 点阵文字（仅大写字母、数字与少量符号；小写自动转大写） */
void hepu_ux_fill_rect(hepu_ux_t *ux, uint32_t *fb, int x, int y, int w, int h, uint32_t argb);
void hepu_ux_draw_text5x7(hepu_ux_t *ux, uint32_t *fb, int x, int y, const char *text, uint32_t argb, int scale);

#ifdef __cplusplus
}
#endif

#endif /* HEPU_UX_H */