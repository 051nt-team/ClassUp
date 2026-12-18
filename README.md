# ClassUp

一个轻量的 Android 课程表应用：从西安邮电大学教务系统导入课表，支持单双周/拖动调整、今日课程时长进度、课表分享码与二维码、4×2 桌面小组件、学习通作业/考试只读同步、实时胶囊（Android 16+ Live Updates / 厂商流体云等）与悬浮提醒、使用指导、诊断反馈、自定义壁纸/主题/开屏页、时间提醒和 GitHub Release 更新通知。

> 本项目与西安邮电大学官方无关。教务导入仅用于个人学习用途。**本项目不提供任何刷课渠道！！！**

- **作者**：suiya111
- **邮箱**：2391518106@qq.com
- **GitHub**：[051nt-team/ClassUp](https://github.com/051nt-team/ClassUp)

## 功能

- **课表**：8 个小节行 + 晚间 2 个小节行；每门课占连续两小节，时间列按大节显示（如 1-2 节 08:00–09:45、9-10 节 18:25–20:10）；支持单双周/非连续周次、1–30 周滑动切换、点击空白格添加、点击课程编辑/删除、冲突检测
- **拖动与贴纸**：周课表长按课程拖动换天/换节，标准两小节课程自动吸附所属大节，靠近边缘自动滚动，冲突不移动并提示；单双周课程显示「单周 / 双周」贴纸；内容超出屏幕可滚动
- **底部导航与更多菜单**：底部一行依次是「周课表 / 每日课程 / 学习」三个页签，最右侧是正方形三横杠按钮；导入课表、分享课表、时间提醒、外观、使用指导、诊断反馈收在竖排菜单里
- **今日进度**：按「已上课程分钟数 / 今日课程总分钟数」计算，显示已上/总分钟数、节数；已结束课程置灰、进行中显示剩余分钟；今天课程结束后隐藏当前/下一节区域；支持按实际日期判断历史课程
- **教务导入**（仅 Android App）：通过学校统一身份认证拉取本学期课表；必须确认「开学第一周周一」（非周一自动归一），导入成功后跳到当前周；不保存密码
- **课表分享**：文本分享码、系统分享、复制内容、二维码生成、二维码图片分享、App 内扫码导入；兼容 `CLASSUP-SHARE-V1.` 旧文本码与 `CLASSUP-SHARE-QR1.` 压缩二维码；导入前预览并确认覆盖
- **桌面小组件（4×2）**：显示今日未上课程、剩余节数、已上/总节数和进度；原生按当前时间重算状态；默认低功耗后台刷新（可能延迟几分钟），「外观 → 桌面小组件」可开启高精度刷新（需要精确闹钟权限）
- **学习通（只读）**：底部「学习」页签 → 内置 WebView 手动登录 → 同步作业/考试；支持待完成/全部筛选、按时间排序、任务缓存、在带登录态的内置页面打开原页。只支持学习通，接口为非官方只读抓取，**发布前需用真实账号验收**；不提供刷课、刷题、自动答题或自动提交
- **使用指导**：首次安装/首次升级到 1.4.0 自动展示 9 步基础引导（可跳过），之后可在「更多功能 → 外观 → 设置 → 使用指导」或在更多菜单里随时回放
- **诊断与反馈**：本机记录学习通同步/解析失败、更新/HUD 异常等脱敏日志；「更多功能 → 诊断反馈」或「设置 → 诊断与反馈」可查看、复制、发送邮件到 `2391518106@qq.com` 或提交 GitHub Issue；发送前会把完整日志复制到剪贴板，邮件/Issue 只预填精简版（避免手机端 GitHub 链接过长报错）；日志不会自动上传，也不含账号、密码、Cookie、课表或任务正文
- **实时胶囊与悬浮提醒**：首次使用会询问是否启用；默认使用**系统实时胶囊**（Android 16+ Live Updates，在支持的系统/厂商上显示为状态栏/锁屏胶囊，如流体云、超级岛、原子岛等），不需要悬浮窗权限；不支持的系统可切换为**自定义顶部悬浮胶囊**（需要悬浮窗权限）。上课期间和课前 30 分钟展示当前/下一节课与剩余时间；课前 30 分钟可弹出悬浮提醒卡片。入口在「外观 → 实时胶囊与悬浮提醒」
- **新版本摘要通知**：Android 原生后台按 6/12/24 小时（默认 12 小时）检查 GitHub Release，发现新版本时发一条带摘要的系统通知，点击通知回到 App 查看更新说明；「设置」里可关闭或调整周期，也保留原有前台自动检查与蓝奏云备用下载。检查做限流保护：手动检查 5 分钟冷却、前台自动检查 24 小时一次、原生检查过 24 小时内不重复请求；GitHub 返回 403/429 时按 `Retry-After` / `X-RateLimit-Reset` 退避（1 分钟–6 小时），避免耗尽未认证接口额度
- **外观**：自定义壁纸（本机压缩、不透明/模糊、焦点、淡化）、液态玻璃、主题色盘、开屏页（默认关闭，可自定义图片/3 种样式/预览）
- **提醒与更新**：一次性/每天/每周本地提醒；设置里可检查 GitHub Release，启动/回前台自动检查（24 小时一次）；提供蓝奏云备用下载（链接 `https://wwbng.lanzouq.com/b01jtn2dhg`，提取码 `7fhg`）
- **数据本地优先**：无后端、无账号体系、无统计上报；课程、设置、壁纸、开屏页、任务缓存保存在本机 `localStorage`

## 操作速查

| 操作 | 位置 |
|---|---|
| 切换周课表 / 每日课程 / 学习 | 底部三个页签，或左右滑动底部页签 |
| 切换周次 / 周几 | 周课表左右滑动 / 每日课程左右滑动，或点星期标签 |
| 回到当前周 / 设置校历 | 今日进度面板底部点「第 N 周」 |
| 添加 / 编辑 / 删除 / 移动课程 | 点空白格 / 点课程 / 编辑弹窗删除 / 周课表长按拖动 |
| 导入课表 / 分享课表 / 时间提醒 / 外观 | 右下角三横杠方形按钮 → 竖排菜单 |
| 二维码分享 / 扫码导入 | 分享课表 →「生成二维码」；用分享码导入 →「扫码导入」 |
| 学习通作业 / 考试 | 底部「学习」→ 登录学习通 → 同步 |
| 桌面小组件 | 今日进度面板 →「＋ 添加桌面小组件」；或长按桌面添加 |
| 壁纸 / 主题 / 开屏页 / 实时胶囊 / 设置 | 更多菜单 →「外观」 |
| 检查更新 / 蓝奏云备用下载 | 外观 → 设置；或更新弹窗 |
| 使用指导 / 回放 | 首次启动自动弹出；更多菜单或「外观 → 设置 → 使用指导」回放 |
| 诊断与反馈 | 更多菜单 →「诊断反馈」；或「外观 → 设置 → 诊断与反馈」 |
| 实时胶囊 / 悬浮提醒 | 首次询问时启用；或「外观 → 实时胶囊与悬浮提醒」选择系统胶囊/自定义悬浮 |
| 新版本摘要通知 | 「外观 → 设置 → 新版本摘要通知」开关与检查周期 |

## 技术栈

Vue 3 + TypeScript + Vite + Capacitor 9（Android）。

- 前端依赖：`@capacitor/local-notifications`、`qrcode`、`fflate`
- 原生：`com.journeyapps:zxing-android-embedded`（扫码），自定义 Java 插件覆盖教务导入、小组件、系统分享、二维码扫描、学习通、后台更新检查、悬浮窗/灵动岛前台服务
- 无 UI 框架、路由、状态库和服务端

原生插件清单、线程/权限/安全边界和取舍见 [docs/JAVA-AUDIT.md](docs/JAVA-AUDIT.md)。

## 本地运行

```powershell
npm install
npm run dev      # 浏览器预览
npm run build    # 类型检查 + 构建
npm run sync     # 构建并同步到 android/
npm run android  # sync 后打开 Android Studio
```

浏览器预览支持课表、拖动（鼠标长按）、贴纸、二维码生成/导入解析等；教务导入、原生分享/扫码、小组件后台刷新、学习通登录需在 Android App 中使用。

## 一键构建（Windows）

项目根目录提供 [build.ps1](build.ps1) 和 [build.bat](build.bat)：

```powershell
.\build.ps1              # 构建 Debug APK
.\build.ps1 -Install     # 构建 Debug APK 并安装到模拟器/真机
.\build.ps1 -Release     # 构建未签名 Release APK
.\build.ps1 -WebOnly     # 只构建前端（dist/）
```

也可以双击 `build.bat`，或在 VS Code 中按 `Ctrl+Shift+B` 运行默认构建任务（[.vscode/tasks.json](.vscode/tasks.json) 还提供安装、Release、WebOnly 任务）。

脚本会自动检查 Node.js 版本（要求 `^20.19.0` 或 `>=22.12.0`）、查找 JDK 21（`JAVA_HOME`、`%USERPROFILE%\.jdks\*`、Android Studio 自带 JBR 等）和 Android SDK，在依赖缺失或过期时执行 `npm install`，然后构建前端、同步 Capacitor 并调用 Gradle。打包后的 APK 会复制到项目根目录：

- Debug：`ClassUp-v<version>-debug.apk`、`ClassUp-debug.apk`
- Release：`ClassUp-v<version>-unsigned.apk`（仍需自行签名）

多设备时 `-Install` 会自动选择唯一的模拟器；有多个设备时用 `-Device emulator-5554` 指定。其他参数：`-Clean` 在 Gradle 前执行 clean，`-SkipDeps` 跳过依赖检查。

> 构建统一使用 **JDK 21**。仓库已移除原先强制 Java 25 的 `android/gradle/gradle-daemon-jvm.properties`；如果仍出现 `jlink executable ...\.vscode\extensions\redhat.java-...\jre\...\bin\jlink.exe does not exist` 或 `Invalid Java installation`，说明本机 Gradle 选到了 VS Code Java 扩展自带 JRE/其他 JDK。优先改用 `.\build.ps1 -Install`（自动设置 JDK 21），或在终端里把 `JAVA_HOME` 指向 JDK 21；也可以在本机用户级 `%USERPROFILE%\.gradle\gradle.properties` 中写入 `org.gradle.java.home=<JDK 21 路径>`（不要提交到仓库）。

## 构建 Android

环境：Android Studio / Android SDK Platform 37、Platform-Tools、**JDK 21**。命令：

```powershell
npm install
npm run sync
cd android
.\gradlew.bat assembleDebug
```

调试包：`android/app/build/outputs/apk/debug/app-debug.apk`。

当前版本 **1.4.0（versionCode 6）**；上一公开版本 1.3.0（versionCode 5）。签名、验收清单、GitHub Release 上传步骤和发布说明见 [docs/RELEASE-1.4.0.md](docs/RELEASE-1.4.0.md)。发布新版本时必须递增版本号/Tag，并把签名 APK 作为 Release 资产上传、在正文填写更新说明。

## 目录结构

```text
src/
  App.vue           主页面：课表、进度、拖动、分享、弹窗、手势
  Guide.vue / guide.ts         首次使用指导与回放
  HudPrompt.vue / hud.ts       灵动岛首次询问 / 悬浮提醒插件封装
  DiagnosticsPanel.vue / diagnostics.ts  诊断与反馈
  external.ts       外部链接（更新/邮件/Issue）统一白名单
  update-notify.ts  新版本摘要通知插件封装
  schedule.ts       节次/分组、课程状态、进度、小组件摘要
  share-code.ts     分享码（V1/QR1）编解码与校验
  share-qr.ts       二维码容量判断与图片生成
  learning.ts       学习平台适配器/任务整理/缓存
  LearningSheet.vue 学习页
  chaoxing.ts       学习通插件封装
  update-core.ts    检测更新
  storage.ts        本地存储
  splash.ts         开屏页配置
  sample.ts         默认节次时间与示例课程
android/app/src/main/java/com/classup/app/
  *Plugin.java      自定义 Capacitor 插件
  ScheduleWidget* / Widget*  桌面小组件与后台刷新
  Chaoxing*         学习通登录/解析/抓取
  Overlay*          悬浮提醒 / 灵动岛前台服务与调度
  UpdateNotify*     后台检查 GitHub 新版本与摘要通知
docs/               发布指南（RELEASE-*.md）与 Java 审计说明
```

完整目录和实现细节可查看源码注释及 `docs/`。

## 数据与隐私

- 申请权限：`INTERNET`、`CAMERA`（扫码）、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`（可选高精度小组件刷新；未授权自动降级）、`POST_NOTIFICATIONS`、`SYSTEM_ALERT_WINDOW`（仅自定义悬浮胶囊/课前悬浮提醒需要）、`FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE`（实时胶囊/悬浮提醒前台服务）
- 教务账号密码只在导入时用于本次登录；学习通通过内置 WebView 手动登录，不保存密码，Cookie 加密保存在本机
- 壁纸/开屏图在本机压缩；二维码/分享码未加密，分享时注意范围；相机只用于扫码，图片不上传
- 检测更新与后台更新通知只请求公开 GitHub API/页面；蓝奏云备用下载用系统浏览器打开；均不上传课表或账号
- 诊断日志默认只存本机；只有用户点「邮件发送 / GitHub Issue / 复制」才会带出；发送前可预览并再次脱敏，不含账号、密码、Cookie、课表、任务正文或二维码内容
- 实时胶囊与悬浮提醒只读取本机课表和提醒数据，不联网；系统胶囊由系统/厂商渲染，App 仅发布推广型常驻通知；悬浮窗权限可随时在系统设置撤销
- 无统计、广告、第三方数据上报

## 已知限制

- 仅适配西安邮电大学当前教务系统；实践课可能不导入；分享码导入需确认开学第一周周一
- 学习通为非官方只读抓取：接口可能失效，当前未用真实账号完成全量验证；最多 20 门课（硬上限 30），考试解析可能走全校考试表兜底并产生 warnings
- 二维码默认 M 级、上限约 2200 字符；课程过多时改用文本分享；扫码使用横屏 Camera1 扫描页，个别新设备可能不兼容
- 小组件后台刷新受 Android Doze/省电策略影响，可能延迟；跨日未打开 App 时显示「打开 App 更新今日课程」
- 系统分享/图片分享结果由 Android 与目标 App 决定；失败时用「复制内容」兜底
- 检测更新依赖 GitHub 可访问性；蓝奏云只作备用下载，不参与版本检测
- 开屏页是 App 内页面（位于系统启动画面之后），默认关闭；`src/sample.ts` 中可调整默认节次时间
- 系统实时胶囊依赖 Android 16+ Live Updates，并需要用户在系统通知设置中允许本应用「实时更新」；是否显示为流体云/超级岛/原子岛等由系统与厂商决定。**一加流体云、小米超级岛、vivo 原子岛、荣耀灵动胶囊等系统级胶囊如需专用 SDK/白名单，本 App 未接入**；不支持的机型会退化为普通常驻通知，或可切到自定义悬浮胶囊
- 自定义悬浮胶囊是 App 自绘的顶部悬浮窗体，兼容旧系统，但需要悬浮窗权限和常驻通知；部分 OEM 省电策略可能限制后台显示/重启后恢复
- 悬浮提醒当前覆盖「课前 30 分钟」场景；自定义时间提醒仍由系统本地通知触发（不会弹悬浮卡片）
- 新版本摘要通知依赖后台闹钟与 GitHub 可访问性，Doze/省电策略可能延迟；同一版本只提醒一次，关闭通知权限后只保留 App 内更新弹窗
- GitHub 未认证 API 按 IP 限流（约 60 次/小时，校园网多设备可能共享出口）：App 已限制自动/手动检查频率并在 403/429 时退避；若仍被限流，更新检查会提示稍后再试，不影响下载 APK 与蓝奏云备用下载
- 诊断日志覆盖学习通同步/解析、更新检查与部分 HUD 异常；未覆盖所有原生崩溃路径，日志不会自动上传

## 更新记录

### v1.4.0
- 底部改为「周课表 / 每日课程 / 学习」三页签 + 右下角无框三横杠方形菜单（导入、分享、提醒、外观、使用指导、诊断反馈）
- 新增首次使用指导（9 步）与「设置 → 使用指导」回放
- 新增诊断与反馈：本机脱敏日志、邮件发送至作者邮箱、GitHub Issue、复制；学习通同步提示可直接「反馈此问题」
- 新增实时胶囊与课前悬浮提醒：默认走 Android 16+ Live Updates/厂商系统胶囊（流体云等），可切换自定义悬浮胶囊兜底；首次使用询问、外观可切换/授权/查看状态
- 新增新版本摘要通知：后台检查 GitHub Release、系统通知摘要、可关闭/调整 6/12/24 小时周期
- 学习迁入底部页签内嵌显示，不再占用菜单/弹层；开屏页默认关闭
- 新增 `OverlayService` 前台服务、`UpdateNotify*` 后台检查组件及对应权限/Receiver；`versionCode` 升级为 6

### v1.3.0
- 课程拖动、边缘自动滚动、单双周贴纸
- 二维码分享、App 内扫码导入、系统分享修复与二维码图片分享
- 小组件原生状态重算、后台刷新与高精度开关
- 学习通作业/考试只读同步与学习页
- 开屏页默认关闭

### v1.2.0
- 新增开屏页、自定义图片与 3 种样式
- 检测更新弹窗增加蓝奏云备用下载

历史版本与完整说明见 [docs/RELEASE-1.4.0.md](docs/RELEASE-1.4.0.md)、[docs/RELEASE-1.3.0.md](docs/RELEASE-1.3.0.md)、[docs/RELEASE-1.2.0.md](docs/RELEASE-1.2.0.md)、[docs/RELEASE-1.1.1.md](docs/RELEASE-1.1.1.md)、[docs/RELEASE-1.1.md](docs/RELEASE-1.1.md)。
