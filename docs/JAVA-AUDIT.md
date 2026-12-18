# Android 原生代码审计说明

本文档配合 `android/app/src/main/java/com/classup/app/` 下的源码注释使用，说明每段 Java 代码的职责、
设计原因、线程/安全边界以及并非“绝对最优”的取舍，方便他人审计。功能变更或安全边界变化时请同步更新本文档。

## 文件职责

| 文件 | 职责 | 是否新增 |
|---|---|---|
| `MainActivity.java` | BridgeActivity 入口，在 `super.onCreate()` 前注册 6 个自定义插件 | 原有，已补充注释 |
| `JwxtImportPlugin.java` | 教务 SSO 登录、RSA 加密密码、拉取课表 JSON | 原有 |
| `ScheduleWidgetPlugin.java` | 前端写入小组件摘要/进度、触发刷新、`requestPinAppWidget` | 原有，已补充注释 |
| `ScheduleWidgetProvider.java` | AppWidgetProvider，用 RemoteViews 渲染 4×2 小组件；每次刷新按当前时间重算 | 原有，1.3 扩展 |
| `WidgetRecompute.java` | 纯 Java 小组件时间/状态/进度重算与排程规划（可 JVM 单测） | 1.3 新增 |
| `WidgetRefreshScheduler.java` | AlarmManager 低功耗/精确调度、状态查询、精确闹钟设置页跳转 | 1.3 新增 |
| `WidgetRefreshReceiver.java` | 自定义刷新 action + 开机/时间/日期/时区/覆盖安装/精确闹钟权限变化接收器 | 1.3 新增 |
| `ShareTimetablePlugin.java` | 系统分享面板发送纯文本分享码；分享二维码 PNG 图片（FileProvider） | 原有，1.3 扩展 |
| `QrScanPlugin.java` | zxing-android-embedded 相机扫描二维码，返回文本/取消/权限错误 | 1.3 新增 |
| `ChaoxingPlugin.java` | 学习通只读同步：登录态、课程/作业/考试抓取、打开任务页 | 1.3 新增 |
| `ChaoxingLoginActivity.java` / `ChaoxingTaskActivity.java` | 内置 WebView 学习通登录页 / 带登录态任务原页 | 1.3 新增 |
| `ChaoxingSession.java` / `ChaoxingParser.java` | 学习通会话/Cookie 存储、课程/作业/考试 HTML 解析 | 1.3 新增 |
| `OpenExternalPlugin.java` | 用系统浏览器打开 GitHub Release / APK 下载页 | 1.1.1 新增 |

## 线程模型

- **Capacitor 插件方法**由桥接层在后台线程调用，不应直接进行耗时网络 I/O 或假定主线程。
- `JwxtImportPlugin.importTimetable`：新建一次性后台线程执行 6 步 HTTP 流程，完成后 `call.resolve/reject`。
  它不是线程池方案；教务导入频率极低，单次线程结束后自然回收。代价是无法取消正在进行的请求。
- `OpenExternalPlugin.openUrl` / `ShareTimetablePlugin.shareText`：切到 `runOnUiThread` 启动系统
  Activity，再在主线程回调 `resolve/reject`；`getActivity()` 为空/正在销毁时拒绝调用，避免崩溃。
- `ShareTimetablePlugin.shareImage`：在桥接线程校验/解码 PNG、写入 app cache，再切主线程启动
  `ACTION_SEND` 图片 Chooser；FileProvider 只读授权当前文件。写入用临时文件再替换并清理旧文件。
- `QrScanPlugin.scan`：创建 zxing Intent 后切主线程调用 Capacitor `startActivityForResult`，
  结果在主线程 `@ActivityCallback` 回调；`AtomicBoolean` 防止并发扫码；权限被拒/取消/无 Activity
  均有明确返回或错误码，不把取消当异常。
- `ScheduleWidgetPlugin`：SharedPreferences、AppWidgetManager 与 AlarmManager 调用均线程安全，
  不操作 View，因此不切主线程；`setWidgetPrecision` 会立即按新精度重排下一次闹钟。
- `ScheduleWidgetProvider` / `WidgetRefreshScheduler`：每次刷新读取 payload，用当前本地时间
  重算状态/进度，再 `updateAppWidget` 并安排下一次 Alarm；不做网络/磁盘重活。
- `ChaoxingPlugin.fetchTasks`：网络抓取在后台线程串行执行，限制课程数量与频率；登录/打开任务页
  通过独立 Activity 的 WebView 完成，主线程只负责启动和接收结果；WebView 的 Cookie 由
  `CookieManager` 管理，不把密码写入磁盘或日志。
- `ChaoxingParser` 为纯解析代码，可离线单测；解析器不在主线程执行网络请求。

## 权限与安全边界

- Manifest 权限：`INTERNET`、`CAMERA`（扫码）、`RECEIVE_BOOT_COMPLETED`（小组件重排）、
  `SCHEDULE_EXACT_ALARM`（高精度小组件刷新，默认未授予、可自动降级）；无存储、位置、安装包、
  无障碍、通知监听等权限。相机权限仅由 zxing 扫码页请求。
- `OpenExternalPlugin` 只打开 http/https；JS 侧白名单仅允许 GitHub 页面和固定蓝奏云备用地址，
  防止 Release 数据被篡改后诱导打开任意 URL。打开系统浏览器不需要 `<queries>`。
- `ShareTimetablePlugin` 文本分享只发送 `text/plain`；图片分享只分享二维码 PNG 的 cache URI
  （`FileProvider` + 临时 `FLAG_GRANT_READ_URI_PERMISSION`），不分享其他文件；清理旧 cache 文件。
- `QrScanPlugin` 只请求 `QR_CODE`，扫描结果由 JS 用 `parseShareInput` 严格校验；不保存图片或
  其他相机内容；拒绝相机权限时给出中文错误，不绕过系统授权。扫码页复用 zxing 自带
  `CaptureActivity`（横屏 Camera1，已知限制）。
- `ChaoxingPlugin` 不收集账号密码：用户在内置 WebView 手动登录，只从 `CookieManager` 取
  `.chaoxing.com` 会话；Cookie 存 app-private 加密/私有存储，不写日志；只读抓取本人课程、作业、
  考试，不提供刷课、刷题、自动答题、自动提交、考试解锁；请求限制课程数和频率，接口异常给中文
  提示并按课程 warnings 隔离。
- `JwxtImportPlugin`：账号密码只在单次调用的内存/后台线程中存在，不写入文件、SharedPreferences
  或日志；`capacitor.config.ts` 的 `loggingBehavior: 'none'` 避免 Capacitor 把插件参数打进
  logcat。HTTPS 使用系统默认 TLS 校验。
- `ScheduleWidgetProvider` / Scheduler 只读写本 App 私有 SharedPreferences；小组件布局不含
  WebView；点击只打开显式 `MainActivity`，不是外部 URL；高精度开关和排程状态单独保存在
  `classup_widget_refresh`，不随课表清除而丢失。
- 所有自定义插件类都有 `@CapacitorPlugin`，方法有 `@PluginMethod`；Capacitor 的 consumer ProGuard
  规则会保留这些类/方法，release 混淆后仍能通过反射调用（发布前可用 mapping.txt 抽查）。

## 已知取舍与可改进项（并非所有实现都是“最优”）

1. **教务导入手写 HTTP/Cookie/HTML 解析**：为了不引入 OkHttp/Jsoup/WebView，代码量小、审计面小；
   代价是 HTML 正则解析脆弱、cookie 仅按 host 保存（忽略 Domain/Path/Expires/Secure）。如果学校
   系统改版，优先更新 `selectedOption` 正则或增加日期兜底；如果要多学校支持，应重构为适配器并
   考虑成熟 HTML/HTTP 库。未做证书固定；对校园网自签证书或需要更强 MITM 防护时需另评估。
2. **教务导入新建 Thread**：简单直接，但无法取消；如果未来导入页面需要“取消/超时重试”，可改用
   Bridge Executor，并保存 Future/取消标记。网络超时已设为 20 秒，避免无限等待。
3. **小组件改为原生重算**：1.3 起前端写入当天原始起止分钟与日期，原生每次刷新按当前时间重算；
   默认用 AlarmManager 非精确闹钟（课程边界 + 00:01 + 6h 兜底），**没有引入 WorkManager 依赖**。
   Doze/OEM 可能延迟几分钟；高精度用 `setExactAndAllowWhileIdle` + 每分钟 tick，需要
   `SCHEDULE_EXACT_ALARM`，权限缺失自动降级。跨日后若 App 未打开，payload 仅含当天课程，
   会提示「打开 App 更新今日课程」（后续可带次日/整周数据优化）；force-stop 后系统清除闹钟，
   需再开 App 才能重排，这是 Android 限制。
4. **小组件每次刷新按 widgetId 重复读取/解析**：用户通常只添加一个 4×2 小组件，重复解析成本低；
   若添加多个实例，可在 `onUpdate/refreshAll` 中一次性读取后复用。
5. **PendingIntent requestCode 固定为 0**：所有小组件点击都打开同一 `MainActivity`，没有额外
   extras，共享 PendingIntent 安全且省对象；若未来要按 widgetId 跳转不同页面，需要改为按 id
   分配 requestCode，并保持 `FLAG_IMMUTABLE`。
6. **`requestPinAppWidget` 的兼容性**：这是 Android 8.0+ 唯一官方“一键添加”API，但依赖 launcher
   支持；代码对不支持/OEM 异常都返回 `supported/requested=false`，由前端降级提示手动添加，
   不抛出未捕获异常。没有传入 successCallback PendingIntent，因为数据已提前写入、添加后 launcher
   会触发 onUpdate，无需等待用户操作结果。
7. **外部链接打开方式**：自建 `ACTION_VIEW` 插件比 WebView `window.open` 稳定，也避免新增
   `@capacitor/browser` 依赖；代价是没有 Chrome Custom Tabs 的沉浸式体验。只打开链接、不直接
   下载/安装 APK，因此无需 DownloadManager/REQUEST_INSTALL_PACKAGES。
8. **分享面板完成语义**：chooser 启动即 resolve；Android 不保证能得知用户是否真正发送成功，
   这是平台限制，不是遗漏。
9. **二维码图片分享**：新增 `shareImage` 使用 FileProvider（现有 `${applicationId}.fileprovider`
   与 `file_paths.xml` cache-path）。PNG 校验签名/尺寸/大小，写 cache 时采用临时文件替换并清理
   旧分享文件；只授权单个 content URI。不持久化图片，失败回调明确错误码。
10. **学习通抓取的可行性与风险**：采用内置 WebView 手动登录（兼容验证码/扫码/SSO）而不是模拟
    密码登录，避免保存密码和绕过风控；HTTP 抓取使用公开网页/移动端接口，非官方接口可能随学习通
    改版失效，无法在当前环境用真实账号完成全量验证；登录 Cookie 需按敏感凭证保护。解析器对
    考试等不确定页面采用最佳努力 + warnings，不崩溃；只读、不提交。平台适配器接口为后续扩展
    预留，1.3 只实现学习通。
11. **原生扫码/相机**：用 zxing-android-embedded 自带 CaptureActivity 最小化集成；代价是横屏
    Camera1、个别新设备/新系统可能不兼容，必要时需改 CameraX/ML Kit。相机权限被拒或相机故障
    可能表现为取消/错误，前端需保留手动粘贴入口。

## 审计建议

- 先确认 `AndroidManifest.xml` 权限、Provider/Receiver 导出属性与 `<queries>` 是否有变化；
- 检查 `OpenExternalPlugin`、`ShareTimetablePlugin`、`QrScanPlugin` 的 URL/Intent/FileProvider 边界；
- 检查 `JwxtImportPlugin` 是否会把账号密码写入日志/磁盘（当前没有）；
- 检查学习通 Cookie 的存储、日志和退出清理；确认没有写入账号密码、没有非只读的提交请求；
- 检查小组件闹钟链是否会在无小组件/disable 时取消，高精度权限缺失时是否降级且无崩溃；
- 核对 Manifest 权限、Receiver 导出属性、FileProvider、zxing 合并清单；
- release 构建后，用 `mapping.txt` 抽查自定义插件类及 `@PluginMethod` 方法是否被保留；
- 任何新增原生能力都应同步补注释、安全边界说明和 release 验证项。
