/*
 * 赫普服务 · arm64 原生运行层验证程序（M3-A1）
 * 用 aarch64 交叉工具链编译为静态 ELF 后打进 HUG2 包，在安卓手机上经运行层加载执行。
 * 目标：只依赖 musl 静态链接 + Android 内核放行的基础系统调用（write/uname/getpid/exit）。
 */
#include <stdio.h>
#include <unistd.h>
#include <sys/utsname.h>

int main(int argc, char **argv)
{
    struct utsname u;
    printf("HELLO-NATIVE-OK\n");
    printf("赫普原生程序（arm64 静态 ELF）正在安卓手机上运行\n");
    if (uname(&u) == 0) {
        printf("kernel: %s %s (%s)\n", u.sysname, u.release, u.machine);
    }
    printf("pid=%d argc=%d", (int)getpid(), argc);
    for (int i = 0; i < argc; i++) printf(" argv[%d]=%s", i, argv[i]);
    printf("\n");
    fflush(stdout);
    return 0;
}