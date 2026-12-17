# Android 原生代码审计说明

本文档配合 `android/app/src/main/java/com/classup/app/` 下的源码注释使用，说明每段 Java 代码的职责、
设计原因、线程/安全边界以及并非“绝对最优”的取舍，方便他人审计。功能变更或安全边界变化时请同步更新本文档。

## 文件职责

| 文件 | 职责 | 是否新增 |
|---|---|---|
| `MainActivity.java` | BridgeActivity 入口，在 `super.onCreate()` 前注册 4 个自定义插件 | 原有，已补充注释 |
| `JwxtImportPlugin.java` | 教务 SSO 登录、RSA 加密密码、拉取课表 JSON | 原有 |
| `ScheduleWidgetPlugin.java` | 前端写入小组件摘要/进度、触发刷新、`requestPinAppWidget` | 原有，已补充注释 |
| `ScheduleWidgetProvider.java` | AppWidgetProvider，用 RemoteViews 渲染 4×2 小组件 | 原有，已补充注释 |
| `ShareTimetablePlugin.java` | 调起系统分享面板发送课表分享码纯文本 | 原有，已补充注释 |
| `OpenExternalPlugin.java` | 用系统浏览器打开 GitHub Release / APK 下载页 | 1.1.1 新增 |

## 线程模型

- **Capacitor 插件方法**由桥接层在后台线程调用，不应直接进行耗时网络 I/O 或假定主线程。
- `JwxtImportPlugin.importTimetable`：新建一次性后台线程执行 6 步 HTTP 流程，完成后 `call.resolve/reject`。
  它不是线程池方案；教务导入频率极低，单次线程结束后自然回收。代价是无法取消正在进行的请求。
- `OpenExternalPlugin.openUrl` / `ShareTimetablePlugin.shareText`：切到 `runOnUiThread` 启动系统
  Activity，再在主线程回调 `resolve/reject`；`getActivity()` 为空时拒绝调用，避免页面销毁崩溃。
- `ScheduleWidgetPlugin`：SharedPreferences 与 `AppWidgetManager` 均线程安全，且不操作 View，
  因此不切主线程，避免无谓的 Handler 调度。
- `ScheduleWidgetProvider`：`onUpdate`/`refreshAll` 在系统广播或插件调用线程执行，只做轻量
  SharedPreferences 读取 + JSON 解析 + `updateAppWidget`，不联网、不阻塞主线程。

## 权限与安全边界

- Manifest 仅声明 `INTERNET`；没有存储、相机、位置、安装包等权限。
- `OpenExternalPlugin` 只打开 http/https；JS 侧进一步把更新链接限制为 `**https://github.com/**`，
  防止 Release 数据被篡改后诱导打开任意 URL。打开系统浏览器不需要 `<queries>`，也不需要
  FileProvider（因为不传 file URI）。
- `ShareTimetablePlugin` 只发送 `text/plain` 的 `EXTRA_TEXT`，不分享文件 URI，因此无需
  `FLAG_GRANT_READ_URI_PERMISSION`/FileProvider/存储权限；分享内容由前端生成（Base64URL 编码、
  未加密），原生不解析、不读取其他本地数据。
- `JwxtImportPlugin`：账号密码只在单次调用的内存/后台线程中存在，不写入文件、SharedPreferences
  或日志；`capacitor.config.ts` 的 `loggingBehavior: 'none'` 避免 Capacitor 把插件参数打进
  logcat。HTTPS 使用系统默认 TLS 校验。
- `ScheduleWidgetProvider` 只读取本 App 私有 SharedPreferences；小组件布局不含 WebView，不能加载
  任意 HTML/JS；点击只打开显式 `MainActivity`，不是外部 URL。
- 所有自定义插件类都有 `@CapacitorPlugin`，方法有 `@PluginMethod`；Capacitor 的 consumer ProGuard
  规则会保留这些类/方法，release 混淆后仍能通过反射调用（发布前可用 mapping.txt 抽查）。

## 已知取舍与可改进项（并非所有实现都是“最优”）

1. **教务导入手写 HTTP/Cookie/HTML 解析**：为了不引入 OkHttp/Jsoup/WebView，代码量小、审计面小；
   代价是 HTML 正则解析脆弱、cookie 仅按 host 保存（忽略 Domain/Path/Expires/Secure）。如果学校
   系统改版，优先更新 `selectedOption` 正则或增加日期兜底；如果要多学校支持，应重构为适配器并
   考虑成熟 HTML/HTTP 库。未做证书固定；对校园网自签证书或需要更强 MITM 防护时需另评估。
2. **教务导入新建 Thread**：简单直接，但无法取消；如果未来导入页面需要“取消/超时重试”，可改用
   Bridge Executor，并保存 Future/取消标记。网络超时已设为 20 秒，避免无限等待。
3. **小组件数据由前端计算**：换来单一业务逻辑来源；代价是 App 完全退出后，小组件不会重新计算
   课程状态/进度，只会显示最后一次同步（launcher 周期回调也仅重绘旧数据）。若要求后台每分钟
   精确刷新，需要 WorkManager/AlarmManager + 原生保存原始课程时间并重算，成本明显更高。
4. **小组件每次刷新按 widgetId 重复读 JSON**：用户通常只添加一个 4×2 小组件，重复解析成本极低；
   若未来允许添加多个实例，可在 `onUpdate/refreshAll` 中一次性读取/解析并复用。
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

## 审计建议

- 先确认 `AndroidManifest.xml` 权限、Provider/Receiver 导出属性与 `<queries>` 是否有变化；
- 检查 `OpenExternalPlugin`、`ShareTimetablePlugin` 的 URL/Intent 边界；
- 检查 `JwxtImportPlugin` 是否会把账号密码写入日志/磁盘（当前没有）；
- release 构建后，用 `mapping.txt` 抽查自定义插件类及 `@PluginMethod` 方法是否被保留；
- 任何新增原生能力都应同步补注释、安全边界说明和 release 验证项。
