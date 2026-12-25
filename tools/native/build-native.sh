#!/usr/bin/env bash
# 赫普服务 · arm64 原生产物构建（M3-A1）
#   - 用 zig 的 clang（zig cc -target aarch64-linux-musl，内置 musl）交叉编译：
#       build/native/hello/bin/hello                     arm64 静态 ELF 示例
#       app/src/main/jniLibs/arm64-v8a/libhpe_runner.so  运行层加载器（打进 APK 的 native lib）
#   - 用宿主机 gcc 编译本仓库的 HUG 打包工具 tools/hug/hug.c（已支持 AArch64 ELF 校验），
#     把 hello 打成 samples/sample-hello-arm64.hug
# 依赖：gcc、zig（ZIG 环境变量可指定路径，默认取 /home/user/android-dev/toolchains/zigpy/ziglang/zig）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ZIG="${ZIG:-/home/user/android-dev/toolchains/zigpy/ziglang/zig}"
OUT="$ROOT/build/native"
TARGET="aarch64-linux-musl"

mkdir -p "$OUT/hello/bin" "$ROOT/app/src/main/jniLibs/arm64-v8a"

echo "[1/4] 宿主机打包工具 build/native/hug"
gcc -O2 -o "$OUT/hug" "$ROOT/tools/hug/hug.c"

echo "[2/6] arm64 示例 hello（静态 ELF）"
"$ZIG" cc -target "$TARGET" -O2 -static -s -o "$OUT/hello/bin/hello" "$ROOT/tools/native/hello_arm64.c"
cp "$ROOT/tools/native/manifest-hello-arm64.json" "$OUT/hello/manifest.json"

echo "[3/6] 打包 samples/sample-hello-arm64.hug"
"$OUT/hug" pack "$OUT/hello" "$ROOT/samples/sample-hello-arm64.hug"
"$OUT/hug" verify "$ROOT/samples/sample-hello-arm64.hug"

echo "[4/6] arm64 共享画布示例 hello_gfx（A3）"
mkdir -p "$OUT/gfx/bin"
"$ZIG" cc -target "$TARGET" -O2 -static -s -o "$OUT/gfx/bin/hello_gfx" \
    "$ROOT/tools/native/hello_gfx.c" "$ROOT/tools/sdk/hepu_ux.c"
cp "$ROOT/tools/native/manifest-gfx-arm64.json" "$OUT/gfx/manifest.json"
"$OUT/hug" pack "$OUT/gfx" "$ROOT/samples/sample-gfx-arm64.hug"
"$OUT/hug" verify "$ROOT/samples/sample-gfx-arm64.hug"

echo "[4b/6] arm64 崩溃示例 crash（A4 崩溃捕获）"
mkdir -p "$OUT/crash/bin"
"$ZIG" cc -target "$TARGET" -O2 -static -s -o "$OUT/crash/bin/crash" "$ROOT/tools/native/crash_arm64.c"
cp "$ROOT/tools/native/manifest-crash-arm64.json" "$OUT/crash/manifest.json"
"$OUT/hug" pack "$OUT/crash" "$ROOT/samples/sample-crash-arm64.hug"
"$OUT/hug" verify "$ROOT/samples/sample-crash-arm64.hug"

echo "[5/6] 宿主模拟验证（A3：抓帧/触摸/像素校验，不需真机）"
bash "$ROOT/tools/native/verify-ux-host.sh" "$ROOT/docs/status/evidence-hps-0-3-0-2026-12-25"
echo "[5b/6] 运行层 10 次稳定性 + 崩溃捕获自测（A4，不需真机）"
bash "$ROOT/tools/native/stress-runner.sh" "$ROOT/docs/status/evidence-hps-0-4-0-2026-12-25"
"$OUT/hug" verify "$ROOT/samples/sample-gfx-arm64.hug"

echo "[6/6] arm64 运行层加载器 app/src/main/jniLibs/arm64-v8a/libhpe_runner.so"
# 注意：加载器自身要用 -Wl,--image-base=0x60000000 链接，与 HUG 程序默认的装载基址 0x1000000 错开，
# 否则进程内装载会 MAP_FIXED 覆盖加载器自己的镜像（0.2.1 真机 SIGSEGV 的根因）
"$ZIG" cc -target "$TARGET" -O2 -static -s -Wl,--image-base=0x60000000 -o "$ROOT/app/src/main/jniLibs/arm64-v8a/libhpe_runner.so" "$ROOT/tools/native/hepu_runner.c"

file "$OUT/hello/bin/hello" "$OUT/gfx/bin/hello_gfx" "$ROOT/app/src/main/jniLibs/arm64-v8a/libhpe_runner.so"
ls -la "$ROOT/samples/sample-hello-arm64.hug" "$ROOT/samples/sample-gfx-arm64.hug" "$ROOT/samples/sample-crash-arm64.hug"