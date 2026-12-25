/*
 * 赫普服务 · M3-A3 共享画布示例 hello_gfx（arm64 静态 ELF）
 * 通过 tools/sdk/hepu_ux.h 往共享帧缓冲画三色条 + 5x7 点阵文字，并跟随触摸画十字线。
 * 环境变量：HEPU_UX_SHM（App 传入的共享文件路径）、HEPU_GFX_SECONDS（运行秒数，默认 30）。
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "../sdk/hepu_ux.h"


static double now_sec(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double)ts.tv_sec + (double)ts.tv_nsec / 1e9;
}

int main(void)
{
    hepu_ux_t *ux = hepu_ux_open();
    if (!ux) {
        fprintf(stderr, "hello_gfx: 没有共享画布（HEPU_UX_SHM 未设置或共享文件无效）\n");
        return 2;
    }
    const uint32_t W = hepu_ux_width(ux), H = hepu_ux_height(ux);
    const int scale = W >= 600 ? 3 : (W >= 320 ? 2 : 1);
    const int line = 8 * scale + 4;

    /* 颜色按画布像素格式生成（真机是 RGBA8888，部分老设备是 BGRA8888） */
    const uint32_t BG_BLUE  = hepu_ux_color(ux, 0x1A, 0x36, 0x5D);  /* 赫普蓝 */
    const uint32_t BG_GREEN = hepu_ux_color(ux, 0x00, 0xC9, 0xA7);  /* 进化绿 */
    const uint32_t BG_LIGHT = hepu_ux_color(ux, 0xF5, 0xF7, 0xFA);  /* 浅灰 */
    const uint32_t INK_DARK = hepu_ux_color(ux, 0x1A, 0x1A, 0x2E);  /* 深灰 */
    const uint32_t INK_WHITE = hepu_ux_color(ux, 0xFF, 0xFF, 0xFF);
    const uint32_t CROSS    = hepu_ux_color(ux, 0xFF, 0xB3, 0x00);  /* 琥珀：十字线 */

    double seconds = 30.0;
    const char *sec_env = getenv("HEPU_GFX_SECONDS");
    if (sec_env && atof(sec_env) > 0) seconds = atof(sec_env);
    double t0 = now_sec();

    int has_touch = 0, tx = 0, ty = 0;
    uint32_t frame = 0, events = 0;

    while (!hepu_ux_should_quit(ux)) {
        struct hepu_ux_event ev;
        while (hepu_ux_poll(ux, &ev)) {
            events++;
            if (ev.type == HEPU_UX_EV_TOUCH_DOWN || ev.type == HEPU_UX_EV_TOUCH_MOVE) {
                has_touch = 1; tx = ev.x; ty = ev.y;
            } else if (ev.type == HEPU_UX_EV_TOUCH_UP) {
                has_touch = 1; tx = ev.x; ty = ev.y;
            }
        }
        if (now_sec() - t0 >= seconds) break;

        uint32_t *fb = hepu_ux_begin(ux);
        /* 背景三色条：蓝 40% / 绿 20% / 浅灰 40% */
        uint32_t h1 = H * 2 / 5, h2 = H / 5;
        hepu_ux_fill_rect(ux, fb, 0, 0, (int)W, (int)h1, BG_BLUE);
        hepu_ux_fill_rect(ux, fb, 0, (int)h1, (int)W, (int)h2, BG_GREEN);
        hepu_ux_fill_rect(ux, fb, 0, (int)(h1 + h2), (int)W, (int)(H - h1 - h2), BG_LIGHT);

        char buf[64];
        int y = (int)(H * 0.06);
        hepu_ux_draw_text5x7(ux, fb, 12, y, "HEPU GFX OK", INK_WHITE, scale);
        y += line * 2;
        snprintf(buf, sizeof(buf), "FRAME %u", frame);
        hepu_ux_draw_text5x7(ux, fb, 12, y, buf, INK_WHITE, scale);
        y += line;
        snprintf(buf, sizeof(buf), "SIZE %uX%u", W, H);
        hepu_ux_draw_text5x7(ux, fb, 12, y, buf, INK_WHITE, scale);
        y += line;
        snprintf(buf, sizeof(buf), "EVENTS %u", events);
        hepu_ux_draw_text5x7(ux, fb, 12, y, buf, INK_WHITE, scale);

        /* 绿色条中央写一行 */
        hepu_ux_draw_text5x7(ux, fb, 12, (int)(h1 + h2 / 2 - 3 * scale), "HEPUOS SHARED CANVAS", INK_DARK, scale);

        /* 浅灰区写触摸坐标 */
        int ly = (int)(h1 + h2) + 12;
        if (has_touch) {
            snprintf(buf, sizeof(buf), "TOUCH %d,%d", tx, ty);
        } else {
            snprintf(buf, sizeof(buf), "TOUCH NONE");
        }
        hepu_ux_draw_text5x7(ux, fb, 12, ly, buf, INK_DARK, scale);
        ly += line * 2;
        hepu_ux_draw_text5x7(ux, fb, 12, ly, "TAP OR DRAG ON SCREEN", INK_DARK, scale);

        /* 十字线（30 像素臂长，线宽 3） */
        if (has_touch) {
            const int arm = 30, th = 3;
            hepu_ux_fill_rect(ux, fb, tx - arm, ty - th / 2, arm * 2, th, CROSS);
            hepu_ux_fill_rect(ux, fb, tx - th / 2, ty - arm, th, arm * 2, CROSS);
        }

        hepu_ux_present(ux);
        frame++;

        struct timespec ts = { 0, 16 * 1000 * 1000 };
        nanosleep(&ts, NULL);
    }

    printf("HELLO-GFX-OK frames=%u events=%u size=%ux%u format=%u\n", frame, events, W, H, hepu_ux_format(ux));
    if (has_touch) printf("last-touch=%d,%d\n", tx, ty);
    fflush(stdout);
    hepu_ux_close(ux);
    return 0;
}