# HPS 0.5.0 — M4-lite 静态应用源（不需要服务器的商店）

> **已被 0.5.1 取代（未真机验证）：用户要求去掉「本地仓库」，只保留 HTTPS 静态源并预置 GitHub Release 示例源，见 `HPS_0_5_1_M4_HTTPS_ONLY_2026-12-25.md`。此文档仅作历史记录。**

日期：2026-12-25　仓库：`midongsang/hepu-service`　版本：0.5.0（versionCode 13）
设计：`docs/planning/M4_APP_SOURCE_DESIGN_2026-12-25.md`

## 1. 改了什么

原 M4「在线商店」需要服务端；用户明确没有服务器。按「静态应用源」落地：

新增 `app/src/main/java/org/hepu/service/`：
- `RepoIndex.kt`：`repo.json`（schema 1）模型 + `RepoParser.parse` 校验（app_id/entry/sha256/size、重复 id、中文报错）+ `sha256(file)`。
- `AppStore.kt`：`SourceStore`（`hepu_source` SharedPreferences：`local`/`http`）+ `AppStore`：
  - `importLocal`：把用户多选的 `repo.json` + `.hug` 复制进 `files/repo-local/`（先清空旧内容，拒绝非 repo.json/.hug 与非法文件名）；
  - `fetchIndex`：本地读文件 / HTTPS 下载 `repo.json`（上限 1MB）；
  - `fetchPackage`：本地取文件 / HTTPS 下载到 `files/repo-cache/`（`.part` 中转、空间检查、大小上限 256MB、缓存命中复用）→ **SHA-256 校验，不一致删除并拒绝**；
  - `install`：取包校验后交给 `HugInstaller.install`（原有 staging 原子事务）；所有失败为中文 `RepoException`。
- `StoreActivity.kt`：应用源页面（当前来源、导入本地仓库[系统文件选择器多选]、使用 HTTPS 源[对话框输入 https://…/repo.json]、刷新列表、状态行、应用卡片：未安装/已安装/可更新 + 安装/更新 + 运行[按 session 进 DisplayActivity 或 RunActivity]）。网络/IO 在单线程 Executor，主线程更新 UI。
- `AndroidManifest.xml`：新增 `<uses-permission android:name="android.permission.INTERNET"/>`，注册 `StoreActivity`（`@string/title_store` = 应用源）。
- `SettingsCenterActivity.kt`：服务卡片新增「应用源（商店）」入口；「关于」文案更新为 0.5.0 能力（arm64 运行层、应用源）。
- `app/build.gradle`：0.4.0(12) → 0.5.0(13)。

工具：
- `tools/repo/make-repo.sh`：从 `samples/` 生成 `dist/repo/{repo.json, *.hug}`（4 个 arm64 示例：arm64 hello / 共享画布 / 崩溃日志 / hbuild 交叉编译）并打 `dist/hepu-sample-repo-<ver>.zip`。

测试（新增 16 项，总计 50 项全部通过）：
- `RepoParserTest`（5）：合法解析/缺省值/坏 JSON 与 schema/非法 app 字段/sha256 已知向量。
- `AppStoreTest`（11，Robolectric + 测试内极简本机 HTTP 服务；因 android.jar 无 `com.sun.net.httpserver`）：本地导入→校验→安装成功；缺 repo.json 拒绝；本地 sha 不一致拒绝并删除坏包；本地缺 .hug 明确提示；HTTPS 流程 + 缓存命中（停服后仍可取缓存）；HTTP 404 中文提示；托管坏包（翻转一字节）被 sha256 拒绝且不安装；连接被拒中文提示；非 https 远程源拒绝；resolveUrl；formatSize。
- `ActivitySmokeTest` 新增 `storeLaunchesWithEmptySource`（空来源启动不崩）。

## 2. 本机验证（证据目录 `evidence-hps-0-5-0-2026-12-25/`）

- `TEST-*.xml`：ActivitySmokeTest 11、AppStoreTest 11、HugParserTest 10、RenderScreenshotTest 5、RepoParserTest 5、RunLogStoreTest 2、UxSessionTest 6 —— 共 50 项，0 失败 0 错误。
- `sha256.txt`：`hepu-service-0.5.0.apk` `71e618b209aae63265c765a29ab97c8f73ef5656d811a5f20e52a5f6a4a95e5a`；
  `hepu-sample-repo-0.5.0.zip` `a71ea6963e0f11833197fbfb872fda5568117f700498709fc74ddaf173196295`；
  `dist/repo/repo.json` `cec0b89cd5c3a9e1510e9bea4863fd355746809283c1bbdd712054c918b77e8c`。
- `apksigner-verify.txt`：签名校验通过（1 个签名者，与 0.4.0 同一发布 keystore）。
- `aapt2-badging.txt`：`package org.hepu.service versionCode=13 versionName=0.5.0`，`uses-permission android.permission.INTERNET`。
- 构建命令即 README「构建」一节（`:app:testReleaseUnitTest :app:assembleRelease`）。

## 3. 真机验收步骤（待用户）

1. 覆盖安装 `dist/hepu-service-0.5.0.apk`。
2. 把 `dist/hepu-sample-repo-0.5.0.zip` 解压到手机（任意目录），记住 5 个文件（repo.json + 4 个 .hug）的位置。
3. 打开赫普服务 → 服务 → **应用源（商店）** → 「导入本地仓库」→ 全选这 5 个文件 → 应显示「应用源：赫普示例源 · 共 4 个应用」。
4. 对「赫普示例 · 共享画布」点「安装」→ 提示「已安装」→ 点「运行」→ 应进入共享画布页（三色条 + 琥珀十字线）。
5. （可选，无服务器验证 HTTPS 源）把 `dist/repo/` 里的文件传到任意静态 HTTPS 地址（如 GitHub Releases/Pages），在「使用 HTTPS 源」填 `…/repo.json` 后刷新/安装。
6. 异常提示可按需看：填错地址（`HTTP 404` / `网络不可用`）、非 https 地址（被拒绝）。

## 4. 状态

- 本机：代码、单测（50 项）、APK 构建与归档完成。
- 真机：**待用户安装验证**（尚未验证，不算闭环）。
- 未做：Ed25519 包验签、自动更新检查、开发者上架后台（需要服务端，继续搁置）。
