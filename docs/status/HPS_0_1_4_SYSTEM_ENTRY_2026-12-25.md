---
title: "HPS 0.1.4：通知栏快捷开关 + 设置中心「系统里的位置」说明"
status: active
sys_version: 0.69.1
updated: 2026-12-25
owner: status
---

# HPS 0.1.4：系统里的入口（快捷开关 + 位置说明）

## 1. 背景

用户追问「真的没有办法在设置一级显示吗」。结论（已向用户说明）：Android 没有给普通第三方 APK 往「设置」一级列表添加条目的公开接口——一级列表是系统「设置」应用内置的静态清单；华为设置里的「Google」是系统预留给 GMS（特权应用）的入口。不 root 能挂到的合法系统位置只有：账号（已有）、应用信息页、通知栏快捷开关（TileService）等。

用户同意加：① 一个「赫普服务」通知栏快捷开关（下拉通知栏一点即进设置中心）；② 设置中心里一段「系统里的位置」说明。

## 2. 改动（0.1.4，versionCode 5）

| 位置 | 内容 |
|---|---|
| `HepuTileService.kt`（新增） | `TileService` 子类：`onStartListening` 设置磁贴标签「赫普服务」、官方 HEPU 图标、副标题「设置中心」、`STATE_INACTIVE`；`onClick` 打开 `SettingsCenterActivity`。锁屏时走 `unlockAndRun`。按 Android 14 要求：API 34+ 用 `startActivityAndCollapse(PendingIntent)`（targetSdk 34 下 Intent 重载会抛 `UnsupportedOperationException`），更低版本用 Intent 重载。 |
| `AndroidManifest.xml` | 声明 `HepuTileService`：`exported=true`、`permission=android.permission.BIND_QUICK_SETTINGS_TILE`、`QS_TILE` intent-filter、`ACTIVE_TILE=true` meta-data。**不需要任何额外权限**；系统不允许应用自己塞磁贴，需用户在「通知栏 → 编辑 → 添加磁贴」里手动添加。 |
| `SettingsCenterActivity` | 账号卡片下新增「系统里的位置」卡片：一段说明（为什么没有设置一级入口）+ 三行：账号（点此直达 `ACTION_ADD_ACCOUNT`）、应用信息（`ACTION_APPLICATION_DETAILS_SETTINGS`）、通知栏快捷开关（点一下给出编辑磁贴的提示）。 |
| `RenderScreenshotTest` | 设置中心整页变长，渲染画布由 1080×2340 加高到 1080×3600 以截全页；登录/应用列表仍 1080×2340。 |

## 3. 验证

| 检查 | 结果 | 证据 |
|---|---|---|
| `:app:testReleaseUnitTest` | 16/16 PASS：`ActivitySmokeTest` 8（新增 `settingsCenterExplainsSystemLocations`：三行都在、点「应用信息」发出 `ACTION_APPLICATION_DETAILS_SETTINGS` + `package:org.hepu.service`；新增 `quickSettingsTileIsDeclaredAndOpensSettingsCenter`：`PackageManager` 能解析到 `QS_TILE` 服务且权限为 `BIND_QUICK_SETTINGS_TILE`，`onClick()` 后启动记录里是 `SettingsCenterActivity`）+ `HugParserTest` 5 + `RenderScreenshotTest` 3 | `evidence-hps-0-1-4-2026-12-25/TEST-*.xml` |
| 渲染图人工核对 | 设置中心整页：账号卡片下为「系统里的位置」卡片（说明 + 账号 / 应用信息 / 通知栏快捷开关三行），赫普蓝标题、浅灰底、白卡不变 | `screenshots/settings-center.png` |
| `:app:assembleRelease` | BUILD SUCCESSFUL | `/tmp/build7.log`（现场） |
| APK | `org.hepu.service` 0.1.4（versionCode 5），minSdk 26 / targetSdk 34；v2 签名通过 | `aapt2-badging.txt`、`apksigner-verify.txt` |
| 指纹 | `sha256 = e47817c1015735a2659afc940cef7bc06bbc5eb63c60ebfd98a592e22c45ffc1` | `apk-sha256.txt` |

## 4. 仍未验证（需真机）

- 磁贴真机效果：Android 8–13 与 Android 14+ 的启动路径在 JVM 里只跑到 SDK 26 分支（API 34 的 PendingIntent 分支未在 Robolectric sdk=34 下执行）；「通知栏 → 编辑 → 添加磁贴」的具体文案因厂商 ROM（EMUI/ColorOS 等）而异。
- 账号/应用信息两行在华为 EMUI 上能否直达对应页面，未真机验证；失败会 toast 提示手动路径。
- 0.1.3 的外观改动仍未真机复测；0.1.4 也未真机实测。

## 5. 交付物

- `dist/hepu-service-0.1.4.apk`（**请装这个**）
