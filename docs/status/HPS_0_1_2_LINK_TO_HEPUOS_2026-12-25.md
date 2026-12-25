---
title: "HPS 0.1.2：仓库与设置中心补上「赫普OS」入口（主项目 / 镜像下载）"
status: active
sys_version: 0.69.1
updated: 2026-12-25
owner: status
---

# HPS 0.1.2：补上指向赫普OS 的链接

## 1. 背景

用户指出：hepu-service 仓库里没有指向赫普OS 的链接，用户不知道这个服务背后是哪个系统。需要在仓库与 App 内都给出明确入口。

## 2. 改动

| 位置 | 内容 |
|---|---|
| `README.md` 顶部 | 增加「赫普OS（HepuOS）」介绍块：一句话定位 + 主项目 `github.com/midongsang/hepu-os` + 最新 UEFI 镜像 `releases/latest/download/hepu64_uefi.img` + Releases + Discussions + 本仓库与赫普OS 的关系（安卓端配套服务，分发赫普OS 原生工具链开发的软件与游戏） |
| App「赫普服务」设置中心 | 新增「赫普OS」卡片（位于「服务」与「关于」之间）：一段关系说明 + 两行可点入口「赫普OS 主项目（GitHub）」「下载赫普OS 镜像」，用 `Intent.ACTION_VIEW` 在浏览器打开；无浏览器时中文提示 |
| 关于卡片 | 版本号改为从 `PackageManager` 读取（不再写死 0.1.0） |
| GitHub 仓库主页 | `homepageUrl` 设为 `https://github.com/midongsang/hepu-os` |

## 3. 验证

| 检查 | 结果 | 证据 |
|---|---|---|
| `:app:testReleaseUnitTest` | 11/11 PASS：`ActivitySmokeTest` 6 项（新增 `settingsCenterLinksToHepuOs`：点「赫普OS 主项目」行 → 发出的 Intent 为 `ACTION_VIEW` 且 data = `https://github.com/midongsang/hepu-os`，页面存在「下载赫普OS 镜像」行）+ `HugParserTest` 5 项 | `evidence-hps-0-1-2-2026-12-25/TEST-*.xml` |
| `:app:assembleRelease` | BUILD SUCCESSFUL | `/tmp/build4.log`（现场） |
| APK | `org.hepu.service` 0.1.2（versionCode 3），sdkVersion 26，targetSdk 34；v2 签名通过 | `evidence-hps-0-1-2-2026-12-25/aapt2-badging.txt`、`apksigner-verify.txt` |
| 指纹 | `sha256 = 63d67411bfb3a39909f2192d3f3d5b5ef1d4386b4565854e3bd64def8fba0b6c` | `apk-sha256.txt` |

## 4. 仍未验证

0.1.2 未在真机复测（点行打开浏览器、0.1.1 的启动闪退修复效果都待用户真机确认）。

## 5. 交付物

- `dist/hepu-service-0.1.2.apk`（**请装这个**）