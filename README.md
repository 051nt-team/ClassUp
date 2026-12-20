# ClassUp

轻量课程表应用：西安邮电大学（西邮）教务导入、单双周/拖动、今日进度、分享码/二维码、4×2 小组件、学习通只读作业同步、实时胶囊（HUD，Android 16+ Live Updates/厂商胶囊）与悬浮提醒、使用指导、诊断反馈、创意工坊（整体配色/内置桌面图标/胶囊样式）、壁纸/主题/开屏页、动效设置（默认收起）与 GitHub Release 更新通知。iOS 目前提供复用核心界面的初始版本。

> 与西安邮电大学官方无关；教务导入仅用于个人学习；**不提供任何刷课渠道**。

- 作者 suiya111 · 2391518106@qq.com · [GitHub](https://github.com/051nt-team/ClassUp) · [蓝奏云下载（提取码 7fhg）](https://wwbng.lanzouq.com/b01jtn2dhg)
- 重要贡献者：[Tookiiiii](https://github.com/Tookiiiii)、[LHM1024](https://github.com/LHM1024)

## 功能

- **课表**：8 小节+晚间 2 小节、连续两小节、大节时间列；单双周/非连续周次、1–30 周、点空白添加/点课编辑删除/冲突检测；长按换天/换节，标准两小节自动吸附大节、靠近边缘自动滚动、冲突不移动并提示；单双周「单周/双周」贴纸。
- **课程滚动显示**：周课表课名/教室/教师/状态、每日课名/教室/教师、今日面板下一节标题/meta 在溢出时**停在开头 → 缓慢滚动 → 再次显示开头 → 暂停 → 下一轮**（`ScrollingText.vue`+`marquee.ts`：`cycle` 双副本 + gap；周课表 14px/s、每日/今日 16px/s；开头停顿占 25% 周期，`pause=scroll/3`；位移=内容宽+gap；首轮延迟 200ms 起）；1 节紧凑卡隐藏教师（`is-compact`）；单双周贴纸占顶部小条不挤文字；每日行高 `minmax(44px,auto)` 自适应；短文本静态、`title`/aria、reduced-motion 静态、ResizeObserver/字体变化重测、点击不挡。
- **滚动节奏**：旧版 30–32px/s 无缝循环、暂停在末尾；现改为停在开头（先显示开头若干字），缓慢滚到第二份副本对齐起点（画面再次显示开头）后再停住，循环下一轮；长名停顿约 2.7s（9 字）且周期约 11s；短文本仍静态；`prefers-reduced-motion` 下静态省略。
- **导航与进度**：底部三页签（周课表/每日课程/学习）+ 三横杠菜单（导入/分享/提醒/设置/创意工坊/指导/诊断反馈/意见反馈）；今日进度按已上/总分钟+节数，已结束置灰、进行中显示剩余分钟，今天课程结束后隐藏当前/下一节区域，历史课程按实际日期判断。
- **教务导入**：Android/iOS 通过学校统一身份认证；确认开学第一周周一（非周一归一），跳当前周；密码仅在本次请求内存中使用，不保存。
- **分享**：文本/系统分享/复制/二维码生成与图片分享/App 内扫码；兼容 `CLASSUP-SHARE-V1.` 旧文本码与 `CLASSUP-SHARE-QR1.` 压缩二维码；预览确认覆盖。
- **小组件（4×2）**：未上课程/剩余节数/已上总/进度；原生按当前时间重算；默认低功耗可能延迟几分钟。**首次启动询问高精度刷新（「去设置开启」）：关闭弹层并打开 App 设置、滚动到「桌面小组件」高精度入口，目标按钮 `.guide-target` 灰色脉冲（`guide-gray-pulse-*` 1.4s）+ `guide-tip-precision`「高精度刷新」；不自动打开系统设置**；在设置点「一键开启」才保存高精度（缺「闹钟和提醒」时自动打开精确闹钟设置）；拒绝写 `classup.widget.precisionPrompted=1`，设置保留一键开启；已开启自动跳过并标记；设置中无开关。
- **学习通（只读，仅作业）**：「学习」内 WebView 手动登录；只同步作业，**不再检测/展示考试**（移除考试页签、考试标签、考试提示、考试接口请求；旧缓存里的考试条目与考试 warning 自动过滤）；待完成/全部筛选、按时间排序、任务缓存、在带登录态的内置页面打开原页；非官方只读，尚未用真实账号全量验收（发布前需补）；不刷课/刷题/自动答题/提交。
- **使用指导**：首次或 `GUIDE_VERSION` 变化自动展示（可跳过）、可回放；`GUIDE_VERSION=1.5.0`（不强制重看；文字已同步「耗电行为控制」、胶囊样式与学习通仅作业）；已同步创意工坊、通知震动与胶囊诊断说明。
- **创意工坊**：更多功能 →「创意工坊」或 设置 →「创意工坊」；**整体风格** 6 套（原味/海盐/暖阳/森野/香芋/极简，切换 CSS 变量并同步推荐主题色）、**主题色** 8 内置 + 自定义（同步到原生主题色胶囊）、**液态玻璃**、**桌面图标** 2 个内置预设（默认蓝 `change-the-color…` 与工坊紫 `an-android-app-icon…`，**不允许上传**）、**胶囊样式** 3 套圆角长条药丸（黑色/浅色/主题色，仅自定义悬浮胶囊；系统胶囊由系统渲染；说明与选项不再使用其他称呼）、以及壁纸/开屏/小组件/胶囊快捷入口。所有改动只保存在本机。
- **动效**：设置 →「动效」默认收起，可展开；保留拖课落位、今日面板、今日结束态、按压手感、当前时间线、空态与加载、成功反馈、触感震动 8 项，默认全部开启，可逐项关闭并保存在本机 `classup.settings.v1.effects`。
- **启动弹层**：开屏页（若开启）→ 首次使用指导 → 实时胶囊首次询问 → 高精度刷新首次询问 → 实时更新首次询问 → 新版本更新弹窗严格串行；诊断/反馈/设置/胶囊诊断打开期间待弹更新挂起，关闭后续跑；待弹更新保留到前序结束，不丢失。
- **诊断与反馈**：本机脱敏日志；更多功能→「诊断反馈」或「设置 → 应用与更新 → 诊断与反馈」查看/复制/邮件 `2391518106@qq.com`/GitHub Issue；完整日志先复制、邮件/Issue 仅预填精简版；不自动上传、不含敏感数据。
- **意见反馈**：更多功能→「意见反馈」或「设置 → 应用与更新 → 意见反馈」；轻量表单（主题+意见内容），可选复制/邮件/GitHub Issue，**不携带诊断日志**；不含账号/密码/Cookie/课表/任务正文。
- **实时胶囊与悬浮**：首次询问；默认系统实时胶囊（HUD，Android 16+ Live Updates），不需悬浮窗；**UI 不再建议/推荐自定义悬浮**（HudPrompt 系统胶囊为主按钮、自定义中性；设置/诊断/使用指导无 OEM 建议或切换入口；原生 `suggestCustomCapsule` 与自动 OEM 卡片兜底保留）；首次询问不自动打开系统设置；权限在 设置 →「权限设置」一键打开。**实时更新首次询问（`RealtimePrompt.vue`）**：条件=原生、支持实时胶囊、已启用系统胶囊且系统模式、`promotedAllowed=false`、未问过（`classup.liveUpdate.prompted`）；标题「开启实时更新？」，点「去设置开启」→打开设置、滚动并灰色高亮 `perm-liveupdate` + `guide-tip-liveupdate`「实时更新」（不再用“点这里…”），不自动跳系统设置；点设置里的「实时更新」按钮才打开系统页；拒绝写标记；HUD 未启用/自定义/已允许不弹不标记；之后在设置启用/切系统胶囊且未允许时直接高亮；目标点击/关闭设置/失效/重开清除。上课/课前 30 分钟展示、课前 30 分钟可弹卡片；系统胶囊是否真实呈现由系统/厂商决定。一加设备会在首次胶囊询问、设置和胶囊诊断中提示到系统设置 → 通知与状态栏 → 流体云（实时活动）打开权限。**自定义悬浮胶囊样式在创意工坊设置（参考 Apple 胶囊：黑/浅/主题色药丸）**。
- **胶囊诊断**：设备/Android/OEM、权限（通知/实时更新/悬浮窗/精确闹钟/耗电行为控制）、开关/服务状态；**「为什么没显示？」按权限自动解释**；测试系统/悬浮（成功「弹出成功」）；模拟课前/上课中/课间+恢复真实课表；**无权限修复/不自动跳设置；不显示 OEM 建议与「切换为自定义悬浮」入口**。
- **更新与通知**：检查 GitHub Release（启动/回前台自动 24h）；后台 6/12/24h（默认 12）摘要通知、点击回 App、可关/调周期；蓝奏云备用下载 `https://wwbng.lanzouq.com/b01jtn2dhg`（提取码 `7fhg`，不参与版本检测）；**设置 → 应用与更新里「蓝奏云下载」紧邻「GitHub 仓库」，点击时先复制提取码再跳转蓝奏云**（复制走原生 `Clipboard` 插件）；限流：手动 5 分钟冷却、自动 24h 节流、403/429 按 `Retry-After`/`X-RateLimit-Reset` 退避 1 分钟–6 小时；**1.5.0 起 API 403/429 时原生改用 Releases Atom 兜底（不消耗 API 配额），前端 JS 检查被限流时再调用原生 `checkUpdateNow`，不再只显示「请求过于频繁」**；Atom 不含 APK 直链时弹窗退回「前往 GitHub Releases」；旧 `classup-updates` 渠道改为 `classup-updates-v2`（无振动渠道 + 原生震动）；未认证 60 次/小时。**1.5.0 起「发现新版本」弹窗优先显示本机更新内容（`src/changelog.ts`，按目标版本匹配），GitHub 正文仅作兜底；设置 → 应用与更新新增「本版更新内容」入口**。发现新版本弹窗提供「忽略此版本」：同版本不再弹窗，出现更新版本时重新提示。
- **设置**：壁纸、液态玻璃、主题色盘、开屏页（App 内页面，默认关；图片/3 样式/预览）、创意工坊、动效（默认收起的 8 项开关）、实时胶囊与悬浮（胶囊样式/课前悬浮/通知震动/测试胶囊/诊断）、桌面小组件（高精度一键开启）、**权限设置**（通知/实时更新/悬浮窗/精确闹钟/耗电行为控制 5 个一键打开）、应用与更新（版本/检查更新/本版更新内容/指导/诊断/意见反馈/贡献者/更新通知）；沿革：1.4.0 原「关于」→「设置」；1.4.1「外观」→「设置」、页面内原「设置」区块→「应用与更新」；1.5.0 新增创意工坊；1.5.0 权限入口统一「耗电行为控制」，新增本版更新内容；本版新增可收起的「动效」设置。

## 操作速查

| 操作 | 位置 |
|---|---|
| 切换周课表 / 每日课程 / 学习 | 底部三页签，或左右滑动底部页签 |
| 切换周次 / 周几 / 回当前周或设校历 | 周课表/每日课程左右滑动或点星期标签；今日进度面板底部「第 N 周」 |
| 课程增删改 / 拖动 | 点空白格 / 点课程 / 编辑弹窗删除 / 周课表长按拖动 |
| 导入 / 分享 / 提醒 / 设置 / 二维码 / 扫码 | 三横杠→竖排菜单；分享课表→「生成二维码」；用分享码导入→「扫码导入」 |
| 创意工坊（整体风格 / 桌面图标 / 胶囊样式） | 更多功能 →「创意工坊」；或 设置 →「创意工坊」；整体风格/主题色/液态玻璃/图标/Apple 药丸/壁纸/开屏/小组件入口 |
| 检查更新 / 蓝奏云下载 / 新版本摘要通知 | 设置 → 应用与更新（「蓝奏云下载」在 GitHub 仓库旁，点击复制提取码并跳转）；或更新弹窗；摘要开关与 6/12/24h 周期在应用与更新；GitHub 限流时自动 Atom/原生兜底 |
| 本版更新内容 / 发现新版本更新说明 | 设置 → 应用与更新 →「本版更新内容」；发现新版本时弹窗优先显示 `src/changelog.ts` 中的同版本内容（可同步到 GitHub Release 正文） |
| 使用指导回放 / 诊断与反馈 / 意见反馈 | 更多功能，或 设置 → 应用与更新；指导首次/`GUIDE_VERSION` 更新后自动弹；意见反馈为轻量表单（不带日志） |
| 权限一键打开 / 高精度刷新 | 设置 →「权限设置」5 个一键按钮；设置 →「桌面小组件」一键开启高精度（或首次启动询问「去设置开启」→设置滚动/灰色闪动指引） |
| 实时胶囊 / 通知震动 / 胶囊诊断 / 测试胶囊 | 设置 → 实时胶囊与悬浮提醒（胶囊样式系统/自定义、课前悬浮提醒、全局「通知震动」、测试胶囊、胶囊诊断） |

## 技术栈与目录

Vue 3 + TypeScript + Vite + Capacitor 9（Android/iOS）；依赖 `qrcode`、`fflate`、`@capacitor/local-notifications`（仅用于通知权限/渠道、取消旧版排程与删除/编辑时取消旧通知，不再发提醒）、`com.journeyapps:zxing-android-embedded`（Android 扫码）；无 UI 框架/路由/状态库/服务端。自定义原生插件职责与安全边界见 [docs/JAVA-AUDIT.md](docs/JAVA-AUDIT.md)。

```text
目录（节选，完整见仓库）：
src/  App.vue、changelog.ts、Guide.vue / guide.ts、HudPrompt.vue / hud.ts、PrecisionPrompt.vue、RealtimePrompt.vue、CapsuleDiagnostics.vue、ScrollingText.vue / marquee.ts、workshop.ts、notify.ts、clipboard.ts、motion.ts、types.ts、DiagnosticsPanel.vue / diagnostics.ts、
      external.ts、update-notify.ts、schedule.ts、share-code.ts、share-qr.ts、learning.ts / LearningSheet.vue、chaoxing.ts、
      update-core.ts、storage.ts、splash.ts、sample.ts
android/app/src/main/java/com/classup/app/  *Plugin.java、ScheduleWidget* / Widget*、Chaoxing*、Overlay*、NotificationVibration、UpdateNotify*
assets/ icon-primary.png / icon-workshop.png（创意工坊图标源）；scripts/ gen-icons.mjs（生成 launcher 图标/启动图）
docs/ 发布指南（RELEASE-*.md，当前 1.5.0）、Java 审计说明、自定义胶囊方案（CUSTOM-CAPSULE-REDESIGN.md，仅方案未实现）。
```

## 运行、构建与签名

```powershell
npm install; npm run dev      # 浏览器预览
npm run build                 # 类型检查 + 构建
npm run sync                  # 构建并同步到 android/
npm run android               # sync 后打开 Android Studio
```

浏览器支持课表/拖动（鼠标长按）/贴纸/二维码生成解析；教务导入、学习通同步、二维码图片分享和扫码需 Android/iOS App；小组件刷新需 Android/iOS App。

**iOS（初始 Capacitor 版本，iOS 16+）**：核心课表界面与数据逻辑复用 Vue/TypeScript；教务导入、学习通只读作业同步、系统分享（文本/二维码图片）、二维码扫码、原生剪贴板、外部链接打开和 WidgetKit 今日课程小组件已接入，尚待 Xcode/真实账号/设备端到端验收。学习通登录由用户在内置 WKWebView 手动完成，应用不读取或保存密码；仅抓取课程和作业，不同步考试、不提交作业。小组件通过 App Groups 在 App 与 Widget 扩展间共享数据，WidgetKit 刷新由系统调度，不能保证 Android 式精确刷新。仓库的 `Build iOS IPA` GitHub Actions 可手动构建并上传未签名 IPA；之后由侧载工具签名。使用 SideStore 免费签名时，App Groups 与 Widget 扩展能否签名、安装和运行取决于其 provisioning/entitlement 支持；若权限被剥离，小组件无法读取课表。悬浮/实时胶囊、桌面图标切换和后台更新通知仍待 iOS 对应实现；其中 iOS 后台与浮层行为受系统限制，无法完全照搬 Android。

**一键构建**：[build.ps1](build.ps1) / [build.bat](build.bat)：`.\build.ps1`（Debug）、`-Install`（构建+安装）、`-Release`（未签名 Release）、`-WebOnly`（仅 dist/）；或双击 build.bat / VS Code `Ctrl+Shift+B`。脚本查 Node（`^20.19.0` 或 `>=22.12.0`，Capacitor 9 建议 ≥24）、JDK（优先 21，找不到接受 21–24；候选 `JAVA_HOME`、`%USERPROFILE%\.jdks\*`、Android Studio 自带 JDK 等）与 Android SDK；依赖缺失/过期 `npm install`，再构建前端、同步 Capacitor、调 Gradle。APK 复制到根：Debug `ClassUp-v<version>-debug.apk`、`ClassUp-debug.apk`；Release `ClassUp-v<version>-unsigned.apk`（仍需签名）。`-Install`：只有一台设备时直接安装；多设备时若只有一台模拟器自动选择，否则用 `-Device emulator-5554` 指定；`-Clean`、`-SkipDeps`。`debug.bat`/`release.bat` 先 `npm run sync` 再 Gradle（产物在 `android/app/build/outputs/apk/`，不复制到根）；`sync-android.bat`=`npm install`+`npm run sync`（只同步）。

**Android 构建**：minSdk 26（Android 8.0+）/ targetSdk 37 / compileSdk 37、AGP（Android Gradle 插件）9.5.3、Gradle 9.9.4；SDK Platform 37、Platform-Tools、Build-Tools 36.0.0、**JDK 21**；`npm run sync` 后 `cd android; .\gradlew.bat assembleDebug`（调试包 `android/app/build/outputs/apk/debug/app-debug.apk`）；Release `.\gradlew.bat clean :app:assembleRelease --console=plain` 生成未签名包（`android/app/build/outputs/apk/release/app-release-unsigned.apk`）；用与旧版本相同的 release keystore/alias 签名后命名为 `ClassUp-v1.5.0.apk`。签名/验证命令（占位符）与排障见 [RELEASE-1.5.0](docs/RELEASE-1.5.0.md)「构建、签名与上传」。

**VS Code Java/Vue LSP**（可选）：`sync-vscode.bat` 或 `.\build.ps1 -SyncVscode`（与 `-Install`/`-Release`/`-WebOnly` 互斥；VS Code 任务 `ClassUp: Sync VS Code Java IntelliSense`，[.vscode/tasks.json](.vscode/tasks.json) 另有 Debug/Install/Release/WebOnly 任务）运行 `:app:exportVscodeJavaLibs` 到 `android/.vscode-libs/`；`.vscode/{settings,extensions}.json` 配套。

> **JDK 21/Gradle 清理（优先 21，兼容 21–24）**：已移除强制 Java 25 的 `android/gradle/gradle-daemon-jvm.properties`；1.4.2 起 `android/gradle.properties` 不再固定 `org.gradle.java.home`，`android/settings.gradle` 去掉 foojay toolchain 插件；AGP 9.5.3 保留已验证。JDK 21 来源：`.\build.ps1` 自动设 `JAVA_HOME`、直接 `gradlew.bat` 用 `JAVA_HOME` 或用户级 `%USERPROFILE%\.gradle\gradle.properties` 的 `org.gradle.java.home`（勿提交）、Android Studio 用 IDE Gradle JDK；jlink/AS 排障见 RELEASE-1.4.2。

当前 **1.5.0（versionCode 10）**；1.5.0 初版（9）、1.4.2（8）、1.4.1（7；**仓库当前没有该 tag，发布前确认 GitHub Release**）、1.4.0（6）。版本在 `package.json`、`package-lock.json`（顶层与 `packages[""]`）、`android/app/build.gradle`；发布递增版本/Tag（`v1.5.0`），签名 APK 作为 Release 资产。详见 [RELEASE-1.5.0](docs/RELEASE-1.5.0.md)。

## 数据与隐私

- 权限：`INTERNET`、`CAMERA`、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`（高精度小组件/提醒，未授权降级）、`POST_NOTIFICATIONS`、`POST_PROMOTED_NOTIFICATIONS`（系统胶囊/实时更新）、`SYSTEM_ALERT_WINDOW`（悬浮窗类）、`FOREGROUND_SERVICE`/`FOREGROUND_SERVICE_SPECIAL_USE`（胶囊/悬浮前台服务）、`VIBRATE`（全局通知震动，普通权限）；合并清单含库自带 `WAKE_LOCK`、`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`；不申请 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`。
- 教务密码仅本次登录；学习通由用户在 WebView 手动登录、不存密码；Android 使用 Keystore 加密保存 Cookie，iOS 使用 WKWebView 持久 Cookie 存储并在原生请求中按域名发送；壁纸/开屏图本机压缩；二维码/分享码未加密；相机仅扫码。
- 更新检查/后台通知只请求公开 GitHub API/页面；蓝奏云用系统浏览器；不上传课表/账号。
- 诊断日志默认仅本机，用户点「邮件/GitHub Issue/复制」才带出；发送前可预览并再次脱敏；不含账号/密码/Cookie/课表/任务正文/二维码内容。
- 胶囊/提醒/悬浮仅读本机课表与提醒、不联网；系统胶囊由系统/厂商渲染；课程胶囊走 `classup_live`/`classup_hud`，更新摘要走 `classup-updates-v2`；自定义悬浮胶囊样式/主题色/桌面图标偏好存本机（`classup_hud`/`classup_workshop`）；胶囊诊断只读本机、不上传；耗电行为控制/精确闹钟仅只读或跳系统设置；权限可随时在系统设置改/撤销；无统计/广告/第三方上报，课程/设置/壁纸/开屏页/任务缓存存本机 `localStorage`。

## 已知限制

- 仅适配西邮当前教务；实践课可能不导入；分享码导入需确认第一周周一；可调默认节次时间见 `src/sample.ts`。
- 学习通非官方只读：接口可能失效，未用真实账号全量验证；最多 20 门（硬上限 30）；**1.5.0 起只同步作业，不再检测/展示考试**（移除考试同步请求、考试页签/标签/提示；旧缓存考试任务与考试 warning 过滤）。
- 二维码默认 M 级/约 2200 字符；多课用文本；扫码横屏 Camera1，个别新设备不兼容。
- 小组件受 Doze/省电延迟；跨日未开 App 显示「打开 App 更新今日课程」；高精度刷新需「闹钟和提醒」；分享结果由 Android/目标 App 决定，失败用「复制内容」；复制内容/提取码在 Android 走原生 Clipboard 插件（WebView 自身 clipboard 可能被 ColorOS 拒绝）；更新依赖 GitHub，蓝奏云仅备用下载、不参与版本检测。
- 系统胶囊依赖 Android 16+ 与允许「实时更新」，形态（流体云/超级岛/原子岛等）由系统/厂商决定；**OnePlus 流体云、小米超级岛、vivo 原子岛、荣耀灵动胶囊等若需厂商专用 SDK/白名单，本 App 均未接入**；不支持时退化为普通常驻通知或自定义悬浮。**真机（OnePlus PLR110，Android 17）**：14:xx 在已授精确闹钟+悬浮窗、耗电行为控制未放行后台时验证关闭 HUD 后冷后台 `path=card`、延迟约 21s（旧证据，环境已变化）；15:11 设备重装后用户曾导入 **16 门真实课表/2 条提醒**（历史证据）；18:55 App 数据再次被重置（非本轮脚本），19:48 真机测试时为空课表/0 提醒，未覆盖用户数据；当时 `promotedAllowed=true`、悬浮窗未授（ColorOS adb 无 `MANAGE_APP_OPS_MODES` 不能改 appops）。1.5.0 真机由用户于 20:59 自行安装较早调试包（`index-DUP-MgXk.js`）并在用，只读检查到整体风格 mono、主题色 #8e7cf3、自定义悬浮开启、胶囊 accent、通知震动开、默认图标；最终 1.5.0 调试包于 21:16:59 在用户使用 QQ 时以同签名覆盖安装（未启动/未打断），偏好保留，launcher 解析默认图标。1.5.0 测试期间真机离线（22:00 左右 adb 无设备），1.5.0 未安装到真机，完整真机自动化未跑。1.4.2 real-qa 真机实测：真实课表滚动/双周贴纸/点击编辑 PASS、高精度首次询问全链路 PASS；实时更新询问与后台卡片本轮 SKIP（分别因 `promotedAllowed=true` 与悬浮窗未授；由模拟器覆盖）。测试以只读/最小交互为主，未覆盖全量；1.4.2 真机历史以 `.research/real-qa` 最新日志/`FINAL.md` 为准。**系统胶囊真机呈现仍待验**；自定义悬浮/卡片需悬浮窗权限与常驻通知，部分 OEM 可能不显示或延迟；锁屏/Doze 表现待验。
- **课程滚动**：仅溢出时停在开头→慢速移动→再次显示开头→暂停（`cycle` 双副本，周课表 14px/s、每日/今日 16px/s；旧 30–32px/s 无缝 loop 已替换）；短文本静态、reduced-motion 静态；17:32 包布局验证 320/363px 与玻璃主题通过（`course-scroll` 58/58）；1.4.2 19:53 包 `v146-scroll-pause-start` **14/14**（9 字课名：位移 115px、总时长 10.95s、中位 14px/s、开头停 2.92s、回到起点后再停 2.77s）；真机 `v148` 26/26（19:32 包：真实/示例课表开头停在 2.03s 再移动，位移 -50.75px，5.15s 回起点再停）；真机 16:31 真实 16 门课滚动 PASS；贴纸与课名 320px 余量 0–0.3px；`ScrollingText` 仅前端实现。
- 暂未实现：稍后提醒（snooze）、自定义铃声、重复提醒例外（跳过某次/节假日）、CI；**通知震动已提供全局开关**（更新摘要/课程胶囊/悬浮提醒；关闭后全部不震动）；**创意工坊已提供 6 套整体风格、2 个内置桌面图标、3 套 Apple 胶囊样式**（系统胶囊与厂商样式不可自定义；桌面图标**不允许上传**；仍不支持用户自定义图片/小纸片人，方案 §4.13 仅可行性）；`OverlayService` 未拆分通知/胶囊/卡片模块（技术债）；高精度刷新开启后设置中无关闭开关（如需回退低功耗可在系统设置撤销「闹钟和提醒」）；摘要通知受后台闹钟/GitHub/Doze 影响可能延迟，同版本只提醒一次，关通知权限后仅 App 内弹窗；GitHub 未认证 60 次/小时，已限频并 403/429 退避/Atom 兜底，仍限流时提示稍后再试，不影响 APK/蓝奏云；学习通考试解析未真实账号验证。
- 诊断日志覆盖学习通同步/解析、更新检查与**部分**实时胶囊（HUD）/提醒异常，未覆盖所有原生崩溃；不自动上传；胶囊诊断仅最近 5 次且仅本机，不代表系统胶囊真实呈现。

## 文档索引与归档

| 文档 | 内容 |
|---|---|
| [README.md](README.md) | 概览/功能/操作/构建/隐私/限制/更新记录 |
| [docs/RELEASE-1.5.0.md](docs/RELEASE-1.5.0.md) | **当前版本**发布指南：耗电行为控制/胶囊样式/学习通仅作业/更新内容来源/验收/构建签名/Release 草稿 |
| [docs/JAVA-AUDIT.md](docs/JAVA-AUDIT.md) | 原生职责/线程/权限安全/取舍/审计清单 |
| [docs/CUSTOM-CAPSULE-REDESIGN.md](docs/CUSTOM-CAPSULE-REDESIGN.md) | 自定义悬浮胶囊样式改造方案（**仅方案未实现**；单窗双态「ClassUp 胶囊」、48dp 收起/304dp 展开、NOTICE 互斥、长文本滚动、主题/无障碍、实现映射/分阶段/验收；待后续任务） |
| 归档：[1.4.2](docs/RELEASE-1.4.2.md) · [1.4.1](docs/RELEASE-1.4.1.md) · [1.4.0](docs/RELEASE-1.4.0.md) · [1.3.0](docs/RELEASE-1.3.0.md) · [1.2.0](docs/RELEASE-1.2.0.md) · [1.1.1](docs/RELEASE-1.1.1.md) · [1.1](docs/RELEASE-1.1.md) | 历史发布指南（保留当时事实） |

> 历史文档保留当时事实与旧称呼（「外观」「关于」、旧 JDK 路径、已被取代的行为），仅加归档横幅与少量勘误说明；以 1.5.0 为准；当前版本发布指南为 `RELEASE-1.5.0.md`，方案文档仍为后续扩展。
>
> 历史归档校正：仓库当前没有 `v1.4.1` tag（是否已发布以 GitHub 为准，发布前确认）；v1.2.0 tag 的 `package.json` 仍 1.1.1（发布包由工作树构建）、v1.0.0 tag 与发布包版本/权限不一致；1.1.2/1.2.1/1.3.1 回滚版号未发布（versionCode 4/5/6 实际由 1.2.0/1.3.0/1.4.0 使用）。以上依据各历史指南、tag 与发布包核对；本机审计明细不进仓库。

## 更新记录

### v1.5.0（versionCode 10）
- **本版增补**：设置「动效」可收起/8 项默认开启；新版本弹窗「忽略此版本」；课程按实际日期置灰；每日课程切换去跳变；分享按钮 2×2 自适应；关闭双指缩放；一加流体云权限提示。
- **耗电行为控制**：权限设置入口、不可用提示、诊断标签与状态统一为「耗电行为控制」（不再显示旧称「电池优化」）；底层仍读取 Android 电池优化白名单状态。
- **学习通仅作业**：移除考试检测/考试页签/考试标签/考试提示/考试接口请求；旧缓存考试任务和考试 warning 不再显示；`fetchTasks` 忽略旧 `includeExams` 参数，返回空 exams 兼容。
- **胶囊样式命名**：创意工坊「胶囊样式」标题与说明移除旧称呼；三套改名黑色/浅色/主题色胶囊。自定义胶囊固定为圆角长条药丸（22dp/28dp），XML 兜底也改为药丸并在 addView 前按用户样式绘制，不会先出现旧方形圆角。
- **更新内容来源**：新增 `src/changelog.ts`；「发现新版本」弹窗优先显示同版本本地内容，GitHub 正文作兜底；新增 设置 → 应用与更新 →「本版更新内容」；`resolveUpdateNotes` 单测 6/6。
- 版本 1.5.0/10、`GUIDE_VERSION` 仍为 1.5.0（不强制重看，指导文字同步）；最终构建 15:10:36（调试）/15:13:17（未签名），assets `index-CVo5pc6P.js` / `index-CkkirgHZ.css`；测试：v151-new 10/11（唯一失败为并发改动后的创意工坊文案断言，未回滚他人改动并保持原样）、v151-changelog-unit 6/6、v150-workshop 22/22、v143 69/69、v144-realtime 57/57、v144-regression 46/46、v146 14/14、final-android 10/10、vib-lifecycle 3/3、final-features-browser 11/11、update-ignore 5/5。真机 OnePlus PLR110 本轮在线但为避免打断用户使用未安装；1.5.0 验收以模拟器为主。详见 RELEASE-1.5.0。

### v1.5.0 初版（versionCode 9）
- **创意工坊**：6 套整体配色（CSS 变量 + 推荐主题色）、2 个内置桌面图标（默认新蓝图标 / 工坊紫，**不可上传**）、3 套 Apple 圆角长条胶囊样式（黑/浅/主题色）、主题色/液态玻璃/壁纸/开屏/小组件/胶囊快捷入口；主题色同步原生。
- **桌面图标**：默认主图标来自 `change-the-color-of-the--classup--lettering-from-t.png`；备用来自 `an-android-app-icon--square-composition--the-word-.png`；activity-alias 切换；1.4.2→1.5.0 覆盖安装落到默认 alias，数据留存。
- **反馈修复**：学习通考试空页/有效考试列表误报抑制；GitHub API 403/429 时 Releases Atom 兜底，JS 限流时走原生 `checkNow`（诊断 `update-atom-fallback`）；更新摘要渠道 `classup-updates-v2`。
- 版本 1.5.0/9、`GUIDE_VERSION=1.5.0`；图标由 `scripts/gen-icons.mjs` 生成。最终构建 21:15:14（调试）/21:15:53（未签名），assets `index-Bo7myR40.js` / `index-DiAOsclA.css`；模拟器 v150-workshop 22/22、v150-notify 24/24、v150-native 27/27、v150-update-fallback 4/4、v143 69/69、v144 57/57、regression 68/68、v146 14/14、v14-ui-test 全过。真机用户已自行安装较早 1.5.0 调试包并在用（只读检查：mono 主题 / #8e7cf3 / 自定义悬浮 / accent 胶囊 / 通知震动开）；最终 21:15 包未装真机，完整真机自动化未跑。详见 `RELEASE-1.5.0.md`。

### v1.4.2（versionCode 8）
- 新增「胶囊诊断」页（状态/最近到点/测试/模拟/恢复/「为什么没弹胶囊？」自动解释）；**UI 去自定义悬浮建议**（HudPrompt 系统胶囊主按钮、自定义中性；设置/诊断/指导无 OEM 建议或切换入口；原生 `suggestCustomCapsule` 与自动 OEM 卡片兜底保留）；提醒编辑/单条胶囊/测试一次；`GUIDE_VERSION=1.4.2`（旧版已读升级后再看一次）。
- 高精度刷新首次询问改「去设置开启」+设置滚动/`.guide-target` 灰色脉冲/`guide-tip-precision`「高精度刷新」（不自动跳系统设置；设置点「一键开启」才保存并缺权限自动跳「闹钟和提醒」）；**新增实时更新首次询问（`RealtimePrompt.vue`）**：条件=原生/支持实时胶囊/已启用且系统模式/`promotedAllowed=false`/未问过 →「去设置开启」→设置滚动/灰色高亮「实时更新」+`guide-tip-liveupdate`「实时更新」，点设置按钮才打开系统页；**引导提示不再使用“点这里…”字样**；启动串行加入高精度与实时更新；权限统一设置「权限设置」，移除提醒权限条/诊断权限按钮/首次询问自动跳设置；新增意见反馈（菜单+设置，轻量无日志）；测试成功提示「弹出成功」，常驻通知移除「停止实时胶囊」动作。

### v1.4.1（7）

### v1.4.0（6）
- 三页签+三横杠菜单、9 步指导、诊断反馈、实时胶囊与课前悬浮、摘要通知（6/12/24h）、学习内嵌、开屏默认关闭；修复更新冷却跨重启、启动弹层串行、bat 先同步。

### 更早
- v1.3.0（5）、v1.2.0（4）、v1.1.1（3）、v1.1.0（2）、v1.0.0（1）；变更见下方历史发布指南。

各版本发布指南：[RELEASE-1.5.0](docs/RELEASE-1.5.0.md)、[1.4.2](docs/RELEASE-1.4.2.md)、[1.4.1](docs/RELEASE-1.4.1.md)、[1.4.0](docs/RELEASE-1.4.0.md)、[1.3.0](docs/RELEASE-1.3.0.md)、[1.2.0](docs/RELEASE-1.2.0.md)、[1.1.1](docs/RELEASE-1.1.1.md)、[1.1](docs/RELEASE-1.1.md)。

## 贡献者

感谢以下重要贡献者（排名不分先后）：[Tookiiiii](https://github.com/Tookiiiii)、[LHM1024](https://github.com/LHM1024)。
