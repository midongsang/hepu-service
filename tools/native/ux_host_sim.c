/*
 * 赫普服务 · M3-A3 共享画布宿主模拟器 ux_host_sim
 * 不依赖真机：在电脑上创建共享文件（控制页 + 双缓冲），用宿主版加载器跑宿主版 hello_gfx，
 * 按 ctrl.frame_seq 抓「前台缓冲」存成 PPM，并在中途注入触摸事件（DOWN/MOVE/UP），
 * 最后校验像素（RGBA8888 字 = 0xAABBGGRR）：首帧左上角应是赫普蓝，触摸后 2 帧十字线中心应是琥珀色。
 *
 * 用法：ux_host_sim <runner 可执行文件> <hello_gfx 宿主版 ELF> <输出目录>
 */
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#include "../sdk/hepu_ux.h"

static double now_ms(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double)ts.tv_sec * 1000.0 + (double)ts.tv_nsec / 1e6;
}

static int write_ppm(const char *path, const uint32_t *fb, uint32_t W, uint32_t H)
{
    FILE *f = fopen(path, "wb");
    if (!f) { perror(path); return -1; }
    fprintf(f, "P6\n%u %u\n255\n", W, H);
    for (size_t i = 0; i < (size_t)W * H; i++) {
        uint32_t p = fb[i];
        /* 像素字 0xAABBGGRR：R 在最低字节 */
        unsigned char rgb[3] = { (unsigned char)(p & 0xFF), (unsigned char)((p >> 8) & 0xFF), (unsigned char)((p >> 16) & 0xFF) };
        fwrite(rgb, 1, 3, f);
    }
    fclose(f);
    return 0;
}

int main(int argc, char **argv)
{
    if (argc != 4) {
        fprintf(stderr, "usage: %s <runner> <program> <outdir>\n", argv[0]);
        return 2;
    }
    const char *runner = argv[1], *program = argv[2], *outdir = argv[3];
    const uint32_t W = 360, H = 640, STRIDE = W * 4;
    const size_t FB_BYTES = (size_t)STRIDE * H;
    const size_t SHM_SIZE = HEPU_UX_CTRL_SIZE + 2 * FB_BYTES;

    char shm_path[512];
    snprintf(shm_path, sizeof(shm_path), "/tmp/hepu-ux-sim-%d.shm", (int)getpid());
    unlink(shm_path);
    int fd = open(shm_path, O_RDWR | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) { perror("open shm"); return 2; }
    if (ftruncate(fd, (off_t)SHM_SIZE) < 0) { perror("ftruncate"); return 2; }
    uint8_t *base = (uint8_t *)mmap(NULL, SHM_SIZE, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (base == MAP_FAILED) { perror("mmap"); return 2; }
    memset(base, 0, SHM_SIZE);

    struct hepu_ux_ctrl *c = (struct hepu_ux_ctrl *)base;
    c->magic = HEPU_UX_MAGIC;
    c->version = HEPU_UX_VERSION;
    c->width = W; c->height = H; c->stride = STRIDE; c->format = HEPU_UX_FORMAT_RGBA8888;
    c->fb_offset[0] = HEPU_UX_CTRL_SIZE;
    c->fb_offset[1] = HEPU_UX_CTRL_SIZE + (uint32_t)FB_BYTES;
    c->front = 0; c->frame_seq = 0; c->quit = 0; c->in_head = 0; c->in_tail = 0;

    pid_t pid = fork();
    if (pid < 0) { perror("fork"); return 2; }
    if (pid == 0) {
        setenv("HEPU_RUNNER_FORCE_INPROC", "1", 1);
        setenv("HEPU_UX_SHM", shm_path, 1);
        setenv("HEPU_GFX_SECONDS", "1.2", 1);
        execl(runner, runner, program, (char *)NULL);
        perror("execl runner");
        _exit(127);
    }

    char snap_first[600], snap_touch[600], report[600];
    snprintf(snap_first, sizeof(snap_first), "%s/snap-first.ppm", outdir);
    snprintf(snap_touch, sizeof(snap_touch), "%s/snap-touch.ppm", outdir);
    snprintf(report, sizeof(report), "%s/ux-host-sim.txt", outdir);
    FILE *rep = fopen(report, "w");

    double t0 = now_ms();
    uint32_t last_seq = 0, frames = 0, ev_seq = 0;
    int sent_down = 0, sent_move = 0, sent_up = 0, have_first = 0, have_touch = 0;
    uint32_t frames_at_move = 0;
    int status = 0, reaped = 0;
    const int TX = 200, TY = 450;

    while (!reaped) {
        pid_t r = waitpid(pid, &status, WNOHANG);
        if (r == pid) reaped = 1;

        double t = now_ms() - t0;

        /* 注入输入事件（App 侧角色） */
        if (!sent_down && t >= 150.0) {
            struct hepu_ux_event *e = &c->ev[c->in_head % HEPU_UX_EV_CAP];
            e->type = HEPU_UX_EV_TOUCH_DOWN; e->code = 0; e->x = 120; e->y = 300; e->seq = ++ev_seq;
            __atomic_store_n(&c->in_head, c->in_head + 1, __ATOMIC_RELEASE);
            sent_down = 1;
        }
        if (!sent_move && t >= 300.0) {
            struct hepu_ux_event *e = &c->ev[c->in_head % HEPU_UX_EV_CAP];
            e->type = HEPU_UX_EV_TOUCH_MOVE; e->code = 0; e->x = TX; e->y = TY; e->seq = ++ev_seq;
            __atomic_store_n(&c->in_head, c->in_head + 1, __ATOMIC_RELEASE);
            sent_move = 1;
            frames_at_move = frames;
        }
        if (!sent_up && t >= 450.0) {
            struct hepu_ux_event *e = &c->ev[c->in_head % HEPU_UX_EV_CAP];
            e->type = HEPU_UX_EV_TOUCH_UP; e->code = 0; e->x = TX; e->y = TY; e->seq = ++ev_seq;
            __atomic_store_n(&c->in_head, c->in_head + 1, __ATOMIC_RELEASE);
            sent_up = 1;
        }

        /* 读方：看 frame_seq 变了就抓前台缓冲 */
        uint32_t seq = __atomic_load_n(&c->frame_seq, __ATOMIC_ACQUIRE);
        if (seq != last_seq) {
            last_seq = seq;
            frames = seq;
            uint32_t front = __atomic_load_n(&c->front, __ATOMIC_ACQUIRE);
            const uint32_t *fb = (const uint32_t *)(base + c->fb_offset[front & 1]);
            if (!have_first) {
                if (write_ppm(snap_first, fb, W, H) == 0) have_first = 1;
            }
            if (sent_move && frames >= frames_at_move + 2 && !have_touch) {
                if (write_ppm(snap_touch, fb, W, H) == 0) have_touch = 1;
            }
        }
        struct timespec ts = { 0, 5 * 1000 * 1000 };
        nanosleep(&ts, NULL);
    }

    int exit_code = WIFEXITED(status) ? WEXITSTATUS(status) : 128 + (WIFSIGNALED(status) ? WTERMSIG(status) : 0);
    int ok = 1;
    const char *why = "ok";

    uint32_t px_first = 0, px_cross = 0;
    if (have_first) {
        FILE *f = fopen(snap_first, "rb");
        if (f) {
            char magic[3] = {0}; unsigned w = 0, h = 0, mx = 0;
            if (fscanf(f, "%2s %u %u %u", magic, &w, &h, &mx) == 4) {
                fgetc(f);
                long off = (long)((size_t)5 * W + 5) * 3;
                unsigned char rgb[3];
                fseek(f, off, SEEK_CUR);
                if (fread(rgb, 1, 3, f) == 3) px_first = 0xFF000000u | (rgb[0] << 16) | (rgb[1] << 8) | rgb[2];
            }
            fclose(f);
        }
        if (px_first != 0xFF1A365Du) { ok = 0; why = "first frame (5,5) is not Hepu Blue"; }
    } else { ok = 0; why = "no frame captured"; }

    if (ok) {
        if (!have_touch) { ok = 0; why = "no touch frame captured"; }
        else {
            FILE *f = fopen(snap_touch, "rb");
            if (f) {
                char magic[3] = {0}; unsigned w = 0, h = 0, mx = 0;
                if (fscanf(f, "%2s %u %u %u", magic, &w, &h, &mx) == 4) {
                    fgetc(f);
                    unsigned char rgb[3];
                    fseek(f, (long)((size_t)TY * W + TX) * 3, SEEK_CUR);
                    if (fread(rgb, 1, 3, f) == 3) px_cross = 0xFF000000u | (rgb[0] << 16) | (rgb[1] << 8) | rgb[2];
                }
                fclose(f);
            }
            if (px_cross != 0xFFFFB300u) { ok = 0; why = "touch frame crosshair center is not amber"; }
        }
    }
    if (ok && exit_code != 0) { ok = 0; why = "program exit code != 0"; }

    fprintf(rep, "ux-host-sim: %s (%s)\n", ok ? "OK" : "FAIL", why);
    fprintf(rep, "shm: %s size=%zu (ctrl=4096, fb=%zu x2)\n", shm_path, SHM_SIZE, FB_BYTES);
    fprintf(rep, "canvas: %ux%u stride=%u format=RGBA8888\n", W, H, STRIDE);
    fprintf(rep, "program exit code: %d\n", exit_code);
    fprintf(rep, "frames present (frame_seq): %u\n", frames);
    fprintf(rep, "events pushed: %u (TOUCH_DOWN@120,300 t=150ms; TOUCH_MOVE@%d,%d t=300ms; TOUCH_UP t=450ms)\n", ev_seq, TX, TY);
    fprintf(rep, "in_head=%u in_tail=%u (consumed by program: %s)\n", c->in_head, c->in_tail,
            c->in_tail == c->in_head ? "all" : "NOT all");
    fprintf(rep, "first-frame pixel(5,5) = 0x%08X (ARGB, expect 0xFF1A365D Hepu Blue; framebuffer word = 0xFF5D361A)\n", px_first);
    fprintf(rep, "touch-frame pixel(%d,%d) = 0x%08X (ARGB, expect 0xFFFFB300 amber crosshair; framebuffer word = 0xFF00B3FF)\n", TX, TY, px_cross);
    fclose(rep);

    printf("UX-HOST-SIM %s: %s | exit=%d frames=%u events=%u consumed=%u/%u px_first(ARGB)=0x%08X px_cross(ARGB)=0x%08X\n",
           ok ? "OK" : "FAIL", why, exit_code, frames, ev_seq, c->in_tail, c->in_head, px_first, px_cross);

    munmap(base, SHM_SIZE);
    close(fd);
    unlink(shm_path);
    return ok ? 0 : 1;
}