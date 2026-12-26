# HPS 0.6.0 — 国内镜像应用源 + 检查更新（服务自身）

日期：2026-12-25　仓库：`midongsang/hepu-service`　版本：0.6.0（versionCode 15）
设计：`docs/planning/M4_APP_SOURCE_DESIGN_2026-12-25.md`（0.6.0 修订）

## 1. 改了什么

### 1.1 应用源：国内镜像优先、自动回退
- `AppStore.DEFAULT_REPO_URLS`（自动模式）顺序：
  1. `https://gh-proxy.com/https://github.com/midongsang/hepu-service/releases/latest/download/repo.json`
  2. `https://ghproxy.net/https://github.com/midongsang/hepu-service/releases/latest/download/repo.json`
  3. `https://github.com/midongsang/hepu-service/releases/latest/download/repo.json`
- `SourceStore.kind` 从 `http` 拆成 `auto`（示例源，按上面顺序自动回退）/ `http`（自定义 HTTPS 地址，单一来源）。
- `AppStore.fetchIndex()` 返回 `IndexResult(index, url)`；依次尝试候选地址，第一个成功的写入 `lastGood`，下次排最前。
- 包与 `update.json` 跟随「同一个镜像」：`resolveSibling(索引地址, 文件名)`，所以 gh-proxy/ghproxy 包裹的长 URL 也直接成立。
- `AppStore.downloadFromCandidates(urls, dest, maxBytes, sha256, progress, label)`：逐个镜像下载到 `.part` → 校验 SHA-256 → 成功才改名；某个镜像挂了或缓存了旧包（sha 不符）自动换下一个；全部失败抛「所有地址都下载失败：\n- 地址：原因 …」（单地址时保留原中文原因）。
- 商店页：「使用示例源」写 `auto`；来源说明列出三个地址和「上次可用 host」；刷新成功后状态行显示「来源 gh-proxy.com」等。

### 1.2 检查更新（赫普服务自身）
- 同一 Release / 静态目录放 `update.json`：`version_code`、`version_name`、`apk`、`sha256`、`size`、`notes`；
  `tools/repo/make-repo.sh` 在 APK 拷到 `dist/` 后自动生成。
- 新增 `UpdateChecker`：`parse`（校验字段/文件名/SHA-256）、`isNewer`（比 versionCode）、`fetch(store)`（走当前源/镜像同目录 `update.json`）、
  `downloadApk(store, info)`（下载到 `files/updates/`、空间检查、SHA-256 校验、缓存复用）、`installIntent(apk)`。
- 新增 `ApkProvider`（`org.hepu.service.apk`，exported=false，只读）：`files/updates/*.apk` 通过 `content://` 交给系统安装器（targetSdk 24+ 不能暴露 file://）；拒绝目录穿越和非 .apk。
- Manifest 新增 `<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES"/>` 与 provider。
- 设置中心「关于」卡片新增 **「检查更新」** 行（显示当前版本）：未设置应用源时引导去商店页；否则检查 → 「已是最新版本」或「发现新版本 X」对话框（大小/更新说明）→「下载并安装」显示下载进度 → 校验 → 交给系统安装器（需用户允许「安装未知应用」）。
- `app/build.gradle`：0.5.1(14) → 0.6.0(15)。

测试：59 项全部通过（新增 `UpdateCheckerTest` 8 项；`AppStoreTest` 9 → 12 项：默认镜像顺序、自动回退并记住上次成功、全部失败聚合错误、旧镜像坏包自动换下一个好镜像）。

## 2. 本机验证（证据目录 `evidence-hps-0-6-0-2026-12-25/`）

- `TEST-*.xml`：ActivitySmokeTest 11、AppStoreTest 12、HugParserTest 10、RenderScreenshotTest 5、RepoParserTest 5、RunLogStoreTest 2、UpdateCheckerTest 8、UxSessionTest 6 = 59 项，0 失败 0 错误。
- `sha256.txt`：`hepu-service-0.6.0.apk` `a0f3f6f9cd8e7112834d3d0b68b78b1ec2c55d6132c611cbf47ccf6bb0387f0e`；`repo.json` `1733b993…`；`update.json` `2248be41…`；zip `7bbf1935…`。
- `aapt2-badging.txt`：versionCode 15 / 0.6.0；权限 INTERNET、REQUEST_INSTALL_PACKAGES。
- `apksigner-verify.txt`：签名通过（同一发布 keystore）。
- `release-url-check.txt`：Release `v0.6.0` 发布后，`gh-proxy.com` / `ghproxy.net` / `github.com` 三条路径的 `repo.json`、`update.json`、`sample-gfx-arm64.hug`、`hepu-service-0.6.0.apk` 全部 HTTP 200，下载后的 sha256 与清单一致。

## 2.1 真机验证（2026-12-26，用户截图）

- `real-device-0.6.0-check-update-latest.png`：设置中心「关于」卡片可见「检查更新 / 当前版本 0.6.0 · 从应用源/国内镜像检查赫普服务新版本」入口；点击后弹窗「检查更新 — 已是最新版本（0.6.0）。」→ **检查更新（走镜像 update.json）真机通过**。
- `real-device-0.6.0-shared-canvas.png`：共享画布运行正常——`HEPU GFX OK`、`FRAME 975`、`SIZE 720X1350`、`EVENTS 172`、`TOUCH 558 26`，深蓝/青绿/浅灰三色条、`HEPUOS SHARED CANVAS` 点阵文字、琥珀色十字线。
- 说明：本次两张截图未包含「应用源（商店）」列表/安装过程；商店里从镜像源刷新列表并安装的路径，待用户补一张商店页截图确认（或口头确认已从商店安装）。
- 尚未在真机走到「发现新版本 → 下载并安装 → 系统安装器」这一步（因为当前最新就是 0.6.0，需要下一个版本才能验证）。

## 3. 真机验收步骤（待用户）

1. 覆盖安装 `dist/hepu-service-0.6.0.apk`。
2. 「应用源（商店）」→「使用示例源」：应显示「应用源：赫普示例源 · 共 4 个应用（来源 gh-proxy.com 或 ghproxy.net）」，无需直连 GitHub。
3. 安装「赫普示例 · 共享画布」→ 运行 → 共享画布页正常。
4. 设置中心 →「关于」→「检查更新」→ 应提示「已是最新版本（0.6.0）」（因为当前最新就是这个版本）。
5. 下次发新版时（update.json 的 version_code 更大）再点「检查更新」→ 发现新版本 → 下载并安装 → 系统安装器弹出（首次需允许本应用「安装未知应用」）。

## 4. 状态

- 本机：代码、59 项单测、APK 构建、GitHub Release v0.6.0（含 update.json）发布、三条路径免登录校验完成。
- 真机：**部分已验证（2026-12-26）**——检查更新（已是最新 0.6.0）与共享画布运行有真机截图；商店镜像源刷新/安装待补截图；自更新的「下载并安装」要等下一版才能真机验证。
- 注意：镜像（gh-proxy.com / ghproxy.net）是第三方公共服务，可用性不由我们保证；界面会把失败原因逐条列出，并自动回退到下一个地址。自定义 HTTPS 源仍可绕开镜像。
