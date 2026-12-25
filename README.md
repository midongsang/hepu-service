# 赫普服务（Android 版，HPS）

装到普通未 root 安卓手机（Android 8.0 / API 26 及以上）上的「赫普服务」APK：提供系统设置里的账号入口（`AccountAuthenticator`）、赫普设置中心、本地账号，以及 HUG2 安装包的离线安装/卸载。

- 规划：`docs/planning/ANDROID_HEPU_SERVICE_PLAN_2026-12-25.md`
- 当前状态与证据：`docs/status/HPS_0_1_ANDROID_SERVICE_2026-12-25.md`、`docs/status/evidence-hps-0-1-2026-12-25/`
- 交付物：`dist/hepu-service-0.1.1.apk`（0.1.1，v2 签名；修复了 0.1.0 启动闪退，**请装 0.1.1**）
- 0.1.0 已知问题：启动即崩（attr id 当 drawable 用），见 `docs/status/HPS_0_1_1_FIX_CRASH_2026-12-25.md`
- 示例安装包：`samples/sample-hello.hug`（HUG2，`com.hepu.sample` 1.0.0）

## 目录

```
app/src/main/java/org/hepu/service/
  SettingsCenterActivity.kt   赫普设置中心（桌面入口；卡片列表：账号/服务/关于）
  LoginActivity.kt            创建本地账号（AccountManager.addAccountExplicitly）
  HepuAccountAuthenticator.kt / HepuAuthenticatorService.kt  系统账号类型（设置→账号里出现「赫普」）
  AppListActivity.kt          已安装应用列表/详情/卸载
  HugParser.kt                HUG2 解析与校验（与 tools/hug/hug.c 对齐）
  HugInstaller.kt             安装事务：staging→fsync→原子替换→registry.tsv；卸载保留 cfg
  HepuApp.kt / CrashActivity.kt  全局闪退兜底：写 crash_last.txt + 弹堆栈页（可复制）
app/src/test/java/org/hepu/service/HugParserTest.kt     JVM 单测（HUG2 解析 5 项）
app/src/test/java/org/hepu/service/ActivitySmokeTest.kt  Robolectric 启动冒烟（5 项，sdk=26）
```

## 构建

宿主机需 JDK 17、Android SDK（platform android-34、build-tools 34.0.0）、Gradle 8.7：

```bash
ANDROID_HOME=<sdk> gradle --no-daemon :app:testReleaseUnitTest :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

签名用 `hepu-release.keystore`（开发密钥，口令 `hepu2026`，见 `app/build.gradle`），正式发布前替换。

## 当前不做（见状态文档 §3）

运行层（arm64，v0.2/M3）、在线应用源、验签、开发者/第三方接入/社区；0.1.0 尚未在真机验证。
