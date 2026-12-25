# M4-lite 静态应用源设计（不需要服务器）

日期：2026-12-25　版本：0.5.0（versionCode 13）；0.5.1 修订：去掉本地仓库，只保留 HTTPS 静态源，并预置 GitHub Release 示例源；**0.6.0 修订：示例源改为国内镜像优先自动回退（gh-proxy → ghproxy → GitHub），并新增「检查更新」（update.json + 自更新 APK）**

## 背景与约束

原 M4 规划是在线商店（服务端提供索引/下载/上架）。实际没有服务器、也不打算自建后端，因此把 M4 改为**静态应用源**：
商店需要的一切只是一个 `repo.json` 索引和若干 `.hug` 安装包，放在哪里都行（手机本地目录 / 任意静态 HTTPS 托管），
App 端只做「读索引 → 按需取包 → 校验 SHA-256 → 走现有 HugInstaller 安装」。没有账号、没有后端、没有数据库。

## 仓库格式（repo.json，schema 1）

```json
{
  "schema": 1,
  "name": "赫普示例源",
  "apps": [
    { "app_id": "com.hepu.sample.gfx", "name": "赫普示例 · 共享画布", "version": "1.0.0",
      "entry": "sample-gfx-arm64.hug", "sha256": "<64 位小写 hex>", "size": 50224,
      "arch": "arm64", "session": "display", "description": "…" }
  ]
}
```

- `schema` 必须为 1；`apps` 数组每项必填 `app_id`（`[A-Za-z0-9][A-Za-z0-9._-]*`）、`entry`（仅仓库内文件名，必须以 `.hug` 结尾，不允许 `/` 和 `..`）、`sha256`（64 位 hex）、`size`（>0）。
- 可选：`name`、`version`、`arch`（默认 arm64）、`session`（默认 none）、`description`。`app_id` 不允许重复。
- 任何不合法都在读取时拒绝，并给出中文原因（`RepoException`）。

## 来源（只有 HTTPS 静态源）

填 `https://…/repo.json`（GitHub Releases / Pages、Gitee 静态页、任何静态文件托管均可，不需要服务器程序）。

- **预置示例源（0.6.0：国内镜像优先）**：「使用示例源」按顺序尝试（第一个成功即用，并记住下次优先）：
  1. `https://gh-proxy.com/https://github.com/midongsang/hepu-service/releases/latest/download/repo.json`
  2. `https://ghproxy.net/https://github.com/midongsang/hepu-service/releases/latest/download/repo.json`
  3. `https://github.com/midongsang/hepu-service/releases/latest/download/repo.json`
  包与 `update.json` 都跟随同一个镜像取（同目录相对路径）；某个镜像挂了或包 sha 不符会自动换下一个。全部失败时逐条列出每个地址的原因。
  镜像均为静态转发（GitHub Release 资产），不需要我们自己的服务器。
- **自定义**：「自定义 HTTPS 源」输入自己的 `repo.json` 地址，可随时改。
- 索引与包都要求 `https://`（明文 http 一律拒绝；单元测试用 `requireHttps=false` 走本机 HTTP）。
- 包地址 = `repo.json` 的 URL 同目录 + `entry`；下载到 `files/repo-cache/entry.part` → 完整后改名；下载前检查 `usableSpace`。
- 缓存命中条件：文件存在且大小、SHA-256 与索引一致，直接复用不再下载。
- 0.5.0 曾提供「导入本地仓库（repo.json + *.hug 多选导入）」，0.5.1 按用户要求**去掉**：商店只面对 HTTPS 静态源。

## 安装流程与错误提示

`AppStore.install(app)`：取包 → **SHA-256 校验** → `HugInstaller.install()`（原有 staging 原子替换事务）→ 列表刷新。
所有失败都转成用户能看懂的中文，并显示在商店页状态行：

| 情况 | 提示 |
| --- | --- |
| 不是 JSON / schema≠1 / 缺 apps | `repo.json 不是有效的 JSON 对象` / `不支持的仓库版本 schema=…` / `repo.json 缺少 apps 列表` |
| 条目非法 | `apps[i]（id）的 entry 非法…` / `缺少或非法的 sha256…` / `app_id 重复…` |
| 网络不可用/解析失败 | `网络不可用或域名无法解析：…` |
| 超时 | `连接超时：<url>` |
| HTTP 非 200 | `下载失败：服务器返回 HTTP 404（<url>）` |
| 连接被拒等 IO 错误 | `网络错误：<原因>（<url>）` |
| 空间不足 | `存储空间不足：需要约 X MB，可用 Y MB` |
| 下载不完整 / 过大 | `下载不完整：收到…应为…` / `文件过大：…` |
| 校验不通过 | `校验失败（SHA-256 不一致）：xxx.hug 可能损坏或被替换，已拒绝安装`（坏包删除，不进入安装） |
| 地址不是 https | `应用源地址必须是 https:// 开头（当前：…）` |

## UI

- 新页面 `StoreActivity`（设置中心 → 服务 → **应用源（商店）**）：说明与当前来源、「使用示例源」「自定义 HTTPS 源」「刷新列表」、状态行、应用卡片列表。
- 每张卡片：名称、安装状态（未安装 / 已安装 vX / 可更新 vX → vY）、app_id·版本·架构·大小·sha 前缀·是否图形、说明、「安装 / 重新安装·更新」；已安装时多一个「运行」（`session=display` → DisplayActivity，否则 RunActivity，参数与 AppList 一致）。
- 权限：Manifest 新增 `android.permission.INTERNET`。

## 配套工具

`tools/repo/make-repo.sh`：把 `samples/` 里 4 个 arm64 示例包（arm64 hello / 共享画布 / 崩溃日志 / hbuild 交叉编译）生成
`dist/repo/repo.json` + 包文件，并打成 `dist/hepu-sample-repo-<ver>.zip`（备用：上传到其它静态托管）；随版本作为同一 GitHub Release 资产发布。

## 检查更新（0.6.0，赫普服务自身）

- 同一 Release / 静态目录的 `update.json`：`{"version_code":15,"version_name":"0.6.0","apk":"hepu-service-0.6.0.apk","sha256":"…","size":785673,"notes":"…"}`，由 `tools/repo/make-repo.sh` 生成。
- 设置中心 → 关于 →「检查更新」：经当前应用源的候选地址（镜像顺序）取 `update.json` → 比 `versionCode` → 有新版则提示并「下载并安装」→
  下载到 `files/updates/<apk>` → **SHA-256 校验** → `ApkProvider`（`content://org.hepu.service.apk/<apk>`，只读、仅限 `files/updates/` 的 .apk）交给系统安装器；
  需要 `REQUEST_INSTALL_PACKAGES` 权限与用户在系统里允许本应用「安装未知应用」。

## 不做 / 留待后续

- 不做自建服务端、账号、上架审核（原 M5 开发者 Web 控制台仍需要后端，暂缓）。
- 暂不做包内签名验签（目前靠索引 SHA-256 + HTTPS 传输；Ed25519 验签留到 HUG3 / 后续版本）。
- 暂不做后台自动更新检查（打开商店页时刷新即可看到「可更新」）。
