---
title: "HPS 0.2.1：真机 0.2.0 三种 exec 全被拒（EACCES）→ 运行层加「进程内 ELF 装载」回退"
status: active
sys_version: 0.69.1
updated: 2026-12-25
owner: status
---

# HPS 0.2.1：arm64 运行层改为「先 exec，被拒则进程内装载」

## 1. 真机结果（0.2.0，用户华为 EMUI 手机，截图 evidence-hps-0-2-1-2026-12-25/real-device-0.2.0-run-exit126.png）

装在手机上的 0.2.0 运行 `com.hepu.sample.arm64` 输出：

```
hepu-runner: all exec strategies failed for /data/user/0/org.hepu.service/files/apps/com.hepu.sample.arm64/bin/hello
  memfd+execveat: Permission denied (errno=13)
  /proc/self/fd:  Permission denied (errno=13)
  direct execve:  Permission denied (errno=13)
```

结论：
- **`libhpe_runner.so` 本身从 native 库目录被 exec 成功**（否则不会有上面这段输出）——这条路通了。
- 但被运行的程序在三种 exec 方式（含 memfd+execveat）下全部 `EACCES`。说明这台 EMUI（内核/SELinux 策略）对「非安装来源的可执行文件」以及「匿名内存文件 exec」都拒绝，不是换个路径能绕开的。Android 10+ 的 W^X 在这里执行得比预期更严。
- 不 root、不改系统设置的前提下，**exec 路线到此为止**。

## 2. 0.2.1 的做法：进程内装载（in-process ELF loader）

既然「让内核去 exec 我们的程序」被拒，就不让内核 exec：**由已被允许执行的 `libhpe_runner.so` 自己把 HUG 里的静态 ELF 映射进自己的进程，直接跳进去执行**。程序仍是 ARM64 指令在 CPU 上原生执行（不是模拟/解释），只是装载工作由加载器在用户态完成。

`tools/native/hepu_runner.c` 依次：

| 步骤 | 内容 |
|---|---|
| ① exec 尝试（保留） | memfd+execveat → /proc/self/fd → 直接 execve（Android 8/9 等宽松设备走这条，最干净） |
| ② 回退：execmem 探测 | `mmap(4096, PROT_READ|PROT_EXEC, ANON)` 试一下匿名可执行映射；被 SELinux 拒就打印 `anonymous PROT_EXEC mmap denied: … errno=… — execmem blocked by SELinux` 后退出 126 |
| ③ 落位 | 校验 ELF64 LE、`e_machine==AArch64`、`e_type==ET_EXEC`（静态非 PIE）；把 [lo,hi) 覆盖区间 `MAP_FIXED` 占位 RW，按 `p_vaddr` 拷贝各 PT_LOAD，清 BSS（匿名页本就为 0）；按页合并 R/W/X 后 `mprotect`；`__builtin___clear_cache` 刷指令缓存 |
| ④ 新栈 | `mmap` 8MB 新栈；压入 execfn / platform("aarch64") / 16 字节 AT_RANDOM；摆放 `argc, argv[], NULL, envp[], NULL, auxv[]`（AT_PHDR/AT_PHNUM/AT_PHENT/AT_ENTRY/AT_PAGESZ/AT_CLKTCK/AT_HWCAP/AT_HWCAP2/AT_SYSINFO_EHDR/AT_RANDOM/AT_EXECFN/AT_PLATFORM/AT_SECURE/AT_UID/EUID/GID/EGID + AT_NULL），SP 16 字节对齐 |
| ⑤ 跳转 | `mov sp, x0; br x1` 跳到 `e_entry`；此后 musl 自己完成 TLS 与 libc 初始化，程序的 `exit_group` 即加载器进程的退出码，stdout/stderr 原样被 App 收集 |

诊断更清楚：exit=126 时页面会给出 exec 三路的 errno 以及 execmem 探测结果，能直接判断是「execmem 也被禁」还是别的。

## 3. 验证（本机）

| 检查 | 结果 | 证据 |
|---|---|---|
| 宿主自测 [A]：exec 路径（memfd+execveat） | 同一份 hepu_runner.c 用 gcc 编成 x86_64 版，对 musl 静态程序：输出 `HOST-EXEC-OK argc=3 hi`，`exit=7`（程序返回码透传） | `evidence-hps-0-2-1-2026-12-25/runner-host-selftest.txt` |
| 宿主自测 [B]：进程内装载（`HEPU_RUNNER_FORCE_INPROC=1`） | 输出与 [A] 完全一致，`exit=7` | 同上 |
| 宿主自测 [C]：进程内装载下 malloc 100KB / getenv / stderr / 退出码 42 | 与直接运行同一程序逐字一致（`MALLOC-OK len=99999 env=env-works`、`to-stderr`、`exit=42`） | 同上 |
| 反例记录 | glibc 静态程序在进程内装载下段错误（glibc 启动需要更多 auxv/自引用）；本加载器只面向 musl 静态 ET_EXEC——赫普工具链产物正是此类 | 现场 |
| arm64 加载器形态 | `ELF 64-bit LSB executable, ARM aarch64, statically linked`，`Type: EXEC`，36080 字节 | 同上 |
| 单测 | 22/22 PASS（与 0.2.0 相同 10+8+4；运行页失败态文案随 126 说明更新，渲染截图已刷新） | `TEST-*.xml`、`screenshots/run.png` |
| APK | `org.hepu.service` 0.2.1（versionCode 7），minSdk 26 / targetSdk 34，含 `lib/arm64-v8a/libhpe_runner.so`，v2 签名通过 | `aapt2-badging.txt`、`apksigner-verify.txt` |
| 指纹 | `sha256 = 04dee91e7f4c9fccd0b83a6a30a844a4a968771591ae73044d1f4b4c7939da72` | `apk-sha256.txt` |

## 4. 仍未验证（真机）

1. **EMUI 上是否放行匿名 PROT_EXEC 映射（execmem）**：这是 0.2.1 成败的唯一关键。放行 → hello 应打印 `HELLO-NATIVE-OK` 且状态「运行成功 · 退出码 0」；不放行 → 页面显示 `execmem blocked by SELinux` 那条诊断。若真被拒，备选只剩：把程序装成 APK 的 native lib（需每包生成/签名/安装 APK，重）、或自写 ARM64 指令解释器（纯软件模拟，慢且工作量大），需要用户拍板。
2. 即使放行，复杂程序（线程、信号、大量 mmap、dlopen）在进程内装载下的行为还没测；hello 只用 write/uname/getpid/mmap(musl malloc)/exit_group。
3. 0.1.3/0.1.4 的外观与快捷开关仍未真机复测（本会话未收到反馈）。

## 5. 交付物

- `dist/hepu-service-0.2.1.apk`（**请装这个**，覆盖 0.2.0 即可；`samples/sample-hello-arm64.hug` 不变，手机里已装的不用重装）
