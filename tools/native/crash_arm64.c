/*
 * 赫普服务 · M3-A4 崩溃捕获示例 crash_arm64（arm64 静态 ELF）
 * 打印两行后故意触发 SIGSEGV，用来在真机上验证运行层的崩溃处理器
 * （hepu-runner[inproc]: signal 11 addr=… pc=… sp=… pc_in_image=+0x…）与 RunActivity「程序被信号 11 终止」提示。
 */
#include <stdio.h>

int main(void)
{
    printf("CRASH-SAMPLE-BEGIN\n");
    printf("about to dereference NULL on purpose...\n");
    fflush(stdout);
    volatile int *p = (volatile int *)0;
    *p = 42;
    printf("CRASH-SAMPLE-END (should be unreachable)\n");
    return 0;
}
