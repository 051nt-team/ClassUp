# ClassUp 1.5.2 发布指南（versionCode 12）

> 2026-12-22 **最终构建 20:34:27（调试）/ 20:34:34（未签名）**（`ClassUp-v1.5.2-debug.apk` / `ClassUp-v1.5.2-unsigned.apk`；`aapt` 1.5.2/12；APK 内 assets `index-CoBniYXz.js` / `index-_SMF6jEl.css`）。本版为当前版本；更早指南见归档。

## 0. 更新内容放在哪里

1.5.2 的「发现新版本」弹窗内容以 **`src/changelog.ts` 的 `CHANGELOG['1.5.2']`** 为单一来源：

- 「发现新版本」弹窗：若目标版本在 `CHANGELOG` 中有条目，优先显示本机内容；没有时才退回 GitHub Release 正文/Atom 摘要（`resolveUpdateNotes`）。
- 设置 →「应用与更新」→「本版更新内容」：显示当前版本对应条目。
- 发布时请把 `docs/RELEASE-1.5.2.md` 的「Release 草稿」同步粘贴到 **GitHub Release 正文**；这样在极旧版本没有本地 `changelog` 时也能看到说明。两者不一致时，1.5.2 客户端优先本机 `src/changelog.ts`。
- 后续新版本：在 `src/changelog.ts` 增加对应版本条目并在 Release 正文粘贴同一份文字。

`GUIDE_VERSION` 仍为 1.5.0（本次不强制重看完整使用指导，指导文字已同步更新）；「本版更新内容」负责展示本次变化。

本版修复小组件教室排版并整理交互：教室号移出课程行，改为放在**进度条下方矩形区域居中**的灰色等宽水印（Cascadia Mono），`autoSize` 用最大字号填充；空课、教室待定或跨日时隐藏。今天课程全部结束后，小组件和今日面板立即接上明天的课程（小组件跨日后自动接管今日）；跳转周次按钮推到最右；删除诊断反馈入口；意见反馈新增 1–5 星评分；设置「应用与更新」置顶。

远程 iOS 初始移植已在 1.5.1 合入；`ios/App` 的 `MARKETING_VERSION` 已同步为 1.5.2（Windows 环境未构建 IPA，iOS 需由 macOS/CI 验证）。

本版另增「开机自启动」选项（默认开启）：开机后只启动后台胶囊/课前提醒服务，不打开 App 界面；关闭后仍按课程时间提醒。

「动效」新增「课表文字滚动」开关：**默认关闭**，课表文字静止、课名最多两行；升级首次加载会把旧设置迁移为关闭，可在 设置 → 动效 手动开启。感谢贡献者 ruosha、HanafudaStore。

小组件一键添加增加兼容：点击先即时反馈、不阻塞同步；请求携带预览图；部分 vivo/iQOO 桌面不弹确认框时自动回桌面并给出手动添加路径。


## 1. 耗电行为控制

- 权限设置第 5 个按钮、打开失败提示、设置说明、胶囊诊断标签/状态、使用指导统一使用 **「耗电行为控制」**；不再显示「电池优化」。
- 底层仍调用 Android `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`，读取 `PowerManager.isIgnoringBatteryOptimizations`；诊断状态文案改为「已允许后台运行 / 未允许（可能延迟）」。
- 内部字段/方法名（`batteryOptimizationIgnored`、`openBatteryOptimizationSettings`）未改，避免旧数据/插件契约变化。

## 2. 学习通：只同步作业（移除考试检测）

- 前端：
  - 学习中心只剩「作业」一个页签；移除考试筛选/考试标签/考试时间/考试状态等展示。
  - 所有用户文案改为「作业」；「读不到考试/作业信息」改为「读不到作业信息」。
  - `chaoxing.ts` 移除 `ChaoxingExam`、`exams`、`includeExams`；`learning.ts` 移除 `mapExam` 与考试缓存映射；旧缓存中的 `type=exam` 任务和包含「考试」的 warning 在读取时过滤。
- 原生：
  - `ChaoxingPlugin.fetchTasks` 忽略旧 `includeExams` 参数，固定以 `includeExams=false` 调用同步；不再请求课程内考试入口 / 全校考试列表，不再生成考试 warning；结果仍返回空 `exams` 字段兼容旧前端字段。
  - `ChaoxingParser` 的低层考试解析辅助函数保留为未调用历史代码，不影响同步/界面（同步流程已完全不探测考试）；如后续要彻底清理，可单独删除 parser 考试函数与测试。
- 验证：`v151-new-test` 中「学习通只有作业页签、界面无考试字样」、旧缓存作业显示/考试任务与考试 warning 被过滤通过；源码/接口不再发起考试网络请求。
- 真实学习通账号仍未验证；本次是移除检测，不涉及作业解析改动。

## 3. 胶囊样式：命名统一 + 禁止旧方形圆角

- 创意工坊：
  - 样式标题统一为「胶囊样式」；标题、简介、选项、页内提示不再出现旧称呼（全页 innerText 已验收）。
  - 三套名称：黑色胶囊 / 浅色胶囊 / 主题色胶囊；说明为「圆角长条 / 系统胶囊由系统渲染」。
  - 说明/README/更新内容都不再使用旧称呼。
- 旧方形圆角兜底彻底移除：
  - `hud_island_bg.xml`：黑色 `#000000`、圆角 22dp（旧为深蓝 `#E6141822`、18dp）。
  - `hud_island_panel_bg.xml`：`#FF0A0A0F`、圆角 28dp（旧 #F2141822 / 16dp）。
  - `OverlayService.inflateIsland` 在 `windowManager.addView` **之前**调用 `applyIslandStyle()`，第一帧就是用户选择样式的圆角长条，不会先闪旧背景。
  - 未知/旧 `island_style`（含历史 neon）按 classic（黑色药丸）处理，setter 只接受 classic/light/accent。
  - 展开面板仍是 28dp 圆角卡片（内容区），收起态的胶囊始终是 22dp 圆角药丸 + 最小宽 126dp。
- 验证：v150-workshop（3 样式/无旧称呼/命名/toast）、三样式像素取色与胶囊运行探针；`hud_island_bg` 静态资源已改。

## 4. 版本与更新内容

- 版本：`package.json`/`package-lock.json` 1.5.2；`android/app/build.gradle` versionName 1.5.2 / versionCode 12（由 1.5.1/11 递增）。
- 更新内容文件：`src/changelog.ts`；`docs/RELEASE-1.5.2.md`（本文件）；GitHub Release 正文。
- `v151-changelog-unit` 6/6：1.5.2 本地内容优先于 GitHub 正文；未知版本退回正文；空正文返回空。
- 更新通知后台与 Atom 兜底未改。

## 5. 文件变更（1.5.2）

| 文件 | 变更 |
|---|---|
| `widget_schedule.xml` | 根布局 `FrameLayout`；水印移到 `widget_body`（进度条下方）内，`autoSize` 最大 180sp、居中、灰色 `widget_watermark`；Cascadia Mono 字体 |
| `WidgetRecompute.java` | 行尾 meta 只保留状态+时间；`watermarkRoom` 取第一门未结束课程；新增明天课程解析、今天结束后立即 `tomorrowPreviewModel`、跨日接管今日、明天边界调度 |
| `ScheduleWidgetProvider.java` | 绑定水印文本/可见性（自动字号由 TextView 资源处理） |
| `src/schedule.ts` | payload schema 3：新增 tomorrowDate/tomorrowWeekday/tomorrowWeekLabel/tomorrowCourses/tomorrowEmptyText 等 |
| `src/App.vue` | 计算明天周次/课程；今日面板今日结束后显示明天第一节课；周次按钮 `margin-left:auto`；设置「应用与更新」区块移到最上方 |
| `src/DiagnosticsPanel.vue` / `src/diagnostics.ts` | 意见反馈新增 1–5 星评分（含报告/邮件/Issue 文案）；诊断反馈入口从 App 移除 |
| `src/guide.ts` | 移除诊断反馈指引，补充星级反馈说明 |
| `src/changelog.ts` / `README.md` / `docs/RELEASE-1.5.2.md` | 1.5.2 更新记录与验收说明 |
| `android/app/src/main/res/font/cascadia_mono.ttf`、`res/values/colors.xml` | 灰色水印、Cascadia Mono；字体许可见 `licenses/CascadiaMono-OFL.txt` |
| `android/app/build.gradle` / `package.json` / `package-lock.json` / `ios/.../project.pbxproj` | 1.5.2 / 12 |

## 6. 验收

模拟器/真机（`3B665N021CH00000` OnePlus PLR110 与 `emulator-5554`；最终构建 21:16/21:16）：

| 检查 | 结果 |
|---|---|
| `WidgetRecomputeTest`（纯 JVM，含 JS→Java 交叉） | **519/519**：教室水印、今天结束切明日、跨日接管、明天边界调度 |
| JS widget tests（`.research/widget/test-widget.ts`） | **197/197**：payload schema 3 与明天的数据字段 |
| 模拟器小组件 UIAutomator | 通过：进度条下方 `widget_room_watermark` 与 `widget_body` 同 bounds（82,256–999,624）；`CC101` 自适应最大字号；灰色/等宽字体；空态隐藏；今天结束即显示“周三 · 12/23 / 明日剩余 2 节” |
| 真机 UI（WebView CDP） | 通过：菜单无「诊断反馈」、设置首项为「应用与更新」、周次按钮右边缘 343 = 行右边缘 343、星级 1–5 可点并显示 4/5、真实数据今天 3/3 结束后显示“明天第一节课 高等数学A1 / FF307”、无 console 错误 |
| `v151-changelog-unit` | **6/6** |
| `final-features-browser-test`（Chrome） | 12/13（1 项为 Chromium 合成点击下的 vibrate 环境告警） |
| `v151-new-test` | 10/11（1 项为已知创意工坊旧文案断言） |

- 真机本轮已安装调试包并验证界面；未清除/覆盖用户的真实课表数据。
- 未单独验证：Android 10 真机、真实学习通账号作业同步、系统厂商胶囊样式、Atom 原生强制 403 分支。

## 7. 已知限制

- 学习通只同步作业；本次不包含真实账号验收；低层 parser 考试函数保留但无调用。
- 课前 30 分钟提醒优先使用精确调度；未允许「精确闹钟」时会降级为普通后台定时，触发可能延迟几分钟。提醒为普通悬浮卡片/通知，不响闹钟铃声。
- 胶囊样式仅自定义悬浮胶囊；系统胶囊由系统/厂商渲染；旧方形圆角兜底已删除。
- `GUIDE_VERSION` 仍 1.5.0，升级不会强制重看完整使用指导；更新内容通过「发现新版本」/「本版更新内容」展示。
- 未认证 GitHub API 仍可能限流；1.5.2 的 Atom/原生兜底继续可用；更新内容仅已知版本在本机展示。
- 发布仍需用原 release keystore 给 unsigned 包签名；debug 签名不能发布。

## 8. 构建、签名与上传

1. `npm install`
2. `npm run build` / `npm run sync`
3. `$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'; cd android; .\gradlew.bat :app:assembleDebug; .\gradlew.bat :app:assembleRelease`
4. 根目录复制 `ClassUp-v1.5.2-debug.apk`、`ClassUp-v1.5.2-unsigned.apk`、`ClassUp-debug.apk`
5. 用与旧版本相同的 release keystore/alias 签名 unsigned 包，命名 `ClassUp-v1.5.2.apk`；`aapt dump badging` 确认 versionCode=12 / versionName=1.5.2。
6. 更新 `src/changelog.ts` 与 GitHub Release 正文（同一份更新内容），打 `v1.5.2` tag，上传 APK 与蓝奏云备用链接。
7. 真机覆盖安装前确认同签名；升级保留数据。

## 9. Release 草稿

```text
ClassUp v1.5.2（versionCode 12）

• 小组件：教室号移出课程行，改为进度条下方矩形区域居中的灰色等宽水印（Cascadia Mono），自动用最大字号填满；空课/教室待定/跨日时隐藏
• 小组件：今天的课全部结束后立即显示明天的课程与教室水印；跨到明天后自动接管今日显示
• 今日面板：今天的课结束后接上明天第一节课；跳转周次按钮固定放在最右边
• 设置：应用与更新移到最上方
• 删除「诊断反馈」入口；意见反馈新增 1–5 星评分，评分会随反馈一起带出
```

## 贡献者

感谢以下重要贡献者（排名不分先后）：[Tookiiiii](https://github.com/Tookiiiii)、[LHM1024](https://github.com/LHM1024)、[ruosha](https://github.com/ruosha)、[HanafudaStore](https://github.com/HanafudaStore)。
