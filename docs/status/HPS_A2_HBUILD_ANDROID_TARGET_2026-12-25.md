# M3-A2 · hepu-os `hbuild --target android-arm64`（跨仓库改动，已完成本机验证）

- 日期：2026-12-25
- 改动仓库：`midongsang/hepu-os` 提交 `f14df23`（`tools/hbuild/hbuild.c`、`tools/hug/hug.c`、`docs/guides/NATIVE_SDK.md`、`tools/hbuild/tests/android-hello/`、`docs/status/evidence-hbuild-android-arm64-2026-12-25/`）
- 本仓库（hepu-service）配套：`samples/sample-hbuild-android.hug`（由 `hbuild pack --target android-arm64` 产出）、`HugParserTest.parsesHbuildAndroidTargetSample`（解析通过，10/10）。
- 状态：**真机验证成功**（华为 EMUI + 赫普服务 0.3.2）：`samples/sample-hbuild-android.hug` 由 `hbuild pack --target android-arm64` 交叉构建，装到手机点「运行」→「运行成功 · 退出码 0 · 耗时 106 ms」，输出 `HELLO-ANDROID-OK Linux aarch64`；截图 `evidence-hps-a2-2026-12-25/real-device-hbuild-android-success.png`。**M3-A2 完成，M3（A1/A2/A3）全部完成。**

## 改了什么（hepu-os）
- `hbuild build|pack --target android-arm64`：编译器前缀取 `$HEPU_ANDROID_CC`（可带参数，如 `"zig cc -target aarch64-linux-musl"`），否则 `$ZIG`（或 `$HEPU_ZIG`）拼 `<zig> cc -target aarch64-linux-musl`；编译加 `-O2`，链接加 `-static -s`；构建后核对产物 ELF `e_machine=183`（aarch64），否则报错。
- `hbuild pack --target android-arm64`：manifest 写 `target_arch:["arm64"]`、`runtime:"native64"`、`session`（取 `hepu.json` 可选字段，默认 `none`，图形应用写 `display`）、`min_memory_mb:64`、`name_zh`；`hug` 默认 `/usr/bin/hug`，可用 `$HUG` 指定。
- `hbuild run --target android-arm64` 明确报错（交叉产物不能在构建机直接跑）。
- 默认 `--target native`（x86_64，`/usr/bin/hepu-cc`）行为不变；`hepu-cc` 本身是系统内 TinyCC 包装器（只产 x86_64、源码不在仓库内），**没有改**，android-arm64 走外部 zig。
- `hug.c` 的 ELF 检查同时接受 x86_64(62) / aarch64(183)。

## 本机验证
- `tools/hbuild/tests/android-hello`（session=none）与临时工程 hellodisplay（session=display）分别用 `ZIG=…` 与 `HEPU_ANDROID_CC="… cc -target aarch64-linux-musl"` 两种方式构建：产物 `ELF 64-bit LSB executable, ARM aarch64, statically linked, stripped`，`hug verify` 通过；display 工程 manifest 含 `session:"display"`、`target_arch:["arm64"]`（证据 `evidence-hps-a2-2026-12-25/hbuild-android-arm64.log`）。
- 赫普服务 `HugParser` 解析 `sample-hbuild-android.hug`：appId `com.hepu.helloandroid`、arch arm64、runtime native64、session none、entry `bin/helloandroid`，通过。

## 真机结果（截图 `real-device-hbuild-android-success.png`）
- 运行页：`运行 · helloandroid`、`运行成功 · 退出码 0 · 耗时 106 ms`，输出 `hepu-runner … falling back to in-process ELF loader` + `HELLO-ANDROID-OK Linux aarch64`。
- 证明链路：hepu-os `hbuild pack --target android-arm64`（zig 交叉）→ HUG2 包 → 赫普服务 0.3.2 安装 → arm64 运行层（进程内装载）→ 正常退出 0。
