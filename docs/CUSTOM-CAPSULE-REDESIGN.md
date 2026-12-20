# 自定义悬浮胶囊样式改造方案

> **1.5.0 补充**：创意工坊已先行交付参考苹果风格的自定义悬浮胶囊预设（黑/浅/主题色圆角长条药丸，见 `RELEASE-1.5.0.md`；1.5.1 起统一称「胶囊样式」）；本文是后续更深度的单窗双态/提醒复用改造方案，仍**仅方案未实现**。系统胶囊样式由系统/厂商渲染，本文仅针对自定义悬浮胶囊。
>
> **状态：仅方案，未实现**。本文是唯一交付物；不改代码/构建/测试、不 commit，P0/P1/P2 待后续任务落地；§6 验收项当前全部未验证。
> 基线：ClassUp 1.4.2（versionCode 8）；`minSdk 26`、`targetSdk/compileSdk 37`（`android/variables.gradle`）。行号取自 2026-12-19 工作区；`App.vue` 正被 course-scroll 修改，只给锚点/约数。
> 关联：task-29（本文）；task-30「课程显示异常」只读诊断仅作长文本策略参考，不改其范围。

## 0. 一页结论

**推荐 C：单窗双态「ClassUp 胶囊」（Ink / Light Glass Capsule）**——一个 overlay 窗口、一张自包含玻璃表面：收起为 48dp 胶囊，点按在同一表面展开为面板；课前/时间/测试提醒复用同一表面作为 `NOTICE`，同一时刻只有一个悬浮层。

1. **一窗一表面、单层互斥**：`NOTICE` 优先，结束 260ms 后回实时胶囊或隐藏；窗口矩形等于可见表面，取消 6dp 缝隙与透明侧带。
2. **尺寸**：收起 48dp 高、最大宽 304dp、圆角 24dp；展开/提醒宽 `min(304dp, screenW−24dp)`；顶部 `safeTop+4dp` 居中；无外阴影。
3. **质感**：94–96% 不透明渐变底 + 1dp 描边 + 顶部内高光；**不做真实模糊/不采样壁纸/不加 `FLAG_BLUR_BEHIND`**（悬浮层盖在任意 App 上，壁纸不可见）。
4. **主题**：默认 `auto`（系统深色→墨玻璃，否则浅玻璃），可手动 `ink`/`light`；App 主题色同步原生（默认 `#4F8CFF`）；状态色中课前/即将开始/待更新固定、上课中随主题色，正文对比度按 WCAG 计算全部 ≥4.5:1（§4.1）。
5. **长课名**：收起单行、仅溢出跑马灯（1.2s 延迟、约 16dp/s；**每轮先停在开头显示开头若干字 1.5–2s，再缓慢滚动，直到第二份副本对齐起点（画面再次显示开头）后停住，进入下一轮**；与前端 `cycle` 节奏一致）；展开 2 行（`fontScale≥1.5` 3 行）；正文可滚动；触摸/拖拽/展开/减少动态/读屏停滚；不缩字号、不静默截断，全文进 `contentDescription`。
6. **提醒复用**：三条提醒链路统一进 `NOTICE`；正文/`知道了`/`打开 App`/12s/260ms/队列 8 保持现有语义；按压/拖拽/滚动暂停计时。
7. **分阶段**：P0 现有双布局止血（视觉/对比度/滚动/主题色/互斥/超时，无尺寸动画）；P1 单窗双态 + 动效/自适应/拖拽吸附/位置记忆/下一节/无障碍；P2 进度环、多课、手势、考试。

**不做**：`RemoteViews`、Compose、厂商 SDK、新 Gradle 依赖、真实模糊、全屏遮罩/外部点击拦截、锁屏悬浮、壁纸采样、考试塞进课表 payload。

## 1. 现状与关键发现

### 1.1 当前实现（读码 + 工作区证据）

| 层 | 现状 | 证据 |
|---|---|---|
| 实时胶囊 | 顶部居中 `y=4dp`、`wrap_content`、`TYPE_APPLICATION_OVERLAY`+`FLAG_NOT_FOCUSABLE`+`TRANSLUCENT`、未设 `FLAG_LAYOUT_IN_SCREEN`；内边距 12/5dp、18dp 圆角、`#E6141822`；标题 11sp 粗白、`maxWidth=132dp` 单行省略；尾部 11sp `#C7D2E5`；无图标/状态色/进度 | `overlay_island.xml:17-55`、`hud_island_bg.xml`、`OverlayService.java:893-957` |
| 展开面板 | 同布局 `hud_island_panel`：264dp 宽、`marginTop 6dp`、16dp 圆角、`#F2141822`+1dp `#26FFFFFF`；标题 14sp×2、meta 11sp×2、status 11sp×2；4dp 进度条（`#33FFFFFF`/`#6FA6FF`）；「打开 App」整宽 12sp/7dp、`#4F8CFF`；`GONE/VISIBLE` 无动效；10s 自动收起无提示 | `overlay_island.xml:57-132`、`hud_island_panel_bg.xml`、`OverlayService.java:976-1020`、`:140` |
| 提醒卡 | 布局 288dp（窗口宽 `min(288dp, max(200dp, screenW−32dp))`）、`y=24dp`、`TOP+LEFT` 居中；`#FAFBFF`、18dp 圆角、1dp `#E9EBF0`；标题 15sp×2；正文 12sp `#8A90A0`×3；「知道了」`#EAF2FF`/`#4F8CFF`、「打开 App」`#4F8CFF`/白，12sp、14/7dp；整卡可拖；12s；队列 8、间隔 260ms | `overlay_card.xml:12-90`、`hud_card_bg.xml`、`OverlayService.java:1069-1258`、`:138-142`、`:1048` |
| 数据模型 | `Snapshot` 含 `hasData/stale/empty/payloadDate/ongoing/next/leadMinutes/islandVisible/islandTitle/islandTrailing/panelTitle/panelMeta/panelStatus/progress/minutesToNext/remainingMinutes/nextChangeAt`；仅「跨日待更新/上课中/课前窗口/隐藏」四结果，无阶段枚举、下一节、多课或考试 | `OverlayScheduler.java:938-1012、1036-1235` |
| 显示时机 | `refresh()` 先 `maybeEnqueueCourseReminder`，再渲染胶囊，最后 `showNextCardIfIdle`；同刻有提醒入队时卡片与胶囊并存 | `OverlayService.java:776-845、1665-1712` |
| 窗口/手势 | 注释承认「透明但属于窗口的像素会吃掉下方 App 的点击」；胶囊不可拖、卡片整卡可拖；`clampX/Y` 每 MOVE 重取 `WindowMetrics`；12s 超时不因拖拽暂停；无吸附/位置记忆 | `OverlayService.java:46-51、1191-1258、1804-1838` |
| 主题/视觉语言 | App 仅浅色（`color-scheme: light`）、壁纸+液态玻璃（`blur(20px) saturate(160%)`、1px 白描边、内高光、软阴影）；主题色 8 选 1 默认 `#4F8CFF`；系统字体；卡片圆角 14px、课程块 8–10px；`prefers-reduced-motion` 降级 | `styles.css:1-12、69-78`；`App.vue` 约 7877–7932、约 3428；`colors.ts:1-12` |
| 原生资源/同步 | 无 accent/wallpaper/liquidGlass 字段；`#4F8CFF`/`#6FA6FF` 硬编码；仅按压换色，无 ripple/缩放/过渡 | `hud_button_*.xml`、`hud_progress.xml`、`colors.xml:1-10`、`OverlayPlugin.java` |

注：`sIslandVisible` 由 `renderIsland/hideIsland` 置位，经 `buildStatus`/`getCapsuleDiagnostics` 暴露（`OverlayScheduler.java:573`、`OverlayPlugin.java:675`）。`leadMinutes` 默认 10（`OverlayScheduler.java:113、367-377`），但 App 固定传 `HUD_LEAD_MINUTES=30`（`App.vue` 约 1432、3527），用户实际是课前 30 分钟窗口。

### 1.2 问题清单（均可由当前代码复现）

**P0 — 正确性/可读性**

1. **双窗重叠**：胶囊 `y=4dp`、高约 23–26dp（11sp 行高约 13dp + 上下各 5dp，占约 4–30dp）；卡片 `y=24dp` 且后添加、盖在胶囊上。课前 30 分钟窗或时间/测试提醒与实时胶囊同开时必然出现（`OverlayService.java:814-831、1083`）；大字体时压住标题/尾部。
2. **透明命中区**：展开窗宽 264dp，胶囊约 95–206dp（「体育」约 95dp、「高等数学」约 115dp），两侧透明区最宽约 85dp；胶囊与面板间 6dp 缝隙、圆角四角同理（`OverlayService.java:46-51`）。
3. **长名截断**：胶囊 11sp/132dp 单行约 12 字后截断；「毛泽东思想和中国特色社会主义理论体系概论」(20 字)、「习近平新时代中国特色社会主义思想概论」(18 字) 被切；靠后缀区分的「大学英语（听说）/（读写）」丢信息。展开 14sp/240dp×2 约 30 字，提醒 15sp/260dp×2 约 32 字。
4. **对比度不达标**：卡片正文 `#8A90A0` 12sp 在 `#FAFBFF` 上 **3.09:1**；主按钮白字 12sp 在 `#4F8CFF` 上 **3.22:1**；均低于 AA 4.5:1（`overlay_card.xml:45、86`）。深色胶囊现有配色达标。
5. **触控过小 + 字体放大即崩**：胶囊高约 23–26dp、按钮高约 28–30dp（12sp + 上下 7dp），低于 48dp；宽度写死 dp、字号用 sp，`fontScale=1.3–2.0` 时 132dp 仅容 6–9 字、2 行/按钮裁切，无大字体重排。
6. **超时在拖拽中照常触发**：`armCardTimeout` 仅显示时启动，`DragTouchListener` 不暂停/重启（`OverlayService.java:1125-1139、1191-1241`）；11s 开始拖动，卡片会在手下消失。

**P1 — 观感/信息/一致性**

7. **两套视觉 + 主题色失效**：胶囊 `#141822`、卡片 `#FAFBFF`，与 App 浅色液态玻璃/主题色都不一致；`#4F8CFF`/`#6FA6FF` 写死在 drawable，8 个主题色不生效，原生也感知不到 `liquidGlass`。
8. **信息重复/层级弱**：课前 `panelMeta="08:00–09:45 · FF303"` 与 `panelStatus="还有 5 分钟开始 · 08:00–09:45 · FF303"` 重复（`OverlayScheduler.java:1205-1215`，`OverlayTimelineTest.java:103` 固化）；待更新四行同义；展开无「下一节」；无状态图标，颜色也区分不了课前与上课中。
9. **状态覆盖不足**：课间不是独立状态（未进窗口即隐藏，进窗后与课前同文案）；无课/已结束完全隐藏（可接受）；「即将开始」不可达：`minutesToNext=ceil(next.start−now)` 在课前分支最小为 1，`TEXT_NOW_STARTING` 的 `≤0` 几乎不命中（`OverlayScheduler.java:1174、1212-1215`）；`stale` 常驻；考试在 `chaoxing.ts`/`learning.ts`，payload 无考试字段。
10. **动效/交互/无障碍残缺**：出现/消失 `addView/removeViewImmediate`，展开/收起 `GONE/VISIBLE`，无过渡/ripple/吸附/位置记忆；10s 收起无提示；无 `onConfigurationChanged`；无障碍树只有文本，按钮 `TextView` 无 role，无汇总 `contentDescription`/live region/高对比度，跑马灯会干扰读屏，状态只靠颜色。
11. **提醒形态割裂**：三条链路都进 `overlay_card`（复用正确），但与实时胶囊视觉/位置/交互完全两套且重叠；队列/12s/260ms/上限 8 应保留。

### 1.3 长课程名与 task-30 上下文

- task-30 只读测量（363px 视口、dpr 3.5）：`.research/course-scroll/layout-report.json`（`sample363`/`long363`）显示周课表单格 **39.9px 宽、内宽 31.9px**；「马克思主义基本原理」(9 字) 折 **5 行**（高 68.8px；格高 100.6–108.4px）；「数据结构实验」折 3 行（41.3px）；`@教3-101` `scrollWidth=46 > clientWidth=32` 被 `overflow:hidden` 裁掉；「已结束」也被裁。`week-measure-utf8.json` 的 `@教1-201` 为 38 > 32，同类问题。这是 App 页面层问题（窄格 + `word-break`/`nowrap` 混用、无滚动策略），根因不在胶囊，由 task-30 处理。
- 胶囊宽度预算不同（收起标题约 172–180dp、展开约 228dp，§4.3/§4.4），不复制窄格做法；共享同一滚动原则：**仅溢出滚、短文本不滚、不引起布局跳动、可暂停、尊重减少动态、全文可读屏**。前端若落地 `src/ScrollingText.vue`/`src/marquee.ts`，原生 `MarqueeTextView` 按同一规则独立实现。

## 2. 设计目标与约束

**目标**：与 App 视觉同源（系统字体、24dp 圆角、玻璃渐变/描边/高光、主题色、深浅两套）；收起只留图标+课名+倒计时、展开补时间/教室/进度/下一节/打开 App 且无同义重复；收起 48dp 不遮挡、展开用户触发且 10s 自动收起；长文本溢出才滚、全文可达；显式 `PRE/SOON/IN_CLASS/STALE` + `NOTICE`（下一节 P1、考试 P2）；三条提醒统一复用；无障碍（对比度、48dp、读屏、2.0x、减少动态、高对比度、颜色非唯一信号）；单窗口/无新常驻任务与权限/低端机可降级；P0 可独立上线、P1 可回退。对应验收见 §6。

**非目标与硬约束**：

- **不引入**：Compose、RemoteViews（无法做展开/拖拽/跑马灯/自定义触摸）、厂商动态岛 SDK、Material Components、新 Gradle 依赖。`androidx.appcompat` 已在 `android/app/build.gradle`（Capacitor 带入），但 overlay 仍只用框架控件；`View.AccessibilityDelegate`（或已有 `ViewCompat`）不新增依赖。
- **系统约束**：`TYPE_APPLICATION_OVERLAY`（API 26+）、`FLAG_NOT_FOCUSABLE`、`PixelFormat.TRANSLUCENT`、`SYSTEM_ALERT_WINDOW`；Service 非 Activity 上下文，只用框架控件/自绘；`minSdk 26`；不新增权限；不改 FGS/闹钟/通知渠道与投递路径、时区/时间跳变处理。
- **锁屏/点击**：不设 `FLAG_SHOW_WHEN_LOCKED`，锁屏由系统胶囊/通知承担。不做全屏透明窗口「点外面收起」；面板打开期间点下方 App 直接作用于 App，靠 10s 自动收起——这是「不遮挡」的必然取舍。
- **背景/壁纸**：overlay 盖在所有 App 之上，壁纸只在桌面可见；`getWallpaperColors` 只反映桌面且跨 App 不稳定；`setBlurBehindRadius` 对跨应用 overlay 不可依赖、低端机/省电模式失效。故用自包含高不透明度玻璃，不采样、不模糊。
- **不改**：课表解析/时间规则/提醒去重、`ReminderCapsuleScheduler` 投递顺序、通知渠道与 ID、`sIslandVisible` 对现有诊断的基本语义（只追加字段）、FGS 生命周期、`OverlayPlugin` 旧方法签名。

## 3. 方向对比与推荐

| 维度 | A. 轻胶囊 pill | B. 卡片 + 进度环 | C. 动态岛式双态胶囊（推荐） |
|---|---|---|---|
| 形态/信息量 | 48dp 单行胶囊，点按直接打开 App；提醒仍独立卡片；信息量低 | 常驻 300dp 卡片 + 进度环；信息全但遮挡最大 | 收起 48dp 胶囊、展开完整面板；提醒切 `NOTICE`；收起刚好 |
| 提醒复用/风险 | 差（另做卡片，重叠/割裂仍在）；实现低 | 可合并但形态重；遮挡/跳变/反感 | 同一表面 `NOTICE`，天然消除重叠；实现中（尺寸动画、跑马灯、无障碍兼容性） |
| 视觉契合/功耗 | 中 / 最好 | 中 / 可接受 | 高（玻璃、主题色、圆角、字体同语言）/ 好（无 blur/阴影，动画仅可见时） |

**推荐 C**：核心场景是「上课/课前在顶部安静提示，需要时再看细节」，与双态胶囊天然匹配；提醒统一进同一表面，直接消除当前最确定的重叠缺陷。A 是 C 的降级子集（P0 先做收起胶囊的视觉/滚动/对比度升级）；B 的进度环只在 P2 作为展开面板增强。取舍：不做常驻大胶囊/多任务堆叠（一次只表达一节课/一条提醒）；不做「独立卡片+6dp 间隙」（头与面板共用连续表面）；不做壁纸模糊/透明玻璃，用 94–96% 不透明 + 描边/高光换任意背景可读性。

## 4. 推荐方案规格：ClassUp 胶囊（单窗双态）

### 4.1 设计语言与色彩 Token

命名：**墨玻璃（Ink Glass）** / **浅玻璃（Light Glass）**；状态色只表达「现在是什么状态」，主操作色跟随 App 主题色。对比度按 WCAG 2.x 相对亮度公式计算：深色取最坏叠加 `#141924`@94% over 白 = `#222731`；浅色取最坏叠加 `#FAFBFF`@92% over 黑 = `#E6E7EB`。

| Token | 墨玻璃（深） | 浅玻璃（浅） | 对比度/说明 |
|---|---|---|---|
| 表面底 | `#141924`@94%（胶囊）/96%（面板、提醒） | `#FAFBFF`@92% | 最坏叠加 `#222731` / `#E6E7EB` |
| 描边/高光 | `#33FFFFFF`（20% 白）1dp；顶部 40% 高 `#26FFFFFF → #00FFFFFF` | `#1F1F2430`（12% 黑）1dp；`#80FFFFFF → #00FFFFFF` | `GradientDrawable` 叠加或自定义 `Drawable`；无外阴影/elevation |
| 主/次/弱文字 | `#FFFFFF` / `#C7D2E5` / `#9AA6BC` | `#1F2430` / `#4B5565` / `#566070` | 深 14.97 / 9.82 / 6.10；浅 12.56 / 6.10 / 5.15 |
| 分割线/进度轨道 | `#1FFFFFFF` 1dp / `#2EFFFFFF`（18% 白） | `#121F2430` 1dp / `#1F1F2430`（12% 黑） | 轨道圆角 999dp |
| 主按钮底/按下 | `#2F63D9` / `#2456C7`，白字 | `#2B5FD9` / `#2456C7`，白字 | 白字 5.37 / 5.61（按下 6.50）；不再用 `#4F8CFF` 托白字（3.22） |
| 次按钮底/按下 | `#1FFFFFFF` / `#33FFFFFF`，文字 `#E8EDF7` | `#0F1F2430` / `#1A1F2430`，文字 `#1F2430` | 「知道了」；文字 8.71 / 11.22（按下 6.68 / 10.46） |
| 徽章底/Ripple | `#1FFFFFFF` / `#33FFFFFF` | `#121F2430` / `#1A1F2430` | 徽章 20dp 圆，图标涂状态色，对徽章底 ≥4.17（深）/ ≥3.88（浅）；Ripple 用 `RippleDrawable` 圆角裁剪 |

| 语义 | 深色（图标/进度/尾部文字，对 `#222731`） | 浅色（图标/进度/文字，对 `#E6E7EB`） | 图标 | 文案示例 |
|---|---|---|---|---|
| 上课中 `IN_CLASS` | 主题色提亮；默认 `#6FA6FF`（6.11） | `#2456C7`（5.26） | 书本/播放 | 胶囊「剩 25 分」；面板「已上 42 分钟 · 还剩 25 分钟」 |
| 课前 `PRE`（`minutesToNext`≥6） | `#F0B44C`（8.08） | `#8A5200`（5.17） | 时钟 | 「8 分后」；「还有 8 分钟开始」 |
| 即将开始 `SOON`（`minutesToNext` 1–5） | `#FF8A5B`（6.44） | `#B23A0A`（4.85） | 时钟/提醒 | 「3 分后」「即将开始」；「还有 3 分钟开始 / 即将开始」 |
| 待更新 `STALE` | `#9AA6BC`（6.10） | `#566070`（5.15） | 刷新/警示 | 「打开 App」；「打开 App 同步今日课程」 |
| 提醒 `NOTICE` | `#FF8A5B` | `#B23A0A` | 铃铛 | 标题 + 正文 + 知道了 / 打开 App |

- **颜色不是唯一信号**：四态各有不同图标 + 文案（「剩 / 分后 / 即将开始 / 打开 App」）+ 进度条（`STALE` 无进度）；读屏 `contentDescription` 说出状态。**浅色态**状态色统一用上表加深色（≥4.5:1，同时满足图标/进度 ≥3:1），徽章底/轨道用中性半透明；**不在浅玻璃上用 `#D99A2B`/`#E8733F` 亮色做图标或进度**（对 `#E6E7EB` 仅 1.97 / 2.44）。深色态对 `#222731` 最低 6.10、对徽章底 ≥4.17、对进度轨道（`#2EFFFFFF` over `#222731` ≈ `#4A4E56`）≥3.41。
- **主题色同步**：原生保存 `accent`（`#RRGGBB`，非法回退 `#4F8CFF`）。`IN_CLASS` 与主按钮由 accent 派生：深色状态色 `lightenUntilContrast(accent, #222731, ≥6.0)`（默认落点 `#6FA6FF`，6.11）；主按钮 `darkenUntilWhiteContrast(accent, ≥5.0)`（默认 `#2F63D9`，5.37）；浅色状态色 `darkenUntilContrast(accent, #E6E7EB, ≥5.0)`（默认 `#2456C7`，5.26）。阈值取 5–6 而非 4.5：默认 `#4F8CFF` 对 `#222731` 已有 4.65，按 ≥4.5 会保留原色、落不到设计默认值；同时为小字号/半透明边缘留余量。`PRE/SOON/STALE` 固定，避免主题色把「紧急」染成无关颜色；对 8 内置色 + 任意自定义色做离线单测。
- **课程颜色不引入**：`colors.ts` 12 色不进胶囊（payload 无颜色字段，且与主题色/状态色冲突）；P2 若需，可在徽章外圈加 2dp 课程色环（需 payload 扩展 `color`）。

### 4.2 状态机（单窗）

| 模式 | 条件 | 窗口内容 | 计时 | 退出 |
|---|---|---|---|---|
| `HIDDEN` | 无 `NOTICE`，且不满足实时胶囊条件（无权限/关闭/无课/未进课前窗口/服务停止） | 无窗口 | — | 条件满足 → `LIVE_COLLAPSED` |
| `LIVE_COLLAPSED` | 实时数据可见，无提醒 | 48dp 胶囊 | 无自动隐藏 | 点按 → `LIVE_EXPANDED`；提醒入队 → `NOTICE`；数据不可见 → `HIDDEN` |
| `LIVE_EXPANDED` | 用户在 `LIVE_COLLAPSED` 点按/无障碍点击 | 同表面展开面板 | 10s 自动收起；触摸/滚动/拖拽暂停，松手重启 | 点头部/chevron/超时 → `LIVE_COLLAPSED`；「打开 App」→ 收起并打开 App；提醒入队 → 先收起再 `NOTICE`；数据不可见 → `HIDDEN` |
| `NOTICE` | 队列非空（课前/时间/测试胶囊） | 同表面提醒卡 | 12s；按压/拖拽/滚动暂停，松手重启 | 「知道了」/超时 → 收起，260ms 后下一条 `NOTICE` 或回归实时；「打开 App」→ 收起并打开 App |

**数据阶段**（`LIVE_*` 内容维度，由 `OverlayScheduler` 输出）：`STALE / PRE / SOON / IN_CLASS`；`NONE` = 无数据/无课/未进窗口。

- **优先级/不重叠**：`NOTICE` > `LIVE`；多条按队列；提醒期间不渲染实时胶囊（数据/闹钟/通知照常更新）；只有一个窗口，实时胶囊从展开态被提醒打断时先收起，结束后回收起态、不恢复展开态。`sIslandVisible` 保持「课程胶囊处于显示时段」（`canCustomIsland && snapshot.islandVisible`），`NOTICE` 期间仍为 true；另加 `overlayMode` 表示实际窗口模式。
- **状态更新**：`refresh()` 在 `LIVE_*` 原地更新文案/进度/状态色，不重播出现动画；阶段变化（PRE→SOON→IN_CLASS）做 160ms 文案交叉淡入 + 300ms 进度过渡。
- **课间/无课/`STALE`**：不新增「课间」状态——无进行中课程、下一节已进提前量窗口 → `PRE/SOON`，否则 `HIDDEN`（未来可加 `previous/lastEndedAt` 映射 `BREAK`，P2）；无课/已结束 `HIDDEN`，不常驻「今日无课」；`STALE` 仍在 `LIVE_COLLAPSED/EXPANDED`，禁用进度、中性灰，保留到课表同步（默认、低风险；是否改为「每天首次 N 秒后隐藏」列待决 §7，倾向 P2）。
- **旋转/分屏/字体缩放**：`Service.onConfigurationChanged` 重算安全区与可用宽高、取消进行中的拖拽/吸附/尺寸动画、按新尺寸重夹取，保持当前模式（展开保持展开、提醒保持提醒），不重建窗口；不够高时压缩正文滚动，必要时收起为 `LIVE_COLLAPSED`。
- **权限撤销/`ACTION_STOP`/销毁/熄屏**：权限撤销或 `ACTION_STOP`/销毁走退出动画并移除窗口，与现有 `shutdown` 语义一致；服务存活时提醒队列不丢（以现有行为为准）。熄屏/锁屏不新增广播/轮询，窗口由系统隐藏，12s/10s 计时仍由 Handler 推进（Doze 下可能延后到亮屏），亮屏后已超时的提醒/面板立即关闭、不重新入队，实时胶囊在下一次 `refresh` 更新；OEM 行为需真机验证（§4.12.3）。

**自动消失与暂停规则**：按压/拖拽/滚动时暂停 `NOTICE` 的 12s 与 `LIVE_EXPANDED` 的 10s，松手/停止后**重新计满**（不记剩余毫秒）；提醒期间收到新提醒入队（上限 8、满丢最早，保持现有），当前不打断；提醒结束到下一个动作的 260ms 间隔保持（`CARD_GAP_MS`）；`ANIMATOR_DURATION_SCALE=0` 只关动画，不影响 12s/10s。

### 4.3 尺寸与布局

#### 收起胶囊（`LIVE_COLLAPSED`）

```
┌──────────────────────────────────────────────┐  ← 圆角 24dp，表面填满窗口
│ (◔)  高等数学                      剩 25 分 ⌄ │  48dp；徽章 20dp；标题 13sp/600；尾部 12sp/600；chevron 12dp
│      ▓▓▓▓▓▓▓▓▓▓░░░░░░░░░░░░░░░░░░░░░░░░░░░░  │  ← 底部进度 2dp（距左右 16dp）
└──────────────────────────────────────────────┘
```

| 属性 | 值 |
|---|---|
| 高度/宽度 | 高 **48dp**（`minHeight=48dp`，字体放大可增至 56–64dp）；宽 `wrap_content`、最小 128dp、最大 `min(304dp, screenW−24dp)`、水平居中；圆角 24dp（增高时仍 24dp）；整胶囊可点，触控目标=窗口矩形 48dp 高 |
| 内边距/徽章 | start 14dp / end 12dp；进度左右各 16dp；徽章 20dp 圆、图标 12–13dp、与标题间距 8dp；chevron 12dp `#99FFFFFF`/`#991F2430`，展开旋转 180° |
| 标题 | 13sp/600–700，单行；可用宽 = 最大宽 − 约 124dp（内边距 26 + 徽章 20 + 间距 8 + 尾部约 48 + 间距 6 + chevron 12 + 间距 4）→ 360dp 屏约 **180dp**、320dp 屏约 **172dp**（均约 13 字） |
| 尾部 | 12sp/600；`剩 25 分` / `8 分后` / `即将开始` / `打开 App`；不换行；`tnum` 可选。紧凑规则（`screenW<340dp` 或 `fontScale≥1.3`）：`剩 25 分`→`25 分`、`打开 App`→`打开`；`N 分后`/`即将开始` 不变 |
| 底部进度 | 2dp 高、圆角 999dp、贴底；仅 `PRE/SOON/IN_CLASS` 显示；`STALE`/`NOTICE` 隐藏；0–100 来自 `Snapshot.progress`（课前=倒计时填充，上课中=已上进度） |

#### 展开面板（`LIVE_EXPANDED`，同一连续表面）与提醒卡（`NOTICE`）

结构：头部（徽章 + 标题 `weight=1` + chevron；提醒无 chevron）+ 1dp 分割线 + 正文（meta / status / 下一节）+ 4dp 进度条 + 底部按钮。实时与提醒共用一张表面，无 6dp 缝隙。

| 属性 | 展开面板 | 提醒卡 |
|---|---|---|
| 宽度/头部 | 宽 `min(304dp, screenW−24dp)`（320dp 屏 296dp）；头部最小高 48dp，2 行标题约 64–72dp、2.0x 3 行约 120–140dp；左右 16dp；标题 16sp/700，最多 2 行（`fontScale≥1.5` 3 行），`ellipsize=end`；**展开态不显示尾部倒计时**（status 已含「还剩 N 分钟」，避免 §1.2#8 同类重复） | 同宽；标题 16sp/700、最多 2 行（`fontScale≥1.5` 3 行），无 chevron，可用宽约 244dp（304−32−20−8）；无尾部倒计时 |
| 标题容量 | 304 − 32（内边距）− 20（徽章）− 8 − 12（chevron）− 4 = **228dp**；16sp 约 14 字/行 → 2 行约 28 字；1.3x 约 21 字；≥1.5x 3 行约 21–28 字；20 字课名在 1.0/1.3/2.0x 均可完整显示；超长截断，全文进 `contentDescription` 与「打开 App」 | 正文 13sp 次文字，最多 3 行、可滚动；正文为空时隐藏正文区与分割线，卡片高约 110–125dp |
| 正文/进度 | 左右 16dp、顶部 10dp；meta 12sp 次文字（2 行）；status 12.5sp/500 主文字（2 行）；「下一节」行 12sp 次文字（单行省略，完整文案进读屏，P1）；行距 1.35–1.4；`includeFontPadding=false`；进度 4dp、圆角 999dp、左右 16dp、`marginTop 10dp`，`STALE` 隐藏 | 无进度条；标题/正文来自 `Reminder.title/body`，不改写文案；整体约 120–230dp |
| 按钮 | 高 **48dp**、圆角 14dp、13sp/600 白字、整宽、顶部 12dp、底部 14dp；`STALE` 仍为「打开 App」 | 右对齐「知道了」「打开 App」：各 `minWidth 104dp`、高 48dp、圆角 14dp、间距 8dp；窄屏或 `fontScale≥1.5` 纵向整宽堆叠 |
| 高度/滚动 | 无下一节约 **190dp**，有下一节约 **210–220dp**；正文包 `ScrollView`，最大高 `min(360dp, screenH − safeTop − bottomInset − 140dp)`；头部/按钮固定、**仅头部可拖**；整窗高 ≤ `screenH − safeTop − bottomInset − 16dp`，不足时正文滚动、必要时收起为胶囊 | 按钮可点、头部可拖、正文可滚动；12s 超时见 §4.2 |

#### 响应式与安全区

| 场景 | 规则 |
|---|---|
| 窄屏 320dp / 常见 360–430dp | 窄屏：胶囊/展开/提醒宽 `296dp`、正文 264dp、标题 2 行、按钮 48dp、尾部紧凑；常见宽用默认值，胶囊按内容伸缩 |
| 平板/横屏 | 宽上限 304dp 居中；高度上限按屏高；不放大字号/留白 |
| 状态栏/挖孔 | 加 `FLAG_LAYOUT_IN_SCREEN`（绝对屏幕坐标；当前未加，当前 `y=4dp` 因默认布局在状态栏下方）；新方案 `y=safeTop+4dp`，`safeTop=systemBars+displayCutout` 的 `InsetsIgnoringVisibility`（API 30+；低版本回退 `status_bar_height`、兜底 24dp，沿用 `topInsetPx()` 思路，`OverlayService.java:1772-1802`）；`layoutInDisplayCutoutMode=NEVER` 保留 |
| 手势条/边距 | `bottomInset=navigationBars`；`maxY = screenH − bottomInset − windowH − 8dp`；展开下方不足则上移（180ms）；左右最小 8dp，窗宽 ≤ `screenW−16dp` |
| 字体 / 高对比度 / RTL | 文本全 sp，行高/间距随内容，`minHeight=48dp` 只增不减，`fontScale≥1.5` 时面板标题 3 行、提醒按钮纵向、尾部紧凑，正文 `ScrollView` 兜底，测 1.0/1.3/1.5/2.0。高对比度：API 36+ `AccessibilityManager.isHighContrastTextEnabled()`，API 26–35 读 `Settings.Secure` 的 `high_text_contrast_enabled`（隐藏键，失败视为关闭）；为真时表面改不透明 `#121722`/`#FFFFFF`、2dp 描边、禁用半透明与渐变高光、文字纯白/`#1F2430`。RTL：`start/end` margin，徽章在前、chevron 在后，窗口坐标仍按屏幕左原点（不镜像拖动），数字/时间保持 LTR |

### 4.4 长文本与滚动策略

| 位置 | 最大行数 | 溢出策略 | 原因 |
|---|---|---|---|
| 收起胶囊标题 | 1 | **跑马灯**；未溢出静态；完整文本进读屏 | 位置最窄；不遮挡地完整展示 |
| 展开面板标题 | 2（`fontScale≥1.5` 3） | 静态省略；全文进读屏/「打开 App」 | 2–3 行约 21–28 字，覆盖绝大多数课名 |
| 提醒标题 | 2（`fontScale≥1.5` 3） | 同上；提醒标题通常短 | 提醒优先稳定阅读，不滚动 |
| meta / 下一节 / 正文 | meta 2、下一节 1、正文 3 | 静态省略；正文超出可滚动 | 教室/教师等短字段；长提醒正文靠滚动 |
| 胶囊尾部 | 1 | 不省略（字符串受控） | — |

**跑马灯规格（P0 新增 `MarqueeTextView`）**：

- **仅溢出启用**：布局后 `paint.measureText(fullTitle) > availableWidth + 0.5dp` 才启动；短文本静态。**时序**：首轮延迟 **1200ms**；速度 **约 16dp/s**（13sp 中文约 1.2 字/秒，较 32dp/s 更易读）；**每轮开头先停在起点 1.5–2s（显示开头若干字），再缓慢滚到第二份副本对齐起点（画面再次显示开头），停住 1.5–2s 后进入下一轮**（双副本自绘，位移=内容宽+gap；不采用单向到末尾立即回跳的无停顿方式）；文本/字号/宽度变化后重测并重置延迟。
- **暂停/停止**：手指按下立即暂停；拖拽中、展开面板、收起/隐藏/不可见、`ANIMATOR_DURATION_SCALE==0`、触摸探索开启（`AccessibilityManager.isTouchExplorationEnabled()`，TalkBack/开关控制等）时停止；减少动态时改省略号；P1 真机验证后再微调。
- **实现**：`MarqueeTextView extends TextView`，不用框架 marquee（依赖 selected/focus，在 `FLAG_NOT_FOCUSABLE` overlay 中因 ROM 而异，且无法暂停/控速/延迟/减少动态）；`onDraw` 内 `canvas.clipRect` + 平移绘两份文本；`Choreographer.FrameCallback` 按帧推进，仅滚动中 `invalidate`，`onDetachedFromWindow`/`onWindowVisibilityChanged` 注销；整串平移、不按字符拆分，天然不拆开代理对/emoji 序列；Paint/文本复用、onDraw 无分配。完整文本保留在 `getText()`，`contentDescription` 说出状态（如「上课中，高等数学，还剩 25 分钟，点按展开详情」）。
- **边界/一致性**：左右 8dp 渐隐留 P2（`saveLayer`），P0/P1 用硬裁剪；超长文本单轮更长（35 字约 28s 滚动 + 开头 1.5–2s 停顿），不加速、可读优先，并可在触摸/读屏/减少动态时停滚。与 task-30 共用原则（溢出才滚、短文本不滚、停在开头→缓慢移动→再次显示开头→暂停、不引起布局跳动、可暂停、减少动态降级、读屏可读全文），前端 `src/ScrollingText.vue`/`src/marquee.ts` 已按此落地（`cycle` 双副本、周课表 14px/s、每日/今日 16px/s、开头停顿 25% 周期），原生按同规则独立实现、不共享代码。样例：9 字「马克思主义基本原理」在 180dp 内不溢出即静态；20 字课名溢出后停在开头→滚动→再停。

### 4.5 主题、壁纸与自适应

- **默认 `auto`**：`Configuration.uiMode & UI_MODE_NIGHT_MASK == UI_MODE_NIGHT_YES` → 墨玻璃，否则浅玻璃。App 本身浅色液态玻璃+壁纸，系统深色下墨玻璃更协调；两套正文都 ≥4.5:1。**手动 `ink`/`light`**：设置页「自定义胶囊外观」三选一（自动/墨玻璃/浅玻璃），存原生 prefs；不随 App 的 `liquidGlass` 开关改变（悬浮在任意 App 上，始终用自包含玻璃）。
- **壁纸不读取、不按壁纸亮度切色调**：overlay 可能盖在浏览器/视频/游戏上，壁纸不可见；`getWallpaperColors` 只反映桌面且可能返回空；读壁纸引入隐私/权限/性能考量。最坏叠加（纯白/纯黑背景）下浅玻璃正文 ≥12.5:1、墨玻璃 ≥14.9:1。
- **App 主题色与深色切换**：`setAccent` 持久化后调原生 `setHudAppearance({ accent })`；启动/回前台/切到 `custom`/改外观时补同步；原生校验失败回退默认；`liquidGlass`/`wallpaper` 不传。`onConfigurationChanged` 收到 `uiMode` 变化时（`auto` 下）刷新表面颜色并重绘，不重建窗口；高对比度/减少动态见 §4.3、§4.6、§4.10。

### 4.6 动效

统一缓动：进入/展开 `PathInterpolator(0.2, 0, 0, 1)`；退出/收起 `PathInterpolator(0.4, 0, 1, 1)`；吸附 `DecelerateInterpolator(1.5)`；颜色/进度 `DecelerateInterpolator`。

| 场景 | 时长 | 变化 | 备注 |
|---|---|---|---|
| 胶囊出现/消失 | 180ms / 140ms | 出现 alpha 0→1、translationY −6dp→0、scale 0.96→1（pivot 顶部居中）；消失 alpha→0、translationY 0→−4dp | 先 `addView` 再播；结束 `removeViewImmediate`；generation token 防旧回调误删新视图；不改命中矩形 |
| 展开 / 收起 | 220ms / 170ms | 展开：高度 48dp→实测面板高、宽度首帧切 304dp（可选 180ms 宽度动画）、正文 alpha 延迟 80/120ms、chevron 0→180°（200ms）；收起反向（正文 90ms） | 先 `measure` 目标高度，窗口 `wrap_content` 跟随；OEM 掉帧回退「瞬切宽度+淡入+高度动画」；收起结束清正文可见性 |
| 状态切换 / 进度 | 160ms / 300ms | 标题/尾部/状态色交叉淡入、图标切换；进度旧值→新值 | 不重播出现动画；文本变化才动；`STALE` 直接隐藏进度 |
| 提醒出现/消失 | 200ms / 140ms | alpha 0→1、translationY −8dp→0、scale 0.97→1；消失反向 | 优先于实时胶囊，实时先收起；消失后 260ms gap |
| 点击反馈 / 吸附 | 按下 80ms、松开 120ms / 180–200ms | scale→0.97→1；按钮 ripple 250ms；x/y 到吸附点 | ripple 限圆角内、不触发整窗重排；拖拽中不播吸附 |
| 自动收起 / 跑马灯 | 10s 后 / 延迟 1.2s 后开头停 1.5–2s，再滚动 | 播收起 170ms；约 16dp/s，停在开头 1.5–2s | 触摸/滚动/拖拽暂停并重置；跑马灯仅溢出、仅收起（§4.4） |

**减少动态**：`Settings.Global.ANIMATOR_DURATION_SCALE==0` → 所有动画时长 0（直接切换）、跑马灯关闭（省略号）、ripple 保留静态按压色、不播出现/收起过渡；自动收起/提醒计时仍生效。`isLowRamDevice` 时 P1 可只保留淡入淡出、跳过尺寸动画（默认仍尝试，实测掉帧再降级）。**实现注意**：动画用 `ValueAnimator`/`ViewPropertyAnimator` + 自定义高度动画（逐帧改视图高度并 `requestLayout`，窗口 `wrap_content` 跟随），避免逐帧 `updateViewLayout` 改窗口参数；所有回调检查 `islandView != null && generation == current`，`hideIsland`/`shutdown`/`onDestroy` 取消全部 animator、Choreographer、Handler 回调；不用 `TransitionManager`，不用 `setLayerType(HARDWARE)` 包裹整窗。

### 4.7 交互与手势

| 操作 | 收起胶囊 | 展开面板 | 提醒卡 |
|---|---|---|---|
| 轻点头部/胶囊 | 展开（`LIVE_EXPANDED`） | 收起（`LIVE_COLLAPSED`） | —（提醒已是展开态，不折叠；仅按钮可关） |
| 轻点「打开 App」/「知道了」 | — | 收起并打开 `MainActivity` | 「打开 App」关闭并打开；「知道了」关闭，260ms 后下一条或恢复实时胶囊 |
| 空白区轻点 / 长按 | 空白区：—；长按不定义（P2 可加「隐藏」） | 不触发动作但重置 10s 计时；长按不定义 | 不触发动作但重置 12s 计时；长按不定义 |
| 拖拽 | 按住移动 ≥`touchSlop`；松手吸附/保持 | 仅头部可拖；正文滚动不拖窗 | 头部可拖；正文可滚动 |
| 展开 10s / 12s 超时 | — | 自动收起；触摸/滚动/拖拽暂停并重置 | 自动关闭；触摸/拖拽/滚动暂停并重置 |
| 点击窗口外 / 返回键 | 事件落到下方 App，胶囊保持；overlay 不抢焦点，不影响返回 | 同左，面板保持至 10s 或点头部收起 | 同左，12s 或按钮 |

**拖拽与位置**：

- 阈值 `touchSlop`（现有 `ViewConfiguration.getScaledTouchSlop()`，通常 8dp、异常兜底 8；`OverlayService.java:673-675`）；移动 < 阈值松手 = 点击；按钮/滚动区消费自己的事件。
- 坐标系：`FLAG_LAYOUT_IN_SCREEN` + `Gravity.TOP + Gravity.LEFT`，`x/y` 为屏幕绝对坐标；拖拽用 `getRawX/getRawY`；拖动开始一次性缓存 `screenW/screenH/safeTop/bottomInset` 与窗口 `w/h`（现有 `clampX/Y` 每 MOVE 重取 `WindowMetrics`，`OverlayService.java:1243-1258、1804-1838`）。
- 夹取：`x ∈ [8dp, screenW−w−8dp]`；`y ∈ [safeTop+4dp, maxDragY]`，`maxDragY = min(screenH×0.55, screenH − bottomInset − expandedMaxH − 8dp)`；字体 2.0x 仍放不下时，展开上移 `y` 并压缩正文滚动。
- 吸附：松手时 `y ≤ safeTop+4dp+24dp` → 顶部居中（`y=safeTop+4dp`、`x` 居中）；`x ≤ 12dp` 或 `x+w ≥ screenW−12dp` → 贴边 12dp；其他位置保持；动画 180–200ms。
- 位置记忆（P1）：保存 `capsule_anchor_x_ratio`（窗口中心/屏宽）、`capsule_anchor_y_ratio`（窗口顶部/可用高）；宽度变化（收起↔展开）保持中心 X 并重夹；旋转/分屏/密度变化后重夹；越界回顶部居中；提醒卡优先同一锚点。
- 拖拽/按压时暂停跑马灯、`NOTICE` 12s、`LIVE_EXPANDED` 10s，松手重启；不改变展开状态。无障碍点击：按钮/胶囊 `OnClickListener` 可达，`performClick()`；TalkBack 双击触发；拖拽不是必经路径。**锁屏/后台**：不设 `FLAG_SHOW_WHEN_LOCKED`，预期锁屏时系统隐藏 overlay（OEM 行为以真机 F13 为准）；解锁后窗口随服务存活或下一次闹钟/刷新恢复；不改变 FGS/闹钟/Doze/电池优化逻辑，不申请新权限。

### 4.8 状态与内容规则

`OverlayScheduler.Timeline` 输出（保留旧字段、追加少量字段）：

| 字段 | 变化 |
|---|---|
| `islandTitle/islandTrailing/panelTitle/panelMeta/panelStatus/progress` | 保持现有含义与文案规则；仅修正 `panelStatus` 课前重复 meta，并让「即将开始」可达 |
| `phase`（新增） | `NONE / STALE / PRE / SOON / IN_CLASS`；`PRE`=已进提前量窗口且 `minutesToNext>5`；`SOON`=`minutesToNext ∈ [1,5]`；`IN_CLASS`=`ongoing != null`；`NONE`=无数据/无课/未进窗口 |
| `nextTitle/nextMeta`（新增） | 仅 `ongoing != null && next != null` 时非空：`displayName(next)`、`next.timeRange() + " · " + displayRoom(next)` |
| `nextChangeAt` | 不变（分钟 tick 对齐）；`SOON` 边界仍由下一分钟 tick 触发（延迟 ≤1 分钟可接受）；如需精确可加 `start−5min` 触发点，非必须 |

| 阶段 | `islandTitle` | `islandTrailing` | `panelStatus` | 备注 |
|---|---|---|---|---|
| `IN_CLASS` | 课名 | `剩 N 分` | `已上 X 分钟 · 还剩 Y 分钟` | 不变；展开加「下一节」行（P1） |
| `PRE` | 课名 | `N 分后`（N≥6） | `还有 N 分钟开始` | **去掉重复的 `· 时间 · 教室`**；meta 单独展示 |
| `SOON` | 课名 | 2–5：`N 分后`；≤1：`即将开始` | 2–5：`还有 N 分钟开始`；≤1：`即将开始` | `TEXT_NOW_STARTING` 在最后 60 秒可达；不出现「剩 0 分」或「1 分后」 |
| `STALE` | `课表待更新` | `打开 App` | `""`（UI 用 `panelMeta` 作正文：`打开 App 同步今日课程`） | 保留旧值，仅 UI 不重复展示 |
| 无课/窗口外 | — | — | — | `islandVisible=false`，不显示 |

- **「即将开始」判定**：`minutesToNext = ceil(next.start − now)`；课前分支恒有 `now < next.start`，故 `minutesToNext ≥ 1`。要让 `TEXT_NOW_STARTING` 可达必须用 `≤1`（原 `≤0` 不可达）：最后 60 秒显示「即将开始」，不再出现「1 分后」；`SOON` 首分钟 `minutesToNext=5` 仍显示「5 分后」。
- **多课/考试/兜底**：P1 展开显示 `下一节 <时间> · <课名> · <教室>`（单行省略，完整文本进读屏）；上课中若有重叠课程，默认按 `startMinutes` 取第一门；P2 再考虑「同时 2 门」徽章/列表。payload 无考试字段，不进胶囊；P2 若接学习通考试，作为独立 `NOTICE`（标题「考试提醒」），不进实时状态机。课程名缺失 `未命名课程`、教室缺失 `教室待定`；`N=0`/跨日/空白数据沿用现有解析规则。

### 4.9 提醒复用

| 来源 | 入口 | 现状 | 新方案 |
|---|---|---|---|
| 课前悬浮提醒 | `maybeEnqueueCourseReminder` → `enqueueReminder` | `overlay_card`；标题 `X 即将开始`，正文 `时间 · 教室 · 还有 N 分钟开始`；12s | 同一 `Reminder` 数据进 `NOTICE`；内容/队列/去重/开关不变（`OverlayService.java:1665-1712`） |
| 时间提醒（原生统一投递） | `ReminderCapsuleScheduler.fire` → `OverlayService.showReminder(title, body)`（`path=card`） | `overlay_card`，12s | 同上；`path=card` 语义不变（仍是「悬浮卡片」，实现即 `NOTICE`） |
| 测试胶囊（custom） | `OverlayPlugin.testCapsule` → `showReminder` | `overlay_card`，12s | 同上；仍返回 `shown/mode/...`，不新增接口 |
| 系统胶囊/普通通知 | Live Updates / 普通通知 | 不由自定义悬浮渲染 | 不变；`NOTICE` 只在系统 `path=card` 时出现 |

- 提醒复用同一表面/按钮/拖拽/超时/队列，不再需要第二套卡片布局/drawable；`NOTICE` 优先于实时胶囊，消除重叠。队列语义保持：同一时刻 1 条；`CARD_GAP_MS=260`；上限 8（满丢最早）；空标题+空 body 不弹；仅空标题兜底 `ClassUp 提醒`；空 body 不显示正文（`OverlayService.java:1037-1052、1091`）。
- `sIslandVisible` 定为「实时胶囊处于显示时段」（`canCustomIsland && snapshot.islandVisible`），`NOTICE` 期间仍为 true；新增 `overlayMode`（`hidden/live_collapsed/live_expanded/notice`）与 `noticeActive`，旧字段保留。提醒与实时数据独立：提醒期间分钟 tick 仍更新 Snapshot。超时/暂停：12s；按压/拖拽/滚动暂停、松手重启；`知道了`/`打开 App` 立即关闭；`打开 App` 先收起再启动 Activity；提醒卡沿用位置记忆锚点，结束后回实时收起态。

### 4.10 无障碍

| 项 | 要求 |
|---|---|
| 触控目标 | 胶囊 48dp 高；主/次按钮 48dp 高；提醒按钮 `minWidth 104dp`；chevron 不单独作为目标（整头可点） |
| 读屏描述 | 胶囊：`contentDescription="<状态>，<完整课名>，<剩余/倒计时>，点按展开详情"`（如「上课中，高等数学，还剩 25 分钟，点按展开详情」）；展开：标题/时间教室/进度/下一节分别可读；按钮为「知道了」「打开 App」；提醒：标题+正文+「点按知道了关闭或打开 App」；完整长课名不因省略/滚动丢失 |
| 角色 / 播报 | 胶囊/按钮设 `className=Button`、`isClickable=true`、`ACTION_CLICK`，用框架 `View.AccessibilityDelegate`（或已有 `ViewCompat`，不新增依赖），图标 `importantForAccessibility=no`；提醒出现时仅对提醒标题 `setAccessibilityLiveRegion(POLITE)`，分钟更新不播报；`stateDescription`（API 30+）或 contentDescription 表达状态；跑马灯不重复朗读副本 |
| 对比度 | 正文 ≥4.5:1；大字号（≥18sp 粗体或 ≥24sp）≥3:1；非文本 ≥3:1；数值见 §4.1（公式计算，实现时截图取色复核）；浅色禁用 `#8A90A0`、`#4F8CFF` 托字 |
| 字体 / 减少动态 | 1.0/1.3/1.5/2.0 全部可用；不截断按钮文字；正文可滚动；尾部紧凑；标题行数自适应；`ANIMATOR_DURATION_SCALE=0` 关闭动画/跑马灯，不依赖动画传达信息 |
| 高对比度 / 焦点 / 节奏 | 高对比度同 §4.3；**`AccessibilityManager` 没有 `isHighTextContrastEnabled()` 方法，不要按旧名实现**。`FLAG_NOT_FOCUSABLE` 不抢输入法、不提供键盘焦点，View 可被无障碍聚焦，触摸探索开启时跑马灯不自动滚；10s 自动收起对部分用户偏短，触摸/滚动/拖拽暂停，设置可提供 15s/30s/不自动收起（P2 可选）。图标+文案+进度三重编码，状态色不单独承载含义 |

### 4.11 性能与功耗

- **窗口/视图**：1 个窗口（P1 起；P0 仍 2 个但互斥）；`wrap_content`；不常驻全屏；无 `FLAG_NOT_TOUCHABLE`（需交互）；inflate 一次，`CapsuleController` 缓存 View 引用，`refresh` 只对变化字段 `setText`/`setProgress`（equals 判断），`findViewById` 不进分钟 tick。
- **跑马灯/动画**：仅「收起+溢出+可见+非减少动态+未触摸+非读屏」时每帧小区域 `invalidate`，其余零绘制，`Choreographer` 回调在隐藏/分离时注销，onDraw 无分配；动画只改视图属性，不改窗口参数（拖拽和首帧宽度切换除外），展开前先测量，不启用整窗硬件层，无 blur/RenderEffect/阴影/位图。
- **拖拽/计时/熄屏/预算**：拖拽开始缓存屏幕尺寸/安全区，仅 `x/y` 变化时 `updateViewLayout`，低端机可把 MOVE 合并到 vsync；复用现有 `Handler` 与 `nextChangeAt` tick，不新增轮询/WakeLock/Alarm/网络/IO，提醒/展开计时用 `postDelayed` 并在隐藏/销毁时移除；不新增屏幕广播，暂停条件含 `PowerManager.isInteractive()`；冷启动显示胶囊 ≤150ms、展开 ≤250ms、新增内存 <5MB、空闲 CPU≈0、APK 增量 <40KB、无新依赖，低端机（2–3GB RAM）拖拽/展开无明显掉帧（`dumpsys gfxinfo`/目测验收）。

### 4.12 实现映射

#### 4.12.1 数据与接口契约

- `OverlayScheduler`（prefs 新 key 均带默认值、兼容旧版；沿用蛇形 `KEY_*`，`OverlayScheduler.java:85-106`）：`KEY_ACCENT="accent"`（`#RRGGBB`，默认 `#4F8CFF`）；`KEY_CAPSULE_TONE="capsule_tone"`（`auto`/`ink`/`light`，默认 `auto`）；`KEY_CAPSULE_ANCHOR_X="capsule_anchor_x"`、`KEY_CAPSULE_ANCHOR_Y="capsule_anchor_y"`（P1，归一化 float，默认不写=顶部居中，提供 `resetCapsuleAnchor`）。`Snapshot` 新增 `phase`、`nextTitle`、`nextMeta`，构造器扩展，`resolve` 按 §4.8 生成，`TEXT_NOW_STARTING` 在 `minutesToNext<=1` 使用，`panelStatus` 课前去掉 `· meta`；`buildStatus`/`getCapsuleDiagnostics` 增加 `capsuleTone`、`accent`、`overlayMode`、`noticeActive`，保留全部旧字段（`OverlayScheduler.java:556-590`、`OverlayPlugin.java:453-457`）。
- `OverlayPlugin`：新增 `@PluginMethod setHudAppearance(PluginCall)`，参数 `{ accent?: string, capsuleTone?: 'auto'|'ink'|'light' }`；校验后写 prefs、调 `OverlayService.startSafely`/refresh，返回最新 `buildStatus`；`getStatus`、`getCapsuleDiagnostics` 输出新字段；旧方法签名与返回字段不删。
- `src/hud.ts`：`HudStatus` 增加 `capsuleTone?`、`accent?`、`overlayMode?`、`noticeActive?`；`normalizeHudStatus` 兼容缺省；新增 `setHudAppearance({accent?, capsuleTone?})`（web no-op，原生调用并规范化返回）；不并入 `syncHudSchedule`（主题切换与课表同步解耦）。`src/App.vue`：`setAccent` 成功后调 `setHudAppearance({ accent })`，`onMounted`/回前台/切到 `custom` 时补同步，失败只记诊断不阻塞；设置 →「实时胶囊与悬浮提醒」新增「自定义胶囊外观」三选一，读 `hudStatus.capsuleTone`，切换调 `setHudAppearance({ capsuleTone })`，说明「自动跟随系统深浅色；悬浮在任意应用上方，不读取壁纸」。P0 可先只同步 accent（默认 auto）。
- 兼容/回退：旧用户无 prefs → 默认 `auto` + `#4F8CFF` + 顶部居中，无需迁移；回滚只需移除读取逻辑，旧布局/字段仍在。

#### 4.12.2 文件级改动

| 文件 | 阶段 | 改动 |
|---|---|---|
| `res/layout/overlay_island.xml`、`overlay_card.xml` | P0（card 到 P1 废弃） | island：按 §4.3 调尺寸/字号/颜色/图标/进度，根仍 `hud_island_root`，补 `hud_island_badge`、`hud_island_chevron`、底部进度，保留旧 id；card：同一套 token/尺寸/按钮/正文滚动，标题 16sp、正文 13sp、按钮 48dp，保留 `hud_card_*` id |
| `res/drawable/hud_island_bg.xml`、`hud_island_panel_bg.xml`、`hud_card_bg.xml`、`hud_button_primary.xml`、`hud_button_ghost.xml`、`hud_progress.xml`；新增 `ic_capsule_clock/book/bell/alert/chevron.xml` | P0 改 / P1 删；新增图标 P0 | P0 用 shape/selector/渐变，运行时由 `HudTheme` 的 `GradientDrawable`/`ColorStateList` 覆盖关键色；P1 单窗后代码绘制并删未引用文件；图标为 12–20dp 单色 vector，运行时 `setTint`，不引入新库 |
| 新增 `MarqueeTextView.java`、`HudTheme.java`、`CapsuleController.java` | P0 / P0 / P1 | `MarqueeTextView`：§4.4 自绘跑马灯，`setScrollEnabled/setPaused/setSpeed/setGap/refreshOverflow`；`HudTheme`：色板/圆角/字号/间距/状态色/accent 派生/对比度夹取/高对比度/字体缩放/减少动态/安全区尺寸工具（纯计算+少量资源读取，便于 JVM 单测）；`CapsuleController`：单窗 inflate/绑定/状态机/动画/拖拽/超时/位置记忆/无障碍（P0 可先内聚在 `OverlayService`） |
| `OverlayService.java` | P0/P1 | P0：`refresh` 互斥（提醒入队时不渲染/隐藏胶囊）、新布局与主题、超时暂停/重启、`onConfigurationChanged`、缓存 metrics、清未用字段；P1：替换为 `CapsuleController` 单窗；静态入口/通知/队列/提醒逻辑不变 |
| `OverlayScheduler.java`、`OverlayPlugin.java` | P0 | 新 prefs/`phase`/`nextTitle`/`nextMeta`/`panelStatus` 去重/`SOON` 判定/`buildStatus` 新字段；`setHudAppearance`、`getStatus`/`getCapsuleDiagnostics` 新字段；其余不变 |
| `src/hud.ts`、`src/App.vue`；测试/脚本 | P0/P1；实现阶段 | 类型、`setHudAppearance`、`normalizeHudStatus` 兼容；accent 同步（P0）、外观三选一 UI（P1）；不改其他页面逻辑。`.research/hud/java/.../OverlayTimelineTest.java`、`.research/capsule-matrix/*`、`.research/reminder-capsule/*`、`.research/v142/*` 更新断言/截图；本任务不改 |

**P1 单窗布局**：新增 `overlay_capsule.xml`（根 `hud_capsule_root`，一张连续表面，含头部/分割线/正文 `ScrollView`/进度/底部按钮/提醒操作区；实时与提醒共用，按模式显隐）；`overlay_island.xml`/`overlay_card.xml` 在 P1 移除（或保留一版做回退开关）。

#### 4.12.3 风险与回退

| 风险 | 影响 | 缓解/回退 |
|---|---|---|
| overlay 中高度/宽度动画造成逐帧 resize 抖动或掉帧（OEM 差异）；框架 marquee 在 `FLAG_NOT_FOCUSABLE` 窗口不滚 | 展开观感差；长名不可读 | 先测量，高度动画+首帧宽度切换，P0 不做尺寸动画只淡入，掉帧回退「瞬切+淡入」；不用框架 marquee，直接上 `MarqueeTextView`（P0 早期真机验证），再不行降级为展开完整显示+胶囊省略 |
| 单窗互斥改变 `islandVisible`/窗口测试语义 | 现有矩阵/提醒测试失败 | 保留 `islandVisible`=显示时段，新增 `overlayMode`；实现时同步更新测试；`preclass-card` 等断言改为「notice 窗口存在」 |
| 用户主题色导致主按钮/强调色低对比；字体 2.0x/长提醒正文撑爆面板 | 可读性下降；溢出遮挡 | `HudTheme` 对比度夹取（≥4.5）派生按钮/文字色，8 内置色+自定义色走查；正文 `ScrollView`+高度上限、按钮纵向、极端情况压缩正文行数并保证按钮可见 |
| 无障碍聚焦/播报在 overlay 中与预期不符 | TalkBack 体验差 | 真机 TalkBack 验证；以 contentDescription/可点击节点为主，不依赖窗口焦点；必要时关闭自动播报只保留节点文本 |
| 透明命中区仍是圆角四角；提醒优先导致上课中 12s 看不到倒计时 | 极小范围拦截；用户可能困惑 | 可接受（24dp 圆角），不额外扩大窗口、不加透明 padding；提醒本身含课程/时间信息，12s 后恢复，P2 可评估双窗叠放（默认不做） |
| `stale` 常驻/熄屏 Doze 计时延后 | 打扰；亮屏瞬间旧提醒闪现 | 默认保持常驻、可弱化（待决项，P2 可做首次 12s 后收起）；亮屏后超时回调立即关闭，不新增广播/轮询，真机验证 |
| 拖拽/滚动/旋转冲突，或新增字段影响旧版 | 误触、越界、升级兼容 | 仅头部/收起胶囊可拖；正文 `ScrollView` 独立；按钮消费事件；`onConfigurationChanged` 取消动画并重夹取；prefs 有默认值、`Snapshot` 新字段仅追加、旧测试/UI 字段保留 |

### 4.13 用户自定义样式与小纸片人（本次不实现，供决策）

- **现状/本方案**：样式固定为本文规格，仅支持 `auto/ink/light` 与跟随 App 主题色；**不提供** App 内自定义布局、贴纸或小纸片人。系统胶囊（Live Updates/流体云等）由系统渲染，不能塞入自定义图片或贴纸。
- **若要做**：仅「自定义悬浮」可增加吉祥物/小纸片人位图：用户从相册选择 → App 内压缩裁切（建议 ≤256×256、≤256KB WebP/PNG）→ 存 App 私有目录/偏好 → 原生 `ImageView` 叠加在徽章或角落；需处理不遮挡标题/尾部、多状态显隐、内存与帧率、隐私（仅本机、不上传）、无障碍（装饰图 `contentDescription=null`）及卸载/清数据清理；工作量中等偏上。
- **建议**：P2 先做 2–3 套预设风格/主题色/深浅；自由图片与小纸片人作为可选扩展，需产品确认后再排期。

## 5. 分阶段落地建议

| 阶段 | 范围与交付 | 主要文件 | 估时/风险 | 退出条件 |
|---|---|---|---|---|
| **P0 最小改版** | ① 双布局套 §4.1 Token（尺寸/字号/圆角/颜色/对比度/48dp 触控/图标/底部进度）；② 胶囊标题 `MarqueeTextView` 仅溢出滚动；③ 修复双窗重叠（提醒显示时隐藏胶囊，不重构窗口）；④ 拖拽/按压暂停超时；⑤ 主题色同步+默认 auto；⑥ 去重 `panelStatus`、`SOON`/`即将开始`、`STALE` 展示收敛；⑦ 拖拽缓存尺寸、`onConfigurationChanged` 重夹取；⑧ 基础出现/消失淡入 | `overlay_island.xml`、`overlay_card.xml`、hud drawables+新图标、`HudTheme.java`、`MarqueeTextView.java`、`OverlayService.java`（局部）、`OverlayScheduler.java`、`OverlayPlugin.java`、`src/hud.ts`、`App.vue` | 1–2 人日；低–中 | 视觉/对比度/长名滚动/重叠/超时/主题色全部通过；现有测试更新后通过；真机确认跑马灯与 overlay 淡入 |
| **P1 体验完善** | ① 单窗双态 `overlay_capsule.xml`+`CapsuleController`；② 展开/收起/吸附/点击动效与减少动态；③ 展开面板（meta/status/进度/下一节/按钮/正文滚动）；④ 头部拖拽+位置记忆+旋转/分屏夹取；⑤ `auto/ink/light`、高对比度、字体 2.0x、TalkBack/读屏；⑥ 拖拽暂停 10s/12s；⑦ 测试矩阵与截图更新 | 新增 `overlay_capsule.xml`、`CapsuleController.java`；`OverlayService.java`（窗口重构）；`App.vue`（外观三选一）；测试脚本 | 2–4 人日；中 | 单窗、无重叠、无透明侧带；动效/拖拽/提醒复用/无障碍/字体缩放走查通过；矩阵测试（课前/上课中/课间/待更新/提醒/队列）更新通过 |
| **P2 高级形态** | ① 进度环（自定义 View）；② 多课重叠（`同时 2 门`/列表）；③ 滑动手势（上滑收起/下滑打开）、触感；④ 考试提醒独立 `NOTICE`（接学习通数据后）；⑤ `stale` 策略可选、面板超时可配置；⑥ 课程色环可选；⑦ 平板/横屏专属布局 | 视 P2 范围 | 按需；中–高 | 各高级项单独开关、可回退；不影响 P0/P1 行为 |

> P0 先止血：重叠、透明命中、长名截断、对比度、超时被拖拽吞掉、主题色失效；P1 完成「单窗双态+动效+自适应」；P2 均为增强项，不阻塞发布。

## 6. 验收清单（实现后执行；当前均未验证）

### 6.1 视觉走查（截图/真机或模拟器）

- [ ] 收起胶囊：360dp 屏宽约 180–260dp（按课名伸缩）、高 48dp、24dp 圆角、距状态栏 4dp、无外阴影；描边/内高光可见但不脏；徽章 20dp、标题 13sp/600、尾部 12sp/600、chevron 12dp；四类尾部与紧凑规则正确，无重叠/裁切；底部进度 2dp 随 `progress` 推进（待更新/提醒隐藏）。
- [ ] 展开面板：宽 304dp；同一连续表面（无 6dp 透明缝）；头部无重复尾部；标题 16sp 最多 2 行；meta/status 无重复；进度 4dp；「打开 App」48dp 整宽；无下一节约 190dp、有下一节约 210–220dp；提醒卡铃铛徽章、双按钮 48dp、正文为空无空白区、12s 自动消失。
- [ ] 长课名：9 字「马克思主义基本原理」胶囊静态完整；20 字「毛泽东思想和中国特色社会主义理论体系概论」跑马灯、展开 2 行完整；18/25/35 字按 §4.4；无布局跳动/文字重叠；尾部不被挤压/换行；短课名（体育/高等数学）不触发跑马灯。
- [ ] 墨玻璃/浅玻璃分别置于纯白、纯黑、浅色照片、深色照片、浅色 App、深色视频上方：正文可读、描边可见、不脏；高对比度开启后不透明底、2dp 描边、无渐变。
- [ ] 主题色：8 内置色 + 1 自定义色（如 `#f59f00`、`#ff6b81`）下进度/图标/主按钮可见且不刺眼；主按钮白字 ≥4.5；字体缩放 1.0/1.3/1.5/2.0 无裁切、按钮文字完整、尾部紧凑、正文可滚动、面板不越界。
- [ ] 320dp、360dp、411dp、平板/横屏、挖孔/刘海、手势条：居中、不压状态栏、不越界；旋转后重夹。
- [ ] 状态色：上课中（蓝）/课前（琥珀）/即将开始（珊瑚）/待更新（灰）/提醒（珊瑚）可区分且图标+文案同步；触控反馈有 ripple/回弹，拖拽跟手，吸附自然。

### 6.2 功能与边界用例

| # | 场景 | 期望 |
|---|---|---|
| F1 | 课前 30 分钟进入窗口，无提醒 | 胶囊出现（PRE）；尾部 `N 分后`；底部进度从 0 推进；面板显示「还有 N 分钟开始」+ meta，不重复 meta |
| F2 | 课前 5 分钟内 | `SOON` 珊瑚色；尾部 `5 分后`→`2 分后`→`即将开始`（最后 60 秒，`minutesToNext≤1`）；不出现「剩 0 分」或「1 分后」 |
| F3 | 上课中 / 上课中 + 下一节 | `IN_CLASS`：书本徽章、`剩 N 分`、进度=已上/总时长；面板「已上 X 分钟 · 还剩 Y 分钟」；有下一节时显示下一节时间/课名/教室（P1，胶囊仍只显示当前课），无则不显示该行；下一节进入课前窗口后自然切换 |
| F4 | 课间 / 当天无课 / 全部结束 | 未进窗口或无课 → 隐藏；进入窗口按 PRE 出现；无残留窗口/监听；服务不空转（沿用现有 tick/alarm） |
| F5 | 跨日未同步 | 灰色 `STALE`（`课表待更新`/`打开 App`）；展开「打开 App 同步今日课程」；同步后恢复；不显示过期课程 |
| F6 | 提醒（课前/时间到点 `path=card`/测试胶囊）与实时胶囊同开 | 只出现 `NOTICE`，**不重叠**；12s 或「知道了」后回实时胶囊；间隔 260ms；不覆盖实时数据；点「打开 App」正常 |
| F7 | 连续多条提醒（3 条以上） | 逐条显示，每条 12s 或点「知道了」；间隔 260ms；不叠层；队列满 8 丢最早；空标题/空正文兜底正确 |
| F8 | 提醒/面板显示中拖拽、按压、滚动 | 对应 12s/10s 暂停；松手/停止滚动后重新计满；不会在手指下消失 |
| F9 | 展开面板 10s | 自动收起；期间触摸/滚动/拖拽暂停重计；收起后可再展开；快速连点无窗口残留或错位 |
| F10 | 点胶囊/头部/chevron 与「打开 App」 | 展开/收起无重复触发；「打开 App」收起并打开 `MainActivity`；返回后按当前状态恢复（若仍在显示时段） |
| F11 | 拖拽胶囊到左/右/下方 | 跟手；不越界、不压状态栏/手势条；顶部附近吸附居中，左右贴边；展开保持中心、正文滚动不拖窗；旋转/收起展开后不跳变；重启恢复（P1） |
| F12 | 暂停/重启服务、权限撤销/恢复（通知/实时更新/悬浮窗/精确闹钟/电池优化）、`ACTION_STOP`、熄屏再亮、离线/Doze | 窗口即时移除/重建、无崩溃、`lastError` 语义不变、服务存活时队列不丢；不崩溃、无持续绘制、超时提醒不「复活」、按当前时间更新；不新增网络/IO/WakeLock/Alarm，Doze 延迟行为不变 |
| F13 | 锁屏/解锁 | 锁屏不显示自定义胶囊；解锁后可见；不申请/使用 `FLAG_SHOW_WHEN_LOCKED` |
| F14 | 系统深色切换、`auto/ink/light` 切换、主题色修改 | 表面/进度/图标/主按钮即时切换；对比度保持；默认色/非法值回退正确；不重启服务 |
| F15 | 通知/系统胶囊路径 | 不影响 `classup_hud`/`classup_live`/`classup-reminders` 渠道、ID、`path=system/notification` 行为 |
| F16 | 旋转/分屏/字体大小变化 | 保持当前模式（展开/提醒）；拖拽/动画取消并按新尺寸重夹；不越界；不重建窗口 |
| F17 | 返回键 / 点窗口外 | overlay 不抢焦点，返回作用于下方 App；点窗口外事件落到下方 App；各浮层保持至自身超时或按钮 |

### 6.3 性能、功耗与稳定性

- [ ] 冷启动显示胶囊 ≤150ms；展开 ≤250ms；收起 ≤170ms；无掉帧/闪黑/窗口跳位（360dp 与 320dp 各测 5 次）。
- [ ] 跑马灯期间仅标题区域重绘；收起/隐藏/TalkBack/减少动态时完全停止；1 分钟静置无额外绘制（`dumpsys gfxinfo`/Trace 或日志计数）。
- [ ] 拖拽全程 60fps（或设备刷新率）无卡顿；拖拽开始后不再读取 `WindowMetrics`。
- [ ] 内存新增 ≤5MB；反复展开/收起/提醒 50 次无泄漏（`dumpsys meminfo` 前后对比）；无新增 WakeLock/Alarm/网络/IO，停机后无残留窗口/Handler/Choreographer 回调。
- [ ] 低端机/省电模式/`isLowRamDevice`：动画可降级、功能完整、无 ANR/崩溃；构建无新依赖，`assembleDebug`/`compileDebugJavaWithJavac` 通过（实现阶段验证；本文档不构建）。

### 6.4 无障碍走查

- [ ] TalkBack：胶囊朗读「状态 + 完整课名 + 剩余/倒计时 + 点按展开详情」；展开后逐项可读；按钮可双击触发；长课名读全文、不读重复副本；提醒出现仅播报一次；触控目标 ≥48dp，TalkBack 与手势不冲突。
- [ ] 字体 2.0x：内容可读、按钮不裁切、正文可滚动、不越界。
- [ ] 减少动态/高对比度：所有动画/跑马灯停止且信息完整；高对比度不透明底+强描边、无低对比文字；去掉颜色仍能通过图标/文案区分四态。
- [ ] 对比度抽测：深/浅两套 × 最坏叠加背景，正文 ≥4.5:1、非文本 ≥3:1；§4.1 数值纳入截图取色复核。

### 6.5 测试影响（实现阶段）

- `.research/hud/java/com/classup/app/OverlayTimelineTest.java`：更新 `panelStatus`（课前不再重复 meta）、`phase`、`nextTitle`/`nextMeta`、`SOON`/`即将开始` 断言（现有 `:103` 旧文案断言会失败，属预期）。
- `.research/capsule-matrix/run-matrix.mjs`、`preclass-card-test.mjs`、`repro-custom-inclass.mjs`：`islandVisible` 语义保持；新增 `overlayMode`/`noticeActive`；验证「提醒出现时只有一个悬浮窗且无重叠」。
- `.research/reminder-capsule/*`、`.research/v142/*`、`.research/v141-*`：截图/通知/测试胶囊断言与文案更新；真实设备验证见 task-32（OnePlus PLR110），不在此宣称已验证。建议新增纯 JVM 单测：`HudTheme` 对比度夹取/状态色/字体档位、`Marquee` 溢出判定/偏移取模；视觉走查用模拟器+真机截图。

## 7. 待决问题（实现前需产品/用户确认，均给推荐默认）

1. **默认色调**：推荐 `auto`（浅色系统→浅玻璃，深色→墨玻璃）；若想保持当前「深色胶囊」记忆，可默认 `ink`。影响升级第一眼观感。
2. **提醒是否必须与实时胶囊互斥**：推荐互斥（单窗、零重叠、12s 后恢复）；若必须同时看到倒计时，需回双窗并做上下栈/避让，复杂度和遮挡上升。
3. **`stale` 是否常驻**：推荐保持常驻但弱化（灰色、无进度）；备选「每天首次 12s 后收起，打开 App 清除」。
4. **自动收起/消失时长**：保持 10s/12s；是否提供 15s/30s/不自动收起（P2）？
5. **与 task-30 的滚动参数是否完全一致**：建议一致（溢出才滚、延迟≤1.2s、约 16dp/s、每轮开头停 1.5–2s 再缓慢滚到下一份对齐起点后再停；Web 端 `cycle` 已按此落地：双副本、周课表 14px/s、每日/今日 16px/s、开头停顿占周期 25%，`pause=scroll/3`）；原生与 Web 分别实现、共用验收规则。
6. **`SOON` 阈值**：推荐课前 ≤5 分钟转珊瑚色、`minutesToNext≤1` 显示「即将开始」；是否改 3 分钟？注意「即将开始」与「1 分后」不能同时存在（§4.8）。
7. **是否接入课程颜色**：本期不接入（payload 无 color）；如需，P2 在 `syncHudSchedule` 加可选 `color` 并处理对比度。
8. **展开态是否保留尾部倒计时**：本方案默认不保留（status 已含剩余时间，标题宽度从约 174dp 提到 228dp）；若坚持保留，2 行标题 16sp 仅约 21 字，20 字课名在 1.3x/2.0x 会截断，需重新取舍。

## 8. 参考文件与证据索引

- 布局/Drawable：`android/app/src/main/res/layout/overlay_island.xml`、`overlay_card.xml`；`res/drawable/hud_island_bg.xml`、`hud_island_panel_bg.xml`、`hud_card_bg.xml`、`hud_progress.xml`、`hud_button_primary.xml`、`hud_button_ghost.xml`；`res/values/colors.xml`。
- 原生服务/时间模型：`android/app/src/main/java/com/classup/app/OverlayService.java`（46-51 注释、138-142 超时/间隔、294-309 `showReminder`、776-845 `refresh`、893-1031 胶囊/展开、1037-1052 入队、1055-1258 提醒卡/拖拽/夹取、1665-1712 课前提醒、1772-1868 度量/挖孔）；`OverlayScheduler.java`（85-113 常量/prefs、367-382 `leadMinutes`、556-590 `buildStatus`、882-1012 `Timeline`/`Snapshot`、1036-1235 `resolve`）。
- 插件/投递/测试：`OverlayPlugin.java`（`getStatus`、`testCapsule`、`getCapsuleDiagnostics`）；`ReminderCapsuleScheduler.java`（`fire` 的 `card` 路径，`579/584、620/625`）；单测 `.research/hud/java/com/classup/app/OverlayTimelineTest.java`。
- 前端：`src/App.vue`（`HUD_LEAD_MINUTES` 约 1432、`syncHudSchedule` payload 约 3527、`setAccent` 约 3428、`changeHudMode` 约 1897、HUD 设置区约 4807、Liquid Glass 样式约 7877–7932；App.vue 正被修改，以锚点为准）、`src/styles.css`、`src/colors.ts`、`src/hud.ts`、`src/wallpaper.ts`、`src/storage.ts`。
- 诊断数据/约束：`.research/course-scroll/layout-report.json`、`week-measure-utf8.json`（task-30 只读参考）；`.research/v142/artifacts/04-custom-card.png`、`.research/reminder-capsule/custom-reminder-card.png`（既有截图）；`android/variables.gradle`、`android/app/build.gradle`、`android/app/src/main/AndroidManifest.xml`。
- 本文档为唯一交付物，除 `docs/CUSTOM-CAPSULE-REDESIGN.md` 外未修改/新增任何文件，未 commit。**方案未实现**；实现与验证由后续任务按 §5/§6 进行。
