#!/usr/bin/env bash
# 赫普服务 · M3-A3 共享画布「宿主模拟」验证（不需要真机）
#   1. 编宿主 x86_64-musl 版 hello_gfx（与 arm64 版同一份源码）
#   2. 编宿主版加载器（gcc，PIE 基址，不覆盖程序）与 ux_host_sim
#   3. 跑 ux_host_sim：建共享文件 → 起加载器进程内装载 hello_gfx → 抓前台缓冲 PPM、注入触摸事件 → 校验像素
# 用法：bash tools/native/verify-ux-host.sh [证据输出目录]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ZIG="${ZIG:-/home/user/android-dev/toolchains/zigpy/ziglang/zig}"
OUT="$ROOT/build/native/host"
EVID="${1:-$ROOT/docs/status/evidence-hps-0-3-0-2026-12-25}"
mkdir -p "$OUT" "$EVID"

echo "[1/4] 宿主版 hello_gfx（x86_64-linux-musl 静态）"
"$ZIG" cc -target x86_64-linux-musl -O2 -static -no-pie -s -o "$OUT/hello_gfx_host" \
    "$ROOT/tools/native/hello_gfx.c" "$ROOT/tools/sdk/hepu_ux.c"

echo "[2/4] 宿主版加载器 hepu-runner-host（gcc）"
gcc -O2 -o "$OUT/hepu-runner-host" "$ROOT/tools/native/hepu_runner.c"

echo "[3/4] 宿主模拟器 ux_host_sim"
gcc -O2 -Wall -Wextra -o "$OUT/ux_host_sim" "$ROOT/tools/native/ux_host_sim.c"

echo "[4/4] 运行模拟：抓帧 + 注入触摸 + 像素校验"
"$OUT/ux_host_sim" "$OUT/hepu-runner-host" "$OUT/hello_gfx_host" "$EVID" | tee "$EVID/ux-host-sim-stdout.txt"
# PPM → PNG 便于人眼查看（有 Python PIL 则转，没有则跳过）
python3 - "$EVID/snap-first.ppm" "$EVID/snap-touch.ppm" <<'PY' 2>/dev/null || true
import sys
try:
    from PIL import Image
    for p in sys.argv[1:]:
        Image.open(p).save(p[:-4] + ".png")
except Exception as e:
    print("（未转 PNG：%s）" % e)
PY
ls -la "$EVID"
