# M4-lite 静态应用源设计（不需要服务器）

日期：2026-12-25　版本：0.5.0（versionCode 13）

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

## 两种来源

1. **本地仓库（离线）**：在「应用源（商店）→ 导入本地仓库」里用系统文件选择器**多选** `repo.json` 和全部 `.hug`，
   App 把它们复制到 `files/repo-local/`（先清空旧内容），之后列表/安装全部离线完成。空机器、无网络也能用。
2. **HTTPS 静态源**：填 `https://…/repo.json`（GitHub Releases / Pages、Gitee 静态页、任何静态文件托管均可，不需要服务器程序）。
   - 索引与包都要求 `https://`（明文 http 一律拒绝；单元测试用 `requireHttps=false` 走本机 HTTP）。
   - 包地址 = `repo.json` 的 URL 同目录 + `entry`；下载到 `files/repo-cache/entry.part` → 完整后改名；下载前检查 `usableSpace`。
   - 缓存命中条件：文件存在且大小、SHA-256 与索引一致，直接复用不再下载。

## 安装流程与错误提示

`AppStore.install(app)`：取包 → **SHA-256 校验** → `HugInstaller.install()`（原有 staging 原子替换事务）→ 列表刷新。
所有失败都转成用户能看懂的中文，并显示在商店页状态行：

| 情况 | 提示 |
| --- | --- |
| 不是 JSON / schema≠1 / 缺 apps | `repo.json 不是有效的 JSON 对象` / `不支持的仓库版本 schema=…` / `repo.json 缺少 apps 列表` |
| 条目非法 | `apps[i]（id）的 entry 非法…` / `缺少或非法的 sha256…` / `app_id 重复…` |
| 本地缺文件 | `本地仓库缺少文件：xxx.hug（请把 .hug 和 repo.json 一起导入）` |
| 网络不可用/解析失败 | `网络不可用或域名无法解析：…` |
| 超时 | `连接超时：<url>` |
| HTTP 非 200 | `下载失败：服务器返回 HTTP 404（<url>）` |
| 连接被拒等 IO 错误 | `网络错误：<原因>（<url>）` |
| 空间不足 | `存储空间不足：需要约 X MB，可用 Y MB` |
| 下载不完整 / 过大 | `下载不完整：收到…应为…` / `文件过大：…` |
| 校验不通过 | `校验失败（SHA-256 不一致）：xxx.hug 可能损坏或被替换，已拒绝安装`（坏包删除，不进入安装） |
| 地址不是 https | `应用源地址必须是 https:// 开头（当前：…）` |

## UI

- 新页面 `StoreActivity`（设置中心 → 服务 → **应用源（商店）**）：来源说明与当前来源、「导入本地仓库」「使用 HTTPS 源」「刷新列表」、状态行、应用卡片列表。
- 每张卡片：名称、安装状态（未安装 / 已安装 vX / 可更新 vX → vY）、app_id·版本·架构·大小·sha 前缀·是否图形、说明、「安装 / 重新安装·更新」；已安装时多一个「运行」（`session=display` → DisplayActivity，否则 RunActivity，参数与 AppList 一致）。
- 权限：Manifest 新增 `android.permission.INTERNET`（仅 HTTPS 静态源使用）。

## 配套工具

`tools/repo/make-repo.sh`：把 `samples/` 里 4 个 arm64 示例包（arm64 hello / 共享画布 / 崩溃日志 / hbuild 交叉编译）生成
`dist/repo/repo.json` + 包文件，并打成 `dist/hepu-sample-repo-<ver>.zip`（zip 根目录直接是 repo.json 和 .hug，方便手机解压后一次全选导入）。

## 不做 / 留待后续

- 不做自建服务端、账号、上架审核（原 M5 开发者 Web 控制台仍需要后端，暂缓）。
- 暂不做包内签名验签（目前靠索引 SHA-256 + HTTPS 传输；Ed25519 验签留到 HUG3 / 后续版本）。
- 暂不做后台自动更新检查（打开商店页时刷新即可看到「可更新」）。
