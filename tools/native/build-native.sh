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

echo "[2/4] arm64 示例 hello（静态 ELF）"
"$ZIG" cc -target "$TARGET" -O2 -static -s -o "$OUT/hello/bin/hello" "$ROOT/tools/native/hello_arm64.c"
cp "$ROOT/tools/native/manifest-hello-arm64.json" "$OUT/hello/manifest.json"

echo "[3/4] 打包 samples/sample-hello-arm64.hug"
"$OUT/hug" pack "$OUT/hello" "$ROOT/samples/sample-hello-arm64.hug"
"$OUT/hug" verify "$ROOT/samples/sample-hello-arm64.hug"

echo "[4/4] arm64 运行层加载器 app/src/main/jniLibs/arm64-v8a/libhpe_runner.so"
# 注意：加载器自身要用 -Wl,--image-base=0x60000000 链接，与 HUG 程序默认的装载基址 0x1000000 错开，
# 否则进程内装载会 MAP_FIXED 覆盖加载器自己的镜像（0.2.1 真机 SIGSEGV 的根因）
"$ZIG" cc -target "$TARGET" -O2 -static -s -Wl,--image-base=0x60000000 -o "$ROOT/app/src/main/jniLibs/arm64-v8a/libhpe_runner.so" "$ROOT/tools/native/hepu_runner.c"

file "$OUT/hello/bin/hello" "$ROOT/app/src/main/jniLibs/arm64-v8a/libhpe_runner.so"
ls -la "$ROOT/samples/sample-hello-arm64.hug"