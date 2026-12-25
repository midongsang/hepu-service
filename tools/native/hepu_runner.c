/*
 * 赫普服务 · arm64 运行层加载器（M3-A1 / 0.2.1）
 *
 * 以 native lib 形式（libhpe_runner.so）随 APK 安装到应用的只读 native 库目录：
 *   /data/app/~~xxx/org.hepu.service-yyy/lib/arm64/libhpe_runner.so
 * 真机 0.2.0 结果（华为 EMUI）：本文件能被 exec（否则不会有输出），但 HUG 包里解出来的程序在三种 exec 方式下
 * 全部 EACCES：memfd+execveat / /proc/self/fd / 直接 execve 均 errno=13。
 * 因此 0.2.1 增加「进程内装载（in-process ELF loader）」：
 *   本加载器把 HUG 的静态 ELF 直接映射进自己的地址空间（PT_LOAD 段按 vaddr 落位、合并页权限、清指令缓存），
 *   在新栈上摆好 argc/argv/envp/auxv 后跳到 e_entry——程序在本进程里原生执行，musl 自己完成 TLS/初始化，
 *   它的 exit_group 就是本进程的退出码，stdout/stderr 直接被 App 收集。
 *   需要内核放行匿名 PROT_EXEC 映射（SELinux execmem）；先用 probe 探测并在失败时打印 errno。
 *
 * 用法：hepu-runner <elf-path> [args...]
 * 真机 0.2.1 结果（华为 EMUI）：execmem 探测通过、映射成功，但跳转后 SIGSEGV（退出码 139）。
 * 根因：加载器自身也是同一种静态链接产物，装载基址同样是 0x1000000，与 HUG 程序的装载区间完全重叠，
 *        MAP_FIXED 把加载器自己的代码/数据覆盖掉了。修正：
 *       - 加载器用 -Wl,-Ttext-segment=0x60000000 链接（见 build-native.sh），与程序镜像错开；
 *       - 装载前读 /proc/self/maps 检查目标区间是否与已有映射冲突，冲突时明确报错退出 126 而不是覆盖；
 *       - 进程内尝试放到 fork 出的子进程里做；子进程装 SIGSEGV/SIGBUS/SIGILL/SIGTRAP 崩溃处理器
 *         （独立信号栈），打印信号/故障地址/pc/sp 后 _exit(128+sig)，父进程据此汇报。
 * 环境变量：HEPU_RUNNER_FORCE_INPROC=1 跳过 exec 路径直接走进程内装载（宿主自测用）
 * 退出码：程序自身退出码；加载器自身失败 125（读文件）/126（所有方式都被拒）；126 时 stderr 有逐项诊断。
 */
#define _GNU_SOURCE
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/auxv.h>
#include <sys/mman.h>
#include <signal.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <ucontext.h>
#include <unistd.h>

#ifndef AT_EMPTY_PATH
#define AT_EMPTY_PATH 0x1000
#endif
#ifndef MFD_CLOEXEC
#define MFD_CLOEXEC 0x0001U
#endif

#define MAX_ELF_BYTES (64L * 1024 * 1024)

extern char **environ;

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

/* ------------------------------------------------------------------ */
/* 进程内 ELF 装载                                                     */
/* ------------------------------------------------------------------ */
#if defined(__aarch64__) || defined(__x86_64__)

#if defined(__aarch64__)
#define HEPU_ELF_MACHINE EM_AARCH64
#define HEPU_PLATFORM "aarch64"
#else
#define HEPU_ELF_MACHINE EM_X86_64
#define HEPU_PLATFORM "x86_64"
#endif

static void hepu_jump(uintptr_t sp, uintptr_t entry) __attribute__((noreturn));
static void hepu_jump(uintptr_t sp, uintptr_t entry)
{
#if defined(__aarch64__)
    __asm__ volatile("mov sp, %0\n\tbr %1" :: "r"(sp), "r"(entry) : "memory");
#else
    __asm__ volatile("mov %0, %%rsp\n\tjmp *%1" :: "r"(sp), "r"(entry) : "memory");
#endif
    __builtin_unreachable();
}

static size_t page_up(size_t x, size_t ps) { return (x + ps - 1) & ~(ps - 1); }

static uintptr_t g_img_lo = 0, g_img_hi = 0;

/* ---- 崩溃处理器（独立信号栈）：只用 write/_exit，不调 snprintf 等（异步信号安全） ---- */
static size_t h_puts(char *b, size_t n, size_t off, const char *t)
{
    while (*t && off + 1 < n) b[off++] = *t++;
    return off;
}
static size_t h_puthex(char *b, size_t n, size_t off, unsigned long v)
{
    char tmp[20];
    int k = 0;
    if (v == 0) tmp[k++] = '0';
    while (v) { tmp[k++] = "0123456789abcdef"[v & 15]; v >>= 4; }
    off = h_puts(b, n, off, "0x");
    while (k > 0 && off + 1 < n) b[off++] = tmp[--k];
    return off;
}
static size_t h_putdec(char *b, size_t n, size_t off, long v)
{
    char tmp[24];
    int k = 0;
    unsigned long u;
    if (v < 0) { off = h_puts(b, n, off, "-"); u = (unsigned long)(-v); } else u = (unsigned long)v;
    if (u == 0) tmp[k++] = '0';
    while (u) { tmp[k++] = (char)('0' + (u % 10)); u /= 10; }
    while (k > 0 && off + 1 < n) b[off++] = tmp[--k];
    return off;
}
static void hepu_crash_handler(int sig, siginfo_t *si, void *uctx)
{
    ucontext_t *uc = (ucontext_t *)uctx;
    unsigned long pc = 0, sp = 0;
#if defined(__aarch64__)
    pc = (unsigned long)uc->uc_mcontext.pc;
    sp = (unsigned long)uc->uc_mcontext.sp;
#elif defined(__x86_64__)
    pc = (unsigned long)uc->uc_mcontext.gregs[REG_RIP];
    sp = (unsigned long)uc->uc_mcontext.gregs[REG_RSP];
#endif
    char buf[256];
    size_t n = 0, cap = sizeof(buf) - 1;
    n = h_puts(buf, cap, n, "hepu-runner[inproc]: signal ");
    n = h_putdec(buf, cap, n, sig);
    n = h_puts(buf, cap, n, " addr=");
    n = h_puthex(buf, cap, n, (unsigned long)(uintptr_t)si->si_addr);
    n = h_puts(buf, cap, n, " pc=");
    n = h_puthex(buf, cap, n, pc);
    n = h_puts(buf, cap, n, " sp=");
    n = h_puthex(buf, cap, n, sp);
    if (pc >= (unsigned long)g_img_lo && pc < (unsigned long)g_img_hi) {
        n = h_puts(buf, cap, n, " pc_in_image=+");
        n = h_puthex(buf, cap, n, pc - (unsigned long)g_img_lo);
    } else {
        n = h_puts(buf, cap, n, " pc_outside_image");
    }
    n = h_puts(buf, cap, n, "\n");
    buf[n] = 0;
    { ssize_t w = write(2, buf, n); (void)w; }
    _exit(128 + sig);
}

static void install_crash_handler(void)
{
    static char altstack[64 * 1024];
    stack_t ss;
    memset(&ss, 0, sizeof(ss));
    ss.ss_sp = altstack;
    ss.ss_size = sizeof(altstack);
    sigaltstack(&ss, NULL);
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = hepu_crash_handler;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigemptyset(&sa.sa_mask);
    sigaction(SIGSEGV, &sa, NULL);
    sigaction(SIGBUS, &sa, NULL);
    sigaction(SIGILL, &sa, NULL);
    sigaction(SIGTRAP, &sa, NULL);
}

/* 读 /proc/self/maps 检查 [lo,hi) 是否与已有映射冲突（冲突时给出那行映射） */
static int range_conflicts(uintptr_t lo, uintptr_t hi, char *msg, size_t msglen)
{
    FILE *f = fopen("/proc/self/maps", "r");
    if (!f) return 0;
    char line[320];
    int conflict = 0;
    while (fgets(line, sizeof(line), f)) {
        unsigned long a = 0, b = 0;
        if (sscanf(line, "%lx-%lx", &a, &b) != 2) continue;
        if ((uintptr_t)a < hi && lo < (uintptr_t)b) {
            size_t l = strlen(line);
            while (l > 0 && (line[l - 1] == '\n' || line[l - 1] == '\r')) line[--l] = 0;
            snprintf(msg, msglen, "%s", line);
            conflict = 1;
            break;
        }
    }
    fclose(f);
    return conflict;
}

/* 探测内核/SELinux 是否允许匿名可执行映射（execmem）；返回 0 表示允许，否则返回 -1 并写出 errno */
static int execmem_probe(int *out_errno)
{
    void *p = mmap(NULL, 4096, PROT_READ | PROT_EXEC, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (p == MAP_FAILED) {
        *out_errno = errno;
        return -1;
    }
    munmap(p, 4096);
    *out_errno = 0;
    return 0;
}

static int load_inproc(const char *path, const unsigned char *buf, size_t len, int argc, char **argv)
{
    const Elf64_Ehdr *eh = (const Elf64_Ehdr *)buf;
    const size_t ps = (size_t)sysconf(_SC_PAGESIZE);

    if (len < sizeof(Elf64_Ehdr) || memcmp(eh->e_ident, ELFMAG, SELFMAG) != 0 ||
        eh->e_ident[EI_CLASS] != ELFCLASS64 || eh->e_ident[EI_DATA] != ELFDATA2LSB) {
        fprintf(stderr, "hepu-runner[inproc]: not a 64-bit little-endian ELF\n");
        return 126;
    }
    if (eh->e_machine != HEPU_ELF_MACHINE) {
        fprintf(stderr, "hepu-runner[inproc]: ELF e_machine=%u does not match this device\n", eh->e_machine);
        return 126;
    }
    if (eh->e_type != ET_EXEC) {
        fprintf(stderr, "hepu-runner[inproc]: only ET_EXEC static ELF supported (e_type=%u)\n", eh->e_type);
        return 126;
    }
    if (eh->e_phoff == 0 || eh->e_phnum == 0 || eh->e_phoff + (size_t)eh->e_phnum * eh->e_phentsize > len) {
        fprintf(stderr, "hepu-runner[inproc]: bad program header table\n");
        return 126;
    }

    int probe_errno = 0;
    if (execmem_probe(&probe_errno) != 0) {
        fprintf(stderr, "hepu-runner[inproc]: anonymous PROT_EXEC mmap denied: %s (errno=%d) — execmem blocked by SELinux\n",
                strerror(probe_errno), probe_errno);
        return 126;
    }

    /* 1) 找到 [lo, hi) 覆盖区间并整体以 RW 占位 */
    uintptr_t lo = ~(uintptr_t)0, hi = 0;
    for (int i = 0; i < eh->e_phnum; i++) {
        const Elf64_Phdr *ph = (const Elf64_Phdr *)(buf + eh->e_phoff + (size_t)i * eh->e_phentsize);
        if (ph->p_type != PT_LOAD || ph->p_memsz == 0) continue;
        if (ph->p_offset + ph->p_filesz > len) {
            fprintf(stderr, "hepu-runner[inproc]: PT_LOAD out of file bounds\n");
            return 126;
        }
        uintptr_t a = ph->p_vaddr & ~(ps - 1);
        uintptr_t b = page_up(ph->p_vaddr + ph->p_memsz, ps);
        if (a < lo) lo = a;
        if (b > hi) hi = b;
    }
    if (lo >= hi) {
        fprintf(stderr, "hepu-runner[inproc]: no PT_LOAD segments\n");
        return 126;
    }
    char clash[330];
    if (range_conflicts(lo, hi, clash, sizeof(clash))) {
        fprintf(stderr, "hepu-runner[inproc]: target range 0x%llx-0x%llx conflicts with an existing mapping:\n  %s\n"
                        "  (loader image base too close to program vaddr; refuse to overwrite)\n",
                (unsigned long long)lo, (unsigned long long)hi, clash);
        return 126;
    }
    g_img_lo = lo;
    g_img_hi = hi;
    install_crash_handler();
    void *base = mmap((void *)lo, hi - lo, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0);
    if (base == MAP_FAILED) {
        fprintf(stderr, "hepu-runner[inproc]: mmap 0x%llx+0x%llx failed: %s (errno=%d)\n",
                (unsigned long long)lo, (unsigned long long)(hi - lo), strerror(errno), errno);
        return 126;
    }

    /* 2) 拷贝段数据，并按页合并权限（R/W/X 取并集） */
    size_t npages = (hi - lo) / ps;
    unsigned char *perms = (unsigned char *)calloc(npages, 1);
    if (!perms) {
        fprintf(stderr, "hepu-runner[inproc]: out of memory\n");
        return 126;
    }
    for (int i = 0; i < eh->e_phnum; i++) {
        const Elf64_Phdr *ph = (const Elf64_Phdr *)(buf + eh->e_phoff + (size_t)i * eh->e_phentsize);
        if (ph->p_type != PT_LOAD || ph->p_memsz == 0) continue;
        if (ph->p_filesz) memcpy((void *)(uintptr_t)ph->p_vaddr, buf + ph->p_offset, (size_t)ph->p_filesz);
        unsigned char p = 0;
        if (ph->p_flags & PF_R) p |= PROT_READ;
        if (ph->p_flags & PF_W) p |= PROT_WRITE;
        if (ph->p_flags & PF_X) p |= PROT_EXEC;
        uintptr_t a = ph->p_vaddr & ~(ps - 1);
        uintptr_t b = page_up(ph->p_vaddr + ph->p_memsz, ps);
        for (size_t k = (a - lo) / ps; k < (b - lo) / ps; k++) perms[k] |= p;
    }
    /* 指令缓存同步（把刚写入的数据变成可取指的指令） */
    __builtin___clear_cache((char *)lo, (char *)hi);
    /* 3) 按 run 应用最终权限 */
    size_t k = 0;
    while (k < npages) {
        size_t j = k;
        while (j + 1 < npages && perms[j + 1] == perms[k]) j++;
        uintptr_t a = lo + k * ps;
        uintptr_t b = lo + (j + 1) * ps;
        if (mprotect((void *)a, b - a, perms[k]) != 0) {
            fprintf(stderr, "hepu-runner[inproc]: mprotect 0x%llx+0x%llx (prot=%u) failed: %s (errno=%d)\n",
                    (unsigned long long)a, (unsigned long long)(b - a), (unsigned)perms[k], strerror(errno), errno);
            return 126;
        }
        k = j + 1;
    }
    free(perms);

    /* 4) 新栈 + argc/argv/envp/auxv */
    const size_t stack_sz = 8 * 1024 * 1024;
    unsigned char *stk = (unsigned char *)mmap(NULL, stack_sz, PROT_READ | PROT_WRITE,
                                               MAP_PRIVATE | MAP_ANONYMOUS | MAP_STACK, -1, 0);
    if (stk == MAP_FAILED) {
        fprintf(stderr, "hepu-runner[inproc]: stack mmap failed: %s (errno=%d)\n", strerror(errno), errno);
        return 126;
    }
    uintptr_t sp = ((uintptr_t)stk + stack_sz) & ~(uintptr_t)15;

    /* 压入字符串：execfn、platform、16 字节随机数（AT_RANDOM） */
    size_t plen = strlen(path) + 1;
    sp -= plen;
    char *execfn = (char *)sp;
    memcpy(execfn, path, plen);
    size_t platlen = strlen(HEPU_PLATFORM) + 1;
    sp -= platlen;
    char *platform = (char *)sp;
    memcpy(platform, HEPU_PLATFORM, platlen);
    sp -= 16;
    char *random16 = (char *)sp;
    const unsigned char *own_rnd = (const unsigned char *)getauxval(AT_RANDOM);
    if (own_rnd) memcpy(random16, own_rnd, 16);
    else memset(random16, 0x5a, 16);

    int envc = 0;
    while (environ && environ[envc]) envc++;

    /* AT_PHDR：第一个 PT_LOAD 的加载基址 + e_phoff（静态 musl 不需要，但带上更通用） */
    uintptr_t at_phdr = 0;
    for (int i = 0; i < eh->e_phnum; i++) {
        const Elf64_Phdr *ph = (const Elf64_Phdr *)(buf + eh->e_phoff + (size_t)i * eh->e_phentsize);
        if (ph->p_type == PT_LOAD) { at_phdr = ph->p_vaddr - ph->p_offset + eh->e_phoff; break; }
    }

    /* auxv：17 项 + AT_NULL */
    const int naux_pairs = 18;
    size_t words = 1 + (size_t)(argc + 1) + (size_t)(envc + 1) + (size_t)naux_pairs * 2;
    uintptr_t base_sp = (sp - words * 8) & ~(uintptr_t)15;
    uint64_t *w = (uint64_t *)base_sp;

    *w++ = (uint64_t)argc;
    for (int i = 0; i < argc; i++) *w++ = (uint64_t)(uintptr_t)argv[i];
    *w++ = 0;
    for (int i = 0; i < envc; i++) *w++ = (uint64_t)(uintptr_t)environ[i];
    *w++ = 0;
#define AUX(key, val) do { *w++ = (uint64_t)(key); *w++ = (uint64_t)(val); } while (0)
    AUX(AT_PHDR, at_phdr);
    AUX(AT_PHNUM, eh->e_phnum);
    AUX(AT_PHENT, eh->e_phentsize);
    AUX(AT_ENTRY, (uintptr_t)eh->e_entry);
    AUX(AT_PAGESZ, ps);
    AUX(AT_CLKTCK, 100);
    AUX(AT_HWCAP, getauxval(AT_HWCAP));
    AUX(AT_HWCAP2, getauxval(AT_HWCAP2));
    AUX(AT_SYSINFO_EHDR, getauxval(AT_SYSINFO_EHDR));
    AUX(AT_RANDOM, (uintptr_t)random16);
    AUX(AT_EXECFN, (uintptr_t)execfn);
    AUX(AT_PLATFORM, (uintptr_t)platform);
    AUX(AT_SECURE, 0);
    AUX(AT_UID, getuid());
    AUX(AT_EUID, geteuid());
    AUX(AT_GID, getgid());
    AUX(AT_EGID, getegid());
#undef AUX
    *w++ = AT_NULL;
    *w++ = 0;

    hepu_jump(base_sp, (uintptr_t)eh->e_entry);
}
#else
static int load_inproc(const char *path, const unsigned char *buf, size_t len, int argc, char **argv)
{
    (void)path; (void)buf; (void)len; (void)argc; (void)argv;
    fprintf(stderr, "hepu-runner[inproc]: unsupported build architecture\n");
    return 126;
}
#endif

/* ------------------------------------------------------------------ */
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

    if (getenv("HEPU_RUNNER_FORCE_INPROC") == NULL) {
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

        /* 3) 直接 exec 原路径（Android 8/9 数据目录可执行时可用） */
        execve(elf, nargv, environ);
        saved_path_errno = errno;

        fprintf(stderr,
                "hepu-runner: exec strategies failed for %s\n"
                "  memfd+execveat: %s (errno=%d)\n"
                "  /proc/self/fd:  %s (errno=%d)\n"
                "  direct execve:  %s (errno=%d)\n"
                "hepu-runner: falling back to in-process ELF loader\n",
                elf,
                strerror(saved_memfd_errno), saved_memfd_errno,
                strerror(saved_procfd_errno), saved_procfd_errno,
                strerror(saved_path_errno), saved_path_errno);
    }

    /* 4) 进程内装载：fork 出子进程做（映射 + 跳转执行，原生执行、非模拟）；父进程等结果并汇报 */
    fflush(NULL);
    pid_t pid = fork();
    if (pid < 0) {
        fprintf(stderr, "hepu-runner: fork failed: %s (errno=%d)\n", strerror(errno), errno);
        return load_inproc(elf, buf, len, argc - 1, nargv);
    }
    if (pid == 0) {
        return load_inproc(elf, buf, len, argc - 1, nargv);
    }
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {
    }
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) {
        int sig = WTERMSIG(status);
        fprintf(stderr, "hepu-runner[inproc]: child process died with signal %d (%s)\n", sig, strsignal(sig));
        return 128 + sig;
    }
    return 126;
}