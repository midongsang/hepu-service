---
title: "HPS 0.2.2：真机 0.2.1 进程内装载 SIGSEGV（退出码 139）→ 根因是加载器与程序镜像同基址 0x1000000 重叠，加载器改链到 0x60000000 并加冲突检查/崩溃诊断"
status: active
sys_version: 0.69.1
updated: 2026-12-25
owner: status
---

# HPS 0.2.2：修掉进程内装载的基址重叠（真机 0.2.1 的 SIGSEGV）

## 1. 真机 0.2.1 结果（用户华为 EMUI 手机，截图 `evidence-hps-0-2-2-2026-12-25/real-device-0.2.1-run-exit139.png`）

- execmem 探测**没有被拒**（输出里没有 `anonymous PROT_EXEC mmap denied`），mmap / mprotect 也没报错；
- 输出到 `hepu-runner: falling back to in-process ELF loader` 之后进程直接 **SIGSEGV**（Java 看到退出码 139 = 128+11），没有任何程序输出。

## 2. 根因（本机 readelf 实证）

`readelf -lW` 两个文件（0.2.1）：

```
hello (HUG 程序):   LOAD 0x000000 vaddr 0x1000000 …（入口 0x10111a0）
libhpe_runner.so:   LOAD 0x000000 vaddr 0x1000000 …（入口 0x1011640）
```

加载器和 HUG 程序都是 zig `aarch64-linux-musl -static` 的 ET_EXEC，**默认装载基址都是 0x1000000**。进程内装载按 `p_vaddr` 用 `MAP_FIXED` 把程序映射到 0x1000000–0x1036000，正好把**正在执行的加载器自己的代码与数据**覆盖掉 → 取指/取数立刻崩。

（宿主自测没暴露这个问题：Ubuntu gcc 默认编 PIE，加载器在 0x55…，x86_64 musl 程序在 0x400000，两者不重叠。此教训已记入：宿主自测要覆盖「同基址」场景。）

## 3. 0.2.2 的修正

| 改动 | 说明 |
|---|---|
| 加载器改链到 0x60000000 | `build-native.sh` 给 `libhpe_runner.so` 加 `-Wl,--image-base=0x60000000`（lld 认这个参数；`-Ttext-segment` 对 zig/lld ELF 无效，试过）；HUG 程序仍在 zig 默认 0x1000000，区间不再相交 |
| 装载前冲突检查 | 解析 `/proc/self/maps`，若 [lo,hi) 与任何已有映射相交，打印 `target range … conflicts with an existing mapping: <那一行> (loader image base too close to program vaddr; refuse to overwrite)` 并退出 126，**绝不再覆盖** |
| 装载放到 fork 出的子进程 | 父进程 `waitpid`：正常退出则透传退出码；被子进程信号杀死则打印 `child process died with signal N` 并返回 128+N |
| 崩溃处理器 | 子进程装 SIGSEGV/SIGBUS/SIGILL/SIGTRAP 处理器（独立 64KB 信号栈）；处理器只用 `write`/`_exit`（自写十六进制格式，不调 snprintf——宿主验证过 snprintf 版会在处理器内再崩）；打印 `signal N addr=… pc=… sp=… pc_in_image=+…` 后 `_exit(128+sig)` |
| 宿主侧文案 | `NativeRunner` 把退出码 129–192 翻译为「程序被信号 N 终止」，提示把 `hepu-runner[inproc]` 诊断发给开发者 |
| 版本 | 0.2.2，versionCode 8 |

## 4. 验证（本机）

| 检查 | 结果 | 证据 |
|---|---|---|
| 装载区间 | 加载器 LOAD 0x60000000（入口 0x600120e0）；hello LOAD 0x1000000（入口 0x10111a0） | `runner-host-selftest.txt` |
| 宿主 [A] 进程内装载（fork 子进程）跑 musl 静态 hello | `HOST-EXEC-OK argc=3 hi`，`exit=7` 透传 | 同上 |
| 宿主 [B] malloc(100KB)/getenv/stderr/退出码 42 | 与直接运行一致 | 同上 |
| 宿主 [C] 复现 0.2.1 故障场景（用 zig 把 x86_64 加载器也链到 0x1000000） | 输出冲突的那行映射并 `exit=126`，不再 SIGSEGV | 同上 |
| 宿主 [D] 崩溃处理器（装载一个空指针解引用的 musl 程序） | `before crash` → `hepu-runner[inproc]: signal 11 addr=0x1 pc=0x1001425 sp=0x… pc_in_image=+0x1425`，`exit=139` | 同上 |
| 单测 | 22/22 PASS（10+8+4） | `TEST-*.xml` |
| APK | `org.hepu.service` 0.2.2（versionCode 8）；含 `lib/arm64-v8a/libhpe_runner.so`；v2 签名通过 | `aapt2-badging.txt`、`apksigner-verify.txt` |
| 指纹 | `sha256 = 8f46b138ff4fd6c0de655cdd735cc80ada5daf48f067aad30dc09119ef8235c2` | `apk-sha256.txt` |

## 5. 真机结果（0.2.2，用户华为 EMUI 手机，截图 `real-device-0.2.2-run-success.png`）—— **成功**

```
运行成功 · 退出码 0 · 耗时 108 ms
hepu-runner: exec strategies failed …（memfd+execveat / /proc/self/fd / direct execve 均 errno=13）
hepu-runner: falling back to in-process ELF loader
HELLO-NATIVE-OK
赫普原生程序（arm64 静态 ELF）正在安卓手机上运行
kernel: Linux 5.10.43 (aarch64)
pid=18094 argc=1 argv[0]=/data/user/0/org.hepu.service/files/apps/com.hepu.sample.arm64/bin/hello
```

结论：**不 root 的普通安卓手机上，赫普工具链产物（aarch64 静态 musl ELF，HUG2 包）已被原生执行并回显输出**。执行路径最终定为：`libhpe_runner.so`（native 库目录、系统允许 exec）→ exec 三路被 SELinux 拒 → 进程内 ELF 装载（execmem 被放行）→ 跳 `e_entry` 原生执行；设备内核 Linux 5.10.43 aarch64（对应 Android 12/EMUI 12 一档）。

- 仍未真机复测：0.1.3 外观（官方 HEPU 图标/赫普蓝）、0.1.4 快捷开关与「系统里的位置」、0.1.1 的启动闪退修复（0.2.2 能启动运行页已间接说明 0.1.1 修复有效）。
- 下一步：A2（hbuild/hepu-cc `--target android-arm64` 或把 tools/native 的构建脚本固化进工具链）、A3（图形上屏与输入：Surface/Framebuffer 通过 JNI 桥接）；更多系统调用/线程/dlopen 的程序在进程内装载下的行为待测。

## 6. 交付物

- `dist/hepu-service-0.2.2.apk`（**请装这个**；`samples/sample-hello-arm64.hug` 未变，已装的不必重装）
