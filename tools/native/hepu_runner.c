/*
 * 赫普服务 · arm64 运行层加载器（M3-A1）
 *
 * 以 native lib 形式（libhpe_runner.so）随 APK 安装到应用的只读 native 库目录：
 *   /data/app/~~xxx/org.hepu.service-yyy/lib/arm64/libhpe_runner.so
 * 这个目录里的文件允许普通应用直接 exec（Android 10+ W^X 限制的是可写的应用数据目录）。
 * HUG 包解出来的 ELF 位于可写目录，不能直接 exec，因此本加载器把它读进内存后：
 *   1) memfd_create + 写入 + execveat(fd, "", AT_EMPTY_PATH)   ← Android 10+ 首选
 *   2) execve("/proc/self/fd/<fd>")                             ← 备选
 *   3) execve(原路径)                                           ← Android 8/9 或可直接执行的场景兜底
 * 用法：hepu-runner <elf-path> [args...]
 * 退出码：被执行的程序退出码；加载器自身失败为 125（读不到文件）/ 126（三种 exec 都被拒）。
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#ifndef AT_EMPTY_PATH
#define AT_EMPTY_PATH 0x1000
#endif
#ifndef MFD_CLOEXEC
#define MFD_CLOEXEC 0x0001U
#endif

#define MAX_ELF_BYTES (64L * 1024 * 1024)

static int write_all(int fd, const unsigned char *buf, size_t len)
{
    size_t off = 0;
    while (off < len) {
        ssize_t n = write(fd, buf + off, len - off);
        if (n < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        off += (size_t)n;
    }
    return 0;
}

int main(int argc, char **argv)
{
    if (argc < 2) {
        fprintf(stderr, "hepu-runner: usage: hepu-runner <elf-path> [args...]\n");
        return 125;
    }
    const char *elf = argv[1];
    char **nargv = &argv[1];

    int in = open(elf, O_RDONLY | O_CLOEXEC);
    if (in < 0) {
        fprintf(stderr, "hepu-runner: cannot open %s: %s\n", elf, strerror(errno));
        return 125;
    }
    struct stat st;
    if (fstat(in, &st) != 0 || st.st_size <= 0 || st.st_size > MAX_ELF_BYTES) {
        fprintf(stderr, "hepu-runner: bad size for %s\n", elf);
        close(in);
        return 125;
    }
    size_t len = (size_t)st.st_size;
    unsigned char *buf = (unsigned char *)malloc(len);
    if (!buf) {
        close(in);
        fprintf(stderr, "hepu-runner: out of memory (%zu bytes)\n", len);
        return 125;
    }
    size_t got = 0;
    while (got < len) {
        ssize_t n = read(in, buf + got, len - got);
        if (n < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (n == 0) break;
        got += (size_t)n;
    }
    close(in);
    if (got != len) {
        fprintf(stderr, "hepu-runner: short read on %s\n", elf);
        free(buf);
        return 125;
    }

    int saved_memfd_errno = 0, saved_procfd_errno = 0, saved_path_errno = 0;

    /* 1) memfd + execveat(AT_EMPTY_PATH)：不落盘、与原文件权限无关 */
    int mfd = (int)syscall(SYS_memfd_create, "hepu-exec", MFD_CLOEXEC);
    if (mfd >= 0) {
        if (write_all(mfd, buf, len) == 0) {
            fchmod(mfd, 0700);
            syscall(SYS_execveat, mfd, "", nargv, environ, AT_EMPTY_PATH);
            saved_memfd_errno = errno;
            if (saved_memfd_errno != ENOSYS) {
                /* 2) 经 /proc/self/fd 再试一次 */
                char procpath[64];
                snprintf(procpath, sizeof(procpath), "/proc/self/fd/%d", mfd);
                execve(procpath, nargv, environ);
                saved_procfd_errno = errno;
            }
        } else {
            saved_memfd_errno = errno;
        }
        close(mfd);
    } else {
        saved_memfd_errno = errno;
    }
    free(buf);

    /* 3) 直接 exec 原路径（Android 8/9 数据目录可执行时可用） */
    execve(elf, nargv, environ);
    saved_path_errno = errno;

    fprintf(stderr,
            "hepu-runner: all exec strategies failed for %s\n"
            "  memfd+execveat: %s (errno=%d)\n"
            "  /proc/self/fd:  %s (errno=%d)\n"
            "  direct execve:  %s (errno=%d)\n",
            elf,
            strerror(saved_memfd_errno), saved_memfd_errno,
            strerror(saved_procfd_errno), saved_procfd_errno,
            strerror(saved_path_errno), saved_path_errno);
    return 126;
}