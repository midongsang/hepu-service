---
title: "赫普服务（Android）外观设计规范落地说明"
status: active
updated: 2026-12-25
owner: design
---

# 赫普服务（Android）外观设计规范落地说明

> 依据来源：赫普OS 主仓库 `hepu-os` 的两份现行规范
> - `docs/architecture/BRAND_GUIDE.md`（HEPU 品牌视觉识别规范 VI 手册 V1.0，**对外视觉物料的唯一标准**）
> - `docs/architecture/VISUAL_SPEC.md`（HepuOS 桌面 shell 的视觉规格表：间距/圆角/图标/控件高的量阶与主题色，主题色只作用于 HepuOS 桌面 `config.hsqml`）

## 1. 用哪份规范

| 规范 | 管什么 | 本 App 是否采用 |
|---|---|---|
| `BRAND_GUIDE.md` | 品牌色、字体、图标风格、App 图标、官网/数字物料 | ✅ **主依据**（App 属“对外视觉物料”） |
| `VISUAL_SPEC.md` | 间距 2/4/8/12/16/24、圆角 4/12/17/23/28、图标 16/24/32、控件高 32/40/48/56；以及桌面主题（暖米色底 `#F0EBE0` + 琥珀 `#C9A96E`） | ⚠️ 只借用量阶（间距/圆角/控件高）；**桌面主题色不用于本 App**（那是 HepuOS shell 的 `Theme` 段，仅桌面） |

## 2. 落地映射

| 规范项 | 规范值 | Android 落地 |
|---|---|---|
| 赫普蓝（主色） | `#1A365D` | `colors.xml: hepu_blue`；大标题、主按钮底、次级按钮描边/字、小节标题、主题 `colorPrimary/colorAccent` |
| 进化绿（辅助色，≤15%） | `#00C9A7` | `colors.xml: evolve_green`；只做小节标题前的 6dp 圆点点缀，不做背景、不做正文 |
| 深灰（正文） | `#1A1A2E` | `dark_gray`；列表主文字、正文 |
| 中灰（次要文字/分割线） | `#6B7280` | `medium_gray`；副标题、说明文字；分割线用其浅派生 `#E5E8EE` |
| 浅灰（页面背景） | `#F5F7FA` | `light_gray`；页面底、状态栏底（`windowLightStatusBar`） |
| 纯白 | `#FFFFFF` | 卡片底（`card_bg.xml`，圆角 12dp） |
| App 图标 | 圆角方形、赫普蓝底白字 HEPU、无其他装饰 | 直接取自 `hepu-os/assets/brand/HEPU_AppIcon_应用图标.png`（裁到蓝底方块）生成 `mipmap-{m,h,xh,xxh,xxxh}dpi/ic_launcher.png`；同时用作 AccountAuthenticator 图标与列表兜底图标 |
| 字体 | 中文思源黑体 / 英文 Montserrat+Inter；标题字重≥Medium、正文≤Regular | 系统 `sans-serif`（Noto Sans CJK，即思源黑体）；标题 `Typeface.BOLD`、正文常规；行高：标题 1.2、正文 1.4–1.6 |
| 字号建议 | 大标题 32–48px、小标题 20–24px、正文 14–16px、说明 12px | 页面大标题 24–26sp、小节标题 13sp 粗体、列表标题 16sp、正文 13–14sp、说明 12sp |
| 间距量阶（VISUAL_SPEC） | 4 / 8 / 12 / 16 / 24 | 页面边距 16dp、卡片内边距 16dp、卡片间距 12dp、行内上下 12dp、行间距 2–8dp |
| 圆角量阶（VISUAL_SPEC） | 4 / 12 / 17 / 23 / 28 | 卡片 12dp、按钮 12dp |
| 控件高（VISUAL_SPEC） | 32 / 40 / 48 / 56 | 主/次按钮 44–48dp |
| 图标风格 | 线性图标 24dp、2px 描边、圆角端点 | 本版界面未引入功能图标（仅官方 App 图标 + 进化绿圆点）；后续加图标按 24dp / 2dp 线性风格 |
| 禁用项 | 不得高饱和暖色作主色；不得超 3 色渐变；绿不做正文；不得改 Logo 比例/加效果/拆字母 | 全部遵守：无渐变、无阴影效果、无单字母“H”图标（0.1.0–0.1.2 的自绘 “H” 圆标已移除） |

## 3. 设计令牌（代码位置）

- 颜色：`app/src/main/res/values/colors.xml`
- 主题：`app/src/main/res/values/themes.xml`（`HepuTheme`，parent `Theme.Material.Light.NoActionBar`，`colorAccent=hepu_blue` 让输入框下划线/对话框按钮也走赫普蓝）
- 形状：`drawable/card_bg.xml`（白底 12dp）、`btn_primary_bg.xml`（赫普蓝 12dp）、`btn_secondary_bg.xml`（白底 + 1dp 赫普蓝描边 12dp）、`dot_green.xml`（进化绿圆点）
- 界面里的色值以 `SettingsCenterActivity` companion 常量为准（`COL_BLUE/COL_TEXT/COL_SUB/COL_BG/COL_DIVIDER/COL_WHITE`），与 `colors.xml` 保持同值。

## 4. 一致性自检

- 外观证据（Robolectric 原生图形渲染的 PNG，非真机截图）：`docs/status/evidence-hps-0-1-3-2026-12-25/screenshots/{settings-center,login,app-list}.png`
- 改颜色/圆角/间距时：先改本表与 `colors.xml`/drawable，再改代码；不要写裸色值。