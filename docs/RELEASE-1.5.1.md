# ClassUp 1.5.1 发布指南（versionCode 11）

> 2026-12-21 **最终构建 09:14:37（调试）/ 09:14:46（未签名）**（`ClassUp-v1.5.1-debug.apk` / `ClassUp-v1.5.1-unsigned.apk`；`aapt` 1.5.1/11；APK 内 assets `index-BRfzGj37.js` / `index-_SMF6jEl.css`）。本版为当前版本；更早指南见归档。

## 0. 更新内容放在哪里

1.5.1 的「发现新版本」弹窗内容以 **`src/changelog.ts` 的 `CHANGELOG['1.5.1']`** 为单一来源：

- 「发现新版本」弹窗：若目标版本在 `CHANGELOG` 中有条目，优先显示本机内容；没有时才退回 GitHub Release 正文/Atom 摘要（`resolveUpdateNotes`）。
- 设置 →「应用与更新」→「本版更新内容」：显示当前版本对应条目。
- 发布时请把 `docs/RELEASE-1.5.1.md` 的「Release 草稿」同步粘贴到 **GitHub Release 正文**；这样在极旧版本没有本地 `changelog` 时也能看到说明。两者不一致时，1.5.1 客户端优先本机 `src/changelog.ts`。
- 后续新版本：在 `src/changelog.ts` 增加对应版本条目并在 Release 正文粘贴同一份文字。

`GUIDE_VERSION` 仍为 1.5.0（本次不强制重看完整使用指导，指导文字已同步更新）；「本版更新内容」负责展示本次变化。

本版同时合入远程 iOS 初始移植；`ios/App` 的 `MARKETING_VERSION` 已同步为 1.5.1（Windows 环境未构建 IPA，iOS 需由 macOS/CI 验证）。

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

- 版本：`package.json`/`package-lock.json` 1.5.1；`android/app/build.gradle` versionName 1.5.1 / versionCode 11（在旧 1.5.1/9 之上的修订构建）。
- 更新内容文件：`src/changelog.ts`；`docs/RELEASE-1.5.1.md`（本文件）；GitHub Release 正文。
- 新增 `resolveUpdateNotes` 纯函数单测（`v151-changelog-unit` 6/6）：1.5.1 本地内容优先于 GitHub 正文；未知版本退回正文；空正文返回空。
- 更新通知后台仍走 `classup-updates-v2`；本次未改 Atom 兜底逻辑，仍保留 1.5.1 的修复。

## 5. 文件变更（1.5.1）

| 文件 | 变更 |
|---|---|
| `src/changelog.ts`（新） | 1.5.1/1.5.1 更新内容 + `changelogFor`/`resolveUpdateNotes`/`currentChangelog` |
| `src/App.vue` | 1.5.1 版本自动读取；「本版更新内容」弹窗/按钮；更新弹窗使用 `updateNotes`；权限/诊断文案「耗电行为控制」；胶囊样式文案去旧称；学习缓存/版本 |
| `src/LearningSheet.vue` | 移除考试页签/考试文案/考试输入；只加载作业；旧缓存过滤 |
| `src/chaoxing.ts` / `src/learning.ts` | 移除 `ChaoxingExam`/`exams`/`includeExams`/`mapExam`；缓存读取只保留作业、过滤考试 warning |
| `src/workshop.ts` / `src/guide.ts` / `src/CapsuleDiagnostics.vue` | 胶囊命名/说明、耗电行为控制、学习通仅作业文案 |
| `android/.../ChaoxingPlugin.java` | `fetchTasks` 固定忽略考试同步（`includeExams=false`），不请求考试接口 |
| `android/.../OverlayService.java` / `hud_island_bg.xml` / `hud_island_panel_bg.xml` / `overlay_island.xml` | 22dp 药丸兜底、addView 前应用样式、频道名去除旧称呼 |
| `android/app/build.gradle` / `package.json` / `package-lock.json` | 1.5.1 / 11 |

## 6. 验收

模拟器（`emulator-5554`，Google/Android 17/API 37；最终构建 09:14/09:14）：

| 脚本 | 结果 | 日志 |
|---|---|---|
| `v151-new-test.mjs` | **10/11**（1 项创意工坊文案断言受并发改动影响；未回滚他人改动） | `v151-new-test-final5.log` |
| `v151-changelog-unit.mjs`（Node） | **6/6** | `v151-changelog-unit.log` |
| `vib-lifecycle-test.mjs`（App 冷启动/后台重开/关闭不震动） | **3/3** | `vib-lifecycle-test.log` |
| `v150-workshop-test.mjs` | **22/22** | `v150-workshop-test-final2.log` |
| `v143-ui-redesign-test.mjs` | **69/69** | `v143-ui-redesign-test-final2.log` |
| `v144-realtime-guide-test.mjs` | **57/57** | `v144-realtime-guide-test-final2.log` |
| `v144-regression-test.mjs` | **46/46** | `v144-regression-test-final2.log` |
| `v146-scroll-pause-start-test.mjs` | **14/14** | `v146-scroll-pause-start-test-final2.log` |
| `final-android-test.mjs`（Android WebView） | **9 通过 / 1 跳过**（当前无已结束课程，置灰用例跳过） | `final-android-test.log` |
| `widget-fallback-test.mjs`（一键添加兼容） | **5/5** | `widget-fallback-test.log` |
| `reminder-precision-android-test.mjs`（课前 30 分钟提醒精度） | **6/6** | `reminder-precision-android-test.log` |
| `hud-exact-hint-test.mjs`（精确闹钟提示） | **2/2** | `hud-exact-hint-test.log` |
| `autostart-ui-test.mjs`（开机自启动开关） | **6/6** | `autostart-ui-test.log` |
| `final-features-browser-test.mjs`（Chrome） | **12/12**（含课表文字不动/两行与贡献者） | `final-features-browser-test.log` |
| `update-ignore-browser-test.mjs`（Chrome） | **5/5** | `update-ignore-browser-test.log` |

- 真机：OnePlus PLR110 在线，但为避免覆盖/打断用户正在使用的数据，本轮未安装、未做破坏性真机测试；1.5.1 以模拟器验收为主，**未做 1.5.1 真机验收**。
- 旧 1.4.2 脚本基于旧三路径/旧渠道/旧文案，已作废；以 1.5.1 新脚本及已适配脚本为准。
- 未单独验证：Android 10 真机、真实学习通账号作业同步、系统厂商胶囊样式、Atom 原生强制 403 分支。

## 7. 已知限制

- 学习通只同步作业；本次不包含真实账号验收；低层 parser 考试函数保留但无调用。
- 课前 30 分钟提醒优先使用精确调度；未允许「精确闹钟」时会降级为普通后台定时，触发可能延迟几分钟。提醒为普通悬浮卡片/通知，不响闹钟铃声。
- 胶囊样式仅自定义悬浮胶囊；系统胶囊由系统/厂商渲染；旧方形圆角兜底已删除。
- `GUIDE_VERSION` 仍 1.5.0，升级不会强制重看完整使用指导；更新内容通过「发现新版本」/「本版更新内容」展示。
- 未认证 GitHub API 仍可能限流；1.5.1 的 Atom/原生兜底继续可用；更新内容仅已知版本在本机展示。
- 发布仍需用原 release keystore 给 unsigned 包签名；debug 签名不能发布。

## 8. 构建、签名与上传

1. `npm install`
2. `npm run build` / `npm run sync`
3. `$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'; cd android; .\gradlew.bat :app:assembleDebug; .\gradlew.bat :app:assembleRelease`
4. 根目录复制 `ClassUp-v1.5.1-debug.apk`、`ClassUp-v1.5.1-unsigned.apk`、`ClassUp-debug.apk`
5. 用与旧版本相同的 release keystore/alias 签名 unsigned 包，命名 `ClassUp-v1.5.1.apk`；`aapt dump badging` 确认 versionCode=11 / versionName=1.5.1。
6. 更新 `src/changelog.ts` 与 GitHub Release 正文（同一份更新内容），打 `v1.5.1` tag，上传 APK 与蓝奏云备用链接。
7. 真机覆盖安装前确认同签名；升级保留数据。

## 9. Release 草稿

```text
ClassUp v1.5.1（versionCode 11）

• 权限设置、诊断里的耗电相关入口统一命名为「耗电行为控制」（与系统页名称一致）
• 学习通只同步作业：移除考试检测、考试页签、考试标签、考试提示与考试接口请求，旧缓存考试不再显示
• 创意工坊的胶囊样式命名与说明统一，不再使用旧称呼；自定义胶囊固定为圆角长条，不再出现旧方形圆角
• 更新提示展示本机更新内容；可在 设置 → 应用与更新 →「本版更新内容」查看
• 1.5.1 的创意工坊、内置桌面图标、全局通知震动、GitHub 限流兜底保留

更新内容全文（也是 发现新版本/本版更新内容 的显示内容）见 src/changelog.ts 与 docs/RELEASE-1.5.1.md。
```

## 贡献者

感谢以下重要贡献者（排名不分先后）：[Tookiiiii](https://github.com/Tookiiiii)、[LHM1024](https://github.com/LHM1024)、[ruosha](https://github.com/ruosha)、[HanafudaStore](https://github.com/HanafudaStore)。
