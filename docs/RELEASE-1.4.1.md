# ClassUp 1.4.1 发布指南

> **归档**：本指南对应 ClassUp 1.4.1（历史）；当前版本见 [1.4.2 发布指南](RELEASE-1.4.2.md)。文中的「外观/关于」旧称、双通知、旧 `GUIDE_VERSION` 与旧 JDK 路径均为当时事实，不代表当前版本。

本指南用于发布 **ClassUp 1.4.1**：时间提醒到点支持在灵动岛/悬浮提醒中显示（系统胶囊或自定义悬浮卡片）、设置页新增「测试胶囊」按钮、原生提醒胶囊排程与同步接口。

> 本文档按原生/前端最终实现与 **Android API 37 模拟器**验证结果编写；厂商系统胶囊呈现、App 冷进程到点唤醒、系统广播自愈等**尚未完成真机验证**，相关结论见「模拟器（API 37）验证记录」与「已知限制与未验证项」，发布前请按验收清单实测并如实更新。

## 版本状态

| 项目 | 值 |
|---|---|
| 应用版本 | `package.json` → `1.4.1` |
| Android 版本 | `android/app/build.gradle` → `versionName "1.4.1"` / `versionCode 7` |
| applicationId | `com.classup.app` |
| 上一公开版本 | `1.4.0`（`versionCode 6`） |
| 建议 Git Tag | `v1.4.1` |
| 目标签名包名 | `ClassUp-v1.4.1.apk` |

`versionCode 7` 高于 1.4.0 的 `6`，可直接覆盖升级；1.4.0 用户可通过应用内检查更新或后台摘要通知发现 1.4.1。1.4.0 的发布指南保留在 [docs/RELEASE-1.4.0.md](RELEASE-1.4.0.md)。

## 新增与变更

### 时间提醒到点显示胶囊/悬浮提醒

- 原有一次性/每天/每周时间提醒**仍会发送系统本地通知**（由 `@capacitor/local-notifications` 负责），现在到点时还会额外尝试显示胶囊/悬浮提醒：
  - **系统胶囊模式**：Android 16+（API 36+）、已开启「实时胶囊」且模式为系统胶囊，并且通知可用时，发送一条临时 `classup_live` 通知（约 15 秒后自动取消；是否显示为系统胶囊/流体云/超级岛等由系统与厂商决定）。
  - **自定义悬浮模式**：已授予悬浮窗权限，且已开启自定义悬浮胶囊或课前悬浮提醒时，弹出一张悬浮卡片（约 12 秒自动消失，可拖动、可点「知道了 / 打开 App」，多条时排队依次播放）。
  - 两种条件都不满足（未开启对应开关、无权限、系统不支持）时跳过胶囊/悬浮提醒，只保留系统本地通知，不崩溃。
- **双通知为有意保留**：系统本地通知负责通知栏留痕与兼容所有机型，胶囊/悬浮提醒负责醒目展示；两者由不同机制调度（LocalNotifications 与原生 AlarmManager），实际触发时间可能有秒级差异。
- 到点标题为提醒内容，副文为「时间提醒 · 时间到了 / 每日提醒 / 每周提醒」。

### 原生排程与同步

- 新增 `ReminderCapsuleScheduler`（Android 原生，独立 `classup_reminder_capsules` SharedPreferences 保存提醒事件：`id / title / datetime / repeat / nextAt`）：
  - 整个提醒列表只维护**一个** AlarmManager 闹钟，触发点取所有事件中最早的 `nextAt`（固定 requestCode `0x52454D41` + `FLAG_UPDATE_CURRENT` 覆盖旧闹钟，不叠加）；优先使用精确闹钟（`setExactAndAllowWhileIdle`），未授予或撤销 `SCHEDULE_EXACT_ALARM` 时自动降级为 `setAndAllowWhileIdle` 非精确排程（可能延迟，但不丢失）；
  - 支持一次性、每天、每周提醒；一次性要求 `datetime` 晚于当前时间；daily 只取时分秒、从今天起算（不晚于当前时间则 +1 天）；weekly 只取星期几与时分秒、从本周（含今天）起算（不晚于当前时间则 +7 天）；时间按设备本地时区解释，跨夏令时保持本地墙钟。重复提醒触发后推进并重排下一次；到点时先取出 `nextAt <= now + 1s` 的事件，**先落盘（消费一次性、推进重复项）再展示**，即使通知/卡片异常或进程随后被杀也不会重放同一条提醒；
  - 开机、应用更新、系统时间/时区/日期变化后由嵌套的 `ReminderCapsuleScheduler$Receiver` 重新对账（`reconcile`）：按当前本地时区重算 daily/weekly 的 `nextAt`、丢弃已过期的一次性事件并重排；同一 Receiver 也处理临时胶囊的「打开 App」与「知道了」动作；
  - 默认最多保留 100 条有效事件（按 `nextAt` 升序取最早 N 条），同一 `id` 只保留第一条有效项；列表为空时取消闹钟；非法（缺 id、时间无法解析）或已过期的一次性提醒跳过；提醒标题为空时回退为「时间提醒」。
- `OverlayPlugin` 新增：
  - `syncReminderCapsules({ reminders: [{ id, title, datetime, repeat }] })` → `{ scheduled, nextTriggerAt }`：用前端传来的完整提醒列表全量替换原生排程，不抛异常；
  - `testCapsule({ mode?: 'system' | 'custom' })` → `{ shown, mode, needsOverlayPermission, reason, promotedAllowed, liveUpdateSupported, notificationsEnabled }`：按模式立即发一条测试胶囊/悬浮卡片。
- App 在以下时机把提醒列表同步给原生：启动（`onMounted`）、添加提醒成功后、删除提醒后、回到前台时（`refreshOnForeground`）。同步失败只记诊断日志（`hud-reminder-capsule-sync-failed`）/忽略，不影响提醒的本地保存与系统本地通知。
- `OverlayService` 新增临时提醒通知能力：`showTransientReminderCapsule(context, title, body, durationMs)` / `cancelTransientReminderCapsule(context)`。使用独立通知 ID `0x48554433`（`HUD3` / 十进制 `1213547571`，不复用课程常驻 `0x48554431` / `1213547569` 与前台服务通知）、`classup_live` 渠道、`setOngoing(true)`、Android 16 Live Updates 反射（`setRequestPromotedOngoing(true)`；`setShortCriticalText` 优先取「每日提醒 / 每周提醒 / 胶囊测试 / 时间提醒」，否则取标题前 7 字）；默认 15 秒（允许 1–60 秒），用 `setTimeoutAfter` + 主线程 Handler 双保险自动取消；点击通知（`ACTION_TRANSIENT_OPEN`，取消并打开 App）或点「知道了」（`ACTION_TRANSIENT_DISMISS`，仅取消）由 `ReminderCapsuleScheduler$Receiver` 处理；**不启动前台服务**，避免 Android 12–17 后台启动 FGS 限制。通知权限/渠道被关闭或提交失败时返回 `false`，不崩溃。
- 前端 `hud.ts` 的 `syncHudReminderCapsules` 在传入空数组时清空原生排程；`testHudCapsule(mode='system')` 在非原生环境返回 `{shown:false, mode, reason:'unsupported', ...}`，原生异常返回 `reason:'error'`，均不 throw。

### 测试胶囊按钮

- 「设置 → 实时胶囊与悬浮提醒」的按钮区新增「测试胶囊」按钮，用于快速检查权限与显示效果（系统约 15 秒 / 自定义约 12 秒示例）：
  - 系统模式：提示标题「ClassUp 胶囊测试」、副文「时间提醒示例 · 约 15 秒后消失」；系统不支持（API < 36）时返回 `reason="unsupported"` 并提示改用自定义悬浮；通知权限/`classup_live` 渠道被关闭时返回 `reason="notifications_disabled"` 并先引导授权；提交失败返回 `reason="notification_post_failed"`；系统未允许「实时更新」（`promotedAllowed=false`）时仍会发通知，但前端会提示可能只显示普通通知并引导去「系统实时更新设置」。系统模式测试**不要求实时胶囊开关或系统实时更新开关已打开**，只验证系统/通知能力；未传 `mode` 时按当前 `islandMode` 测试。
  - 自定义模式：提示标题「ClassUp 胶囊测试」、副文「时间提醒示例 · 约 12 秒后消失」；未授予悬浮窗权限时返回 `needsOverlayPermission=true, reason="no_overlay_permission"`，前端跳转授权流程并提示授权后重试；已授权则调用 `OverlayService.showReminder` 弹悬浮卡片，`shown` 反映服务启动是否成功（失败 `reason="service_start_failed"`）。
  - 点击期间按钮禁用防重入；失败写入 HUD 错误提示与诊断日志（`hud-capsule-test-failed`），不破坏原有开关与授权流程。

### 使用指导、设置与导航

- `src/guide.ts` 的「桌面小组件与提醒」（第 8 步）与「设置与更新」（第 9 步）两步文案补充「时间提醒到点也会在灵动岛/悬浮提醒中显示」「设置里可测试胶囊」；`GUIDE_VERSION` 保持 `1.4.0`，不触发已读用户再次自动弹引导（详见「首次打开与引导版本说明」）。
- 菜单与页面改名：底部三横杠菜单项与页面标题「外观」改为「设置」；页面内底部原「设置」区块改名「应用与更新」（原「关于」在 1.4.0 改名「设置」，1.4.1 为避免与页面标题重复再改「应用与更新」）。界面中不再出现「外观」「关于」；设置面板 `aria-label` 同步为「设置」，引导步骤标题改为「设置与更新」。
- 版本号：`1.4.1` / `versionCode 7`。

### 涉及文件

| 文件 | 变更 |
|---|---|
| `android/app/src/main/java/com/classup/app/ReminderCapsuleScheduler.java` | **新增**：提醒事件存储、下一次触发时间计算、AlarmManager 精确/降级排程、到点分发、嵌套 `Receiver` 处理开机/更新时间/时区/应用更新对账 |
| `android/app/src/main/java/com/classup/app/OverlayService.java` | 新增 `showTransientReminderCapsule` / `cancelTransientReminderCapsule`；临时 `classup_live` 通知约 15 秒自动取消；测试与时间提醒共用；保留原有前台服务/课程胶囊/悬浮卡片逻辑 |
| `android/app/src/main/java/com/classup/app/OverlayPlugin.java` | 新增 `syncReminderCapsules`、`testCapsule`；错误边界保持「不崩溃、返回原因」 |
| `android/app/src/main/AndroidManifest.xml` | 注册 `.ReminderCapsuleScheduler$Receiver`（`exported="false"`；监听 `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` / `TIME_SET` / `TIMEZONE_CHANGED` / `DATE_CHANGED`）；不新增权限 |
| `src/hud.ts` | 新增 `HudReminderCapsuleEntry`、`HudReminderCapsuleSyncResult`、`HudCapsuleTestResult` 类型与 `syncReminderCapsules` / `testCapsule` 插件声明；导出 `syncHudReminderCapsules`、`testHudCapsule`（浏览器/非原生安全降级） |
| `src/App.vue` | 启动/添加/删除提醒/回前台同步提醒胶囊；设置页 HUD 区新增「测试胶囊」按钮与交互；更新时间提醒与 HUD 说明文案；保留 `<h3>应用与更新</h3>` 与贡献者 |
| `src/guide.ts` | 只改「桌面小组件与提醒」「设置与更新」两步文案；`GUIDE_VERSION` 仍为 `1.4.0` |
| `package.json` / `package-lock.json` | 版本 `1.4.0` → `1.4.1`（lock 文件顶层与 `packages[""]` 两处） |
| `android/app/build.gradle` | `versionCode 6` → `7`，`versionName "1.4.0"` → `"1.4.1"` |
| `README.md` / `docs/JAVA-AUDIT.md` / `docs/RELEASE-1.4.1.md` | 同步功能、限制、审计与发布说明 |

> `OverlayPlugin` 沿用 1.4.0 的显式注册方式，不需要在 `MainActivity` 新增插件注册；`OverlayScheduler` 的既有逻辑不改动（`ReminderCapsuleScheduler` 只读取其权限/开关判定，不接管课程胶囊排程）。

## 首次打开与引导版本说明

- `src/guide.ts` 的 `GUIDE_VERSION` 仍为 **`1.4.0`**，本次只更新步骤文案：
  - **已读过 1.4.0 引导的用户**（`localStorage['classup.guide.seen'] === '1.4.0'`）：升级到 1.4.1 后**不会再次自动弹出**引导；可在更多菜单「使用指导」或「设置 → 应用与更新 → 使用指导」手动回放，回放时看到更新后的文案。
  - **全新安装用户**：首次启动会看到更新文案的 9 步引导；完成或跳过后写入 `classup.guide.seen = '1.4.0'`，之后不再自动弹出。
  - **从 1.3.0 或更早版本升级的用户**：仍未读过 1.4.0 引导，因此会按 1.4.0 的既有逻辑自动展示一次（文案为 1.4.1 更新后的版本）。
- 启动弹层顺序保持不变：开屏页（如开启）→ 首次使用指导 → 实时胶囊首次询问 → 新版本更新弹窗，严格串行。
- 升级不会清空已有提醒、课表或个性化设置；升级后首次启动会把本地提醒列表同步给原生 `ReminderCapsuleScheduler`。若之前未授予通知权限或精确闹钟权限，旧提醒的系统通知/胶囊提醒可能延迟或无法显示，可在系统设置中补授权后重新打开 App（或使用「测试胶囊」自查）。

## 构建与签名

构建统一使用 **JDK 21**；仓库已移除强制 Java 25 的 `android/gradle/gradle-daemon-jvm.properties`。

```powershell
npm install
npm run sync

$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'
cd android
.\gradlew.bat clean :app:assembleRelease --console=plain
```

根目录的 `debug.bat` / `release.bat` 会先执行 `npm run sync`（构建并同步前端到 `android/`）再调用 Gradle，避免打进旧前端产物；`sync-android.bat` 仍为 `npm install` + `npm run sync`（只同步、不打包）。

使用与旧版本相同的 release keystore 签名，输出 `ClassUp-v1.4.1.apk`；签名命令同 [docs/RELEASE-1.3.0.md](RELEASE-1.3.0.md) 第 1 节（把文件名换成 1.4.1）。验证：

```powershell
$bt = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
& "$bt\apksigner.bat" verify --verbose --print-certs ClassUp-v1.4.1.apk
& "$bt\aapt.exe" dump badging ClassUp-v1.4.1.apk | Select-Object -First 1
& "$bt\aapt.exe" dump permissions ClassUp-v1.4.1.apk
```

期望 `versionCode='7' versionName='1.4.1'`；权限集合与 1.4.0 一致（`INTERNET`、`CAMERA`、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`、`POST_NOTIFICATIONS`、`POST_PROMOTED_NOTIFICATIONS`、`SYSTEM_ALERT_WINDOW`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`），未新增权限。发布前在 `mapping.txt` 抽查 `ReminderCapsuleScheduler`、`ReminderCapsuleScheduler$Receiver`、`OverlayPlugin`、`OverlayService` 及 `syncReminderCapsules` / `testCapsule` / `showTransientReminderCapsule` 等方法保留（现有 `-keep class com.classup.app.**` 已覆盖）。

> 若 Gradle 在 `:capacitor-android:compileReleaseJavaWithJavac` 报 `JdkImageTransform` / `core-for-system-modules.jar` / `jlink executable ...redhat.java... does not exist`：根因是 Gradle 自动选到了 VS Code Java 扩展自带 JRE（缺少 jlink）或其他非 JDK 21 的 Java。请确保 Gradle 使用 JDK 21（`JAVA_HOME` 或本机 `~/.gradle/gradle.properties` 的 `org.gradle.java.home`），或直接使用项目根目录的 `.\build.ps1`（会自动选择 JDK 21）。
>
> **Android Studio 的 Generate Signed APK 失败**：先确认 IDE 的 Gradle JDK 不是 VS Code Red Hat JRE 25 或 Android Studio 自带 JBR 25。IDE 的 Gradle JDK 会覆盖 `gradle.properties`；若 `android/.idea/gradle.xml` 为 `#GRADLE_LOCAL_JAVA_HOME`，检查被忽略的 `android/.gradle/config.properties` 中 `java.home` 是否还指向旧 JRE（应改为 JDK 21 路径），或直接在 `Settings → Build Tools → Gradle → Gradle JDK` 选 JDK 21 后重新 Sync。`android/gradle.properties` 的 `org.gradle.java.home` 属机器相关配置，不要提交。

## 签名包验收清单

> 以下清单针对签名包与真机复核；Android API 37 模拟器已覆盖的基本路径见下节「模拟器（API 37）验证记录（非真机）」。

### 版本、设置与引导

- [ ] 底部菜单项与页面标题显示「设置」；页面内区块显示「应用与更新」；界面中不再出现「外观」「关于」；贡献者 Tookiiiii、LHM1024 仍在
- [ ] `aapt dump badging` 显示 `versionCode='7' versionName='1.4.1'`；权限集合与 1.4.0 一致，无新增权限
- [ ] 已读过 1.4.0 引导的设备（`classup.guide.seen = 1.4.0`）升级 1.4.1 后启动：**不再自动弹出**使用指导
- [ ] 全新安装/清除数据后启动：自动弹出更新文案的 9 步引导；完成后写入 `classup.guide.seen = 1.4.0`，再次启动不弹
- [ ] 「桌面小组件与提醒」「设置与更新」两步文案提到「时间提醒到点也会在灵动岛/悬浮提醒中显示」「设置里可测试胶囊」，与实际入口一致；引导中菜单项写「设置」
- [ ] 手动回放「使用指导」能看到更新后的文案
- [ ] 启动弹层顺序仍为 开屏（如开启）→ 使用指导 → 实时胶囊首次询问 → 新版本更新弹窗，待弹更新不丢失、不被盖住

### 时间提醒 → 系统胶囊（Android 16+）

- [ ] 前置：Android 16+ 设备，通知权限已授予，已开启「实时胶囊」且模式为「系统胶囊」，系统允许本应用「实时更新」
- [ ] 添加一条 1–2 分钟后到点的一次性提醒；到点同时出现系统本地通知与临时 `classup_live` 通知；在支持的系统上呈现为系统胶囊/流体云等，约 15 秒后自动消失
- [ ] 用 `adb shell dumpsys notification --noredact` 可在到点后看到 `classup_live` 渠道、提醒标题与「时间提醒 · 时间到了」副文；约 15 秒后该通知被取消
- [ ] 点击临时通知可回到 App；若通知带「知道了」操作可提前取消
- [ ] 课程常驻胶囊不被临时提醒通知覆盖或误取消；系统胶囊模式走 `classup_live`，自定义/常规走 `classup_hud`，另有 FGS 常驻通知；临时通知消失后课程胶囊仍正常
- [ ] 每天/每周提醒：到点触发后下一次排程正确（次日/下周同一时刻），重复触发正常；删除提醒后不再触发
- [ ] 不支持的系统（非 Android 16+ 或未允许实时更新）：不显示系统胶囊，不崩溃，仍保留系统本地通知；必要时提示改用自定义悬浮
- [ ] 未开启实时胶囊且模式不是系统胶囊（同时不满足自定义悬浮条件）时：到点只发系统本地通知，不弹临时 `classup_live` 通知

### 时间提醒 → 自定义悬浮卡片

- [ ] 前置：已授予悬浮窗权限，已开启自定义悬浮胶囊或课前悬浮提醒
- [ ] 添加一条 1–2 分钟后到点的提醒；到点除系统本地通知外，顶部弹出悬浮卡片，显示提醒内容与「时间提醒 · 时间到了」副文，约 12 秒自动消失
- [ ] 卡片可拖动；点「知道了」立即消失；点「打开 App」回到 App；连续两条提醒依次排队播放
- [ ] 未授予悬浮窗权限时：不弹卡片、不崩溃，仍保留系统本地通知
- [ ] 系统胶囊条件与自定义条件同时不满足时仅保留系统本地通知，不出现空服务/崩溃

### 排程与同步

- [ ] 启动 App 后添加/删除提醒，原生排程同步（可通过再次触发或 `dumpsys alarm` 观察）；同步失败不影响提醒本地保存与系统通知
- [ ] 一次性提醒到点后不再触发；已过期的一次性提醒在同步时被跳过；每天/每周按本地时间重算下一次
- [ ] 重启设备、修改系统时间/时区后，`ReminderCapsuleScheduler$Receiver` 重新排程，已添加提醒仍能触发（OEM 限制见已知限制）
- [ ] 提醒列表为空时闹钟被取消；超过默认上限（100 条）时按 `nextAt` 升序保留最早 100 条，不崩溃
- [ ] 精确闹钟权限未授予时：添加提醒有原有降级提示；到点可能延迟（验收记录实际延迟，不要求精确）
- [ ] 撤销并重新授予 `SCHEDULE_EXACT_ALARM` 后：重新打开 App 或下次同步可恢复精确排程；不依赖 `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` 自动切回（当前 Receiver 未监听该 action）

### 测试胶囊按钮

- [ ] 「设置 → 实时胶囊与悬浮提醒」按钮区出现「测试胶囊」按钮；点击期间按钮禁用防重入
- [ ] 系统模式 + Android 16+ + 通知权限：出现标题「ClassUp 胶囊测试」、副文「时间提醒示例 · 约 15 秒后消失」，约 15 秒自动消失；即使实时胶囊开关未打开也能测试
- [ ] 系统模式 + 非 Android 16+：提示不支持并建议改用自定义悬浮，不崩溃
- [ ] 系统模式 + 通知权限未授予：先引导通知授权；拒绝后给出中文错误，不崩溃
- [ ] 系统模式 + 系统未允许「实时更新」：仍发送通知（约 15 秒），toast 与 HUD 错误提示「系统未允许实时更新，可能只显示普通通知」，引导去「系统实时更新设置」；不崩溃
- [ ] 自定义模式 + 已授予悬浮窗权限：弹出标题「ClassUp 胶囊测试」、副文「时间提醒示例 · 约 12 秒后消失」的悬浮卡片，约 12 秒自动消失
- [ ] 自定义模式 + 未授予悬浮窗权限：跳转授权流程并提示授权后重试，不崩溃
- [ ] 测试失败时写入 HUD 错误提示与 `hud-capsule-test-failed` 诊断日志；不影响原有开关状态

### 原有功能回归

- [ ] 课程胶囊（系统/自定义）与课前 30 分钟悬浮提醒卡片、连续提醒排队、课前提醒开关与授权流程正常
- [ ] 新版本摘要通知、检查更新 5 分钟冷却（跨重启生效并与原生 `lastCheckAt` 共享）、403/429 退避正常
- [ ] 开屏页、使用指导、诊断与反馈、学习通同步/缓存、课表导入/分享/二维码扫码、桌面小组件/高精度刷新正常
- [ ] 系统本地通知（一次性/每天/每周）在未开启胶囊/悬浮提醒时行为不变，仍按原逻辑触发

## 模拟器（API 37）验证记录（非真机）

以下为原生侧在 `emulator-5554`（Android API 37）的端到端记录（完整日志、截图与脚本见 `.research/reminder-capsule/REPORT.md` 及同目录；`.research/` 为本机忽略资产，不进 git），**仅代表模拟器结果，不等同于真机/厂商系统行为**：

- **构建与单测**：`:app:compileDebugJavaWithJavac`、`:app:assembleDebug` 通过（JDK 21）；纯 JVM 时间模型 111 条断言通过（覆盖一次性/每天/每周/跨月/跨年/跨夏令时/上限/去重/reconcile）；模拟器端到端 64 项、交互 8 项、负向/容错 14 项全部通过。
- **`testCapsule('system')`**：返回字段完整；通知标题「ClassUp 胶囊测试」、副文「时间提醒示例 · 约 15 秒后消失」、渠道 `classup_live`；临时通知 ID `1213547571` 与课程/FGS 通知 ID `1213547569` 同时存在、互不覆盖；flags 含 `ONGOING_EVENT | AUTO_CANCEL | PROMOTED_ONGOING`；extras 含 `requestPromotedOngoing=true`、`shortCriticalText=胶囊测试`、`category=reminder` 与「知道了」动作；约 15 秒（实测约 14.6–15.2 秒）自动消失；点击通知会取消并打开 App；点「知道了」只取消、不打开 App。
- **系统模式到点**：下一分钟整触发；通知标题为提醒内容（测试用「胶囊测试提醒」）、副文「时间提醒 · 时间到了」、`shortCriticalText=时间提醒`；一次性事件被消费、daily/weekly 保留并推进 `nextAt`、`next_alarm_at` 重排；约 15 秒自动消失；FGS 通知仍在。
- **自定义模式**：`testCapsule('custom')` 出现 `appop=SYSTEM_ALERT_WINDOW` 悬浮窗，约 12 秒（实测 11.6 秒）消失；到点弹出悬浮卡片（约 11.8 秒消失，复用 `OverlayService` 队列）。
- **负向/容错**：撤销 `POST_NOTIFICATIONS` → system `reason="notifications_disabled"`、未发通知；撤销 `SYSTEM_ALERT_WINDOW` → custom `needsOverlayPermission=true, reason="no_overlay_permission"`，同时 system 仍 `shown=true`（系统胶囊不要求悬浮权限）；`syncReminderCapsules` 缺参/非数组/全非法项均返回 `{scheduled:0,nextTriggerAt:0}` 不 reject；撤销 `SCHEDULE_EXACT_ALARM`（Android 14+ 系统会杀 App 进程）后重新拉起并同步，`scheduled_mode=inexact` 仍排程。
- **清理**：`syncReminderCapsules([])` 后 prefs 事件为空、`next_alarm_at=0` 且取消闹钟（注意 `dumpsys alarm` 的 Alarm Stats/历史仍会保留旧 tag，不能作为 pending 判断）。
- **真实 UI 联调（1.4.1 debug 包，API 37 模拟器）**：设置页显示 `v1.4.1`、标题「设置」（无「关于」）、贡献者 Tookiiiii/LHM1024 与「测试胶囊」按钮；点击「测试胶囊」toast「已发送测试胶囊，约 15 秒后消失」并发出 `classup_live` 通知（`PROMOTED_ONGOING`）；通过「时间提醒」表单添加一次性提醒后，`classup_reminder_capsules` 出现对应事件；回到桌面（App 后台）等到点，通知栏出现该提醒标题、副文「时间提醒 · 时间到了」、`classup_live` 与 `PROMOTED_ONGOING`。测试后已删除该提醒并清空原生排程。

## 已知限制与未验证项

- **未验证项（模拟器已覆盖的除外；发布前需真机补验并如实补充）**：
  - **厂商系统胶囊呈现**：模拟器 API 37 只验证到通知渠道、flags（`PROMOTED_ONGOING`）、`requestPromotedOngoing=true` 与 `shortCriticalText`；真实 Android 16 设备或一加流体云/小米超级岛/vivo 原子岛/荣耀灵动胶囊等是否把临时通知显示为系统胶囊由系统与厂商决定，**未真机验证**；不支持时可能只表现为约 15 秒的普通通知或不可见。
  - **App 冷进程到点唤醒**：本次模拟器到点用例中 App 进程均存活（前台/后台）；App 被划掉/进程被杀后由显式闹钟冷启动 Receiver 的路径**未单独实测**（`am force-stop` 会取消闹钟，不能用于模拟）；Android 对显式广播的进程拉起与 OEM 限制需真机确认。
  - **系统广播自愈**：`BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` / `TIME_SET` / `TIMEZONE_CHANGED` / `DATE_CHANGED` 为受保护广播，未在模拟器实发；`reconcile` 重算逻辑已由 JVM 测试覆盖、Receiver 组件与调用路径已核对；真机重启/改时区行为**未验证**。
  - **API < 36 的 `unsupported` 分支**：仅在 API 37 模拟器验证，未在旧系统运行。
  - **真机后台/锁屏/Doze 下的自定义悬浮卡片**：模拟器在进程存活时到点弹卡通过；真机锁屏、Doze、OEM 省电/后台限制与 Android 12+ 后台启动限制组合下是否稳定弹出**未真机验证**。
  - **未授权精确闹钟的实际延迟**：模拟器验证降级为 `scheduled_mode=inexact` 且仍排程；真实延迟分钟数受 Doze/省电策略影响，**未量化实测**。
  - **精确闹钟权限被撤销/重授**：Android 14+ 撤销 `SCHEDULE_EXACT_ALARM` 时系统会杀 App 进程（实测 logcat `Killing ... schedule_exact_alarm revoked`），属系统行为；本实现的 `Receiver` **未监听** `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`，重新授权后需重新打开 App 或下次同步才会切回精确排程（否则保持非精确），后续可补该 action。
  - **通知点击极端 ROM**：真实 UI 点击通知已通过（App 在桌面）；极端 ROM 若拦截后台启动 Activity，会退化为仅取消通知，用户可手动打开 App。
  - **双通知与单临时通知槽位**：系统本地通知与胶囊/悬浮由两套机制调度，触发时间可能有秒级差异；**双通知为有意保留**，不是重复 bug。临时提醒胶囊与「测试胶囊」共用一个独立通知 ID（`0x48554433`），同一时刻只保留最新一条临时胶囊：若多条提醒在同一时刻到点，系统胶囊路径可能只看到最后一条（悬浮卡片路径仍按队列依次播放）；这不影响系统本地通知逐条记录。
- 胶囊/悬浮提醒的前提：
  - 系统胶囊：Android 16+、通知权限、已开启「实时胶囊」且模式为系统胶囊、系统允许「实时更新」；是否显示为流体云/超级岛/原子岛等由系统与厂商决定，厂商专用 SDK/白名单仍未接入。
  - 自定义悬浮：悬浮窗权限，且已开启自定义悬浮胶囊或课前悬浮提醒；是 App 自绘窗体，不是系统级胶囊。
  - 两者都不满足时只保留系统本地通知。
- 「测试胶囊」只用于验证系统/通知/权限能力：系统模式测试不要求实时胶囊开关已打开，因此测试通过不等于时间提醒到点一定显示胶囊（到点仍受开关、模式、权限与系统限制）。
- 同步时机限于启动、添加/删除提醒、回前台；在系统设置中强行停止 App 或长时间未打开时，提醒列表变更不会同步到原生。
- `GUIDE_VERSION` 保持 `1.4.0`，已读用户不会自动看到更新文案，只能手动回放；这是为避免升级打扰的有意取舍。
- 其余 1.4.0 已知限制保持不变（学习通非官方只读抓取、GitHub 未认证限流、小组件/后台通知延迟、开屏页为 App 内页面等），详见 [README.md](../README.md) 与 [docs/RELEASE-1.4.0.md](RELEASE-1.4.0.md)。

## 上传 Release

1. 确认 `npm run build`、`:app:assembleDebug`、`:app:assembleRelease` 通过；
2. 按验收清单完成真机验证并记录未验证项（模拟器记录仅作参考）；
3. 提交源码（包含 1.4.1 改动）、打 `v1.4.1` Tag、推送；
4. 在 GitHub 新建 Release，上传签名后的 `ClassUp-v1.4.1.apk`，填写以下发布说明；
5. 发布后确认 `releases/latest` 返回 `tag_name: v1.4.1`；用 1.4.0 安装包检查更新/后台通知可发现 1.4.1。

### 发布说明草稿

```markdown
## ClassUp 1.4.1

### 新增
- 时间提醒到点也会显示在灵动岛/悬浮提醒中：Android 16+ 系统胶囊模式发一条约 15 秒自动消失的临时胶囊通知；自定义悬浮模式弹约 12 秒的悬浮卡片；系统本地通知仍保留
- 「设置 → 实时胶囊与悬浮提醒」新增「测试胶囊」按钮，可测试系统胶囊或自定义悬浮卡片
- 新增原生提醒胶囊排程（一次性/每天/每周，开机与时间变化后重排）

### 说明
- 系统胶囊需要 Android 16+ 并允许本应用「实时更新」；自定义悬浮需要「显示在其他应用的上层」权限
- 未授予精确闹钟权限或系统省电策略可能使提醒延迟；系统胶囊/悬浮卡片样式由系统与厂商决定
- 已读过 1.4.0 使用指导的用户升级后不会再次自动弹出引导
- 蓝奏云备用下载：https://wwbng.lanzouq.com/b01jtn2dhg 提取码 7fhg
```

## 贡献者

感谢以下重要贡献者对本项目的帮助（排名不分先后）：

- [Tookiiiii](https://github.com/Tookiiiii)
- [LHM1024](https://github.com/LHM1024)
