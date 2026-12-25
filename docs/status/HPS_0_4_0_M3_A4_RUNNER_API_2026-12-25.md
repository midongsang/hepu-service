# HPS 0.4.0 · M3-A4 运行层收口（崩溃示例 + 日志回传 + 10 次稳定性自测）—— 待真机复测

- 日期：2026-12-25
- 版本：0.4.0（versionCode 12；APK 其余功能与 0.3.2 相同）
- 证据：`docs/status/evidence-hps-0-4-0-2026-12-25/`
- 状态：**本机自测通过；真机待用户复测**（崩溃示例 + 日志保存提示）。

## 1. 做了什么
| 项 | 说明 |
|---|---|
| 崩溃示例 | `tools/native/crash_arm64.c` → `samples/sample-crash-arm64.hug`（`com.hepu.sample.crash`，`session=none`）：打印两行后故意写 NULL 触发 SIGSEGV，用来在真机验证运行层崩溃处理器输出（`hepu-runner[inproc]: signal 11 addr=0x0 pc=… sp=… pc_in_image=+0x…`）与运行页「程序被信号 11 终止」。 |
| 日志回传 | `RunLogStore.kt`：每次运行（成功/失败/崩溃，含 DisplayActivity 失败跳转）把时间、appId、`ok/exit/elapsed`、说明与 stdout+stderr 写入 `files/logs/<appId>.log`（最近一次）；`RunActivity` 状态卡片底部显示「运行日志已保存：files/logs/xxx.log（失败/崩溃请把这份日志发给开发者）」；`AppListActivity`/`DisplayActivity` 都把 `app_id` 传给 `RunActivity`。 |
| 稳定性自测 | `tools/native/stress-runner.sh`：宿主版加载器连续 10 次运行 hello（应 exit 0 + `HELLO-NATIVE-OK`）与连续 10 次运行 crash（应 exit 139 + `signal 11` 诊断），结果写入 `runner-stress-10x.txt`，并接入 `build-native.sh`。 |
| 运行层 API | 仍是 `NativeRunner.launch/run/describeExit` 一层（0.3.0 起）；`run()` 基于 `launch()`；两页共用 `describeExit()`。**内存上限未做强制**（Android 自身按应用管理内存；程序内 `mmap` 上限靠系统，后续如需再在装载器里加 `RLIMIT_AS`）。 |
| 生命周期 | DisplayActivity：竖屏锁定（`configChanges` 防重建）；`onPause` 停止轮询、`onResume` 继续；关屏期间程序继续跑、回前台继续贴帧/读事件，期间程序退出则在恢复时处理退出。RunActivity 超时 15s 不变。 |

## 2. 本机验证
- `runner-stress-10x.txt`：**hello 10/10 exit 0；crash 10/10 exit 139 + `hepu-runner[inproc]: signal 11 addr=0x0 pc=0x100144a sp=… pc_in_image=+0x144a`；overall=OK**。
- 单测 33/33：`ActivitySmokeTest` 10、`HugParserTest` 10、`RenderScreenshotTest` 5、`UxSessionTest` 6、`RunLogStoreTest` 2（崩溃日志落盘内容、覆盖为最新、appId 清洗、时间格式）。
- 宿主模拟（A3 回归）：`UX-HOST-SIM OK`。
- 产物：`dist/hepu-service-0.4.0.apk`（sha256 见 `sha256.txt`）；`samples/sample-crash-arm64.hug`（6960B，sha256 见 `sha256.txt`）。

## 3. 真机复测步骤
1. 安装 0.4.0 APK（覆盖安装）。
2. 安装 `samples/sample-crash-arm64.hug` →「已安装应用」→「赫普示例 · 崩溃日志」→「运行」：期望运行页红字「程序异常结束 · 退出码 139 · 耗时 … ms」「程序被信号 11 终止（退出码 139）…」，输出里有 `CRASH-SAMPLE-BEGIN` 与 `hepu-runner[inproc]: signal 11 addr=0x0 pc=0x… sp=0x… pc_in_image=+0x…`；状态卡片底部有「运行日志已保存：files/logs/com.hepu.sample.crash.log」。
3. 再点「重新运行」几次（或对 `sample-hello-arm64.hug` 连续点 10 次「重新运行」）：每次都正常出结果、不崩；成功运行后底部同样有日志提示。
4. （可选）把日志文件内容贴回来（`/data/user/0/org.hepu.service/files/logs/com.hepu.sample.crash.log`，需 adb 或文件管理器）即可确认日志回传内容。
