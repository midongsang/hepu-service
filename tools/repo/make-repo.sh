#!/usr/bin/env bash
# 生成「静态应用源」示例仓库（不需要服务器）：
#   dist/repo/repo.json + *.hug，以及打包好的 dist/hepu-sample-repo-<ver>.zip
# 发布：把 repo.json 和 *.hug 作为同一目录 / 同一 GitHub Release 的资产上传（make-release 时可一起传），
#       App 里填 repo.json 的 https 地址（或直接用预置示例源 releases/latest/download/repo.json）。
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
VER=$(grep -m1 "versionName" "$ROOT/app/build.gradle" | sed -E "s/.*'([^']+)'.*/\1/")
OUT="$ROOT/dist/repo"
SAMPLES="$ROOT/samples"
rm -rf "$OUT"
mkdir -p "$OUT"
for f in sample-hello-arm64.hug sample-gfx-arm64.hug sample-crash-arm64.hug sample-hbuild-android.hug; do
  cp "$SAMPLES/$f" "$OUT/$f"
done
python3 - "$OUT" "$VER" <<'PY'
import hashlib, json, os, sys
out, ver = sys.argv[1], sys.argv[2]
meta = [
    ("com.hepu.sample.arm64", "赫普示例（arm64）", "1.0.0", "sample-hello-arm64.hug", "arm64", "none",
     "arm64 静态 hello：进程内 ELF 装载运行，输出 HELLO-ANDROID-OK。"),
    ("com.hepu.sample.gfx", "赫普示例 · 共享画布", "1.0.0", "sample-gfx-arm64.hug", "arm64", "display",
     "共享画布 + 触摸事件：三色条、点阵文字、触摸十字线（arm64）。"),
    ("com.hepu.sample.crash", "赫普示例 · 崩溃日志", "1.0.0", "sample-crash-arm64.hug", "arm64", "none",
     "故意触发 SIGSEGV，验证崩溃诊断与运行日志保存。"),
    ("com.hepu.helloandroid", "赫普示例 · hbuild 交叉编译", "1.0.0", "sample-hbuild-android.hug", "arm64", "none",
     "用 hepu-os 的 hbuild --target android-arm64 编出的 hello。"),
]
apps = []
for app_id, name, version, entry, arch, session, desc in meta:
    p = os.path.join(out, entry)
    data = open(p, "rb").read()
    apps.append({
        "app_id": app_id, "name": name, "version": version, "entry": entry,
        "sha256": hashlib.sha256(data).hexdigest(), "size": len(data),
        "arch": arch, "session": session, "description": desc,
    })
repo = {"schema": 1, "name": "赫普示例源", "generator": f"hepu-service {ver} tools/repo/make-repo.sh", "apps": apps}
open(os.path.join(out, "repo.json"), "w", encoding="utf-8").write(json.dumps(repo, ensure_ascii=False, indent=2) + "\n")
print(json.dumps(repo, ensure_ascii=False, indent=2))
PY
# 应用自身更新清单 update.json：指向同目录（同一 Release / 静态目录）的 APK
APK="$ROOT/dist/hepu-service-$VER.apk"
if [ -f "$APK" ]; then
  python3 - "$OUT" "$APK" "$VER" <<'PY'
import hashlib, json, os, re, sys
out, apk, ver = sys.argv[1], sys.argv[2], sys.argv[3]
gradle = open(os.path.join(os.path.dirname(out), "..", "app", "build.gradle"), encoding="utf-8").read() if False else None
vc = None
root = os.path.abspath(os.path.join(out, "..", ".."))
for line in open(os.path.join(root, "app", "build.gradle"), encoding="utf-8"):
    m = re.search(r"versionCode\s+(\d+)", line)
    if m: vc = int(m.group(1))
data = open(apk, "rb").read()
notes = os.environ.get("UPDATE_NOTES", "应用源自带国内镜像（gh-proxy / ghproxy，失败自动回退 GitHub）；设置中心新增「检查更新」，可从应用源直接下载并校验新版本。")
info = {
    "version_code": vc, "version_name": ver, "apk": os.path.basename(apk),
    "sha256": hashlib.sha256(data).hexdigest(), "size": len(data), "notes": notes,
}
open(os.path.join(out, "update.json"), "w", encoding="utf-8").write(json.dumps(info, ensure_ascii=False, indent=2) + "\n")
print("update.json:", json.dumps(info, ensure_ascii=False))
PY
fi
ZIP="$ROOT/dist/hepu-sample-repo-$VER.zip"
rm -f "$ZIP"
(cd "$OUT" && zip -q -r "$ZIP" .)
echo "repo -> $OUT"
echo "zip  -> $ZIP ($(stat -c %s "$ZIP") bytes, sha256 $(sha256sum "$ZIP" | cut -d' ' -f1))"
