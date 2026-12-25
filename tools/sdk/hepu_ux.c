/*
 * 赫普服务 · 共享画布程序侧 SDK 实现（M3-A3）
 * 纯 C、无外部依赖：open/mmap/nanosleep 之外不做任何系统调用。
 */
#define _GNU_SOURCE
#include "hepu_ux.h"

#include <fcntl.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#define HEPU_UX_SHM_ENV "HEPU_UX_SHM"

hepu_ux_t *hepu_ux_open(void)
{
    const char *path = getenv(HEPU_UX_SHM_ENV);
    if (!path || !path[0]) return NULL;

    int fd = open(path, O_RDWR);
    if (fd < 0) return NULL;

    struct stat st;
    if (fstat(fd, &st) < 0 || st.st_size < (off_t)HEPU_UX_CTRL_SIZE) {
        close(fd);
        return NULL;
    }

    void *base = mmap(NULL, (size_t)st.st_size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (base == MAP_FAILED) {
        close(fd);
        return NULL;
    }

    struct hepu_ux_ctrl *c = (struct hepu_ux_ctrl *)base;
    if (c->magic != HEPU_UX_MAGIC || c->version != HEPU_UX_VERSION ||
        (c->format != HEPU_UX_FORMAT_RGBA8888 && c->format != HEPU_UX_FORMAT_BGRA8888) ||
        c->width == 0 || c->height == 0 ||
        c->stride != c->width * 4u) {
        munmap(base, (size_t)st.st_size);
        close(fd);
        return NULL;
    }
    /* 几何与文件大小一致：控制页 + 两个缓冲 */
    uint64_t need = (uint64_t)HEPU_UX_CTRL_SIZE + 2ull * (uint64_t)c->stride * (uint64_t)c->height;
    if (c->fb_offset[0] != HEPU_UX_CTRL_SIZE || c->fb_offset[1] != need - (uint64_t)c->stride * c->height ||
        (uint64_t)st.st_size < need) {
        munmap(base, (size_t)st.st_size);
        close(fd);
        return NULL;
    }

    hepu_ux_t *ux = (hepu_ux_t *)calloc(1, sizeof(*ux));
    if (!ux) {
        munmap(base, (size_t)st.st_size);
        close(fd);
        return NULL;
    }
    ux->fd = fd;
    ux->base = (uint8_t *)base;
    ux->size = (size_t)st.st_size;
    ux->ctrl = c;
    ux->width = c->width;
    ux->height = c->height;
    ux->stride = c->stride;
    ux->format = c->format;
    ux->back = 1u - __atomic_load_n(&c->front, __ATOMIC_ACQUIRE);
    return ux;
}

uint32_t *hepu_ux_begin(hepu_ux_t *ux)
{
    ux->back = 1u - __atomic_load_n(&ux->ctrl->front, __ATOMIC_ACQUIRE);
    return (uint32_t *)(ux->base + ux->ctrl->fb_offset[ux->back]);
}

void hepu_ux_present(hepu_ux_t *ux)
{
    __atomic_store_n(&ux->ctrl->front, ux->back, __ATOMIC_RELEASE);
    __atomic_fetch_add(&ux->ctrl->frame_seq, 1u, __ATOMIC_RELEASE);
}

int hepu_ux_poll(hepu_ux_t *ux, struct hepu_ux_event *out)
{
    uint32_t head = __atomic_load_n(&ux->ctrl->in_head, __ATOMIC_ACQUIRE);
    uint32_t tail = __atomic_load_n(&ux->ctrl->in_tail, __ATOMIC_RELAXED);
    if (tail == head) return 0;
    if (head - tail > HEPU_UX_EV_CAP) {          /* 生产者写满丢弃了旧事件：跳到最新可读处 */
        tail = head - HEPU_UX_EV_CAP;
    }
    if (out) *out = ux->ctrl->ev[tail % HEPU_UX_EV_CAP];
    __atomic_store_n(&ux->ctrl->in_tail, tail + 1u, __ATOMIC_RELEASE);
    return 1;
}

int hepu_ux_should_quit(hepu_ux_t *ux)
{
    return __atomic_load_n(&ux->ctrl->quit, __ATOMIC_ACQUIRE) != 0;
}

void hepu_ux_close(hepu_ux_t *ux)
{
    if (!ux) return;
    if (ux->base) munmap(ux->base, ux->size);
    if (ux->fd >= 0) close(ux->fd);
    free(ux);
}

/* ---------------- 极简绘制助手 ---------------- */

void hepu_ux_fill_rect(hepu_ux_t *ux, uint32_t *fb, int x, int y, int w, int h, uint32_t argb)
{
    if (!ux || !fb) return;
    int x0 = x < 0 ? 0 : x, y0 = y < 0 ? 0 : y;
    int x1 = x + w > (int)ux->width ? (int)ux->width : x + w;
    int y1 = y + h > (int)ux->height ? (int)ux->height : y + h;
    for (int yy = y0; yy < y1; yy++) {
        uint32_t *row = fb + (size_t)yy * ux->width;
        for (int xx = x0; xx < x1; xx++) row[xx] = argb;
    }
}

/* 5x7 点阵字体：每字形 7 行、每行 5 列（'#' 亮，'.' 暗）。仅大写字母、数字与 . , : - + / = 与空格。 */
static const char *const g_font5x7[128] = {
    [' '] = "....." "....." "....." "....." "....." "....." ".....",
    ['A'] = ".###." "#...#" "#...#" "#####" "#...#" "#...#" "#...#",
    ['B'] = "####." "#...#" "#...#" "####." "#...#" "#...#" "####.",
    ['C'] = ".###." "#...#" "#...." "#...." "#...." "#...#" ".###.",
    ['D'] = "####." "#...#" "#...#" "#...#" "#...#" "#...#" "####.",
    ['E'] = "#####" "#...." "#...." "####." "#...." "#...." "#####",
    ['F'] = "#####" "#...." "#...." "####." "#...." "#...." "#....",
    ['G'] = ".###." "#...#" "#...." "#.###" "#...#" "#...#" ".###.",
    ['H'] = "#...#" "#...#" "#...#" "#####" "#...#" "#...#" "#...#",
    ['I'] = "#####" "..#.." "..#.." "..#.." "..#.." "..#.." "#####",
    ['J'] = "..###" "...#." "...#." "...#." "...#." "#..#." ".##..",
    ['K'] = "#...#" "#..#." "#.#.." "##..." "#.#.." "#..#." "#...#",
    ['L'] = "#...." "#...." "#...." "#...." "#...." "#...." "#####",
    ['M'] = "#...#" "##.##" "#.#.#" "#.#.#" "#...#" "#...#" "#...#",
    ['N'] = "#...#" "##..#" "#.#.#" "#..##" "#...#" "#...#" "#...#",
    ['O'] = ".###." "#...#" "#...#" "#...#" "#...#" "#...#" ".###.",
    ['P'] = "####." "#...#" "#...#" "####." "#...." "#...." "#....",
    ['Q'] = ".###." "#...#" "#...#" "#...#" "#.#.#" "#..#." ".##.#",
    ['R'] = "####." "#...#" "#...#" "####." "#.#.." "#..#." "#...#",
    ['S'] = ".####" "#...." "#...." ".###." "....#" "....#" "####.",
    ['T'] = "#####" "..#.." "..#.." "..#.." "..#.." "..#.." "..#..",
    ['U'] = "#...#" "#...#" "#...#" "#...#" "#...#" "#...#" ".###.",
    ['V'] = "#...#" "#...#" "#...#" "#...#" "#...#" ".#.#." "..#..",
    ['W'] = "#...#" "#...#" "#...#" "#.#.#" "#.#.#" "##.##" "#...#",
    ['X'] = "#...#" "#...#" ".#.#." "..#.." ".#.#." "#...#" "#...#",
    ['Y'] = "#...#" "#...#" ".#.#." "..#.." "..#.." "..#.." "..#..",
    ['Z'] = "#####" "....#" "...#." "..#.." ".#..." "#...." "#####",
    ['0'] = ".###." "#...#" "#..##" "#.#.#" "##..#" "#...#" ".###.",
    ['1'] = "..#.." ".##.." "..#.." "..#.." "..#.." "..#.." "#####",
    ['2'] = ".###." "#...#" "....#" "...#." "..#.." ".#..." "#####",
    ['3'] = "####." "....#" "....#" ".###." "....#" "....#" "####.",
    ['4'] = "...#." "..##." ".#.#." "#..#." "#####" "...#." "...#.",
    ['5'] = "#####" "#...." "####." "....#" "....#" "#...#" ".###.",
    ['6'] = ".###." "#...." "#...." "####." "#...#" "#...#" ".###.",
    ['7'] = "#####" "....#" "...#." "..#.." ".#..." ".#..." ".#...",
    ['8'] = ".###." "#...#" "#...#" ".###." "#...#" "#...#" ".###.",
    ['9'] = ".###." "#...#" "#...#" ".####" "....#" "....#" ".###.",
    ['.'] = "....." "....." "....." "....." "....." ".##.." ".##..",
    [','] = "....." "....." "....." "....." ".##.." ".##.." ".#...",
    [':'] = "....." ".##.." ".##.." "....." ".##.." ".##.." ".....",
    ['-'] = "....." "....." "....." "#####" "....." "....." ".....",
    ['+'] = "....." "..#.." "..#.." "#####" "..#.." "..#.." ".....",
    ['/'] = "....#" "...#." "...#." "..#.." ".#..." ".#..." "#....",
    ['='] = "....." "....." "#####" "....." "#####" "....." ".....",
};

void hepu_ux_draw_text5x7(hepu_ux_t *ux, uint32_t *fb, int x, int y, const char *text, uint32_t argb, int scale)
{
    if (!ux || !fb || !text) return;
    if (scale < 1) scale = 1;
    int x0 = x;
    for (const unsigned char *p = (const unsigned char *)text; *p; p++) {
        unsigned char ch = *p;
        if (ch == '\n') { x = x0; y += 8 * scale; continue; }
        if (ch >= 'a' && ch <= 'z') ch = (unsigned char)(ch - 'a' + 'A');
        const char *g = ch < 128 ? g_font5x7[ch] : NULL;
        if (!g) g = g_font5x7[' '];
        if (g[0] != '.' || g[1] != '.' || g[6] != '.') { /* 非空格字形才画，节省写入 */
            for (int r = 0; r < 7; r++) {
                for (int c = 0; c < 5; c++) {
                    if (g[r * 5 + c] == '#') hepu_ux_fill_rect(ux, fb, x + c * scale, y + r * scale, scale, scale, argb);
                }
            }
        }
        x += 6 * scale;
    }
}