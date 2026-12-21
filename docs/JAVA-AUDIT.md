# Android 原生代码审计说明

配合 `android/app/src/main/java/com/classup/app/` 源码注释，说明职责、线程/安全边界与取舍；功能或安全边界变化时同步更新。当前基线：1.5.1（minSdk 26 / targetSdk 37 / compileSdk 37；AGP 9.5.3 / Gradle 9.9.4）。当前发布/验证权威见 [RELEASE-1.5.1.md](RELEASE-1.5.1.md)；HUD=实时胶囊/悬浮提醒。沿革：1.3 Widget*/Chaoxing*；1.4 Overlay*/UpdateNotify*/MainActivity 扩展；1.4.2 统一投递、诊断与第二版 UI 改版（高精度/实时引导、去自定义建议、课程滚动——前端为主，原生仅 `OverlayService` 去停止动作）；1.5.0 WorkshopPlugin/NotificationVibration/Apple 药丸胶囊；1.5.0 学习通仅作业、胶囊兜底去旧圆角；1.1.1 OpenExternalPlugin。`docs/CUSTOM-CAPSULE-REDESIGN.md` **仅方案未实现**，不参与构建。

## 文件职责

| 文件 | 职责 |
|---|---|
| `MainActivity.java` | BridgeActivity 入口；`super.onCreate()` 前注册 10 个自定义插件（含 `ClipboardPlugin`、`WorkshopPlugin`）；启动时 `WorkshopPlugin.ensureLauncherIcon` 对账桌面图标 alias |
| `JwxtImportPlugin.java` / `ios/App/App/JwxtImportPlugin.swift` | Android/iOS 教务 SSO 登录、RSA 加密密码、拉取课表 JSON |
| `ScheduleWidgetPlugin.java` | 前端写小组件摘要/进度、触发刷新、`requestPinAppWidget` |
| `ScheduleWidgetProvider.java` | AppWidgetProvider：RemoteViews 渲染 4×2 小组件，每次刷新按当前时间重算 |
| `WidgetRecompute.java` | 纯 Java 小组件时间/状态/进度重算与排程规划（可 JVM 单测） |
| `WidgetRefreshScheduler.java` | AlarmManager 低功耗/精确调度、状态查询、精确闹钟设置页跳转 |
| `WidgetRefreshReceiver.java` | 刷新 action + 开机/时间/日期/时区/覆盖安装/精确闹钟权限变化接收器 |
| `ShareTimetablePlugin.java` | 系统分享纯文本分享码；分享二维码 PNG（FileProvider） |
| `QrScanPlugin.java` | zxing-android-embedded 相机扫二维码，返回文本/取消/权限错误 |
| `ChaoxingPlugin.java` | 学习通只读同步：登录态、课程/作业抓取、打开任务页；**1.5.0 起 `fetchTasks` 忽略 `includeExams`，固定 `includeExams=false`，不再请求课程内/全校考试接口，不再产生考试 warning；结果保留空 `exams` 字段兼容**；考试解析辅助函数保留为未调用历史代码 |
| `ChaoxingLoginActivity.java` / `ChaoxingTaskActivity.java` | 内置 WebView 学习通登录页 / 带登录态任务原页 |
| `ChaoxingSession.java` / `ChaoxingParser.java` | 学习通会话/Cookie 存储、课程/作业 HTML 解析（考试解析辅助函数保留但未调用）；1.5.0 `looksLikeEmptyList` 扩展空态、新增 `looksLikeExamListPage`（1.5.0 未再调用） |
| `OverlayPlugin.java` | 实时胶囊/悬浮开关、模式、授权跳转、课表同步、状态查询；1.5.0 新增 `setNotificationVibrationEnabled`/`setIslandStyle`/`setAccent`；`getStatus` 返回 `notificationVibrationEnabled`/`islandStyle`/`accent`；胶囊诊断仅保留胶囊相关状态 |
| `OverlayService.java` | 前台服务：系统实时胶囊与自定义悬浮/课前卡片；1.5.0 自定义胶囊按三样式动态绘制；**1.5.0 兜底 drawable 改为 22dp 黑色药丸，`inflateIsland` 在 addView 前 `applyIslandStyle`，杜绝首帧旧方形圆角；常驻通知频道名改为「悬浮提醒与胶囊」**；HUD 通知/卡片/临时胶囊按全局通知震动开关补 300ms 原生震动（按状态签名避免每分钟倒计时重复震） |
| `OverlayScheduler.java` | 时间模型、AlarmManager、模式/权限判定、OEM 归一与 `suggestCustomCapsule`、电池优化只读/设置跳转、`SystemReceiver`；1.5.0 增 `island_style`（classic/light/accent）与 `accent` 偏好、`notificationVibrationEnabled` 状态；课前 30 分钟提醒优先 `setExactAndAllowWhileIdle`，未允许精确闹钟时降级非精确；`auto_start_enabled` 控制开机/覆盖安装后是否主动拉起后台服务（默认 true） |
| `UpdateNotifyPlugin.java` | 新版本后台检查的配置/状态/立即检查/通知设置桥 |
| `UpdateNotifyScheduler.java` | GitHub Release 检查、摘要、通知、AlarmManager 排程、状态存储；1.5.0 API 403/429 时改用固定 Releases Atom 订阅兜底（无 APK 直链），更新渠道 `classup-updates-v2`（无振动渠道+原生震动），仍按 `Retry-After`/`X-RateLimit-Reset` 退避 |
| `UpdateNotifyReceiver.java` | 后台检查广播/开机/改时间/覆盖安装接收器 |
| `OpenExternalPlugin.java` | 系统浏览器打开 GitHub Release/APK 下载页、蓝奏云页、邮件/Issue |
| `ClipboardPlugin.java` | 原生 `Clipboard.copy({text})` 写入系统剪贴板（只写不读，纯文本）；用于蓝奏云提取码、分享/诊断复制，解决 ColorOS WebView 拒绝 `navigator.clipboard`/`execCommand` |
| `NotificationVibration.java`（新） | 全局通知震动偏好（`classup_notifications.vibration_enabled`）+ 300ms 原生震动 helper（API 33+ `USAGE_NOTIFICATION`，低版本回退） |
| `WorkshopPlugin.java`（新） | 创意工坊桌面图标：`getStatus`/`setLauncherIcon`，通过 `MainActivityIconDefault`/`MainActivityIconWorkshop` activity-alias 切换并持久化 `classup_workshop.launcher_icon`；启动 `ensureLauncherIcon` 对账；图标只内置两款，拒绝其他值 |
| `android/app/build.gradle` / `.vscode/*` | `exportVscodeJavaLibs` 任务（`-SyncVscode`/`sync-vscode.bat`）导出依赖到 `android/.vscode-libs/`；`.vscode/{settings,extensions,tasks}.json` 配 redhat.java、Vue.volar 与 Sync 任务 |

### iOS 教务导入

`JwxtImportPlugin.swift` 保持 Android 插件的 `importTimetable({ username, password }) -> { data }` 契约，由 `ClassUpBridgeViewController` 注册。请求使用仅存于内存的 ephemeral `URLSession`，只允许学校统一认证与教务域名跳转；密码通过学校运行时提供的 RSA 公钥以 PKCS#1 v1.5 加密，未写入持久化存储或日志。iOS 原生编译及学校账号端到端流程尚未在本开发环境验收，发布前需在 Xcode 和真实设备上验证。

> 1.4.2 第二版 UI 改版的前端文件：`src/PrecisionPrompt.vue`、`RealtimePrompt.vue`、`ScrollingText.vue`、`marquee.ts`、`clipboard.ts`、`HudPrompt.vue`、`guide.ts`、`CapsuleDiagnostics.vue`、`App.vue`、`DiagnosticsPanel.vue`、`diagnostics.ts`；原生：`OverlayService` 移除常驻通知「停止实时胶囊/停止悬浮」动作（`stopPendingIntent` 不再挂到通知）；`OverlayScheduler`/`OverlayPlugin` 暴露开关；新增 `ClipboardPlugin`。`docs/CUSTOM-CAPSULE-REDESIGN.md`（406 行/约 67.5KB）仅方案未实现，不参与构建。

### 1.5.0 原生变更摘要

- 学习通：`fetchTasks` 固定忽略 `includeExams`，同步流程不再请求考试接口、不再产生考试 warning；低层 parser 考试函数未调用。
- 胶囊/界面：`OverlayService` 兜底背景改 22dp 黑药丸，addView 前应用用户样式；常驻渠道名去旧称呼。
- 更新内容：前端 `src/changelog.ts` 为提示内容单一来源；原生无改动。

### 1.5.0 原生变更摘要

- 创意工坊：`WorkshopPlugin` + `activity-alias` 图标切换；`OverlayScheduler.islandStyle/accent` + `OverlayService.applyIslandStyle`（Apple 黑/浅/主题色药丸）；主题色由前端 `setAccent` 同步。
- 全局通知震动：`NotificationVibration` 统一读取/写入与 300ms 震动；课程胶囊/更新摘要/临时胶囊/课前卡片走原生震动。
- 反馈修复：`ChaoxingParser.looksLikeEmptyList` 扩展 + `looksLikeExamListPage`；`UpdateNotifyScheduler` Atom 兜底 + `classup-updates-v2`。
- 权限：新增 `VIBRATE`（1.4.2 末轮已加，1.5.0 继续使用）；不新增运行时权限。

## 线程模型

- **Capacitor 插件方法**由桥接层在后台线程调用，不假定主线程、不直接做耗时网络 I/O。
- `JwxtImportPlugin.importTimetable`：一次性后台线程执行 6 步 HTTP，结束 `resolve/reject`；非线程池、不可取消。
- `OpenExternalPlugin.openUrl`/`ShareTimetablePlugin.shareText`：`runOnUiThread` 启动 Activity 后主线程回调；Activity 为空/销毁时拒绝。
- `ShareTimetablePlugin.shareImage`：桥接线程校验/解码 PNG 并写 app cache，主线程启动 `ACTION_SEND` Chooser；FileProvider 仅授权当前文件，临时文件替换并清理旧文件。
- `QrScanPlugin.scan`：zxing Intent → 主线程 `startActivityForResult` → `@ActivityCallback`；`AtomicBoolean` 防并发；拒绝/取消/无 Activity 均有明确返回，不把取消当异常。
- `ScheduleWidgetPlugin`：SharedPreferences/AppWidgetManager/AlarmManager 线程安全、不操作 View；`setWidgetPrecision` 立即按新精度重排。
- `ScheduleWidgetProvider`/`WidgetRefreshScheduler`：读 payload、按当前本地时间重算、`updateAppWidget`、排下一闹钟；无网络/重磁盘。
- `ChaoxingPlugin.fetchTasks`：后台线程串行抓取，限课程数与频率；登录/打开任务用独立 Activity WebView，主线程只启动与收结果；Cookie 由 `CookieManager` 管理，密码不落盘/日志；`ChaoxingParser` 纯解析可离线单测。
- `OverlayPlugin`：只做偏好/启停服务/读状态/同步/测试/打开设置页，不操作 View。`OverlayService` 的 WindowManager、Handler tick、卡片超时、临时通知 15 秒取消在主线程，静态标志 `volatile`。`OverlayScheduler` 纯时间模型可 JVM 单测；系统胶囊模式不需悬浮窗，自定义/课前提醒需 `SYSTEM_ALERT_WINDOW`，`canRun()` 按模式判定。1.4.2 `getCapsuleDiagnostics` 只读 `Build`/`NotificationManager`/`Settings`/`PowerManager`/SharedPreferences，不联网；`openBatteryOptimizationSettings`/`openExactAlarmSettings` 用 `startActivity(FLAG_ACTIVITY_NEW_TASK)` 打开系统页，失败回退应用详情。**首次引导（高精度/实时更新「去设置开启」+设置滚动/灰色闪动）与课程滚动均为前端**，不新增原生线程；原生设置页跳转（`openExactAlarmSettings`/实时更新设置页）不变；`stopPendingIntent` 不再挂在常驻通知上（1.4.2 去停止动作）。
- `UpdateNotifyPlugin.checkNow` 与 `UpdateNotifyReceiver` 在后台线程做 GitHub HTTP（Receiver `goAsync()`+线程，约 10 秒广播窗口内完成），失败只写状态不崩；`UpdateNotifyScheduler` 解析/摘要/版本比较为纯函数。

## 权限与安全边界

- **Manifest 权限**：`INTERNET`、`CAMERA`（扫码）、`RECEIVE_BOOT_COMPLETED`（小组件/HUD/更新/提醒重排）、`SCHEDULE_EXACT_ALARM`（高精度小组件与提醒；未授权降级非精确）、`POST_NOTIFICATIONS`（普通提醒/胶囊/更新）、`POST_PROMOTED_NOTIFICATIONS`（系统实时胶囊/实时更新）、`SYSTEM_ALERT_WINDOW`（自定义悬浮/课前悬浮/降级卡片）、`FOREGROUND_SERVICE`/`FOREGROUND_SERVICE_SPECIAL_USE`（胶囊/悬浮前台服务）、`VIBRATE`（提醒到点原生震动，普通权限自动授予）；合并清单另含库自带 `WAKE_LOCK`、`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`；1.4.2 未新增权限，不申请 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；无存储/位置/安装包/无障碍/通知监听等。
- `OpenExternalPlugin` 只打开 http/https/mailto；JS 白名单仅 GitHub 页面与固定蓝奏云备用地址，防 Release 数据被篡改诱导打开任意 URL；打开系统浏览器无需 `<queries>`。`ClipboardPlugin` 只接受 `text` 字符串并调用 `ClipboardManager.setPrimaryClip(ClipData.newPlainText)`，不读取剪贴板、不申请权限、不联网。
- `ShareTimetablePlugin` 文本只发 `text/plain`；图片只分享二维码 PNG 的 cache URI（`FileProvider`+临时 `FLAG_GRANT_READ_URI_PERMISSION`），不分享其他文件，清理旧 cache。
- `QrScanPlugin` 只请求 `QR_CODE`，结果由 JS `parseShareInput` 严格校验；不保存图片/其他相机内容；拒绝相机给中文错误，不绕过授权；复用 zxing `CaptureActivity`（横屏 Camera1，已知限制）。
- `ChaoxingPlugin` 不收集账号密码：内置 WebView 手动登录，仅从 `CookieManager` 取 `.chaoxing.com` 会话；Cookie 存 app-private 加密/私有存储、不写日志；只读抓取本人课程/作业/考试，不提供刷课/刷题/自动答题/提交/考试解锁；限课程数与频率，异常中文提示并按课程 warnings 隔离。
- `OverlayService` 只读本机 SharedPreferences 的今日课程、提醒开关/事件，不联网。系统胶囊：`HUD1` 通知在系统胶囊模式走 `classup_live`（DEFAULT、静默），`ProgressStyle`+短关键文案+`setRequestPromotedOngoing(true)`（Android 16+ 反射，失败退化普通常驻通知），自定义/常规路径走 `classup_hud`；自定义悬浮用 `TYPE_APPLICATION_OVERLAY`+`FLAG_NOT_FOCUSABLE`，窗口贴合内容避免遮挡点击；`exported="false"` 的 Receiver 只收受保护广播/显式 PendingIntent；两开关都关或所需权限缺失即 `stopSelf` 并取消闹钟。**常驻通知不再带「停止实时胶囊/停止悬浮」动作**（1.4.2 UI 改版后由设置开关关闭）；临时提醒胶囊 `HUD3`（`0x48554433`/`1213547571`；不复用 `HUD1` `0x48554431`/`1213547569` 与 FGS 通知）走 `classup_live`、`setOngoing(true)`、`setAutoCancel(true)`、`setRequestPromotedOngoing(true)`、`shortCriticalText`（反射 `setShortCriticalText`；优先「胶囊测试」，否则标题前 7 字），约 15 秒自动取消；点击 `ACTION_TRANSIENT_OPEN` 取消并开显式 `MainActivity`，「知道了」`ACTION_TRANSIENT_DISMISS` 仅取消，均由 `CapsuleTestReceiver` 显式 PendingIntent 处理。
- `UpdateNotify*` 只访问 `https://api.github.com/repos/051nt-team/ClassUp/releases/latest`，UA、**超时 10s（后台广播路径 3.5s）**；不发送本机数据；摘要来自公开 Release 并去 Markdown；Receiver `exported="false"`；同一版本只通知一次；失败不弹通知；不引入 FCM/后端；通知渠道 `classup-updates`；`openNotificationSettings` 的 `reason` 可含 `not_allowed`。
- 诊断日志（`src/diagnostics.ts`）纯前端 localStorage，写入与报告双重脱敏（Cookie/密码/token/query/长数字/邮箱），不记录任务正文/课表；仅用户点邮件/Issue/复制才离开设备；邮件收件人与 GitHub 仓库固定；`external.ts` 只允许 `http(s)://` 与 `mailto:`，拒绝 `javascript:`/`file:`/`intent:`。
- `JwxtImportPlugin`：账号密码仅在单次调用内存/后台线程，不写文件/SharedPreferences/日志；`capacitor.config.ts` `loggingBehavior: 'none'` 防插件参数进 logcat；HTTPS 用系统默认 TLS。
- `ScheduleWidgetProvider`/Scheduler 只读写本 App 私有 SharedPreferences；布局无 WebView；点击只开显式 `MainActivity`；高精度偏好（首次启动询问或设置一键开启，缺精确闹钟自动降级）与排程状态单独存 `classup_widget_refresh`，不随课表清除丢失。
- **1.4.2 第二版 UI 改版（前端为主）**：首次询问标记 `classup.widget.precisionPrompted`/`classup.liveUpdate.prompted` 仅本机 localStorage；高精度/实时引导（设置滚动、`.guide-target` 灰色脉冲、`guide-tip-precision`「高精度刷新」/`guide-tip-liveupdate`「实时更新」，不自动跳系统设置）与课程滚动（`ScrollingText.vue`/`marquee.ts`：仅溢出、`cycle` **双副本、每轮开头停 25% 周期（`pause=scroll/3`）→ 缓慢滚到第二份对齐起点 → 再停**，周课表 14px/s、每日/今日 16px/s；旧 30–32px/s 无缝 loop 已替换；aria/title、reduced-motion 静态、点击不挡）均为前端；提醒震动开关与蓝奏云一键下载（原生 `Clipboard`）为前后端协作；增普通权限 `VIBRATE`（无运行时弹窗），其余无新权限。**UI 不再建议/推荐自定义悬浮**，`suggestCustomCapsule` 保留仅作原生自动 OEM 卡片兜底；`docs/CUSTOM-CAPSULE-REDESIGN.md` 仅方案未实现（不参与构建）；自定义悬浮样式/小纸片人当前不支持 App 内自定义（方案 §4.13 仅列可行性）。
- 自定义插件均 `@CapacitorPlugin`、方法 `@PluginMethod`；`proguard-rules.pro` 为 `-keep class com.classup.app.** { *; }`，并保留 `@PluginMethod`/`@ActivityCallback`；release 混淆后可用 `android/app/build/outputs/mapping/release/mapping.txt` 抽查。

## 已知取舍与可改进项

1. **教务导入手写 HTTP/Cookie/HTML**：不引入 OkHttp/Jsoup/WebView，代码量/审计面小；代价是正则脆弱、Cookie 仅按 host 保存（忽略 Domain/Path/Expires/Secure）。学校改版优先更新 `selectedOption` 正则或加日期兜底；多学校应重构适配器并用成熟 HTTP/HTML 库。未做证书固定；校园网自签/更强 MITM 防护需另评估。
2. **教务导入新建 Thread**：简单直接但不可取消；如需取消/超时重试改 Bridge Executor+Future；网络超时已设 20 秒。
3. **小组件原生重算**：1.3 起前端写当天原始起止分钟与日期，原生按当前时间重算；默认 AlarmManager 非精确（课程边界+00:01+6h 兜底），**未引入 WorkManager**；Doze/OEM 可能延迟几分钟；高精度用 `setExactAndAllowWhileIdle`+每分钟 tick，需 `SCHEDULE_EXACT_ALARM`，缺失自动降级；跨日未开 App 时 payload 仅当天课程，提示「打开 App 更新今日课程」（后续可带次日/整周）；force-stop 后系统清闹钟，需重开 App。
4. **小组件按 widgetId 重复读/解析**：通常只加一个 4×2，成本低；多实例可在 `onUpdate/refreshAll` 合并读取。
5. **PendingIntent requestCode 固定 0**：所有小组件点击都开同一 `MainActivity`、无 extras，共享安全省对象；未来按 widgetId 跳页需分配 requestCode 并保持 `FLAG_IMMUTABLE`。
6. **`requestPinAppWidget`**：Android 8.0+ 唯一官方一键添加 API，依赖 launcher；不支持/OEM 异常返回 `supported/requested=false`，前端降级手动添加，不抛未捕获异常；未传 successCallback（数据已预写、添加后 launcher 触发 onUpdate）。
7. **外部链接**：自建 `ACTION_VIEW` 比 `window.open` 稳定且不加 `@capacitor/browser`；无 Chrome Custom Tabs 沉浸体验；只开链接不下载/安装 APK，无需 DownloadManager/REQUEST_INSTALL_PACKAGES。
8. **分享面板完成语义**：chooser 启动即 resolve；Android 不保证得知真正发送成功，属平台限制。
9. **二维码图片分享**：`shareImage` 用 FileProvider（`${applicationId}.fileprovider`+`file_paths.xml` cache-path）；PNG 校验签名/尺寸/大小；临时文件替换并清理旧分享文件；只授权单个 content URI；不持久化，失败回调明确错误码。
10. **学习通抓取可行性与风险**：内置 WebView 手动登录（兼容验证码/扫码/SSO），不模拟密码登录、不绕风控；HTTP 抓公开网页/移动端接口，非官方可能改版失效，无法在当前环境用真实账号全量验证；Cookie 按敏感凭证保护；考试等不确定页面最佳努力+warnings 不崩；只读不提交；适配器接口预留，1.3 仅学习通。
11. **原生扫码/相机**：zxing 自带 CaptureActivity 最小集成；代价横屏 Camera1、个别新设备不兼容，必要时改 CameraX/ML Kit；权限被拒/相机故障可能表现为取消/错误，前端保留手动粘贴。
12. **实时胶囊/悬浮提醒**：默认 Android 16+ Live Updates（`ProgressStyle`+`setRequestPromotedOngoing`+短关键文案+`classup_live` DEFAULT 渠道），系统/厂商决定是否显示为状态栏/锁屏胶囊（流体云/超级岛/原子岛）；系统胶囊不需悬浮窗，但需通知权限与用户允许「实时更新」；不支持机型可切自定义（需 `SYSTEM_ALERT_WINDOW`），受 OEM 省电/悬浮限制，锁屏/系统设置界面不显示；厂商专用 SDK/白名单（如 OnePlus 流体云）未接入。1.4.2 增 OEM 归一与 `suggestCustomCapsule`：**仅保留作原生自动 OEM 卡片兜底**（OEM 风险且已授悬浮窗时走卡片兜底）；**UI 不再建议/推荐自定义悬浮**（HudPrompt 系统胶囊主按钮、自定义中性；设置/诊断/使用指导无建议/切换入口）。纯时间模型便于审计/单测；未引入 WorkManager。
13. **新版本摘要通知**：AlarmManager+`goAsync()` Receiver+`HttpURLConnection`，零新依赖/无后端；代价 Doze 延迟、force-stop 清闹钟、广播约 10 秒窗口（**超时 10s，广播路径 3.5s**）；点通知回 App 后 JS 读原生 `lastResultVersion` 并结合本地 24 小时缓存决定是否强制拉完整说明；摘要来自 Release body，空则显示版本号。限流：原生 `runCheck` 最小间隔 5 分钟；403/429 按 `Retry-After`/`X-RateLimit-Reset` 写 `backoffUntil`（1 分钟–6 小时），排程与 `runCheck` 遵守；`buildStatus` 暴露 `rateLimitedUntil`（供前端与 JS 缓存取较晚值）。前端手动 5 分钟冷却以 `lastCheckedAt` 为基础（跨重启），并与原生 `lastCheckAt` 取最近一次：任一链路 5 分钟内成功检查过只提示剩余秒数、不发起请求；自动失败只写 `lastAttemptAt` 做 24 小时节流不占手动冷却；自动 24 小时且原生 24 小时内检查过不重复请求。启动弹层按 **开屏→首次指导→HUD 首次询问→高精度首次询问→实时更新首次询问→更新弹窗** 串行（`hudPromptCheckPending`+待弹 flush；诊断/反馈/设置/胶囊诊断打开期间待弹更新挂起、关闭后续跑；HUD 询问未结束前发现的新版本只标记待弹、不叠加显示）；高精度/实时首次询问为前端（「去设置开启」→设置滚动/灰色闪动，不自动跳系统设置；设置内点按钮才跳并保存/授权标签）；以上避免重复请求未认证 60 次/小时额度。
14. **使用指导/诊断反馈/意见反馈**：首次引导与日志纯前端，不新增原生崩溃收集/后台上传，隐私边界清晰；代价日志只覆盖 JS 可观测事件，原生崩溃堆栈需用户另附；反馈经 `mailto:` 或 GitHub Issue 预填，无需上传接口；1.4.2「胶囊诊断」只读本机权限/开关/服务/排程与最近 5 次到点记录，不新增上报通道；**诊断页无权限修复/无自定义悬浮建议/无切换入口**，权限统一在设置「权限设置」一键打开；意见反馈 `feedbackOnly` 轻量面板不带日志；课程滚动 `ScrollingText`/`marquee.ts` 纯前端、无原生改动。

## 验证状态

- **1.5.0（最终 22:01/22:10 构建）**：模拟器 `v151-new` **11/11**、`v151-changelog-unit` **6/6**，`v150-workshop` **22/22**、`v150-notify` **24/24**、`v150-native` **27/27**、`v150-update-fallback` **4/4**、`v143` **69/69**、`v144` **57/57**、`v144-regression` **68/68**、`v146` **14/14**、`v14-ui-test` 全过、`v151-capsule-pill` **5/5**；横幅验证 logcat `onHeadsUpPinnedModeChanged`+`notification_sound`、`dumpsys vibrator_manager` NOTIFICATION 766ms；权限/诊断「耗电行为控制」；创意工坊无「灵动岛」；学习通仅作业且旧缓存考试过滤。真机 1.5.0 状态见 1.5.0 最终调试包已于 21:16:59 覆盖安装；1.5.0 测试期间真机离线，未装 1.5.0。
- **1.5.0（最终 21:15:14/21:15:53 构建）**：模拟器 `v150-workshop` **22/22**、`v150-notify` **24/24**、`v150-native` **27/27**、`v150-update-fallback` **4/4**、`v143` **69/69**、`v144` **57/57**、`v144-regression` **68/68**、`v146` **14/14**；Apple 灵动岛三样式截图取色通过；1.4.2→1.5.0 升级后 launcher alias 解析到默认图标；真机用户已自行安装较早 1.5.0 构建并实际使用创意工坊（只读检查：mono 主题/主题色 #8e7cf3/自定义悬浮/accent 样式/通知震动开）；最终 1.5.0 调试包已于 21:16:59 同签名覆盖安装（用户在用 QQ，未启动/未打断），偏好保留，launcher 解析默认图标；旧 1.4.2 脚本（三路径/旧震动名/旧 UI）不再适用。
- **1.4.2（最终 19:53 构建）**：模拟器 v143 **69/69**（`v143-final2.log`）、v144 **57/57**（`v144-final2.log`）、course-scroll 布局 **58/58**（`course-scroll-v147-2.log`，19:32 包；滚动代码未改）、regression **68/68**（`regression-final2.log`）、滚动节奏 `v146` **14/14**（`scroll-pause-start-final.log`）、提醒震动/蓝奏云 `v147` **26/26**（`v147-final.log`，含系统胶囊路径 305ms 震动记录）、native **181/181**（`native-final2.log`，19:53 包）、`v14-ui-test`（`v14-ui-final.log`）全过；间歇复现 16/16（旧构建）；旧 133 项 UI 脚本因权限条/权限按钮/高精度 switch 移除已失效，由本轮脚本替代。
- **真机（OnePlus PLR110/Android 17）**：**19:32 包（19:46:36 安装）** `v148-real-phone-new-features.mjs` **26/26 PASS**（`real-v148-2.log`，19:48；19:53 包仅新增胶囊/卡片原生震动，未再真机重装/重跑；测试时 App 数据为空课表/0 提醒——18:55 的重装/清数据早于本轮，未覆盖用户数据）：示例课表 14 个滚动元素 `cycle` 双副本+`marquee-cycle`；9s 轨迹「高等数学」开头停 2.03s 再移动、位移 -50.75px、5.15s 回起点再停；高精度首次询问→去设置→设置滚动到目标（top 404）+灰色脉冲+tip「高精度刷新」+不跳系统设置；提醒震动关/开 UI/`getStatus`/prefs 同步并恢复；蓝奏云紧邻 GitHub，点击 toast「提取码已复制：7fhg…」并跳 HeyTap 浏览器；用户键/HUD/提醒/appops 未变。**16:31/18:36 包**（`.research/real-qa/FINAL.md`）：用户真实 16 门课/2 条提醒/学习通只读滚动、双周贴纸、真实点击编辑 PASS；高精度引导全链路、设置/意见反馈/诊断只读、无自定义建议 PASS；实时更新询问 SKIP（`promotedAllowed=true` + ColorOS adb 无 `MANAGE_APP_OPS_MODES`）；后台卡片本轮 SKIP（悬浮窗未授；14:52 旧证据 `path=card`、延迟约 21s）；`b-run2`/`d-run1` 失败定为脚本/前置问题。
- **未验证**：系统胶囊真机呈现、其他 OEM、锁屏/Doze、force-stop、受保护广播自愈、非精确闹钟实际延迟、通知点击、API<36/通知关闭回退、真机电池优化页跳转、1.4.1 胶囊矩阵未在 1.4.2 重跑、真机 320/363px 窄屏（模拟器覆盖）；详见 `docs/RELEASE-1.4.2.md` 真机待验项。
- `.research/` 整体被 `.gitignore` 忽略；克隆仓库无法取得测试脚本/日志，R142 仅将其视为本机验证资产。

## 审计建议

- 先核对 `AndroidManifest.xml` 权限、Provider/Receiver 导出属性与 `<queries>` 变化。
- 检查 `OpenExternalPlugin`/`ClipboardPlugin`/`ShareTimetablePlugin`/`QrScanPlugin` 的 URL/Intent/FileProvider 边界；`external.ts` 白名单、诊断脱敏、固定反馈地址；`ClipboardPlugin` 只写不读、只接受字符串。
- 检查 `OverlayService` 前台服务类型/权限、无权限/无开关 `stopSelf`、悬浮窗口遮挡；渠道：`HUD1`（系统模式 `classup_live`/自定义常规 `classup_hud`）、`HUD3` `classup_live`、`UNOT` `classup-updates`。
- 检查 `OverlayPlugin`：`getCapsuleDiagnostics` 只读本机不泄密；电池/精确闹钟设置只跳转/失败回退、不申请额外权限；`oem`/`suggestCustomCapsule` 不接 SDK。
- 检查精确闹钟撤销降级（`scheduled_mode=inexact`）与重授恢复；**无精确闹钟时后台卡片启动失败→普通通知**、有精确闹钟时后台卡片正常（模拟器复现）；`Receiver` 监听 `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` 仅对账；`shortCriticalText` 优先级与 15/12 秒时长；诊断页「为什么没弹胶囊？」（权限统一在设置「权限设置」一键打开，提醒/诊断/首次询问不自动跳设置）；测试成功提示「弹出成功」，常驻通知无停止动作。
- 检查 `UpdateNotify` 只访问 api.github.com、严格更高版本且未通知过才发；**超时 10s（广播 3.5s）**；限流/退避（5 分钟、backoffUntil、rateLimitedUntil、lastCheckAt 共享）。
- 检查 `JwxtImportPlugin` 不把账号密码写日志/磁盘；学习通 Cookie 存储/日志/退出清理、无非只读提交；小组件闹钟链无小组件/disable 取消、权限缺失降级。
- 核对 Manifest/Receiver/FileProvider/zxing 合并清单；release 后用 `android/app/build/outputs/mapping/release/mapping.txt` 抽查插件类与 `@PluginMethod`/`@ActivityCallback`（`-keep class com.classup.app.** { *; }`）；核对 `exportVscodeJavaLibs` 只写被忽略的 `android/.vscode-libs/`。
- 新增原生能力需补注释/安全边界/release 验证项；`docs/RELEASE-1.4.2.md` 为当前发布/验证权威，历史指南仅归档（保留当时事实/旧称呼）。
