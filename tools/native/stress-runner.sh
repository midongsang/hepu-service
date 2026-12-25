#!/usr/bin/env bash
# 赫普服务 · M3-A4 运行层稳定性/崩溃捕获宿主自测（不需要真机）
#   1) 连续 10 次启动/退出 hello_gfx（宿主版 hello_arm64 同源 hello 也行）→ 每次退出码 0
#   2) 连续 10 次运行故意崩溃的 crash 示例 → 每次退出码 139(128+SIGSEGV)，且 stderr 带 hepu-runner[inproc] 的 signal/pc 诊断
# 用法：bash tools/native/stress-runner.sh [证据输出目录]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ZIG="${ZIG:-/home/user/android-dev/toolchains/zigpy/ziglang/zig}"
OUT="$ROOT/build/native/host"
EVID="${1:-$ROOT/docs/status/evidence-hps-0-4-0-2026-12-25}"
mkdir -p "$OUT" "$EVID"

gcc -O2 -o "$OUT/hepu-runner-host" "$ROOT/tools/native/hepu_runner.c"
"$ZIG" cc -target x86_64-linux-musl -O2 -static -no-pie -s -o "$OUT/crash_host" "$ROOT/tools/native/crash_arm64.c"
"$ZIG" cc -target x86_64-linux-musl -O2 -static -no-pie -s -o "$OUT/hello_host" "$ROOT/tools/native/hello_arm64.c"

LOG="$EVID/runner-stress-10x.txt"
: > "$LOG"
echo "== A4 宿主自测（$(date -u +%Y-%m-%dT%H:%M:%SZ)）runner=$OUT/hepu-runner-host ==" >> "$LOG"

ok=1; hello_ok=0; crash_ok=0
for i in $(seq 1 10); do
  out=$(HEPU_RUNNER_FORCE_INPROC=1 "$OUT/hepu-runner-host" "$OUT/hello_host" 2>&1); rc=$?
  echo "[hello #$i] rc=$rc first=$(echo "$out" | grep -m1 HELLO-NATIVE-OK || echo '(missing HELLO-NATIVE-OK)')" >> "$LOG"
  if [ "$rc" = 0 ] && echo "$out" | grep -q HELLO-NATIVE-OK; then hello_ok=$((hello_ok+1)); else ok=0; fi
done
for i in $(seq 1 10); do
  set +e
  out=$(HEPU_RUNNER_FORCE_INPROC=1 "$OUT/hepu-runner-host" "$OUT/crash_host" 2>&1); rc=$?
  set -e
  sig=$(echo "$out" | grep -m1 "hepu-runner\[inproc\]:" || true)
  echo "[crash #$i] rc=$rc diag=${sig:-（没有崩溃诊断！）}" >> "$LOG"
  if [ "$rc" = 139 ] && echo "$out" | grep -q "hepu-runner\[inproc\]: signal 11"; then crash_ok=$((crash_ok+1)); else ok=0; fi
done
echo "SUMMARY: hello $hello_ok/10 (exit 0), crash $crash_ok/10 (exit 139 + signal 11 diag), overall=$([ $ok = 1 ] && echo OK || echo FAIL)" >> "$LOG"
tail -25 "$LOG"
[ $ok = 1 ]
