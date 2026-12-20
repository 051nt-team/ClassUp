# ClassUp 1.4.2 发布指南

1.4.2：时间提醒改原生统一投递、新增「胶囊诊断」页、OEM 降级、首次引导改版（高精度/实时更新「去设置开启」+设置灰色闪动指引）、权限收口到设置、意见反馈、提醒震动开关、蓝奏云一键下载、课程滚动显示（停在开头→慢速移动→再停）、去自定义悬浮建议、提醒编辑/单条胶囊/测试、Gradle 清理；新增方案文档（仅方案未实现）。本指南为当前版本，1.4.1/1.4.0 指南见归档。

> 2026-12-19 **最终构建 19:53**（`ClassUp-v1.4.2-debug.apk` 19:53:30 / `ClassUp-v1.4.2-unsigned.apk` 19:54:24；`aapt` 1.4.2/8；APK 内 assets `index-CiQCnMeY.js` / `index-CNVOI-uN.css`）。模拟器（19:53 包）：v143 **69/69**、v144 **57/57**、course-scroll 布局 **58/58**、regression **68/68**、滚动节奏 `v146` **14/14**、提醒震动/蓝奏云 `v147` **26/26**、native **181/181**、`v14-ui-test` 全过；真机（19:32 包，19:46 安装）：`v148` **26/26**（真实课表 cycle/停在开头、高精度引导、提醒震动开关、蓝奏云复制+跳转）。真机历史见 `.research/real-qa/FINAL.md` 与文末。

## 版本状态

| 项目 | 值 |
|---|---|
| 应用 / Android | `package.json`→`1.4.2`；`android/app/build.gradle`→`versionName "1.4.2"`/`versionCode 8` |
| ID / 系统 | `com.classup.app`；minSdk 26（Android 8.0+）/targetSdk 37/compileSdk 37；AGP 9.5.3（`android/build.gradle`）/Gradle 9.9.4 |
| 上一版本 | `1.4.1`（`versionCode 7`；**发布前确认 GitHub 已有 `v1.4.1` tag/Release**）；历史 `1.4.0`（6） |
| Tag / 包名 | `v1.4.2` / `ClassUp-v1.4.2.apk` |

`versionCode 8` > 7，可覆盖升级；若 1.4.1 已发布，其用户可经应用内检查/摘要通知发现 1.4.2；[1.4.1 指南](RELEASE-1.4.1.md) 归档。**当前状态（编写时）**：1.4.2 改动尚未提交（含新文档 `RELEASE-1.4.2.md`、`CUSTOM-CAPSULE-REDESIGN.md`、`src/CapsuleDiagnostics.vue` 等）；仓库当前没有 `v1.4.1`/`v1.4.2` tag；根目录为最终构建包 `ClassUp-v1.4.2-debug.apk`/`ClassUp-v1.4.2-unsigned.apk`（17:32），签名 `ClassUp-v1.4.2.apk` 尚未生成。真机当前装有用户真实课表/提醒。

## 新增与变更

### 时间提醒：原生统一投递

- 1.4.1 由 LocalNotifications 与原生胶囊/卡片两套排程同时工作，造成双通知与秒级偏差；1.4.2 取消这一做法：排程、分发、推进与旧通知取消全部归原生 `ReminderCapsuleScheduler`；前端 `scheduleReminder` 不再调用 `LocalNotifications.schedule`（仅校验、返回空）。
- 到点只走一条路径（按顺序尝试、成功即停，条件见路径表）：`card`（OEM/风险）→ `system` → `card`（自定义/兜底）→ `system_fallback` → `notification`；**悬浮卡片一旦尝试并失败（如后台 FGS 限制），直接发普通通知，不再走可能不可见的 system/system_fallback**（仅未授悬浮窗时才走系统临时通知兜底）；`capsuleRequested = event.capsule && reminder_capsule_enabled`，为假时直达 `notification`；胶囊/卡片成功且事件带旧 `notificationId` 时调用 `NotificationManager.cancel`（防旧普通通知重复），普通通知路径同 id 覆盖。
- **后台稳定弹卡片需要「悬浮窗 + 精确闹钟」**：Android 12+ 后台启动 FGS 需要精确闹钟广播豁免；未授 `SCHEDULE_EXACT_ALARM` 时降级 `setAndAllowWhileIdle`（Doze 下延迟，且后台卡片启动失败）→ 直接普通通知。Android 14+ 默认不授精确闹钟；请在 设置 →「权限设置」一键开启；诊断页会解释「为什么没弹胶囊」。
- 开关：`reminder_capsule_enabled` 默认开、独立于课程胶囊；关闭→仅普通通知；单条 `Reminder.capsule` 默认 `true`，关闭→仅通知。
- 迁移：`CURRENT_SCHEDULE_VERSION='3'`；升级首次开 App 逐个 `LocalNotifications.cancel` 旧提醒（失败忽略），不重排，写 `classup.reminders.scheduleVersion='3'`（空列表也写）；不改内容/时间；从未开 App 则旧排程可能按 1.4.1 触发一次。`syncReminderCapsules` 全量替换，移除或 `nextAt`/`notificationId`/`capsule` 变化的旧事件取消旧通知；保留 100 上限、同 id 去重、开机/时间变化对账、重复推进。
- Receiver 增 `ACTION_REMINDER_DISMISS`（显式 PendingIntent，无需 manifest filter）与 `AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`（对账）；Manifest 仅加后者；1.4.2 另增 `VIBRATE` 普通权限（提醒震动，无运行时弹窗）。

### 「胶囊诊断」页

`src/CapsuleDiagnostics.vue`；入口：设置 → 实时胶囊与悬浮提醒 → 胶囊诊断（弹层）；关闭时恢复真实课表并刷新实时胶囊（HUD）。
- **为什么没弹胶囊？**：按当前权限/开关与最近一次到点 `path` 自动解释——精确闹钟未开→后台卡片可能失败；悬浮窗未授→无法卡片；`path=notification` 且 `capsuleRequested+overlayAllowed`→卡片启动失败；`path=system` 但看不到→厂商不提升；`path=notification` 且未请求→开关/单条关闭；测试/真实记录均可定位。
- 状态：设备/厂商/品牌/OEM、Android/SDK；权限（通知、系统实时更新 `promotedAllowed`、系统胶囊支持（Android 16+）、悬浮窗、精确闹钟、电池优化）；开关与运行（课程胶囊开关/模式、时间提醒胶囊开关、服务/胶囊运行、提醒数/下次触发）。
- 最近 5 次到点：标题（测试记录标「测试」）、是否显示、`at`/计划 `plannedAt`/延迟 `delayMs`、权限开关（`capsuleRequested`/`overlayAllowed`/`promotedAllowed`/`notificationsEnabled`）、`notificationId`。`path`=投递路径（`system`/`card`/`notification`/`system_fallback`→系统胶囊/悬浮卡片/普通提醒通知/系统胶囊（降级））；`mode`=排程精度（`exact`/`inexact`/`none`→精确/非精确（可能延迟）/未记录）。
- 测试：`testHudCapsule('system'/'custom')`（custom 无悬浮权限先授权）、`testHudReminderCapsule()`（走真实 `fire`、写 `last_fires`、标题「ClassUp 时间提醒测试」）；每次测试后刷新诊断并展示最近路径/结果。
- 模拟：课前（约 10 分钟后开始）、上课中、课间（上一节 45 分钟前结束，落在 10–80 分钟判定区间；下一节 20 分钟后开始）；`syncHudSchedule({date,courses,leadMinutes:30})` 注入并提示切后台；「恢复真实课表」或关闭页面恢复。
- **权限入口收口**：本页**不再有权限修复/去授权悬浮窗按钮**，也不自动打开系统设置；权限统一到 设置 →「权限设置」一键打开（通知/实时更新/悬浮窗/精确闹钟/电池优化）。**无 OEM 提示、无「切换为自定义悬浮」入口**（`cd-alert-overlay`/`cd-switch-custom` 已移除）；只保留「为什么没弹胶囊？」解释。
- **测试结果**：成功统一显示「弹出成功」（系统未允许实时更新时「已发送，请允许实时更新」）；失败提示精简；测试悬浮缺权限时只提示“请先在设置中授权悬浮窗”，不自动跳转。
- 只读本机，不联网/上传；不展示账号/密码/Cookie/课表/任务正文。

### OEM 降级与首次询问

- `OverlayScheduler`：`reminder_capsule_enabled`（默认 true）；`oem` 归一 oneplus/oppo(realme)/xiaomi(redmi)/vivo(iqoo)/honor/huawei/samsung/google/other（Build.MANUFACTURER/BRAND 小写匹配）；`suggestCustomCapsule`：API<36、未允许实时更新、或 OEM∈{oneplus,oppo,xiaomi,vivo,honor,huawei,samsung} 为真；Google/模拟器+允许实时更新为假。
- **原生 `suggestCustomCapsule` 与自动 OEM 卡片兜底保留；UI 不再建议/推荐自定义悬浮**：`HudPrompt.vue` 系统胶囊为主按钮、自定义中性（不再传 `:suggest-custom`）；设置无 OEM 建议/`hud-suggest-hint`；诊断页无 OEM 提示与切换入口；使用指导无建议/切换文案。**首次询问不自动打开任何系统设置**，只保存开启并用短 toast 提示“权限可在设置一键开启”。到点：有悬浮窗且 OEM/未允许→卡片；**卡片尝试失败→直接普通通知**（不再改发可能不可见的临时通知）；未授悬浮窗不弹卡片，Android 16+ 通知可用仍走临时系统胶囊（**可能只显示为普通通知或不可见**），Android 15 及以下/通知关闭→普通通知。

### 首次引导改版、权限收口、意见反馈、提醒震动与课程滚动

- **高精度刷新首次询问**（`src/PrecisionPrompt.vue`）：设置「桌面小组件」**删除开关**；首次打开 App 时按启动串行询问一次并说明原因（默认低功耗可能延迟；高精度按课程边界刷新、上课每分钟更新；需「闹钟和提醒」，耗电略增）。点「去设置开启」→关闭弹层并打开 App 设置、滚动到「桌面小组件」高精度入口；目标按钮 `.guide-target` 灰色脉冲（`guide-gray-pulse-*`，1.4s infinite）+ `guide-tip-precision`「高精度刷新」（**不再用“点这里…”字样**）；**不保存 `highPrecision`、不自动打开系统设置**。在设置点「一键开启」才保存高精度；缺精确闹钟时自动打开「闹钟和提醒」；拒绝写 `classup.widget.precisionPrompted=1`，设置保留一键开启；已开启自动跳过并标记。
- **实时更新首次询问**（新增 `src/RealtimePrompt.vue`）：条件=原生、`liveUpdateSupported`、HUD 已启用且 `islandMode=system`、`promotedAllowed=false`、未问过（`classup.liveUpdate.prompted`）；标题「开启实时更新？」+说明+「系统胶囊是否显示由系统与厂商决定」；「去设置开启」→关闭弹层并打开 App 设置、滚动/灰色高亮 `perm-liveupdate` + `guide-tip-liveupdate`「实时更新」（无“点这里…”），**不自动打开系统设置**；点设置里的「实时更新」按钮才打开系统实时更新页；拒绝写标记；HUD 未启用/自定义/已允许不弹不标记；设置内启用/切系统胶囊未允许时直接高亮；目标点击/关闭设置/失效/重开清除。
- **启动串行**：开屏→首次指导→HUD 首次询问→高精度→实时更新→更新弹窗；诊断/反馈/设置/胶囊诊断打开期间待弹更新挂起，关闭后续跑；待弹更新不丢失。
- **权限收口**：Settings 新增「权限设置」section（`perm-notifications/liveupdate/overlay/exactalarm/battery`），所有打开系统设置的入口**只保留在这里**。删除时间提醒对话框权限检查条与精确闹钟追加提示；HUD 首次询问/设置开关/模式切换/课前悬浮开关不再自动打开设置；诊断页移除权限修复与去授权悬浮窗；提醒添加/编辑成功提示只保留「已添加提醒/已保存修改」；列表标签「胶囊/悬浮优先 / 仅通知」。
- **意见反馈**：更多功能菜单新增「意见反馈」（诊断反馈后），设置 → 应用与更新新增「意见反馈」按钮；`DiagnosticsPanel` 新增 `feedbackOnly` 模式（标题/文案为意见反馈，隐藏日志/清空，`includeLogs:false` 不发送诊断日志，保留主题+意见内容+复制/邮件/GitHub Issue）；`diagnostics.ts` 支持 `includeLogs`。
- **「停止实时胶囊」移除 / 弹出成功**：常驻实时胶囊通知不再带「停止实时胶囊」/「停止悬浮」动作（关闭胶囊改用设置开关）；测试胶囊/测试时间提醒/列表测试成功统一提示「弹出成功」（系统未允许实时更新时「已发送，请允许实时更新」）。
- **提醒编辑**：列表「编辑」→保留 id/notificationId，先取消旧通知→保存→sync；「保存修改」/「取消编辑」；新增/编辑/删除失败回滚；详见 `App.vue` 与下方数据/接口。
- **课程滚动显示**：新增 `src/ScrollingText.vue`+`src/marquee.ts`：周课表课名/教室/教师/状态、每日课名/教室/教师、今日面板 next 课名/meta 仅溢出时**停在开头 → 缓慢滚动 → 第二份副本对齐起点（画面再次显示开头）→ 停在开头 → 下一轮**（`cycle` 双副本 + gap；周课表 14px/s、每日/今日 16px/s；开头停顿占 25% 周期，`pause=scroll/3`；位移=内容宽+gap；首轮延迟 200ms 起）；1 节紧凑卡隐藏教师（`is-compact`）；单双周贴纸改占顶部小条（不挤文字）；每日行高 `minmax(44px,auto)` 自适应；仅溢出滚、`aria`/`title`、`prefers-reduced-motion` 静态、ResizeObserver/字体变化重测、点击不挡；320/363px 与玻璃主题通过（`course-scroll-v147-2.log` 58/58）；19:32 节奏 `v146` 14/14（9 字课名：位移 115px、总时长 10.95s、中位 14px/s、开头停 2.92s、回起点后再停 2.77s）。
- **提醒震动 / 蓝奏云 / 原生剪贴板**：设置 →「实时胶囊与悬浮提醒」新增「提醒震动」开关（默认开，`classup_reminder_capsules` 的 `vibration_enabled`）；对**所有投递路径**生效：普通通知开启时走 `classup-reminders`（振动）、关闭时走 `classup-reminders-silent`（保留声音/高优先级）；系统胶囊/悬浮卡片通过原生 `Vibrator` 额外振动（约 300ms）；关闭后全部路径不震动；原生 `ReminderCapsuleScheduler.isVibrationEnabled` 到点实时读取，无需重排；Manifest 增 `VIBRATE` 普通权限。设置 → 应用与更新「蓝奏云下载」紧邻「GitHub 仓库」，点击先用原生 `Clipboard` 插件复制提取码 `7fhg`，再打开 `https://wwbng.lanzouq.com/b01jtn2dhg`；新增 `ClipboardPlugin`（`Clipboard.copy`，只写不读）解决 ColorOS WebView `navigator.clipboard/execCommand` 被拒的问题；分享复制/诊断反馈复制也走同一 `copyText`（原生优先、浏览器回退）。
- **方案文档**：新增 `docs/CUSTOM-CAPSULE-REDESIGN.md`（404 行/约 67.2KB；**仅方案，未实现**，不随 1.4.2 交付）：推荐单窗双态「ClassUp 胶囊」（48dp 收起/304dp 展开、NOTICE 互斥、长文本滚动、主题/无障碍、实现映射、分阶段、验收清单；review-design 审阅中）。

- 提醒对话框不再有权限检查条；权限统一到 设置 →「权限设置」一键打开（通知/实时更新/悬浮窗/精确闹钟/电池优化）；提醒新增/编辑/删除与单条胶囊/测试见下方。
- **提醒新增/编辑/删除**：添加 `prepareNotificationPermission()`→保存→sync；编辑保留 id/notificationId，先取消旧通知→保存→sync；失败回滚并提示；列表支持编辑/单条胶囊/「测试」/删除；删除成功「已删除提醒」。
- 单条「同时显示胶囊/悬浮提醒」（默认开；列表标签「胶囊/悬浮优先」/「仅通知」）；列表「测试」调 `testHudReminderCapsule()`，成功文本「弹出成功」。

### 使用指导、版本与 Gradle

- `GUIDE_VERSION='1.4.2'`：已读 1.4.0（或更早）升级后再自动看一次（设置/时间提醒胶囊/胶囊诊断/权限/高精度/反馈）；完成或跳过后写 `classup.guide.seen='1.4.2'`；新安装同看；与 `Guide.vue`/启动弹层串行（新增高精度询问）。界面保留「设置」「应用与更新」，不出现「外观」「关于」；贡献者 Tookiiiii/LHM1024。`package.json`/`package-lock.json` 两处 `1.4.2`。
- `android/gradle.properties` 删 `org.gradle.java.home`（原为本机 JDK 21 路径；保留 `org.gradle.jvmargs`/`android.useAndroidX` 等）；`android/settings.gradle` 删 foojay `plugins { id 'org.gradle.toolchains.foojay-resolver-convention' version '1.0.0' }`（保留 `include ':app'` 与 `apply from: 'capacitor.settings.gradle'`）；AGP 9.5.3 保留；Wrapper/compileSdk/targetSdk 未改。JDK 由 `build.ps1`（优先查找 21，找不到接受本机 21–24）/`JAVA_HOME`/用户级 `~/.gradle/gradle.properties` 的 `org.gradle.java.home`/AS Gradle JDK 提供；勿提交机器路径。`.research/` 为本机测试资产（`.gitignore` 忽略），不随仓库/APK 发布。

### 涉及文件

| 文件 | 变更 |
|---|---|
| `ReminderCapsuleScheduler.java` | `notificationId`/`capsule`；统一 `fire`；普通通知/「知道了」；`last_fires`；`testFire`/`diagnostics`；sync 取消旧通知；Receiver 新动作；**提醒震动开关**：`vibration_enabled`（默认 true）、按开关选 `classup-reminders`（振动）或 `classup-reminders-silent`（不振动，仍高优先级/声音）；`vibrateReminder()` 给胶囊/卡片路径补 300ms 原生震动（`VIBRATE` 权限） |
| `OverlayScheduler.java`/`OverlayService.java` | 开关、OEM 归一、`suggestCustomCapsule`、电池优化只读、设置页跳转；`OverlayService` 1.4.2 将 `openAppPendingIntent` 改包内可用供普通通知复用；**移除了常驻通知的「停止实时胶囊/停止悬浮」动作**；临时胶囊 ID/时长/渠道/FGS 生命周期不变 |
| `OverlayPlugin.java`/`AndroidManifest.xml` | `setReminderCapsuleEnabled`/`setReminderVibrationEnabled`/`getCapsuleDiagnostics`/`testReminderCapsule`/`openBatteryOptimizationSettings`/`openExactAlarmSettings`；`getStatus` 增 `reminderVibrationEnabled`；Manifest 加精确闹钟权限变化 action 与 `VIBRATE` |
| `ClipboardPlugin.java`/`MainActivity.java` | 新增原生 `Clipboard` 插件（`Clipboard.copy({text})`，只写不读）；`MainActivity` 注册；用于蓝奏云提取码/分享/诊断复制，规避 ColorOS WebView 拒绝 `navigator.clipboard`/`execCommand` |
| `src/types.ts`/`reminders.ts`/`notify.ts`/`hud.ts`/`HudPrompt.vue`/`guide.ts` | `capsule?`；`isReminder` 兼容；不再 `LocalNotifications.schedule`、版本 3 取消旧排程并迁移；`HudStatus`/封装不 throw；**HudPrompt 系统胶囊主按钮、自定义中性（去 `:suggest-custom`）**；`GUIDE_VERSION` |
| `src/CapsuleDiagnostics.vue`/`App.vue` | 诊断弹层（无权限修复/无自动跳设置、**无 OEM 建议/`cd-alert-overlay`/`cd-switch-custom` 与切换入口**，「为什么没弹胶囊？」、测试/模拟/恢复）；App：高精度/实时首次询问与设置灰色闪动引导、权限设置 5 按钮、移除提醒权限条与自动跳转、意见反馈入口、测试「弹出成功」、精简文案；保留 rename/贡献者 |
| `src/PrecisionPrompt.vue`/`RealtimePrompt.vue`/`ScrollingText.vue`/`marquee.ts`/`clipboard.ts` | 新增高精度首次询问（「去设置开启」）、实时更新首次询问（条件/引导/标记）、课程溢出滚动组件与节奏（仅溢出/`cycle` 双副本+开头 25% 停顿/aria/reduced-motion/点击不挡）、剪贴板封装（原生优先/DOM 兜底） |
| `src/DiagnosticsPanel.vue`/`diagnostics.ts` | 反馈面板 `feedbackOnly` 轻量模式；`includeLogs` 支持（意见反馈不带日志） |
| `docs/CUSTOM-CAPSULE-REDESIGN.md` | **仅方案未实现**（404 行/约 67.2KB；单窗双态「ClassUp 胶囊」48dp 收起/304dp 展开/NOTICE 互斥/滚动/主题/无障碍/分阶段/验收；review-design 审阅中），不随 1.4.2 交付 |
| `package*.json`/`build.gradle`/`gradle.properties`/`settings.gradle`/`README.md`/`JAVA-AUDIT.md`/`RELEASE-1.4.2.md` | 版本 1.4.2/8；去本机 JDK 路径与 foojay；文档（`.research/` 不进仓库） |

> 原生本轮（19:53）：`OverlayService` 移除常驻通知「停止实时胶囊/停止悬浮」动作（前轮）；`ReminderCapsuleScheduler` 增提醒震动开关、双渠道与胶囊/卡片原生震动；Manifest 增 `VIBRATE`；`OverlayScheduler`/`OverlayPlugin` 暴露 `reminderVibrationEnabled`/`setReminderVibrationEnabled`；新增 `ClipboardPlugin` 并在 `MainActivity` 注册。前端：`src/types.ts`、`reminders.ts`、`notify.ts`、`hud.ts`、`HudPrompt.vue`、`PrecisionPrompt.vue`、`RealtimePrompt.vue`、`ScrollingText.vue`、`marquee.ts`、`clipboard.ts`、`guide.ts`、`App.vue`、`CapsuleDiagnostics.vue`、`DiagnosticsPanel.vue`、`diagnostics.ts`。

## 架构、数据与接口

- **前端**：`classup.reminders.v1`=`Reminder[]`：`id:string`/`title:string`/`datetime:string`（本地 `YYYY-MM-DDTHH:mm`）/`repeat: 'none'|'daily'|'weekly'`/`notificationId:number`/`capsule?:boolean`（默认 true）；`classup.reminders.scheduleVersion='3'`；`classup.guide.seen='1.4.2'`；同步 `Overlay.syncReminderCapsules({reminders:[{id,title,datetime,repeat,notificationId,capsule}]})`（`r.capsule!==false`）。
- **本轮前端状态**：`classup.widget.precisionPrompted=1`（高精度首次询问拒绝/关闭/去设置后写）、`classup.liveUpdate.prompted=1`（实时更新询问拒绝/去设置后写；设置内启用/切系统胶囊未允许时也写）；目标高亮 `settingsGuideTarget`（`precision`/`liveupdate`）、`.guide-target`（`guide-gray-pulse-*` 1.4s infinite）、`guide-tip-precision`/`guide-tip-liveupdate`（`guide-tip-breathe-*`）仅前端状态，不落盘；刷新/关闭设置/目标失效/重开清除。本轮无新原生接口/权限；`suggestCustomCapsule` 原生保留仅作自动 OEM 卡片兜底（UI 不再建议）。
- **原生**：独立 `classup_reminder_capsules`（不与 `classup_hud`/`classup_schedule_widget`/`classup_update_notify`/`classup_chaoxing` 混用）存 `events`（`id/title/datetime/repeat/nextAt/notificationId/capsule`，≤100、同 id 去重、非法/过期一次性跳过）、`next_alarm_at`、`scheduled_mode`、`last_fires`；单闹钟（最早 `nextAt`；requestCode `0x52454D41`+`FLAG_UPDATE_CURRENT`）；精确优先 `setExactAndAllowWhileIdle`，未授权/撤销降级 `setAndAllowWhileIdle`；daily 从今天、weekly 从本周（含今天）、本地时区/跨夏令时保持墙钟；空列表取消；到点先消费/推进并**先落盘再展示**。
- **`last_fires`**（14 字段，≤5 条、新在前、仅本机）：`at`、`plannedAt`（`handleAlarm` 用事件原 `nextAt`）、`delayMs=max(0,at-plannedAt)`、`title`、`path`、`shown`、`mode`（`exact`/`inexact`/`none`）、`capsuleRequested`（`event.capsule && 全局开关`）、`overlayAllowed`、`promotedAllowed`、`systemSupported`、`notificationsEnabled`、`notificationId`（`path=notification` 为实际发出 id；胶囊/卡片为事件原 id，成功已取消；测试事件原 0：胶囊/卡片 0、普通通知稳定派生 id）、`test`；`fire` 异常也写记录不崩。
- **测试接口**：`Overlay.testReminderCapsule()`→`{path,title,notificationId,shown,delayMs,mode,promotedAllowed,overlayAllowed,notificationsEnabled}`（合成事件 `test=true`、`TEST_EVENT_ID`、标题「ClassUp 时间提醒测试」、副文「时间提醒 · 时间到了」、走同一 `fire`、不改列表/开关；测试通过不代表真机呈现）。`Overlay.testCapsule(mode)` 保留（缺省按 islandMode；系统模式不要求开关/实时更新；返回 `{shown,mode,needsOverlayPermission,reason,promotedAllowed,liveUpdateSupported,notificationsEnabled}`；`reason`=`unsupported`/`notifications_disabled`/`notification_post_failed`/`no_overlay_permission`/`service_start_failed`/`error`；`testCapsule('custom')` 已模拟器覆盖）。
- **诊断 23 字段（`Overlay.getCapsuleDiagnostics()`）**：`sdkInt`/`androidVersion`/`manufacturer`/`brand`/`model`/`oem`、`notificationsEnabled`、`liveUpdateSupported`、`promotedAllowed`、`overlayAllowed`、`exactAlarmAllowed`、`batteryOptimizationIgnored`、`islandEnabled`、`islandMode`、`reminderEnabled`、`reminderCapsuleEnabled`、`serviceRunning`、`liveUpdateActive`、`islandVisible`、`reminderCount`、`nextTriggerAt`、`lastFires`、`suggestCustomCapsule`；只读 `Build`/`NotificationManager`/`Settings`/`PowerManager`/SharedPreferences，不联网、不含账号/密码/Cookie/课表/任务正文；`lastFires` 仅标题与投递元数据。
- **其它接口**：`Overlay.getStatus()` 增 `reminderCapsuleEnabled`/`reminderVibrationEnabled`/`oem`/`suggestCustomCapsule`；`Overlay.setReminderCapsuleEnabled({enabled})`；`Overlay.setReminderVibrationEnabled({enabled})`（默认 true）；`Clipboard.copy({text})`（原生写剪贴板，只写不读）；`Overlay.openBatteryOptimizationSettings()`→`{opened,reason?}`（`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`，失败回退应用详情；`reason`=`app_details`/`no_context`/`no_settings_activity`/`error`）；`Overlay.openExactAlarmSettings()`→`{opened,exactAlarmAllowed,reason?}`（`ACTION_REQUEST_SCHEDULE_EXACT_ALARM`+包名 Uri，失败回退；Android 11 及以下 `not_required`；`reason` 同上）；`openNotificationSettings` 由 `UpdateNotify` 提供（`reason` 可含 `not_allowed`）。电池/精确闹钟仅只读或跳设置，不申请 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`/新权限；`oem`/`suggestCustomCapsule` 为 Build 启发式，不接厂商 SDK。
- **通知 ID/渠道**：课程常驻 `HUD1`（`0x48554431`/`1213547569`）：系统胶囊模式用 `classup_live`，自定义/常规用 `classup_hud`；临时系统胶囊 `HUD3`（`0x48554433`/`1213547571`，`classup_live`，约 15 秒，`setOngoing`/`setAutoCancel`/`setRequestPromotedOngoing(true)`/反射 `setShortCriticalText`，优先「每日提醒/每周提醒/胶囊测试/时间提醒」否则标题前 7 字；点击 `ACTION_TRANSIENT_OPEN` 取消并开 App，「知道了」`ACTION_TRANSIENT_DISMISS` 仅取消；不启动 FGS）；普通通知 `classup-reminders`（开震动，默认；ID=notificationId/派生 `0x5245xxxx`，基址 `0x52450000`）或 `classup-reminders-silent`（关震动；仍 IMPORTANCE_HIGH、保留声音，仅不振动）；更新通知 `UNOT`（`0x554E4F54`，`classup-updates`）；JS 本地通知 `1..1,000,000,000`；`0x48554433` 与 `PENDING_OPEN_APP_REQUEST` 数值相同但命名空间不同，临时 PendingIntent `0x48554435`/`0x48554436`；临时胶囊与「测试胶囊」共用 `HUD3`，同时刻仅最新一条，多条同时到点可能只显示最后一条（卡片队列、普通通知逐条保留）。
- **Receiver**：`exported="false"`，监听 `BOOT_COMPLETED`/`MY_PACKAGE_REPLACED`/`TIME_SET`/`TIMEZONE_CHANGED`/`DATE_CHANGED`/`SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` 与显式 PendingIntent（闹钟、临时胶囊打开/知道了、普通通知知道了）；`ACTION_REMINDER_DISMISS` 按 extra id 取消；不接收外部显式 Intent；不联网。

| path | 条件（`capsuleRequested` 为真时按序成功即停） | 表现 |
|---|---|---|
| `card` | `overlayAllowed && suggestCustomCapsule` | 悬浮卡片（`showReminder`），约 12 秒、队列；启动/复用 FGS，**失败→普通通知**（不再走 system/system_fallback） |
| `system` | 系统模式、API 36+、通知可用、(`promotedAllowed` 或 `!overlayAllowed`) | 临时 `classup_live`（`HUD3`），约 15 秒；失败且悬浮窗可用→card，无悬浮窗→system_fallback |
| `card` | `overlayAllowed`（自定义/系统胶囊不可用） | 悬浮卡片；**失败→普通通知** |
| `system_fallback` | **未授悬浮窗**、API 36+、通知可用（系统胶囊模式不满足/系统路径失败） | 临时 `classup_live` 兜底；可能只显示普通通知/不可见 |
| `notification` | 以上均未成功、胶囊未请求，或**悬浮卡片尝试失败** | 普通通知 `classup-reminders`（开震动）/`classup-reminders-silent`（关震动），带「知道了」；卡片失败时保证至少有一条可见提醒 |

> `card` 出现两次：第 1 条面向 OEM/风险场景，第 3 条面向自定义/系统兜底；**卡片尝试失败后直接普通通知**，仅未授悬浮窗时才走 `system`/`system_fallback`；路径顺序即 `fire()` 的尝试顺序。

## 测试与验收结果（模拟器 + 真机，2026-12-19）

环境：`emulator-5554`（Google/Android 17/API 37）+ 真机 `OnePlus PLR110`（Android 17/API 37）；**最终构建 19:53**：`ClassUp-v1.4.2-debug.apk`（19:53:30）/`ClassUp-v1.4.2-unsigned.apk`（19:54:24），`aapt`=1.4.2/8，APK 内 assets `index-CiQCnMeY.js` / `index-CNVOI-uN.css`。模拟器权限基线 `POST_NOTIFICATIONS`/`POST_PROMOTED_NOTIFICATIONS`/`SYSTEM_ALERT_WINDOW`/`SCHEDULE_EXACT_ALARM` 均 allow；真机 19:32 包于 19:46:36 同签名 `-r` 安装。日志在 `.research/v142/`、`.research/real-qa/`（本机资产，不进仓库）。**19:53 包**在 19:32 基础上把「提醒震动」扩展到系统胶囊/悬浮卡片（原生 300ms Vibrator）+ 增加 `VIBRATE` 权限；其余为提醒震动开关、蓝奏云复制+跳转、原生剪贴板、引导提示去掉“点这里…”、滚动改为停在开头+双副本。

| 项 | 结果 |
|---|---|
| 构建 | `npx vue-tsc --noEmit` exit 0；`npm run build`/`sync` 成功（最终 assets `index-CiQCnMeY.js` / `index-CNVOI-uN.css`）；JDK 21 `:app:compileDebugJavaWithJavac`/`assembleDebug`/`assembleRelease` BUILD SUCCESSFUL；`aapt`=1.4.2/8，权限在 1.4.1 基础上新增 `VIBRATE`；`ClassUp-v1.4.2.apk` 签名包尚未生成 |
| 模拟器：UI/首装引导 | `v143-final2.log` **69/69 PASS**（19:53 包）：首装串行（指导→HUD→高精度→实时→更新）、高精度「去设置开启」→设置滚动/`.guide-target` 灰色脉冲/`guide-tip-precision`「高精度刷新」（无“点这里…”）→设置点「一键开启」→缺精确闹钟自动跳系统页、更新挂起、去自定义建议静态检查（无 `:suggest-custom`/`hud-suggest-hint`/`cd-alert-overlay`/`cd-switch-custom`）、设置「权限设置」5 按钮、意见反馈、提醒对话框无权限条、测试「弹出成功」、通知无停止动作 |
| 模拟器：实时引导 | `v144-final2.log` **57/57 PASS**（19:53 包）：实时询问条件/文案、不自动跳设置、设置滚动/灰色高亮/`guide-tip-liveupdate`「实时更新」（无“点这里…”）、点设置按钮才打开 `AppNotificationSettingsActivity`、授权返回 `promotedAllowed=true`、设置页保留/引导清除/更新挂起、暂不开启/已允许/自定义/HUD 未启用等边界 |
| 模拟器：课程滚动（布局） | `course-scroll-v147-2.log` **58/58 PASS**（19:32 包；滚动代码 19:53 未改）：周 1/2 节与每日/今日面板长文本仅溢出滚动、短文本静态、`title`/aria、双副本+clone、贴纸卡/紧凑卡（隐藏教师）、点击不挡、`reduced-motion` 静态、320/363px 与玻璃主题、备份恢复 |
| 模拟器：滚动节奏（19:53） | `v146-scroll-pause-start-test.mjs` **14/14 PASS**（`scroll-pause-start-final.log`）：`cycle` 双副本（clone aria-hidden，2 个轨道子项）；`marquee-cycle`；9 字课名位移 115px、总时长 10.95s（14px/s + 开头 25% 停顿 2.74s）；实测中位 14px/s；开头先停 2.92s（含 0.5s 延迟）→ 滚到 `-115px` → 回起点后停 2.77s 再移动；短名「体育」静态 |
| 模拟器：提醒震动/蓝奏云 | `v147-vibration-lanzou-test.mjs` **26/26 PASS**（`v147-final.log`，19:53 包）：设置「提醒震动」在「实时胶囊与悬浮提醒」默认开、说明三种路径均生效；关闭→`getStatus=false`+prefs；普通提醒走 `classup-reminders-silent`；开启→走 `classup-reminders`；系统胶囊到点 `classup_live`+`path=system` 且 `vibrator_manager` 出现 com.classup.app 305ms 震动记录；`VIBRATE` 已授予；「蓝奏云下载」紧邻「GitHub 仓库」；点击 toast「提取码已复制：7fhg，正在打开蓝奏云」并进入 Chrome；设置页无“点这里/点击这里” |
| 模拟器：回归 | `regression-final2.log` **68/68 PASS**（19:53 包）：权限设置 5 按钮、意见反馈（设置+菜单/无日志）、提醒添加/编辑仅通知/列表测试「弹出成功」/删除、诊断无权限按钮/无自定义推荐、常驻通知无停止动作 |
| 原生 E2E | `native-final2.log` **181/181 PASS**（19:53 包）：统一投递（系统仅 1 条 `classup_live`+`PROMOTED_ONGOING`/无 LocalNotifications）、`last_fires`、关闭/单条胶囊→`classup-reminders`+「知道了」、卡片、OEM 降级 `path=card`、无悬浮权限 `system_fallback`、冷进程、迁移 2→3；默认震动渠道行为保持 |
| 浏览器 | `v14-ui-test`（19:53 包，`v14-ui-final.log`）全过（含意见反馈/诊断/复制/蓝奏云提取码+跳转）；贡献者保留；更新冷却 28/28；`v14-update-attempt` 全通过（旧 `v14-update-limit-test` 未重置冷却的 4 项失败不计入） |
| 间歇复现（旧构建） | `intermittent-3.log` 16/16：无精确闹钟+后台→`mode=inexact`、`delayMs≈15.6s`、卡片失败→`path=notification`；有精确闹钟→`mode=exact`、`delayMs≈7ms`、`path=card` |
| 真机（OnePlus PLR110，19:32 包） | `v148-real-phone-new-features.mjs` **26/26 PASS**（`real-v148-2.log`，19:48；测试时 App 数据已是空课表/0 提醒——18:55 的安装/清数据早于本轮，用户此前 16 门课/2 条提醒见 `FINAL.md`，本轮未覆盖）：真实课表（示例 8 门）14 个滚动元素均 `cycle` 双副本+`marquee-cycle`；9s 轨迹实测「高等数学」开头停到 2.03s 才开始移动、位移 -50.75px（距离 51px）、5.15s 回到起点再停；高精度首次询问→去设置→设置滚动到目标（top 404，灰色脉冲 1.4s infinite）→tip「高精度刷新」→不跳系统设置→恢复高精度 true；提醒震动关/开：UI/`getStatus`/prefs 同步（`vibration_enabled`），结束恢复 true；「蓝奏云下载」紧邻 GitHub 仓库，点击 toast「提取码已复制：7fhg，正在打开蓝奏云」并跳 HeyTap 浏览器；用户数据键/HUD/提醒列表/appops 均未变 |
| 真机（OnePlus PLR110，`.research/real-qa/FINAL.md`，16:31/18:36 包） | 用户真实数据在机（**16 门真实课表/2 条提醒/学习通数据**；测试只读/最小交互、未覆盖全量、未重置用户数据）：真实 16 门课只读滚动/双周贴纸/真实点击编辑（`real-tap-result.json`：点课名打开编辑弹窗、取消后数据不变）PASS；高精度首次询问全链路 PASS；设置/意见反馈/诊断只读/无自定义建议 PASS；实时更新询问 SKIP（`promotedAllowed=true` 且 ColorOS adb 无 `MANAGE_APP_OPS_MODES` 不能改 appops；模拟器覆盖）；后台卡片本轮 SKIP（悬浮窗未授；当前 `path=system` 由用户 `aaa` 实证）；14:52 旧证据：已授精确闹钟+悬浮窗、电池优化未忽略时冷后台 `path=card`、延迟约 21s |

- **未单独验证**：通知点击打开 App（仅验证「知道了」广播）；`SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` 广播自愈；`force-stop` 后重开恢复；API<36/通知关闭回退普通通知；真机电池优化页跳转；系统胶囊真机呈现、其他 OEM、锁屏/Doze；1.4.1 胶囊矩阵未在 1.4.2 重跑；真机实时更新询问/后台卡片本轮 SKIP（模拟器覆盖/旧证据注明环境）；真机提醒震动仅验证开关/prefs，未排真实通知（模拟器验证双渠道）。
- **已覆盖但非真机**：实时更新询问、更新挂起/关闭设置后续跑、提醒震动双渠道+系统路径原生震动、课程滚动 320/363px/玻璃主题由模拟器覆盖；19:32 高精度引导/震动开关/蓝奏云+原生剪贴板已真机 `v148` 26/26；19:53 的胶囊/卡片原生震动由模拟器 `v147` 26/26 覆盖。

### 真机待验项

> 已真机验证（OnePlus PLR110/Android 17）：19:32 包的停在开头滚动、高精度引导、提醒震动开关、蓝奏云复制+跳转（`v148` 26/26）；16:31 包的真实 16 门课只读滚动/双周贴纸/点击编辑、高精度引导、设置/权限/意见反馈；14:xx 冷后台卡片（当时已授精确闹钟+悬浮窗、电池优化未忽略，延迟约 21s）。15:11 重装后用户真实课表/提醒在机；18:55 数据再次被重置（非本轮脚本；19:48 测试基线为空课表/0 提醒），本轮测试未覆盖用户数据。**19:53 包（增加胶囊/卡片原生震动+提示文案）未装真机**：测试结束时用户正在使用微信，未打断；由模拟器 `v147` 26/26 与 `native-final2` 181/181 覆盖。实时询问/后台卡片因 `promotedAllowed=true`/悬浮窗未授 SKIP。以下仍待验。

- [ ] 厂商系统胶囊呈现（Android 16+ 与一加流体云/OPPO/小米超级岛/vivo 原子岛/荣耀灵动胶囊/华为/三星等是否把临时 `classup_live` 显示为系统胶囊；不支持时退化）
- [ ] 真机 OEM 自动降级：`suggestCustomCapsule=true` 已授悬浮窗→卡片（启动失败→普通通知）；未授→`system`/`system_fallback`（仅 Android 15 及以下或通知关闭→普通通知）；UI 不再建议/提示自定义悬浮
- [ ] 真机锁屏/Doze/省电投递；冷进程到点唤醒；重启/改时间/时区/日期/覆盖安装/精确闹钟权限变化的广播自愈；`force-stop` 后重开恢复
- [ ] 非精确闹钟真机 Doze 实际延迟与 `delayMs` 一致性；1.4.1 覆盖升级（旧通知取消与迁移、无重复、引导再弹）
- [ ] 通知「知道了」锁屏/后台/多条；通知点击打开 App；普通通知渠道显示与关闭渠道后降级
- [ ] 真机实时更新首次询问链路（需 `promotedAllowed=false` 环境；模拟器已覆盖）；真机提醒震动真实通知渠道（模拟器已覆盖）；真机 320/363px 窄屏/字号与滚动观感（真实课表滚动已 PASS）

## 排查：时间提醒「一开始没成功、之后才到」

> 针对该反馈的代码/API 层排查，非某真机最终诊断（AOSP，即 Android 开源项目，条件待复核）；1.4.2 胶囊诊断+`last_fires` 用于下次钉死。

1. **不是没实现**：AOSP `Notification.hasPromotableCharacteristics()`（android-37.0）要求 `setRequestPromotedOngoing(true)`、`setOngoing(true)`、有 title、PromotableStyle（null/BigText/Call/Metric/Progress）、非 group summary、无自定义视图、非 colorized；临时通知满足（BigTextStyle+promoted+ongoing+title+autoCancel）；模拟器系统回写 `FLAG_PROMOTED_ONGOING`，出现 `PROMOTED_ONGOING`、`shortCriticalText`。API 层资格成立；真机是否渲染为流体云/胶囊由 SystemUI/厂商决定。
2. **1.4.1 门控**：到点仅在「启用实时胶囊」（系统模式）或「课前悬浮提醒/自定义模式」开启时显示胶囊；全关只发 LocalNotifications 系统通知。
3. **精确闹钟/Doze 延迟 + 后台 FGS 限制（已模拟器复现，最吻合「有时能弹、大部分不弹」）**：Android 14+ 对 targetSdk 33+ 应用默认不授 `SCHEDULE_EXACT_ALARM`（Android 13 及以下默认授予、可被用户撤销）；未授权/被撤销时降级 `setAndAllowWhileIdle`，Doze/省电下延迟（实测 `delayMs≈15.6s`）；更关键的是 Android 12+ 后台启动前台服务需要精确闹钟广播豁免，未授权时 `showReminder` 启动 FGS 失败 → 卡片弹不出；有精确闹钟时同场景 `delayMs≈7ms`、`path=card`。修复前卡片失败后改走临时系统通知（OEM 可能不显示且 15 秒消失）；修复后直接发普通通知（保证可见）并在诊断页解释，设置 →「权限设置」可一键开精确闹钟+悬浮窗。1.4.2 `last_fires` 记 `plannedAt`/`at`/`delayMs`/`mode`（`exact`/`inexact`）。
4. **OEM/实时更新**：`promotedAllowed=false` 可能只显示普通通知；即使允许，部分厂商（尤其 OnePlus/ColorOS 流体云）也可能不提升第三方 `PROMOTED_ONGOING`；1.4.2 `suggestCustomCapsule`（API<36/未允许/OEM oneplus/oppo/xiaomi/vivo/honor/huawei/samsung）**保留用于原生自动 OEM 卡片兜底**（已授悬浮窗时直接走卡片）；**UI 不再建议/推荐自定义悬浮**（HudPrompt 系统胶囊主按钮、自定义中性；设置/诊断/guide 无建议），诊断页显示最近路径与「为什么没弹胶囊？」。
5. **如何确认**：设置→胶囊诊断看权限（通知/实时更新/悬浮窗/精确闹钟/电池优化）与「为什么没弹胶囊？」+最近 5 次 `plannedAt`/延迟/路径；`delayMs` 大且 `mode=inexact` + `path=notification`（`overlayAllowed=true`）→ 精确闹钟/后台 FGS 限制导致卡片失败；`path=system` 但真机看不到→OEM 不提升/未允许实时更新，改用自定义悬浮并授悬浮窗；`path=system_fallback`→未授悬浮窗；`path=notification` 且 `capsuleRequested=false`→检查总开关/单条开关；完全无记录且本地通知没到→查精确闹钟/电池优化/通知权限。1.4.1 无历史记录无法回溯；1.4.2 起留证。

## 已知限制与未验证项

- **未实现**：稍后提醒（snooze）、自定义铃声/振动、重复提醒例外（跳过某次/节假日）、CI；提醒用系统默认声音/振动，重复按每天/每周。`OverlayService` 仍按通知/胶囊/卡片混在一起，尚未拆分（技术债）。高精度设置无关闭开关：开启后如需回退低功耗，可在系统设置撤销「闹钟和提醒」或等待后续版本恢复关闭入口。
- **真机未验证**：系统胶囊呈现与 OEM 降级、悬浮卡片锁屏/Doze/后台稳定性、冷进程唤醒、`BOOT_COMPLETED`/`TIME_SET`/`TIMEZONE_CHANGED`/`DATE_CHANGED`/`MY_PACKAGE_REPLACED`/精确闹钟权限变化广播自愈、非精确闹钟实际延迟、`force-stop` 后恢复；诊断页仅最近 5 次，不代表系统胶囊真实呈现。
- **系统胶囊/OEM**：Android 16+ 只是前提，是否显示为流体云/超级岛/原子岛由系统/厂商决定；OnePlus 流体云等专用 SDK/白名单未接入；不支持时退化普通通知或自定义悬浮。**时间提醒的系统胶囊路径只发约 15 秒临时 `classup_live` 通知，部分系统上可能只表现为普通通知或不可见**；`shown=true` 只代表提交请求，不代表系统真实呈现。`suggestCustomCapsule` 为 Build 启发式，不保证所有 ROM 一致；OEM 降级只在已授悬浮窗时弹卡片；未授权 Android 16+ 仍发临时系统胶囊（可能仅普通通知），Android 15 及以下或通知不可用才回退普通通知；**卡片启动失败直接普通通知**。
- **单临时通知槽位**：系统胶囊路径与「测试胶囊」共用 `HUD3`，多条同时到点可能只显示最后一条；普通通知按 `notificationId` 逐条保留。
- **旧版迁移**：仅升级后首次打开 App 执行；从未打开则旧排程可能按 1.4.1 触发一次；依赖 `classup.reminders.scheduleVersion`，清数据/重装不保留提醒。
- **排程同步**：前端在启动、增/改/删提醒、回前台全量同步；强行停止/长期未打开时原生列表可能过期；`force-stop` 清闹钟；同步失败会回滚并提示/记诊断，旧排程可能继续到点一次。
- **精确闹钟（关键）**：未授权降级非精确，Doze/省电可能延迟；**后台弹悬浮卡片依赖精确闹钟广播的 FGS 启动豁免**，未授权时后台卡片启动失败→直接普通通知（不再只发可能不可见的临时胶囊）；请引导用户开启「闹钟和提醒」+悬浮窗。Android 14+ 撤销权限会杀 App 进程，重授后监听 `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` 对账；广播未送达/ROM 限制时重开 App 或下次同步切回；**真机 OnePlus 冷后台实测到点延迟约 21s（电池优化未忽略）**，建议同时忽略电池优化；真机系统胶囊呈现待验。
- **普通通知**：依赖 `POST_NOTIFICATIONS` 与 `classup-reminders`/`classup-reminders-silent` 渠道；关闭通知权限/渠道后若胶囊/卡片也不可用则无可见提醒（`last_fires` 记 `shown=false`）；「提醒震动」对三条路径统一生效：普通通知切换两个渠道，胶囊/卡片由原生 Vibrator 振动；关闭后全部不震动；不能关闭系统通知声音（需在系统通知设置/渠道中调整）。
- **权限入口**：系统设置页由 ROM 提供，部分厂商无法直达或名称不同；失败回退应用详情；**所有权限打开已收口到 设置 →「权限设置」**，提醒/诊断/首次询问不再自动跳系统设置；真机跳转结果未验证；不申请 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`。
- **诊断数据**：仅最近 5 条、仅本机 `SharedPreferences`、不联网不上报；卸载/清数据丢失。
- 其余 1.4.1/1.4.0 限制不变（学习通非官方只读、GitHub 未认证限流、小组件/后台通知延迟、开屏页为 App 内页面等），见 [README.md](../README.md)、[RELEASE-1.4.1.md](RELEASE-1.4.1.md)、[RELEASE-1.4.0.md](RELEASE-1.4.0.md)。

## 构建、签名与上传

JDK（`build.ps1` 优先查找 JDK 21，找不到时接受本机 21–24）；仓库不再固定本机 JDK 路径、不用 foojay：可用 `.\build.ps1 -Release`（自动设 `JAVA_HOME`）、终端 `JAVA_HOME`、用户级 `%USERPROFILE%\.gradle\gradle.properties` 的 `org.gradle.java.home` 或 Android Studio Gradle JDK。

```powershell
npm install; npm run sync
cd android; .\gradlew.bat clean :app:assembleRelease --console=plain   # 或 .\build.ps1 -Release
```

`debug.bat`/`release.bat` 会先执行 `npm run sync` 再调用 Gradle；产物在 `android/app/build/outputs/apk/`（debug 为 `debug/app-debug.apk`，release 为 `release/app-release-unsigned.apk`），不复制到根目录。`.\build.ps1 -Release` 会把未签名包复制到根目录并命名 `ClassUp-v1.4.2-unsigned.apk`；用与旧版本相同的 release keystore/alias 签名后输出 `ClassUp-v1.4.2.apk`。

```powershell
$env:JAVA_HOME='<JDK 21 路径>'; $bt='<Android SDK build-tools 路径>'
$env:CLASSUP_KS_PASS='<keystore 密码>'; $env:CLASSUP_KEY_PASS='<key 密码>'
& "$bt\zipalign.exe" -f -p 4 android\app\build\outputs\apk\release\app-release-unsigned.apk ClassUp-v1.4.2-aligned.apk
& "$bt\apksigner.bat" sign --ks '<keystore 路径>' --ks-key-alias '<alias>' --ks-pass env:CLASSUP_KS_PASS --key-pass env:CLASSUP_KEY_PASS --out ClassUp-v1.4.2.apk ClassUp-v1.4.2-aligned.apk
Remove-Item Env:CLASSUP_KS_PASS, Env:CLASSUP_KEY_PASS
```

验证（独立代码块；`$bt` 按本机 build-tools 路径替换，如 `36.0.0`）：

```powershell
$bt = '<Android SDK build-tools 路径，如 ...\build-tools\36.0.0>'
& "$bt\apksigner.bat" verify --verbose --print-certs ClassUp-v1.4.2.apk
& "$bt\aapt.exe" dump badging ClassUp-v1.4.2.apk
& "$bt\aapt.exe" dump permissions ClassUp-v1.4.2.apk
```

期望 `versionCode='8' versionName='1.4.2'`。权限在 1.4.1 基础上新增 `VIBRATE`：`INTERNET`、`CAMERA`、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`、`POST_NOTIFICATIONS`、`POST_PROMOTED_NOTIFICATIONS`、`SYSTEM_ALERT_WINDOW`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`VIBRATE`；合并清单另含库自带 `WAKE_LOCK`、`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`；无新增。`mapping.txt` 位于 `android/app/build/outputs/mapping/release/mapping.txt`。

> 排障：`:capacitor-android:compileReleaseJavaWithJavac` 报 `JdkImageTransform`/`core-for-system-modules.jar`/`jlink executable ...\.vscode\extensions\redhat.java-...\jre\...\bin\jlink.exe does not exist` 或 `Invalid Java installation` = Gradle 选到 VS Code JRE 或非 JDK 21；用 `.\build.ps1` 或设 JDK 21。**AS Generate Signed APK 失败**：确认 IDE Gradle JDK 非 VS Code Red Hat JRE 25/Android Studio 自带 JetBrains Runtime（JBR）25；到 `Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK` 选 JDK 21；若当前为 `Gradle local Java home`（`android/.idea/gradle.xml` 的 `#GRADLE_LOCAL_JAVA_HOME`），检查被忽略的 `android/.gradle/config.properties` 的 `java.home` 是否仍指向旧 JRE，改为 JDK 21 后重新 Sync；勿把 `org.gradle.java.home` 提交进仓库。

**上传 Release**：1) 确认 `npm run build`、`:app:assembleDebug`、`:app:assembleRelease` 通过；2) 按清单完成模拟器/真机验证并如实记录；3) **提交 1.4.2 全部改动（含新文档）**；若 GitHub 无 `v1.4.1` tag/Release，将 1.4.1 视为未发布历史版本（按上一公开版本 1.4.0 调整版本状态/升级验收），**不要给 1.4.2 代码补打 `v1.4.1` tag**；4) 打 `v1.4.2` Tag、推送（`git ls-remote --tags origin v1.4.1` 确认、`git tag v1.4.2`、`git push origin main v1.4.2`）；5) GitHub 新建 Release，上传签名 `ClassUp-v1.4.2.apk` 并填下方说明；6) 确认 `https://api.github.com/repos/051nt-team/ClassUp/releases/latest` 返回 `tag_name: v1.4.2`，用 1.4.1 包（若已发布）检查更新/后台通知可发现 1.4.2。

### 发布说明草稿

```markdown
## ClassUp 1.4.2
### 新增
- 时间提醒改原生统一投递：到点只在「系统实时胶囊 / 自定义悬浮卡片 / 普通提醒通知」中走一条路径，不再同时发两套通知，也没有秒级偏差
- 新增「胶囊诊断」页：查看设备/权限/开关/服务/排程状态与最近 5 次到点记录（含延迟与路径），**「为什么没弹胶囊？」自动解释**，可测试系统胶囊/悬浮/时间提醒、模拟课前/上课中/课间、一键恢复真实课表（权限打开统一在设置「权限设置」）
- 新增「时间提醒胶囊」独立开关（默认开启），单条提醒可关闭胶囊仅发普通通知；添加提醒检查通知/精确闹钟/电池优化/悬浮窗；提醒支持编辑、单条胶囊开关与测试一次
- **UI 不再建议/推荐自定义悬浮**（HudPrompt 系统胶囊为主按钮、自定义中性；设置/诊断/使用指导无 OEM 建议或切换入口；原生 `suggestCustomCapsule` 与自动 OEM 卡片兜底保留）；未允许实时更新或 OEM 风险时已授悬浮窗权限改用悬浮卡片（**启动失败→普通通知**）；未授悬浮窗权限时 Android 16+ 走临时系统胶囊兜底（可能只显示普通通知或不可见），系统不支持或通知不可用时回退普通通知
- 首次引导改版：高精度刷新首次询问「去设置开启」→设置滚动+灰色闪动指引 `.guide-target`/`guide-tip-precision`「高精度刷新」（无“点这里…”），设置点「一键开启」才保存并缺权限自动跳「闹钟和提醒」；新增实时更新首次询问（条件/「去设置开启」→设置滚动/灰色高亮「实时更新」+`guide-tip-liveupdate`「实时更新」，不自动跳系统设置）；启动串行加入高精度/实时更新；权限打开统一到设置「权限设置」，移除提醒权限条/诊断权限按钮/自动跳设置；课程长文本溢出滚动（停在开头→慢速移动→再次显示开头→暂停）；1 节紧凑卡隐藏教师、贴纸占顶部小条；新增「提醒震动」开关（默认开，仅普通提醒通知，关=不震动渠道）；设置「蓝奏云下载」紧邻 GitHub 仓库，点击复制提取码并跳转蓝奏云；新增原生 Clipboard 插件
- 使用指导升到 1.4.2；构建清理：不再固定本机 JDK 路径、移除 foojay、优先使用 JDK 21（找不到时接受 21–24）
### 说明
- 系统胶囊需 Android 16+ 并允许「实时更新」；自定义悬浮需「显示在其他应用的上层」权限；高精度刷新需「闹钟和提醒」；权限均可在 设置 →「权限设置」一键打开；样式由系统与厂商决定
- 未授通知/精确闹钟权限或省电策略可能使提醒延迟或无法显示；**后台稳定弹悬浮卡片需精确闹钟+悬浮窗**，缺失时改发普通通知并在胶囊诊断说明；可在「设置 → 实时胶囊与悬浮提醒 → 胶囊诊断」查看实际路径与延迟
- 1.4.1 及之前的本地提醒在升级后首次打开 App 时自动取消旧排程并迁移到原生排程；暂未实现：稍后提醒、自定义铃声、重复提醒例外、CI；自定义悬浮胶囊改版仅有方案（`docs/CUSTOM-CAPSULE-REDESIGN.md`，未包含在本版）
- 蓝奏云备用下载：https://wwbng.lanzouq.com/b01jtn2dhg 提取码 7fhg（设置 → 应用与更新「蓝奏云下载」紧邻「GitHub 仓库」，点击自动复制提取码并跳转）
```

## 贡献者

感谢以下重要贡献者（排名不分先后）：[Tookiiiii](https://github.com/Tookiiiii)、[LHM1024](https://github.com/LHM1024)。
