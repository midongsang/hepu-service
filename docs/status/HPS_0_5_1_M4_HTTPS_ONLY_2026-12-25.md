# HPS 0.5.1 — M4-lite 应用源（仅 HTTPS 静态源，去掉本地仓库）

日期：2026-12-25　仓库：`midongsang/hepu-service`　版本：0.5.1（versionCode 14）
设计：`docs/planning/M4_APP_SOURCE_DESIGN_2026-12-25.md`（0.5.1 修订）

## 1. 改了什么（相对 0.5.0）

- **去掉本地仓库**：`AppStore` 不再有 `localDir` / `importLocal`；`StoreActivity` 去掉「导入本地仓库」按钮、系统文件选择器 (`ACTION_OPEN_DOCUMENT`)、`onActivityResult`、`nameOf`、`REQ_PICK`。
- **预置 HTTPS 示例源**：`AppStore.DEFAULT_REPO_URL = https://github.com/midongsang/hepu-service/releases/latest/download/repo.json`；
  商店页两个按钮：「使用示例源」（一键写入默认源并刷新）、「自定义 HTTPS 源」（对话框输入，输入框默认填示例源地址）。
- **发布静态源**：新建 GitHub Release `v0.5.1`（tag `v0.5.1`），资产 = `repo.json` + 4 个 `.hug` + `hepu-sample-repo-0.5.1.zip` + `hepu-service-0.5.1.apk`。
  免登录走 `releases/latest/download/repo.json`，包按相对路径 `releases/latest/download/<entry>` 下载（GitHub 会 302 到 release-assets CDN，客户端自动跟随）。
- `app/build.gradle`：0.5.0(13) → 0.5.1(14)。

测试（48 项全部通过）：`AppStoreTest` 11 → 9（删 4 个本地仓库用例；新增 `follows302RedirectsLikeGithubReleases`、`defaultSourceIsHttpsGithubRelease`）；其余同 0.5.0（ActivitySmokeTest 11、HugParserTest 10、RenderScreenshotTest 5、RepoParserTest 5、RunLogStoreTest 2、UxSessionTest 6）。

## 2. 本机验证（证据目录 `evidence-hps-0-5-1-2026-12-25/`）

- `TEST-*.xml`：共 48 项，0 失败 0 错误（含 302 跳转、HTTP 404、坏包 SHA-256 拒绝、连接被拒、非 https 拒绝、缓存命中）。
- `sha256.txt`：`hepu-service-0.5.1.apk` `65f83edf394e2c83fd3f2d0b209e0c7cc3e0214e7916f04657f7e3021a155e1e`；
  `repo.json` `200acf90c694f0d50eeb5e203ea25b3832ac70085b08ddc1b98639865d7d2047`；示例包 sha 与 `repo.json` 一致（另见 `release-url-check.txt`）。
- `release-url-check.txt`：免登录 `curl -L` 取 `releases/latest/download/repo.json` → HTTP 200 / 4 apps；4 个 `.hug` 下载后 sha256 与 `repo.json` 全一致；APK 资产 HTTP 200。
- `apksigner-verify.txt` / `aapt2-badging.txt`：签名通过；`versionCode=14 versionName=0.5.1`，INTERNET 权限。

## 3. 真机验收步骤（待用户）

1. 覆盖安装 `dist/hepu-service-0.5.1.apk`（或从 Release 资产下载）。
2. 打开赫普服务 → 服务 → **应用源（商店）** → 点「使用示例源」→ 手机需能访问 github.com；应显示「应用源：赫普示例源 · 共 4 个应用」。
3. 对「赫普示例 · 共享画布」点「安装」→ 下载 → SHA-256 校验 → 「已安装」→ 点「运行」→ 进入共享画布页（三色条 + 琥珀十字线）。
4. 其它：自定义 HTTPS 源、404/断网提示按需看。

若手机上 GitHub 访问不了（网络原因），可在「自定义 HTTPS 源」换成任意可访问的静态地址（把 `dist/repo/` 里文件原样放上去即可）。

## 4. 状态

- 本机：代码、单测 48 项、APK 构建、GitHub Release v0.5.1 发布、静态源 URL 免登录校验完成。
- 真机：**待用户安装验证**（尚未验证，不算闭环）。
