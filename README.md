# ClassUp

轻量课程表应用：西安邮电大学（西邮）教务导入、单双周/拖动、今日进度、分享码/二维码、4×2 小组件、学习通只读作业同步、实时胶囊（HUD，Android 16+ Live Updates/厂商胶囊）与悬浮提醒、使用指导、诊断反馈、创意工坊（整体配色/内置桌面图标/胶囊样式）、壁纸/主题/开屏页、动效设置（默认收起）与 GitHub Release 更新通知。iOS 目前提供复用核心界面的初始版本。

> 与西安邮电大学官方无关；教务导入仅用于个人学习；**不提供任何刷课渠道**。

- 作者 suiya111 · 2391518106@qq.com · [GitHub](https://github.com/051nt-team/ClassUp) · [蓝奏云下载（提取码 7fhg）](https://wwbng.lanzouq.com/b01jtn2dhg)
- 重要贡献者：[Tookiiiii](https://github.com/Tookiiiii)、[LHM1024](https://github.com/LHM1024)、[ruosha](https://github.com/ruosha)、[HanafudaStore](https://github.com/HanafudaStore)

## 功能

- **课表**：8 小节+晚间 2 小节、连续两小节、大节时间列；单双周/非连续周次、1–30 周、点空白添加/点课编辑删除/冲突检测；长按换天/换节，标准两小节自动吸附大节、靠近边缘自动滚动、冲突不移动并提示；单双周「单周/双周」贴纸。
- **课程滚动显示**：周课表课名/教室/教师/状态、每日课名/教室/教师、今日面板下一节标题/meta 在溢出时**停在开头 → 缓慢滚动 → 再次显示开头 → 暂停 → 下一轮**（`ScrollingText.vue`+`marquee.ts`：`cycle` 双副本 + gap；周课表 14px/s、每日/今日 16px/s；开头停顿占 25% 周期，`pause=scroll/3`；位移=内容宽+gap；首轮延迟 200ms 起）；1 节紧凑卡隐藏教师（`is-compact`）；单双周贴纸占顶部小条不挤文字；每日行高 `minmax(44px,auto)` 自适应；短文本静态、`title`/aria、reduced-motion 静态、ResizeObserver/字体变化重测、点击不挡。
- **滚动节奏**：旧版 30–32px/s 无缝循环、暂停在末尾；现改为停在开头（先显示开头若干字），缓慢滚到第二份副本对齐起点（画面再次显示开头）后再停住，循环下一轮；长名停顿约 2.7s（9 字）且周期约 11s；短文本仍静态；`prefers-reduced-motion` 下静态省略。
- **导航与进度**：底部三页签（周课表/每日课程/学习）+ 三横杠菜单（导入/分享/提醒/设置/创意工坊/指导/诊断反馈/意见反馈）；今日进度按已上/总分钟+节数，已结束置灰、进行中显示剩余分钟，今天课程结束后隐藏当前/下一节区域，历史课程按实际日期判断。
- **教务导入**：Android/iOS 通过学校统一身份认证；确认开学第一周周一（非周一归一），跳当前周；密码仅在本次请求内存中使用，不保存。
- **分享**：文本/系统分享/复制/二维码生成与图片分享/App 内扫码；兼容 `CLASSUP-SHARE-V1.` 旧文本码与 `CLASSUP-SHARE-QR1.` 压缩二维码；预览确认覆盖。
- **小组件（4×2）**：未上课程/剩余节数/已上总/进度；原生按当前时间重算；默认低功耗可能延迟几分钟；**教室号移出课程行，作为进度条下方矩形区域居中的灰色等宽水印（Cascadia Mono，自动最大字号填充）；空课/待定/跨日时隐藏；今天全部结束后立即切到明天课程，跨日后接管今日，今日面板也接上明天第一节课**。**首次启动询问高精度刷新（「去设置开启」）：关闭弹层并打开 App 设置、滚动到「桌面小组件」高精度入口，目标按钮 `.guide-target` 灰色脉冲（`guide-gray-pulse-*` 1.4s）+ `guide-tip-precision`「高精度刷新」；不自动打开系统设置**；在设置点「一键开启」才保存高精度（缺「闹钟和提醒」时自动打开精确闹钟设置）；拒绝写 `classup.widget.precisionPrompted=1`，设置保留一键开启；已开启自动跳过并标记；设置中无开关。
- **小组件一键添加兼容**：点击「＋ 添加桌面小组件」先立即反馈，不再被课表同步阻塞；请求携带小组件预览图；部分 vivo/iQOO 桌面不主动弹确认框时自动回桌面，并提示「长按桌面空白处 → 原子组件 → ClassUp 今日课程」；完全不支持时给出手动添加指引。
- **学习通（只读，仅作业）**：「学习」内 WebView 手动登录；只同步作业，**不再检测/展示考试**（移除考试页签、考试标签、考试提示、考试接口请求；旧缓存里的考试条目与考试 warning 自动过滤）；待完成/全部筛选、按时间排序、任务缓存、在带登录态的内置页面打开原页；非官方只读，尚未用真实账号全量验收（发布前需补）；不刷课/刷题/自动答题/提交。
- **使用指导**：首次或 `GUIDE_VERSION` 变化自动展示（可跳过）、可回放；`GUIDE_VERSION=1.5.0`（不强制重看；文字已同步「耗电行为控制」、胶囊样式与学习通仅作业）；已同步创意工坊、通知震动、开机自启动与课表文字动效说明。
- **创意工坊**：更多功能 →「创意工坊」或 设置 →「创意工坊」；**整体风格** 6 套（原味/海盐/暖阳/森野/香芋/极简，切换 CSS 变量并同步推荐主题色）、**主题色** 8 内置 + 自定义（同步到原生主题色胶囊）、**液态玻璃**、**桌面图标** 2 个内置预设（默认蓝 `change-the-color…` 与工坊紫 `an-android-app-icon…`，**不允许上传**）、**胶囊样式** 3 套圆角长条药丸（黑色/浅色/主题色，仅自定义悬浮胶囊；系统胶囊由系统渲染；说明与选项不再使用其他称呼）、以及壁纸/开屏/小组件/胶囊快捷入口。所有改动只保存在本机。
- **动效**：设置 →「动效」默认收起，可展开；保留拖课落位、今日面板、今日结束态、按压手感、当前时间线、空态与加载、课表文字滚动、成功反馈、触感震动 9 项，除「课表文字滚动」默认关闭外其余默认开启，可逐项切换并保存在本机 `classup.settings.v1.effects`。关闭「课表文字滚动」时，课表文字静止、课名最多两行显示。
- **启动弹层**：开屏页（若开启）→ 首次使用指导 → 实时胶囊首次询问 → 高精度刷新首次询问 → 实时更新首次询问 → 新版本更新弹窗严格串行；诊断/反馈/设置/胶囊诊断打开期间待弹更新挂起，关闭后续跑；待弹更新保留到前序结束，不丢失。
- **诊断与反馈**：本机脱敏日志；更多功能→「诊断反馈」或「设置 → 应用与更新 → 诊断与反馈」查看/复制/邮件 `2391518106@qq.com`/GitHub Issue；完整日志先复制、邮件/Issue 仅预填精简版；不自动上传、不含敏感数据。
- **意见反馈**：更多功能→「意见反馈」或「设置 → 应用与更新 → 意见反馈」；轻量表单（主题+意见内容），可选复制/邮件/GitHub Issue，**不携带诊断日志**；不含账号/密码/Cookie/课表/任务正文。
- **实时胶囊与悬浮**：首次询问；默认系统实时胶囊（HUD，Android 16+ Live Updates），不需悬浮窗；**UI 不再建议/推荐自定义悬浮**（HudPrompt 系统胶囊为主按钮、自定义中性；设置/诊断/使用指导无 OEM 建议或切换入口；原生 `suggestCustomCapsule` 与自动 OEM 卡片兜底保留）；首次询问不自动打开系统设置；权限在 设置 →「权限设置」一键打开。**实时更新首次询问（`RealtimePrompt.vue`）**：条件=原生、支持实时胶囊、已启用系统胶囊且系统模式、`promotedAllowed=false`、未问过（`classup.liveUpdate.prompted`）；标题「开启实时更新？」，点「去设置开启」→打开设置、滚动并灰色高亮 `perm-liveupdate` + `guide-tip-liveupdate`「实时更新」（不再用“点这里…”），不自动跳系统设置；点设置里的「实时更新」按钮才打开系统页；拒绝写标记；HUD 未启用/自定义/已允许不弹不标记；之后在设置启用/切系统胶囊且未允许时直接高亮；目标点击/关闭设置/失效/重开清除。上课/课前 30 分钟展示、课前 30 分钟可弹卡片；课前提醒优先使用精确调度（允许「精确闹钟」后更准时），未允许时降级为普通后台定时，可能延迟几分钟；提醒仍是普通悬浮卡片/通知，不响闹钟铃声。**「开机自启动」默认开启**：开机后自动恢复后台胶囊/课前提醒服务，不打开 App 界面；关闭后仍按课程时间提醒。系统胶囊是否真实呈现由系统/厂商决定。一加设备会在首次胶囊询问、设置和胶囊诊断中提示到系统设置 → 通知与状态栏 → 流体云（实时活动）打开权限。**自定义悬浮胶囊样式在创意工坊设置（参考 Apple 胶囊：黑/浅/主题色药丸）**。
- **胶囊诊断**：设备/Android/OEM、权限（通知/实时更新/悬浮窗/精确闹钟/耗电行为控制）、开关/服务状态；**「为什么没显示？」按权限自动解释**；测试系统/悬浮（成功「弹出成功」）；模拟课前/上课中/课间+恢复真实课表；**无权限修复/不自动跳设置；不显示 OEM 建议与「切换为自定义悬浮」入口**。
- **更新与通知**：检查 GitHub Release（启动/回前台自动 24h）；后台 6/12/24h（默认 12）摘要通知、点击回 App、可关/调周期；蓝奏云备用下载 `https://wwbng.lanzouq.com/b01jtn2dhg`（提取码 `7fhg`，不参与版本检测）；**设置 → 应用与更新里「蓝奏云下载」紧邻「GitHub 仓库」，点击时先复制提取码再跳转蓝奏云**（复制走原生 `Clipboard` 插件）；限流：手动 5 分钟冷却、自动 24h 节流、403/429 按 `Retry-After`/`X-RateLimit-Reset` 退避 1 分钟–6 小时；**1.5.0 起 API 403/429 时原生改用 Releases Atom 兜底（不消耗 API 配额），前端 JS 检查被限流时再调用原生 `checkUpdateNow`，不再只显示「请求过于频繁」**；Atom 不含 APK 直链时弹窗退回「前往 GitHub Releases」；旧 `classup-updates` 渠道改为 `classup-updates-v2`（无振动渠道 + 原生震动）；未认证 60 次/小时。**1.5.0 起「发现新版本」弹窗优先显示本机更新内容（`src/changelog.ts`，按目标版本匹配），GitHub 正文仅作兜底；设置 → 应用与更新新增「本版更新内容」入口**。发现新版本弹窗提供「忽略此版本」：同版本不再弹窗，出现更新版本时重新提示。
- **设置**：壁纸、液态玻璃、主题色盘、开屏页（App 内页面，默认关；图片/3 样式/预览）、创意工坊、动效（默认收起的 9 项开关）、实时胶囊与悬浮（胶囊样式/课前悬浮/开机自启动/通知震动/测试胶囊/诊断）、桌面小组件（高精度一键开启）、**权限设置**（通知/实时更新/悬浮窗/精确闹钟/耗电行为控制 5 个一键打开）、应用与更新（版本/检查更新/本版更新内容/指导/诊断/意见反馈/贡献者/更新通知）；沿革：1.4.0 原「关于」→「设置」；1.4.1「外观」→「设置」、页面内原「设置」区块→「应用与更新」；1.5.0 新增创意工坊；1.5.0 权限入口统一「耗电行为控制」，新增本版更新内容；本版新增可收起的「动效」设置。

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
| 实时胶囊 / 通知震动 / 胶囊诊断 / 测试胶囊 | 设置 → 实时胶囊与悬浮提醒（胶囊样式系统/自定义、课前悬浮提醒、开机自启动、全局「通知震动」、测试胶囊、胶囊诊断） |

## 技术栈与目录

Vue 3 + TypeScript + Vite + Capacitor 9（Android/iOS）；依赖 `qrcode`、`fflate`、`@capacitor/local-notifications`（仅用于通知权限/渠道、取消旧版排程与删除/编辑时取消旧通知，不再发提醒）、`com.journeyapps:zxing-android-embedded`（Android 扫码）；无 UI 框架/路由/状态库/服务端。自定义原生插件职责与安全边界见 [docs/JAVA-AUDIT.md](docs/JAVA-AUDIT.md)。

```text
目录（节选，完整见仓库）：
src/  App.vue、changelog.ts、Guide.vue / guide.ts、HudPrompt.vue / hud.ts、PrecisionPrompt.vue、RealtimePrompt.vue、CapsuleDiagnostics.vue、ScrollingText.vue / marquee.ts、workshop.ts、notify.ts、clipboard.ts、motion.ts、types.ts、DiagnosticsPanel.vue / diagnostics.ts、
      external.ts、update-notify.ts、schedule.ts、share-code.ts、share-qr.ts、learning.ts / LearningSheet.vue、chaoxing.ts、
      update-core.ts、storage.ts、splash.ts、sample.ts
android/app/src/main/java/com/classup/app/  *Plugin.java、ScheduleWidget* / Widget*、Chaoxing*、Overlay*、NotificationVibration、UpdateNotify*
ios/  App.xcodeproj、Swift 插件、ClassUpWidget Extension、CapApp-SPM；build-ios.ps1 / ios-build.psd1 为 Windows 端 iOS 构建入口与配置
tests/  iOS 构建脚本、Git/gh Mock、workflow 静态校验与共享 Scheme 检查
assets/ icon-primary.png / icon-workshop.png（创意工坊图标源）；scripts/ gen-icons.mjs（生成 launcher 图标/启动图）
docs/ 发布指南（RELEASE-*.md，当前 1.5.1）、Java 审计说明、自定义胶囊方案（CUSTOM-CAPSULE-REDESIGN.md，仅方案未实现）。
```

## 运行、构建与签名

```powershell
npm install; npm run dev      # 浏览器预览
npm run build                 # 类型检查 + 构建
npm run sync                  # 构建并同步到 android/
npm run android               # sync 后打开 Android Studio
```

浏览器支持课表/拖动（鼠标长按）/贴纸/二维码生成解析；教务导入、学习通同步、二维码图片分享和扫码需 Android/iOS App；小组件刷新需 Android/iOS App。

**iOS（初始 Capacitor 版本，iOS 16+）**：核心课表界面与数据逻辑复用 Vue/TypeScript；教务导入、学习通只读作业同步、系统分享（文本/二维码图片）、二维码扫码、原生剪贴板、外部链接打开和 WidgetKit 今日课程小组件已接入，尚待 Xcode/真实账号/设备端到端验收。学习通登录由用户在内置 WKWebView 手动完成，应用不读取或保存密码；仅抓取课程和作业，不同步考试、不提交作业。小组件通过 App Groups 在 App 与 Widget 扩展间共享数据，WidgetKit 刷新由系统调度，不能保证 Android 式精确刷新。Windows 端可使用 [build-ios.ps1](build-ios.ps1) 触发 GitHub Actions 的 macOS 构建，完整流程见本文 [iOS 构建](#ios-构建)。生成的 IPA **未签名**，之后仍需个人签名/侧载；使用 SideStore 免费签名时，App Groups 与 Widget 扩展能否签名、安装和运行取决于其 provisioning/entitlement 支持；若权限被剥离，小组件无法读取课表。悬浮/实时胶囊、桌面图标切换和后台更新通知仍待 iOS 对应实现；其中 iOS 后台与浮层行为受系统限制，无法完全照搬 Android。

**一键构建**：[build.ps1](build.ps1) / [build.bat](build.bat)：`.\build.ps1`（Debug）、`-Install`（构建+安装）、`-Release`（未签名 Release）、`-WebOnly`（仅 dist/）；或双击 build.bat / VS Code `Ctrl+Shift+B`。脚本查 Node（`^20.19.0` 或 `>=22.12.0`，Capacitor 9 建议 ≥24）、JDK（优先 21，找不到接受 21–24；候选 `JAVA_HOME`、`%USERPROFILE%\.jdks\*`、Android Studio 自带 JDK 等）与 Android SDK；依赖缺失/过期 `npm install`，再构建前端、同步 Capacitor、调 Gradle。APK 复制到根：Debug `ClassUp-v<version>-debug.apk`、`ClassUp-debug.apk`；Release `ClassUp-v<version>-unsigned.apk`（仍需签名）。`-Install`：只有一台设备时直接安装；多设备时若只有一台模拟器自动选择，否则用 `-Device emulator-5554` 指定；`-Clean`、`-SkipDeps`。`debug.bat`/`release.bat` 先 `npm run sync` 再 Gradle（产物在 `android/app/build/outputs/apk/`，不复制到根）；`sync-android.bat`=`npm install`+`npm run sync`（只同步）。

**Android 构建**：minSdk 26（Android 8.0+）/ targetSdk 37 / compileSdk 37、AGP（Android Gradle 插件）9.5.3、Gradle 9.9.4；SDK Platform 37、Platform-Tools、Build-Tools 36.0.0、**JDK 21**；`npm run sync` 后 `cd android; .\gradlew.bat assembleDebug`（调试包 `android/app/build/outputs/apk/debug/app-debug.apk`）；Release `.\gradlew.bat clean :app:assembleRelease --console=plain` 生成未签名包（`android/app/build/outputs/apk/release/app-release-unsigned.apk`）；用与旧版本相同的 release keystore/alias 签名后命名为 `ClassUp-v1.5.0.apk`。签名/验证命令（占位符）与排障见 [RELEASE-1.5.0](docs/RELEASE-1.5.0.md)「构建、签名与上传」。

**VS Code Java/Vue LSP**（可选）：`sync-vscode.bat` 或 `.\build.ps1 -SyncVscode`（与 `-Install`/`-Release`/`-WebOnly` 互斥；VS Code 任务 `ClassUp: Sync VS Code Java IntelliSense`，[.vscode/tasks.json](.vscode/tasks.json) 另有 Debug/Install/Release/WebOnly 任务）运行 `:app:exportVscodeJavaLibs` 到 `android/.vscode-libs/`；`.vscode/{settings,extensions}.json` 配套。

> **JDK 21/Gradle 清理（优先 21，兼容 21–24）**：已移除强制 Java 25 的 `android/gradle/gradle-daemon-jvm.properties`；1.4.2 起 `android/gradle.properties` 不再固定 `org.gradle.java.home`，`android/settings.gradle` 去掉 foojay toolchain 插件；AGP 9.5.3 保留已验证。JDK 21 来源：`.\build.ps1` 自动设 `JAVA_HOME`、直接 `gradlew.bat` 用 `JAVA_HOME` 或用户级 `%USERPROFILE%\.gradle\gradle.properties` 的 `org.gradle.java.home`（勿提交）、Android Studio 用 IDE Gradle JDK；jlink/AS 排障见 RELEASE-1.4.2。

当前 **1.5.2（versionCode 12）**；上一版 1.5.1（11）、1.5.0（10）、1.5.0 初版（9）、1.4.2（8）、1.4.1（7；**仓库当前没有该 tag，发布前确认 GitHub Release**）、1.4.0（6）。版本在 `package.json`、`package-lock.json`（顶层与 `packages[""]`）、`android/app/build.gradle`；发布递增版本/Tag（`v1.5.2`），签名 APK 作为 Release 资产。详见 [RELEASE-1.5.1](docs/RELEASE-1.5.1.md)。

## iOS 构建

Windows 端不安装 Xcode，也不使用本地 Clang / iOS SDK。`build-ios.ps1` 只做本地检查、触发 GitHub Actions、等待并下载；iOS 的实际编译、Widget 嵌入和 IPA 打包由 GitHub Actions 的 macOS Runner 完成。

> 本链路生成的是**未签名** IPA。仓库不包含 Apple 证书、私钥、Provisioning Profile 或签名步骤。自动签名、App Store / TestFlight 上传、SideStore 真实安装均不在本阶段范围内；自动构建、Widget 嵌入和 SideStore 可安装性仍应在真实 GitHub Actions / 设备上验收。

### 1. 为什么在 GitHub macOS Runner 上编译

- Windows 没有 Xcode、iOS SDK 和 `xcodebuild`，无法真正生成可用的 iOS App 包。
- 项目使用 Capacitor 9.2.0；Capacitor 9 要求 **Node.js ≥ 24**、**Xcode ≥ 27**。workflow 固定使用 `xcode-27` GitHub-hosted Runner、`/Applications/Xcode_27.1.app` 和 Node.js `24.24.0`，避免 `macos-latest` 自动漂移。
- `xcode-27` 是 GitHub 当前的公开预览 Runner 标签；如果后续 Runner 调整，需要改为提供 Xcode 27 的 Runner 并同步更新 `DEVELOPER_DIR`。这属于构建环境限制，不是本地 Windows 环境能绕过的。
- 公开仓库可使用 GitHub-hosted Runner 的免费额度；私有仓库、fork 或额外 Runner 的计费以 GitHub 账户页面为准。

### 2. Windows 端准备

需要 PowerShell 7、Git for Windows 和 GitHub CLI（`gh`）。Windows PowerShell 5.1 不够：`build-ios.ps1` 使用 `#requires -Version 7.0`，请通过 `pwsh` 运行。

```powershell
winget install --id Microsoft.PowerShell -e --source winget
winget install --id Git.Git -e --source winget
winget install --id GitHub.cli -e --source winget

# 安装后重新打开终端
pwsh --version
git --version
gh --version
gh auth status
```

如果 `gh auth status` 显示未登录：

```powershell
gh auth login
```

`gh auth login` 按提示选择 GitHub.com、HTTPS 和浏览器/设备登录即可。不要把 Token 写入脚本、README 或仓库文件。若认证遇到 `TLS handshake timeout`，通常是网络/VPN/代理问题，可检查代理后重试，例如：

```powershell
$env:HTTPS_PROXY = 'http://127.0.0.1:7890'
$env:HTTP_PROXY = 'http://127.0.0.1:7890'
gh auth status
```

代理地址和端口请替换为本机实际值；不要为绕过网络问题关闭 TLS 校验。

### 3. 准备仓库（必须使用 git clone）

```powershell
git clone https://github.com/HanafudaStore/ClassUp_iOS.git
Set-Location ClassUp_iOS
git switch ios-initial-port
git status
```

不要使用 GitHub 的 **Download ZIP**：脚本需要 `.git` 来检查分支、未提交修改和未推送提交。

启动构建前必须确保：

1. 所有修改已提交。
2. 当前分支已推送到 `origin`，且本地 HEAD 与远程分支一致。
3. 工作区没有未提交修改。
4. 当前分支在远程存在。

脚本只执行只读的 Git 查询和 `git fetch`，**不会**执行 `git reset --hard`、`git clean`、自动提交、自动合并或自动推送。如果未提交、未推送、落后或分叉，它会停止并给出处理命令。未提交检查按 Git 内容差异（unstaged/staged diff）和未跟踪文件计算，不把仅换行符导致的 `git status` stat 差异当作修改；如果 Windows 上 `git status` 仍显示大量换行符差异，提交时不要误加这些文件。

**默认分支要求**：GitHub 只从仓库默认分支注册 `workflow_dispatch` 工作流。当前远程默认分支是 `main`；如果 `main` 上还没有 `.github/workflows/build-ios-ipa.yml`，仅把 `ios-initial-port` push 到远端仍然无法手动触发。需要先把 workflow（通常连同本分支）合并到 `main`。之后：

- 在 Actions 页面手动运行，或
- 由脚本执行 `gh workflow run ... --ref <默认分支> -f branch=<实际构建分支>`。

脚本会检查默认分支上的 workflow 和 `workflow_dispatch` 触发器；缺失时会在环境检查阶段停止并说明原因，不会擅自提交或合并。

### 4. 首次检查与一键构建

```powershell
.\build-ios.ps1 -Setup
```

`-Setup` 检查 PowerShell、Git、GitHub CLI、登录状态、Git 仓库、默认分支 workflow，并提示未提交修改。它不会编译、提交或推送。

默认执行 Release 构建并下载 IPA：

```powershell
.\build-ios.ps1
# 等价于
.\build-ios.ps1 -Release
```

成功时终端会按 `[1/5]` 到 `[5/5]` 显示阶段，并输出：

```text
Build succeeded!

Output:
dist/ios/ClassUp-ios-unsigned.ipa
```

### 5. 参数

| 命令 | 行为 |
|---|---|
| `.\build-ios.ps1 -Setup` | 检查本机工具、Git、gh 登录和默认分支 workflow |
| `.\build-ios.ps1` / `.\build-ios.ps1 -Release` | Release 构建、等待、下载并校验 IPA（默认动作） |
| `.\build-ios.ps1 -Debug` | 触发 Debug 配置构建 |
| `.\build-ios.ps1 -Status` | 查看最近一次运行及失败步骤，不触发构建 |
| `.\build-ios.ps1 -Download` | 下载最近一次成功运行的 Artifact，不触发构建 |
| `.\build-ios.ps1 -Clean` | 删除本地 iOS 输出目录（默认 `dist/ios/`） |
| `.\build-ios.ps1 -Release -Branch <branch>` | 指定要构建的远程分支；默认是当前分支 |

参数约定：

- `-Setup`、`-Status`、`-Download`、`-Clean` 是互斥动作，不能同时使用。
- `-Debug` / `-Release` 只用于构建，不能与上述动作参数混用；默认是 Release。
- `-Branch` 只用于构建，不能与动作参数混用。若它不同于当前分支，当前工作区仍需干净，脚本会直接构建指定远程分支，不会切换本地分支。
- `-Clean` 只删除配置的 iOS 输出目录，不删除 `dist/` 里的 Web 构建，也不会动 Android 产物。
- `-Status` 只展示最近一次运行；查看完整失败日志可使用输出中给出的 `gh run view <id> --log-failed`。
- `-Download` 选择最近一次 conclusion 为 success 的运行；Artifact 过期或不存在时会给出重新构建的建议。
- 可用 `-TimeoutMinutes` 覆盖等待上限；默认 90 分钟。超时只停止本地等待，不取消远程任务。
- 可用 `-WorkflowFile`、`-Scheme`、`-ArtifactName`、`-IpaFileName`、`-ConfigPath` 覆盖配置；项目专属值集中在 [ios-build.psd1](ios-build.psd1)。

### 6. GitHub Actions 做了什么

`build-ios-ipa.yml` 支持 `workflow_dispatch`，输入包括 `branch`、`configuration`（Debug/Release）、`scheme`、`artifact_name`、`ipa_name`。流程为：

1. 按 `branch` 输入 checkout 指定分支；`actions/checkout` 等 Action 固定到完整 commit SHA。
2. 安装 Node.js 24.24.0，执行 `npm ci`。
3. 执行项目已有的 `npm run build`。
4. 执行 `npx cap sync ios`，生成 `public/`、`capacitor.config.json` 和 `config.xml`。
5. 检查 Capacitor SPM 配置；本项目没有 `Podfile`，因此不执行 CocoaPods 安装。Git for Windows 可能把受版本控制的 symlink 落成普通文本，Runner 上会重新创建 `CapApp-SPM/symlinks/capacitor-ios` 后再构建。
6. 检查 `App.xcodeproj`、共享 `App` Scheme、Debug/Release 配置和 `ClassUpWidget` Target。
7. 以 `CODE_SIGNING_ALLOWED=NO`（同时关闭 `CODE_SIGNING_REQUIRED` 与签名身份）单独编译 Widget Extension，再用 `App` Scheme 编译带嵌入 Widget 的 App。
8. 检查两个 `.app`/`.appex` 的 `Info.plist`、Bundle ID（`com.classup.app` / `com.classup.app.widget`）、版本号一致性、WidgetKit 扩展点、`Payload/.../PlugIns/ClassUpWidget.appex/` 以及 App Groups Entitlements。
9. 用 `ditto` 打包为 `ClassUp-ios-unsigned.ipa`，解压后再次检查 `Payload/App.app/PlugIns/ClassUpWidget.appex/`，计算 SHA-256。
10. 上传 IPA Artifact `classup-ios-unsigned-ipa` 和构建日志 Artifact `classup-ios-unsigned-ipa-logs`，并写入运行摘要。

当前 workflow **没有** push 触发，避免无关提交消耗 macOS 构建时间。它也没有自动签名或签名证书依赖。所有构建步骤都有独立名称，失败时可从 Actions 步骤和日志 Artifact 判断是 npm、Capacitor、Xcode/Widget 编译、IPA 打包还是校验阶段。

> App Groups 在仓库的 Entitlements 源文件中保留并由 workflow 检查。需要强调：**未签名 IPA 不会获得已签名的 entitlement**。最终能否使用 App Group、Widget 能否读取课表，取决于后续签名/侧载工具提供的 Provisioning Profile 是否包含同一 Team 下 App 与 Widget 的 App Groups 能力。

### 7. 未签名 IPA 与可安装 IPA

- `dist/ios/ClassUp-ios-unsigned.ipa` 是未签名的构建产物，**不能直接安装**到 iOS 设备。
- iOS 安装要求有效代码签名。未签名包只是后续签名流程的输入。
- 不要伪造签名，也不要为了绕过检查而删除或伪造 App Groups / Entitlements。
- 如果 Widget Extension 没有正确签名、或签名后的 provisioning 不支持 App Groups，主 App 可能安装成功但小组件无法读取共享课表数据。

### 8. SideStore / 个人签名后续步骤

本仓库未验证 SideStore 安装流程，也未内置签名。一般流程是：在 Windows 或 Mac 上准备 SideStore/AltStore（或其他签名工具）和 Apple 账号/证书，导入未签名 IPA，使用工具签名并安装；首次安装后按工具提示信任开发者描述文件，并在签名失效前刷新。免费 Apple ID 个人签名的有效期、续签方式和数量限制以 Apple 与 SideStore 当前规则为准。

关键限制：

- 主 App 与 `ClassUpWidget.appex` 必须由同一兼容的签名身份/Provisioning Profile 签名；Widget 的 App Group 能力也必须被该 Profile 支持。
- 免费个人团队通常不支持 App Groups 等 capability；若 SideStore/签名工具剥离或无法配置 App Groups，Widget 将无法读取主 App 写入的共享课表。这不是 IPA 构建脚本能在 Windows 端修复的问题。
- 需要完整 App Groups/Widget 能力时，通常需要能提供对应 Entitlements 的付费开发者账号或合适的 provisioning；具体以 Apple Developer 与签名工具文档为准。
- 本仓库当前没有对这些签名、安装、续签步骤做端到端验证；不要把“能够下载 IPA”等同于“已经可以直接安装”。

### 9. 常见问题

| 现象 | 处理 |
|---|---|
| `build-ios.ps1` 在 PowerShell 5.1 下拒绝运行 | 使用 `pwsh` 而不是 `powershell`；重新打开安装后的 PowerShell 7 终端 |
| `找不到 GitHub CLI` / `尚未登录` | 安装 `GitHub.cli`，执行 `gh auth login`，再执行 `gh auth status` |
| `TLS handshake timeout` | 检查网络、VPN 和代理；设置 `HTTPS_PROXY`/`HTTP_PROXY` 后重试；用 `gh api rate_limit` 验证连通性 |
| 默认分支找不到 workflow | 把包含 `workflow_dispatch` 的 `.github/workflows/build-ios-ipa.yml` 合并到仓库默认分支 `main`；脚本不会自动提交或合并 |
| 当前目录不是 Git 仓库 | 用 `git clone` 获取仓库，不要在解压的源码目录中运行 |
| 工作区有未提交修改 / 分支有未推送提交 | 自行 `git status`、提交并 `git push`，或自行 stash；脚本不会代为处理 |
| 本地落后或与远程分叉 | 自行同步/处理分叉后重试；脚本不会自动 pull、merge 或 reset |
| Actions 构建失败 | 运行 `.\build-ios.ps1 -Status`，或按提示执行 `gh run view <run-id> --log-failed` |
| Artifact 不存在或已过期 | 重新运行 `.\build-ios.ps1 -Release`；旧 Artifact 受 GitHub Actions 保留期限限制 |
| 下载后提示 IPA 结构错误 | 不要只生成缺少 Widget 的主 App IPA；查看 workflow 的 Widget/IPA 校验步骤和构建日志 |
| 等待超时 | 脚本只停止本地等待，远程任务可能仍在运行；用 `-Status` 或给出的 Actions URL 查看 |

### 10. 本地测试

```powershell
python -m pip install -r tests/requirements.txt
pwsh -NoProfile -File .\tests\Test-BuildIos.ps1
```

测试使用真实临时 Git 仓库、合成的 IPA ZIP 和 `tests/fake-gh.ps1`（不访问 GitHub），覆盖 PowerShell 语法/参数、YAML（PyYAML）、共享 Scheme/Widget/App Groups、Git 干净/未提交/未推送/落后/分叉/缺少远程分支、gh 登录/workflow/dispatch/status/download，以及模拟的完整构建流程。**这些测试不是 macOS 编译测试**；真正的 Xcode 编译、Widget 嵌入和 IPA 产物仍需 GitHub Actions 验证。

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
- 暂未实现：稍后提醒（snooze）、自定义铃声、重复提醒例外（跳过某次/节假日）、iOS 自动签名与 App Store/TestFlight 发布、iOS 真机安装验收；**通知震动已提供全局开关**（更新摘要/课程胶囊/悬浮提醒；关闭后全部不震动）；**创意工坊已提供 6 套整体风格、2 个内置桌面图标、3 套 Apple 胶囊样式**（系统胶囊与厂商样式不可自定义；桌面图标**不允许上传**；仍不支持用户自定义图片/小纸片人，方案 §4.13 仅可行性）；`OverlayService` 未拆分通知/胶囊/卡片模块（技术债）；高精度刷新开启后设置中无关闭开关（如需回退低功耗可在系统设置撤销「闹钟和提醒」）；摘要通知受后台闹钟/GitHub/Doze 影响可能延迟，同版本只提醒一次，关通知权限后仅 App 内弹窗；GitHub 未认证 60 次/小时，已限频并 403/429 退避/Atom 兜底，仍限流时提示稍后再试，不影响 APK/蓝奏云；学习通考试解析未真实账号验证。
- 诊断日志覆盖学习通同步/解析、更新检查与**部分**实时胶囊（HUD）/提醒异常，未覆盖所有原生崩溃；不自动上传；胶囊诊断仅最近 5 次且仅本机，不代表系统胶囊真实呈现。

## 文档索引与归档

| 文档 | 内容 |
|---|---|
| [README.md](README.md) | 概览/功能/操作/构建/隐私/限制/更新记录 |
| [docs/RELEASE-1.5.2.md](docs/RELEASE-1.5.2.md) | **当前版本**发布指南：小组件教室背景水印/vivo 小组件修复/开机自启动/提醒精度/验收/构建签名/Release 草稿 |
| [docs/JAVA-AUDIT.md](docs/JAVA-AUDIT.md) | 原生职责/线程/权限安全/取舍/审计清单 |
| [docs/CUSTOM-CAPSULE-REDESIGN.md](docs/CUSTOM-CAPSULE-REDESIGN.md) | 自定义悬浮胶囊样式改造方案（**仅方案未实现**；单窗双态「ClassUp 胶囊」、48dp 收起/304dp 展开、NOTICE 互斥、长文本滚动、主题/无障碍、实现映射/分阶段/验收；待后续任务） |
| 归档：[1.5.1](docs/RELEASE-1.5.1.md) · [1.5.0](docs/RELEASE-1.5.0.md) · [1.4.2](docs/RELEASE-1.4.2.md) · [1.4.1](docs/RELEASE-1.4.1.md) · [1.4.0](docs/RELEASE-1.4.0.md) · [1.3.0](docs/RELEASE-1.3.0.md) · [1.2.0](docs/RELEASE-1.2.0.md) · [1.1.1](docs/RELEASE-1.1.1.md) · [1.1](docs/RELEASE-1.1.md) | 历史发布指南（保留当时事实） |

> 历史文档保留当时事实与旧称呼（「外观」「关于」、旧 JDK 路径、已被取代的行为），仅加归档横幅与少量勘误说明；以 1.5.2 为准；当前版本发布指南为 `RELEASE-1.5.2.md`，方案文档仍为后续扩展。
>
> 历史归档校正：仓库当前没有 `v1.4.1` tag（是否已发布以 GitHub 为准，发布前确认）；v1.2.0 tag 的 `package.json` 仍 1.1.1（发布包由工作树构建）、v1.0.0 tag 与发布包版本/权限不一致；1.1.2/1.2.1/1.3.1 回滚版号未发布（versionCode 4/5/6 实际由 1.2.0/1.3.0/1.4.0 使用）。以上依据各历史指南、tag 与发布包核对；本机审计明细不进仓库。

## 更新记录

### v1.5.2（versionCode 12）
- **小组件教室背景水印**：移除每行末尾的教室文本；教室号放在进度条下方的矩形区域居中显示，灰色 + Cascadia Mono 等宽字体，`autoSize` 自动用最大字号填充；空课/教室待定/跨日时隐藏。课程行仅保留状态与时间，课程名获得更多宽度。
- **小组件/今日面板切明日**：今天课程全部结束后立即显示明天的课（日期、周次、明日剩余、课程/教室水印）；跨到明天后自动接管今日；今日面板也接上明天第一节课；桌面组件在明天课程边界继续刷新。
- **设置与菜单**：跳转周次按钮推到今日面板最右侧；删除「诊断反馈」入口（菜单与设置页）；意见反馈新增 1–5 星评分并随报告带出；设置「应用与更新」置顶。
- 版本 1.5.2/12；`GUIDE_VERSION` 仍为 1.5.0（不强制重看）；iOS `MARKETING_VERSION` 同步 1.5.2；最终构建 21:16:02（调试）/21:16:24（未签名），assets `index-DQH-ZPJy.js` / `index-DK7zEjbO.css`；测试：WidgetRecompute 纯 Java 519 通过、JS widget 197 通过、v151-changelog-unit 6/6、v151-new 10/11（旧创意工坊文案断言）；模拟器 UIAutomator 验证进度条下方的 CC101 自适应灰色等宽水印、今天结束切明日；真机验证菜单/设置/周次右对齐/星级评分与今日面板切明日。

### v1.5.1（versionCode 11）
- **课表文字滚动默认关闭**：课表文字静止、课名最多两行；可在 设置 → 动效 手动开启滚动；升级时首次加载会把旧设置中的 courseText 迁移为关闭。
- **vivo 小组件兼容**：一键添加先即时反馈、不阻塞同步；请求带预览图；vivo/iQOO 回桌面并给出手动路径。
- 版本 1.5.1/11；`GUIDE_VERSION` 仍为 1.5.0（不强制重看）；最终构建 09:14:37（调试）/09:14:46（未签名），assets `index-BRfzGj37.js` / `index-_SMF6jEl.css`；测试：v151-new 10/11（1 项并发创意工坊文案旧断言）、v151-changelog-unit 6/6、final-android 9 通过/1 跳过、final-features-browser 12/12、widget-fallback 5/5、reminder-precision 6/6、hud-exact-hint 2/2、autostart-ui 6/6、vib-lifecycle 3/3。

### v1.5.0（versionCode 10）
- **本版增补**：设置「动效」可收起/9 项默认开启；新版本弹窗「忽略此版本」；课程按实际日期置灰；每日课程切换去跳变；分享按钮 2×2 自适应；关闭双指缩放；一加流体云权限提示。
- **耗电行为控制**：权限设置入口、不可用提示、诊断标签与状态统一为「耗电行为控制」（不再显示旧称「电池优化」）；底层仍读取 Android 电池优化白名单状态。
- **学习通仅作业**：移除考试检测/考试页签/考试标签/考试提示/考试接口请求；旧缓存考试任务和考试 warning 不再显示；`fetchTasks` 忽略旧 `includeExams` 参数，返回空 exams 兼容。
- **胶囊样式命名**：创意工坊「胶囊样式」标题与说明移除旧称呼；三套改名黑色/浅色/主题色胶囊。自定义胶囊固定为圆角长条药丸（22dp/28dp），XML 兜底也改为药丸并在 addView 前按用户样式绘制，不会先出现旧方形圆角。
- **更新内容来源**：新增 `src/changelog.ts`；「发现新版本」弹窗优先显示同版本本地内容，GitHub 正文作兜底；新增 设置 → 应用与更新 →「本版更新内容」；`resolveUpdateNotes` 单测 6/6。
- 版本 1.5.0/10、`GUIDE_VERSION` 仍为 1.5.0（不强制重看，指导文字同步）；最终构建 08:57:57（调试）/08:58:24（未签名），assets `index-BBehTLoL.js` / `index-CaBCE3km.css`；测试：v151-new 10/11（唯一失败为并发改动后的创意工坊文案断言，未回滚他人改动并保持原样）、v151-changelog-unit 6/6、v150-workshop 22/22、v143 69/69、v144-realtime 57/57、v144-regression 46/46、v146 14/14、reminder-precision 6/6、hud-exact-hint 2/2、autostart-ui 6/6（模拟器重启验证：开启时启动服务、关闭时不启动服务）、widget-fallback 5/5（同步卡死不阻塞/不支持桌面给出指引/原生请求结构与预览）、final-android 9 通过/1 跳过（置灰用例因当前无已结束课程跳过）、vib-lifecycle 3/3、final-features-browser 12/12（含课表文字不动/两行与贡献者）、update-ignore 5/5。真机 OnePlus PLR110 本轮在线但为避免打断用户使用未安装；1.5.0 验收以模拟器为主。详见 RELEASE-1.5.0。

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

各版本发布指南：[RELEASE-1.5.2](docs/RELEASE-1.5.2.md)、[RELEASE-1.5.1](docs/RELEASE-1.5.1.md)、[RELEASE-1.5.0](docs/RELEASE-1.5.0.md)、[1.4.2](docs/RELEASE-1.4.2.md)、[1.4.1](docs/RELEASE-1.4.1.md)、[1.4.0](docs/RELEASE-1.4.0.md)、[1.3.0](docs/RELEASE-1.3.0.md)、[1.2.0](docs/RELEASE-1.2.0.md)、[1.1.1](docs/RELEASE-1.1.1.md)、[1.1](docs/RELEASE-1.1.md)。

## 贡献者

感谢以下重要贡献者（排名不分先后）：[Tookiiiii](https://github.com/Tookiiiii)、[LHM1024](https://github.com/LHM1024)、[ruosha](https://github.com/ruosha)、[HanafudaStore](https://github.com/HanafudaStore)。
