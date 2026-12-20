# ClassUp 1.4.0 发布指南

> **归档**：本指南对应 ClassUp 1.4.0（历史）；当前版本见 [1.4.2 发布指南](RELEASE-1.4.2.md)。文中旧称、旧行为与旧环境路径为当时事实；历史回滚建议的 1.3.1 未发布（versionCode 6 实际由 1.4.0 使用）。

本指南用于发布 **ClassUp 1.4.0**：底部三页签 + 更多菜单、首次使用指导与回放、诊断与反馈（邮件/GitHub Issue）、实时胶囊（Android 16+ Live Updates / 厂商系统胶囊）与悬浮提醒、新版本摘要通知。

## 版本状态

| 项目 | 值 |
|---|---|
| 应用版本 | `package.json` → `1.4.0` |
| Android 版本 | `android/app/build.gradle` → `versionName "1.4.0"` / `versionCode 6` |
| applicationId | `com.classup.app` |
| 上一公开版本 | `1.3.0`（`versionCode 5`） |
| 建议 Git Tag | `v1.4.0` |
| 目标签名包名 | `ClassUp-v1.4.0.apk` |

`versionCode 6` 高于 `1.3.0` 的 `5`，可直接覆盖升级；1.3.0 用户可通过应用内检查更新或后台摘要通知发现 1.4.0。

## 新增与变更

- **底部导航**：底部一行改为「周课表 / 每日课程 / 学习」三个页签；最右侧是 52×52 正方形三横杠按钮（无边框、无底色，与页签同风格），点击在右上方展开竖排文字菜单：导入课表、分享课表、时间提醒、外观、使用指导、诊断反馈。旧底部 pill 快捷按钮全部移除。
- **学习页签**：`LearningSheet.vue` 支持嵌入模式，作为底部第三个页签整页展示，不再以弹层/菜单项出现；原有同步、筛选、排序、缓存、打开原页、反馈入口保留。
- **首次使用指导**：`Guide.vue` + `src/guide.ts`，9 步；首次安装或首次升级到 1.4.0 自动展示一次（可跳过），「设置 → 使用指导」和更多菜单可随时回放；`guide.seen` 记录已读版本。
- **诊断与反馈**：`src/diagnostics.ts` 本机环形日志（200 条 / 128KB，写入与读取双重脱敏），`DiagnosticsPanel.vue` 支持预览、复制、邮件发送（固定 `2391518106@qq.com`）、GitHub Issue（固定 `051nt-team/ClassUp`）；学习通同步失败/warnings 自动记录，并在 warnings 区域提供「反馈此问题」；不自动上传。
- **实时胶囊与课前悬浮提醒**：`OverlayPlugin` / `OverlayService` / `OverlayScheduler`；首次使用询问（只询问一次），可选择系统胶囊（默认）/自定义悬浮胶囊/暂不启用。系统胶囊走 Android 16+ Live Updates：独立 `classup_live` 渠道、`ProgressStyle`、短关键文案、`setRequestPromotedOngoing(true)`、公开可见性，不需要悬浮窗权限；是否显示为流体云/超级岛/原子岛等由系统与厂商决定。自定义悬浮胶囊与课前 30 分钟悬浮卡片仍需悬浮窗权限；外观中可切换样式、开关、授权、查看状态。
- **新版本摘要通知**：`UpdateNotifyPlugin` / `UpdateNotifyScheduler` / `UpdateNotifyReceiver`；后台 AlarmManager 每 6/12/24 小时（默认 12）检查 GitHub latest release，发现严格更高版本时发系统通知（标题 + 摘要，切纯文本、约 140 字），同一版本只通知一次；点击通知回到 App，触发更新弹窗；「设置」可开关、改周期、看下次检查时间、跳转通知设置。
- **更新检查限流**：手动检查 5 分钟冷却基于本地缓存 `lastCheckedAt`，重启后仍生效，并与原生后台 `lastCheckAt` 共享最近检查时间：任一链路 5 分钟内成功检查过，手动检查只提示剩余秒数、不发起请求；自动检查失败只记 `lastAttemptAt` 用于 24 小时自动节流，不占用手动冷却（断网后可立即重试）；前台自动检查 24 小时一次且原生 24 小时内检查过时不再重复请求；原生 `runCheck` 最小间隔 5 分钟；GitHub 返回 403/429 时按 `Retry-After` / `X-RateLimit-Reset` 退避（1 分钟–6 小时，默认 1 小时），退避期内后台与手动检查都不联网。前端缓存与原生状态都记录 `rateLimitedUntil`，避免校园网多设备共享出口触发 60 次/小时未认证额度。
- **启动弹层串行**：开屏页（如开启）→ 首次使用指导 → HUD 首次询问 → 新版本更新弹窗严格依次展示；由 `hudPromptCheckPending` 与待弹更新 flush 逻辑串行化，`checkHudPrompt` 确认无需询问或询问关闭后再弹出待弹更新，不会丢失，也不会被 HUD 询问盖住。
- **依赖**：无新增 npm/Gradle 依赖；全部使用 Android 平台 API（AlarmManager、WindowManager、NotificationManager、HttpURLConnection）。
- **版本**：`1.4.0` / `versionCode 6`。

## 权限、Manifest 与组件

新增权限：

```xml
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.POST_PROMOTED_NOTIFICATIONS" />
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
```

保留：`INTERNET`、`CAMERA`、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`。

Manifest 新增组件（当前源码已包含）：

- `.OverlayScheduler$SystemReceiver`（`exported="false"`；监听 BOOT_COMPLETED / MY_PACKAGE_REPLACED / TIME_SET / TIMEZONE_CHANGED / DATE_CHANGED）
- `.OverlayService`（`exported="false"`；`foregroundServiceType="specialUse"` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`）
- `.UpdateNotifyReceiver`（`exported="false"`；监听 BOOT_COMPLETED / MY_PACKAGE_REPLACED / TIME_SET / TIMEZONE_CHANGED）
- `MainActivity` 新增 `registerPlugin(UpdateNotifyPlugin.class)`、`registerPlugin(OverlayPlugin.class)`（在 `super.onCreate()` 前）

> 安装/升级后首次打开：弹层按 开屏页（如开启）→ 使用指导 →「启用实时胶囊？」→ 新版本更新弹窗（如有）严格串行；选「开启系统胶囊」会请求通知权限，并在 Android 16+ 且未允许实时更新时打开系统「实时更新」设置页；选「自定义悬浮胶囊」则跳转「显示在其他应用的上层」授权页。`SYSTEM_ALERT_WINDOW` 无法用运行时权限对话框授予，必须由用户在系统设置页允许。

## 构建与签名

```powershell
npm install
npm run sync

$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'
cd android
.\gradlew.bat clean :app:assembleRelease --console=plain
```

根目录的 `debug.bat` / `release.bat` 也会先执行 `npm run sync`（构建并同步前端到 `android/`）再调用 Gradle，避免打进旧前端产物；`sync-android.bat` 仍为 `npm install` + `npm run sync`（只同步、不打包）。

使用与旧版本相同的 release keystore 签名，输出 `ClassUp-v1.4.0.apk`；命令同 [docs/RELEASE-1.3.0.md](RELEASE-1.3.0.md) 第 1 节（把文件名换成 1.4.0）。验证：

> 若 Gradle 在 `:capacitor-android:compileReleaseJavaWithJavac` 报 `JdkImageTransform` / `core-for-system-modules.jar` / `jlink executable ...redhat.java... does not exist`：根因是 Gradle 自动选到了 VS Code Java 扩展自带 JRE（缺少 jlink）或其他非 JDK 21 的 Java。仓库已移除强制 Java 25 的 `android/gradle/gradle-daemon-jvm.properties`；请确保 Gradle 使用 JDK 21（`JAVA_HOME` 或本机 `~/.gradle/gradle.properties` 的 `org.gradle.java.home`），或直接使用项目根目录的 `.\build.ps1`（会自动选择 JDK 21）。
>
> **Android Studio 的 Generate Signed APK 失败**：先确认 IDE 的 Gradle JDK 不是 VS Code Red Hat JRE 25 或 Android Studio 自带 JBR 25。IDE 的 Gradle JDK 会覆盖 `gradle.properties`；若 `android/.idea/gradle.xml` 为 `#GRADLE_LOCAL_JAVA_HOME`，检查被忽略的 `android/.gradle/config.properties` 中 `java.home` 是否还指向旧 JRE（应改为 JDK 21 路径），或直接在 `Settings → Build Tools → Gradle → Gradle JDK` 选 JDK 21 后重新 Sync。`android/gradle.properties` 的 `org.gradle.java.home` 属机器相关配置，不要提交。

```powershell
$bt = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
& "$bt\apksigner.bat" verify --verbose --print-certs ClassUp-v1.4.0.apk
& "$bt\aapt.exe" dump badging ClassUp-v1.4.0.apk | Select-Object -First 1
& "$bt\aapt.exe" dump permissions ClassUp-v1.4.0.apk
```

期望 `versionCode='6' versionName='1.4.0'`，权限包含上述新增项。发布前在 `mapping.txt` 抽查 `OverlayPlugin`、`OverlayService`、`UpdateNotifyPlugin`、`UpdateNotifyScheduler` 及 `getStatus`/`setIslandEnabled`/`checkNow` 等方法保留（现有 `-keep class com.classup.app.**` 已覆盖）。

## 签名包验收清单

### 底部导航与学习

- [ ] 底部一行显示「周课表 / 每日课程 / 学习」三个页签，右侧为正方形三横杠按钮；按钮无边框、无底色，未选中时与页签同灰色、展开时变主题色
- [ ] 点击三横杠，右上方展开竖排文字菜单：导入课表 / 分享课表 / 时间提醒 / 外观 / 使用指导 / 诊断反馈；无图标、无额外面板框（面板可保留卡片底板）
- [ ] 点击「学习」页签：学习页整页展示（非弹层），底部页签仍可见；关闭/切回周课表正常；同步、筛选、排序、缓存、打开原页均正常
- [ ] 左右滑动三页签切换正常；学习页今日进度面板隐藏；导入/分享/提醒/外观弹窗仍可正常打开
- [ ] 旧底栏 pill 按钮不再出现；操作入口全部可在菜单内找到

### 使用指导

- [ ] 全新安装首次启动：开屏页关闭后自动弹出 9 步指导；可跳过/逐步完成
- [ ] 完成或跳过后记录 `classup.guide.seen = 1.4.0`；再次启动不再自动弹出
- [ ] 更多菜单「使用指导」与「设置 → 使用指导」可随时回放
- [ ] 引导中提到的入口（底部三页签、右下角三横杠、学习页签）与实际一致

### 诊断与反馈

- [ ] 更多菜单「诊断反馈」与「设置 → 诊断与反馈」均可打开面板
- [ ] 学习通同步后（成功/失败/warnings）产生本机日志；日志只含数量、错误码、阶段，不含任务标题/Cookie
- [ ] 学习页出现 warnings 时显示「反馈此问题」，点击后关闭学习页并带入上下文打开反馈面板
- [ ] 手动写入含 `Cookie: _d=...` 的日志，报告预览中值被替换为 `<已隐藏>`（读取时也会再次脱敏）
- [ ] 「邮件发送」打开邮件应用并预填 `2391518106@qq.com`；无邮件应用时复制报告并提示
- [ ] 「GitHub Issue」打开 `051nt-team/ClassUp` 新建 Issue 并预填标题/正文；无法打开时复制报告
- [ ] 手机端点「GitHub Issue」不再出现 GitHub “Looks like something went wrong!”：完整日志先复制到剪贴板，Issue URL 只带最近 8 条（正文编码后 ≤4200 字符，总 URL 约 4700；实测 7400 会 500），可在正文粘贴完整日志
- [ ] 「复制」「清空日志」生效；清空后报告与数量立即更新
- [ ] 确认没有任何自动上传行为（仅在点击按钮时打开邮件/浏览器/写剪贴板）

### 实时胶囊与悬浮提醒

- [ ] 首次使用（清数据后）在使用指导关闭后弹出「启用实时胶囊？」；选「暂不启用」后再次启动不再主动询问
- [ ] 首次启动同时存在 HUD 首次询问与待弹新版本更新时，顺序为 开屏（如开启）→ 首次使用指导 → HUD 首次询问 → 新版本更新弹窗；待弹更新不丢失，也不会被 HUD 询问盖住
- [ ] 选「开启系统胶囊」：请求通知权限；Android 16+ 未允许实时更新时打开系统「实时更新」设置页；返回后状态变为已允许、服务运行
- [ ] 在 Android 16+ 且允许实时更新后，用 `adb shell dumpsys notification --noredact` 检查 `classup_live` 渠道、`setRequestPromotedOngoing` / 短文案 / 进度样式；在支持的系统上状态栏/锁屏出现系统胶囊，不同 OEM 显示位置与样式由系统决定
- [ ] 「外观 → 实时胶囊与悬浮提醒」可在系统胶囊/自定义悬浮间切换；系统胶囊模式下不需要悬浮窗权限
- [ ] 选「自定义悬浮胶囊」：若未授予悬浮窗，跳转「显示在其他应用的上层」；授权返回后顶部出现自绘胶囊，点击可展开，无课时隐藏
- [ ] 上课期间/课前 30 分钟显示当前/下一节课与剩余时间；跨日/日期不匹配不显示过期课程
- [ ] 开启「课前悬浮提醒」后，课程开始前 30 分钟弹出可拖动卡片，可点「知道了 / 打开 App」，约 12 秒自动消失，连续提醒排队
- [ ] 撤销悬浮窗权限后，自定义模式/课前提醒提示去授权；系统胶囊模式不受影响；服务不崩溃
- [ ] 关闭两个开关后前台服务停止，无空服务常驻；外观中可查看模式、系统实时更新状态、权限、服务、下次唤醒状态
- [ ] 确认自定义时间提醒仍为系统通知，不会误报为悬浮卡片

### 新版本摘要通知

- [ ] 「设置」显示「新版本摘要通知」开关、检查周期（6/12/24 小时）、下次检查时间、通知权限状态
- [ ] 开关关闭后后台闹钟取消、下次检查显示「无」；重新开启后重排
- [ ] 将当前版本临时设为旧版本（或发布更高 Release）后触发检查：系统通知标题为 `ClassUp vX.Y.Z 可用`，正文为更新摘要
- [ ] 同一版本只通知一次；用户点「稍后再说」后，后台不再重复弹窗/通知该版本
- [ ] 点击通知打开 App，并弹出完整更新说明（若 24 小时自动检查窗口未到，由原生 lastResultVersion 强制触发一次前端检查）
- [ ] 通知权限被拒绝时，开关仍可开，界面提示「去开启通知」；不崩溃
- [ ] 确认无 FCM/后端依赖，只请求 `api.github.com`；后台检查失败仅记录简短错误、不弹通知
- [ ] 限流：连续点「检查更新」时，5 分钟内第二次提示「检查过于频繁，请 N 秒后再试」且不发起请求；后台检查后 24 小时内不再重复前台自动检查；模拟 403/429 时进入退避（`rateLimitedUntil` 生效），退避期内手动/后台都不联网；`nextCheckLabel` 显示退避后的时间
- [ ] 重启后 5 分钟内手动检查更新仍被冷却拦截（提示「检查过于频繁，请 N 秒后再试」）且不发起请求；原生后台在 5 分钟内检查过（`lastCheckAt`）时，手动检查同样只提示冷却秒数、不发请求

### 回归

- [ ] 开屏页默认关闭，手动开启后正常；壁纸/主题/组件/高精度刷新/分享/扫码/学习通/时间提醒/检测更新/蓝奏云备用下载

## 上传 Release

1. 确认 `npm run build`、`:app:assembleDebug`、`:app:assembleRelease` 通过；
2. 提交源码（包含 1.3/1.4 全部改动）、打 `v1.4.0` Tag、推送；
3. 在 GitHub 新建 Release，上传签名后的 `ClassUp-v1.4.0.apk`，填写以下发布说明；
4. 发布后确认 `releases/latest` 返回 `tag_name: v1.4.0`；用 1.3.0 安装包检查更新/后台通知可发现 1.4.0。

### 发布说明草稿

```markdown
## ClassUp 1.4.0

### 新增
- 底部「周课表 / 每日课程 / 学习」三页签；右下角三横杠菜单收纳导入、分享、提醒、外观、使用指导与诊断反馈
- 首次使用指导（9 步），可在设置中随时回放
- 诊断与反馈：脱敏日志一键复制、邮件发送或提交 GitHub Issue；学习通同步提示可直接反馈
- 实时胶囊与课前悬浮提醒：默认系统实时胶囊（Live Updates/厂商胶囊），可切换自定义悬浮；首次使用询问，外观可切换与授权
- 新版本摘要通知：后台检查 GitHub Release，带摘要系统通知，可设置 6/12/24 小时周期

### 说明
- 自定义悬浮胶囊/课前悬浮提醒需要允许「显示在其他应用的上层」；系统实时胶囊需要通知权限并允许「实时更新」，可在系统设置中随时关闭
- 诊断日志默认只存本机，仅在你点击发送时带出；不含账号、密码、Cookie、课表或任务正文
- 小组件/后台通知可能受系统省电策略影响而延迟
- 蓝奏云备用下载：https://wwbng.lanzouq.com/b01jtn2dhg 提取码 7fhg
```

## 已知限制

- 系统实时胶囊依赖 Android 16+ Live Updates 且需要用户在系统设置允许「实时更新」；是否显示为流体云/高端胶囊样式由系统与厂商决定。一加流体云、小米超级岛、vivo 原子岛、荣耀灵动胶囊等如需专用 SDK/白名单，本版本未接入；不支持时会退化为普通常驻通知，可切自定义悬浮胶囊
- 自定义悬浮胶囊是 App 自绘顶部窗体，不是系统级胶囊；部分 OEM 的后台/悬浮限制需真机验证
- 悬浮提醒目前覆盖课前 30 分钟与显式调用；自定义时间提醒仍走系统通知
- 后台更新检查与通知受 AlarmManager/Doze 影响可能延迟；用户 force-stop 后系统清空闹钟，需重新打开 App；点通知后仍需网络获取完整 Release 说明
- GitHub 未认证 API 按 IP 限流（约 60 次/小时）；已做 5 分钟手动冷却（跨重启生效，与原生后台共享最近检查时间）、24 小时自动间隔、原生 5 分钟最小间隔与 403/429 退避，但多设备共用校园网出口仍可能被限流；限流时更新检查提示稍后再试，不影响 APK/蓝奏云手动下载
- 诊断日志为 JS 侧环形缓存，不覆盖原生崩溃/Java 异常堆栈；日志内容需用户手动发送
- 学习通仍为非官方只读抓取，需真实账号验收；考试解析可能走全校考试表兜底
- 学习通 Cookie 加密保存、不保存密码；诊断日志不记录登录凭据

## 贡献者

感谢以下重要贡献者对本项目的帮助（排名不分先后）：

- [Tookiiiii](https://github.com/Tookiiiii)
- [LHM1024](https://github.com/LHM1024)
