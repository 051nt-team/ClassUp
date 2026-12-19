# ClassUp

一个轻量的 Android 课程表应用：从西安邮电大学教务系统导入课表，支持单双周/拖动调整、今日课程时长进度、课表分享码与二维码、4×2 桌面小组件、学习通作业/考试只读同步、实时胶囊（Android 16+ Live Updates / 厂商流体云等）与悬浮提醒、使用指导、诊断反馈、自定义壁纸/主题/开屏页、时间提醒（到点可在胶囊/悬浮提醒中显示）和 GitHub Release 更新通知。

> 本项目与西安邮电大学官方无关。教务导入仅用于个人学习用途。**本项目不提供任何刷课渠道！！！**

- **作者**：suiya111
- **重要贡献者**：[Tookiiiii](https://github.com/Tookiiiii)、[LHM1024](https://github.com/LHM1024)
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
- **使用指导**：首次安装/首次升级到 1.4.0 自动展示 9 步基础引导（可跳过），之后可在「更多功能 → 外观 → 设置 → 使用指导」或在更多菜单里随时回放。1.4.1 只更新引导文案，`GUIDE_VERSION` 仍为 `1.4.0`：已读过 1.4.0 引导的用户升级后不会再次自动弹出；新安装或尚未读过引导的用户会看到更新后的文案
- **诊断与反馈**：本机记录学习通同步/解析失败、更新/HUD 异常等脱敏日志；「更多功能 → 诊断反馈」或「设置 → 诊断与反馈」可查看、复制、发送邮件到 `2391518106@qq.com` 或提交 GitHub Issue；发送前会把完整日志复制到剪贴板，邮件/Issue 只预填精简版（避免手机端 GitHub 链接过长报错）；日志不会自动上传，也不含账号、密码、Cookie、课表或任务正文
- **实时胶囊与悬浮提醒**：首次使用会询问是否启用；默认使用**系统实时胶囊**（Android 16+ Live Updates，在支持的系统/厂商上显示为状态栏/锁屏胶囊，如流体云、超级岛、原子岛等），不需要悬浮窗权限；不支持的系统可切换为**自定义顶部悬浮胶囊**（需要悬浮窗权限）。上课期间和课前 30 分钟展示当前/下一节课与剩余时间；课前 30 分钟可弹出悬浮提醒卡片。**时间提醒到点**也会显示在胶囊/悬浮提醒中：已开启实时胶囊/悬浮提醒时，系统胶囊模式（Android 16+）发一条临时 `classup_live` 通知（约 15 秒自动消失，是否呈现为系统胶囊/流体云由系统与厂商决定），自定义悬浮模式弹一张悬浮卡片（约 12 秒自动消失）；普通系统本地通知仍保留。入口在「外观 → 实时胶囊与悬浮提醒」，其中新增「测试胶囊」按钮，可按当前模式发一条示例胶囊（系统约 15 秒 / 自定义约 12 秒）检查权限与显示效果
- **新版本摘要通知**：Android 原生后台按 6/12/24 小时（默认 12 小时）检查 GitHub Release，发现新版本时发一条带摘要的系统通知，点击通知回到 App 查看更新说明；「设置」里可关闭或调整周期，也保留原有前台自动检查与蓝奏云备用下载。检查做限流保护：手动检查 5 分钟冷却（基于本地缓存 `lastCheckedAt`，重启后仍生效，并与原生后台 `lastCheckAt` 共享最近检查时间——任一链路 5 分钟内成功检查过，手动检查只提示剩余秒数、不发起请求；自动检查失败只记 `lastAttemptAt` 用于 24 小时节流，不会占用手动冷却，断网后可立即重试）、前台自动检查 24 小时一次、原生检查过 24 小时内不重复请求；GitHub 返回 403/429 时按 `Retry-After` / `X-RateLimit-Reset` 退避（1 分钟–6 小时），避免耗尽未认证接口额度
- **启动弹层顺序**：开屏页（如开启）→ 首次使用指导 → 实时胶囊首次询问 → 新版本更新弹窗严格串行；待弹更新会保留到前序弹层结束后再弹出，不会丢失，也不会被实时胶囊询问盖住
- **外观**：自定义壁纸（本机压缩、不透明/模糊、焦点、淡化）、液态玻璃、主题色盘、开屏页（默认关闭，可自定义图片/3 种样式/预览）；其中的设置页标题为「设置」（1.4.0 起由「关于」更名，1.4.1 保持）
- **提醒与更新**：一次性/每天/每周本地提醒；到点发送系统本地通知，并在已开启实时胶囊/悬浮提醒时额外显示胶囊/悬浮卡片（见上，双通知为有意保留）；设置里可检查 GitHub Release，启动/回前台自动检查（24 小时一次）；提供蓝奏云备用下载（链接 `https://wwbng.lanzouq.com/b01jtn2dhg`，提取码 `7fhg`）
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
| 测试胶囊 | 「外观 → 实时胶囊与悬浮提醒」→「测试胶囊」（系统约 15 秒 / 自定义约 12 秒示例） |
| 新版本摘要通知 | 「外观 → 设置 → 新版本摘要通知」开关与检查周期 |

## 技术栈

Vue 3 + TypeScript + Vite + Capacitor 9（Android）。

- 前端依赖：`@capacitor/local-notifications`、`qrcode`、`fflate`
- 原生：`com.journeyapps:zxing-android-embedded`（扫码），自定义 Java 插件覆盖教务导入、小组件、系统分享、二维码扫描、学习通、后台更新检查、悬浮窗/灵动岛前台服务、提醒胶囊调度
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

## VS Code 一键适配（Windows 推荐，零配置）

项目已适配 **VS Code 单窗口同时开发 Vue/TS + Android Java**（全部 `android.*`、`androidx.*`、`com.getcapacitor.*`、`com.journeyapps.*`、`R.*` 与 JUnit 均可 **Ctrl+点击跳转、零飘红**），且**绝不干扰 Android Studio**（关掉了会与 AS 冲突的 Gradle 自动导入，也不向仓库写入 `.classpath` / `.project`）。

新拉取仓库后，只需运行 **1 个总任务** 即可完成全部环境与语言服务器适配：

1. 用 VS Code 打开**仓库根目录 `ClassUp/`**（不要只打开 `android/` 子目录）。
2. 按 `Ctrl+Shift+P` → 输入并选择 **`Tasks: Run Task`** → 点击第一项 **`ClassUp: One-Click Setup (VS Code + Env)`**（也可以直接双击仓库根目录的 `setup-vscode.bat`，或在终端执行 `.\build.ps1 -Setup`）。
3. 该任务会自动按顺序完成全部准备工作：
   - 检测 **Node.js LTS**（缺失或过旧时自动通过 `winget` 安装并刷新当前终端 `PATH`）；
   - 检测 **JDK 21**（缺失时自动通过 `winget` 安装 `Microsoft.OpenJDK.21`；如检测到本机被忽略的 `android/.gradle/config.properties` 误指 VS Code 内置 JRE 会自动修复）；
   - 检测 **Android SDK**（按 `android/variables.gradle` 自动补齐缺失的 `platform-tools`、对应版本 `platforms` 与 `build-tools`，并生成被忽略的 `android/local.properties`；本机已装好时直接跳过）；
   - 检测并自动安装推荐扩展 **`redhat.java`**（Language Support for Java by Red Hat）与 **`Vue.volar`**（若本机同时装了 `oracle.oracle-java`，建议在扩展栏对其选择「禁用(工作区)」以免与 `redhat.java` 冲突）；
   - 自动安装 `npm` 依赖，并运行 `:app:exportVscodeJavaLibs` 将剔除 JDK 21 冲突包后的 `android.jar`、全部编译/测试 JAR 与 Capacitor Java 源码导出到被 `.gitignore` 忽略的 `android/.vscode-libs/`（采用稳定文件名 + SHA-256 增量比对，开着 VS Code 重跑也不会撞文件锁）；
   - 首次尚未缓存 Gradle 分发包时，自动用**官方 SHA-256 校验 + 国内高速镜像**预热缓存（不改动 `gradle-wrapper.properties`，校验不通过或不可用时自动回退官方源），避免校园网/无代理环境拉 Gradle 卡死。
4. **如果之前在 VS Code 里打开过本项目**：跑完后按 `Ctrl+Shift+P` 执行一次 **`Java: Clean Java Language Server Workspace`** → **`Restart and delete`**，清除旧版失败的 Gradle 导入缓存即可立即恢复全包跳转。

日常修改 `.java` 源码无需重跑初始化；后续按 `Ctrl+Shift+B` 运行 Debug 构建时，如检测到已初始化 `android/.vscode-libs/`，会在同一次 Gradle 构建中自动增量刷新 `R.jar` 与新增依赖（仅改动 `res/` 或依赖且暂不打包时，也可运行 `ClassUp: Sync VS Code Java IntelliSense` 或双击 `sync-vscode.bat` 快速刷新）。

### VS Code 任务与根目录脚本速查

| VS Code 任务（`Tasks: Run Task`） | 等效命令 / 脚本 | 用途 |
|---|---|---|
| **`ClassUp: One-Click Setup (VS Code + Env)`** | `.\build.ps1 -Setup` / `setup-vscode.bat` | **首次打开必跑**：补齐 Node/JDK/Android SDK/推荐扩展 + 依赖 + VS Code Java 跳转 |
| `ClassUp: Build Debug APK`（`Ctrl+Shift+B` 默认） | `.\build.ps1` / `build.bat` | 构建前端、同步 Capacitor、打包 Debug APK（自动保鲜 VS Code 依赖） |
| `ClassUp: Build Debug APK and Install` | `.\build.ps1 -Install` | 构建 Debug APK 并安装启动到模拟器/真机 |
| `ClassUp: Build Release APK (unsigned)` | `.\build.ps1 -Release` | 构建未签名 Release APK |
| `ClassUp: Build Web Only` | `.\build.ps1 -WebOnly` | 仅构建前端 `dist/`（不触发 Android） |
| `ClassUp: Sync VS Code Java IntelliSense` | `.\build.ps1 -SyncVscode` / `sync-vscode.bat` | 仅快速增量刷新 `android/.vscode-libs/` |

## 一键构建（Windows）

项目根目录提供 [build.ps1](build.ps1)、[setup-vscode.bat](setup-vscode.bat) 和 [build.bat](build.bat)：

```powershell
.\build.ps1 -Setup       # 一键初始化环境与 VS Code Java/Vue 适配（新机/首次推荐）
.\build.ps1              # 构建 Debug APK
.\build.ps1 -Install     # 构建 Debug APK 并安装到模拟器/真机
.\build.ps1 -Release     # 构建未签名 Release APK
.\build.ps1 -WebOnly     # 只构建前端（dist/）
.\build.ps1 -SyncVscode  # 仅增量刷新 VS Code Java 依赖（android/.vscode-libs/）
```

也可以双击 `setup-vscode.bat` / `build.bat`，或在 VS Code 中按 `Ctrl+Shift+B` 运行默认构建任务（[.vscode/tasks.json](.vscode/tasks.json) 同时提供一键初始化、安装、Release、WebOnly、增量同步任务）。

脚本会自动检查 Node.js 版本（要求 `^20.19.0` 或 `>=22.12.0`）、查找 JDK 21（`JAVA_HOME`、`%USERPROFILE%\.jdks\*`、Android Studio 自带 JBR 等）和 Android SDK，在依赖缺失或过期时执行 `npm install`，然后构建前端、同步 Capacitor 并调用 Gradle。打包后的 APK 会复制到项目根目录：

- Debug：`ClassUp-v<version>-debug.apk`、`ClassUp-debug.apk`
- Release：`ClassUp-v<version>-unsigned.apk`（仍需自行签名）

多设备时 `-Install` 会自动选择唯一的模拟器；有多个设备时用 `-Device emulator-5554` 指定。其他参数：`-Clean` 在 Gradle 前执行 clean，`-SkipDeps` 跳过依赖检查。

也可以直接用根目录的 `debug.bat` / `release.bat` 打包：两者会先执行 `npm run sync`（构建并同步前端到 `android/`）再调用 Gradle，避免打进旧前端产物；`sync-android.bat` 仍是 `npm install` + `npm run sync`（只同步、不打包）。

> 构建统一使用 **JDK 21**。仓库已移除原先强制 Java 25 的 `android/gradle/gradle-daemon-jvm.properties`；如果仍出现 `jlink executable ...\.vscode\extensions\redhat.java-...\jre\...\bin\jlink.exe does not exist` 或 `Invalid Java installation`，说明本机 Gradle 选到了 VS Code Java 扩展自带 JRE/其他 JDK。优先改用 `.\build.ps1 -Install`（自动设置 JDK 21），或在终端里把 `JAVA_HOME` 指向 JDK 21；也可以在本机用户级 `%USERPROFILE%\.gradle\gradle.properties` 中写入 `org.gradle.java.home=<JDK 21 路径>`（不要提交到仓库）。
>
> **Android Studio 里构建失败时**：IDE 的 Gradle JDK 会覆盖项目/用户级 `gradle.properties`。到 `Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK` 选择 JDK 21；若当前是 `Gradle local Java home`（`android/.idea/gradle.xml` 的 `#GRADLE_LOCAL_JAVA_HOME`），请同时检查被忽略的本机文件 `android/.gradle/config.properties` 的 `java.home` 是否仍指向旧 JRE（例如 VS Code Red Hat JRE 25），改成 JDK 21 的路径后重新 Sync。`android/gradle.properties` 里的 `org.gradle.java.home` 是机器相关路径，不要提交。

## 构建 Android

环境：Android Studio / Android SDK Platform 37、Platform-Tools、**JDK 21**。命令：

```powershell
npm install
npm run sync
cd android
.\gradlew.bat assembleDebug
```

调试包：`android/app/build/outputs/apk/debug/app-debug.apk`。

当前版本 **1.4.1（versionCode 7）**；上一公开版本 1.4.0（versionCode 6）。签名、验收清单、GitHub Release 上传步骤和发布说明见 [docs/RELEASE-1.4.1.md](docs/RELEASE-1.4.1.md)；1.4.0 发布指南保留在 [docs/RELEASE-1.4.0.md](docs/RELEASE-1.4.0.md)。发布新版本时必须递增版本号/Tag，并把签名 APK 作为 Release 资产上传、在正文填写更新说明。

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
  Overlay* / ReminderCapsule*  悬浮提醒 / 灵动岛前台服务与调度、时间提醒胶囊排程
  UpdateNotify*     后台检查 GitHub 新版本与摘要通知
docs/               发布指南（RELEASE-*.md）与 Java 审计说明
```

完整目录和实现细节可查看源码注释及 `docs/`。

## 数据与隐私

- 申请权限：`INTERNET`、`CAMERA`（扫码）、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`（可选高精度小组件刷新与提醒胶囊精确触发；未授权自动降级/可能延迟）、`POST_NOTIFICATIONS`、`SYSTEM_ALERT_WINDOW`（仅自定义悬浮胶囊/课前悬浮提醒/自定义模式提醒卡片需要）、`FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE`（实时胶囊/悬浮提醒前台服务）
- 教务账号密码只在导入时用于本次登录；学习通通过内置 WebView 手动登录，不保存密码，Cookie 加密保存在本机
- 壁纸/开屏图在本机压缩；二维码/分享码未加密，分享时注意范围；相机只用于扫码，图片不上传
- 检测更新与后台更新通知只请求公开 GitHub API/页面；蓝奏云备用下载用系统浏览器打开；均不上传课表或账号
- 诊断日志默认只存本机；只有用户点「邮件发送 / GitHub Issue / 复制」才会带出；发送前可预览并再次脱敏，不含账号、密码、Cookie、课表、任务正文或二维码内容
- 实时胶囊、提醒胶囊与悬浮提醒只读取本机课表和提醒数据，不联网；系统胶囊由系统/厂商渲染，App 仅发布推广型常驻通知与约 15 秒后自动取消的临时提醒通知；提醒胶囊的独立排程仅保存在本机 `SharedPreferences`；悬浮窗权限可随时在系统设置撤销
- 无统计、广告、第三方数据上报

## 已知限制

- 仅适配西安邮电大学当前教务系统；实践课可能不导入；分享码导入需确认开学第一周周一
- 学习通为非官方只读抓取：接口可能失效，当前未用真实账号完成全量验证；最多 20 门课（硬上限 30），考试解析可能走全校考试表兜底并产生 warnings
- 二维码默认 M 级、上限约 2200 字符；课程过多时改用文本分享；扫码使用横屏 Camera1 扫描页，个别新设备可能不兼容
- 小组件后台刷新受 Android Doze/省电策略影响，可能延迟；跨日未打开 App 时显示「打开 App 更新今日课程」
- 系统分享/图片分享结果由 Android 与目标 App 决定；失败时用「复制内容」兜底
- 检测更新依赖 GitHub 可访问性；蓝奏云只作备用下载，不参与版本检测
- 开屏页是 App 内页面（位于系统启动画面之后），默认关闭；`src/sample.ts` 中可调整默认节次时间
- 系统实时胶囊依赖 Android 16+ Live Updates，并需要用户在系统通知设置中允许本应用「实时更新」；是否显示为流体云/超级岛/原子岛等由系统与厂商决定。**一加流体云、小米超级岛、vivo 原子岛、荣耀灵动胶囊等系统级胶囊如需专用 SDK/白名单，本 App 未接入**；不支持的机型会退化为普通常驻通知，或可切到自定义悬浮胶囊。时间提醒的系统胶囊同样受此限制：临时 `classup_live` 通知约 15 秒自动消失，部分系统上可能只表现为普通通知或无法显示；Android API 37 模拟器已验证通知渠道/字段、约 15 秒自动消失与点击/「知道了」行为，是否在真机/厂商系统显示为系统胶囊尚未验证
- 自定义悬浮胶囊是 App 自绘的顶部悬浮窗体，兼容旧系统，但需要悬浮窗权限和常驻通知；部分 OEM 省电策略可能限制后台显示/重启后恢复。自定义模式下的时间提醒卡片同样依赖悬浮窗权限，部分 OEM 可能不显示或延迟；模拟器 API 37 已验证基本悬浮卡片路径，真机后台/锁屏/Doze 与 OEM 限制尚未验证
- 时间提醒到点会同时保留系统本地通知并额外显示胶囊/悬浮提醒（双通知为有意保留，便于通知栏留痕与强提醒）；胶囊提醒需已开启实时胶囊/悬浮提醒并具备通知权限/悬浮窗权限，系统胶囊仅 Android 16+、自定义悬浮需悬浮窗权限；精确闹钟未授权或 Doze/省电策略可能造成延迟；Android 14+ 撤销精确闹钟权限时系统可能结束 App 进程，重新授权后需重新打开 App/下次同步才切回精确排程。提醒排程在新增/删除提醒、启动、回前台时同步，开机/时间变化由系统广播重排；若在系统设置中强行停止 App，需重新打开 App 才能恢复同步与重排。临时提醒胶囊与「测试胶囊」同一时刻只保留最新一条（多条提醒同时到点可能互相替换，系统本地通知仍逐条保留）；模拟器 API 37 已验证通知/悬浮卡片基本路径，App 冷进程到点唤醒、开机/改时间自愈与真机厂商行为尚未验证
- 新版本摘要通知依赖后台闹钟与 GitHub 可访问性，Doze/省电策略可能延迟；同一版本只提醒一次，关闭通知权限后只保留 App 内更新弹窗
- GitHub 未认证 API 按 IP 限流（约 60 次/小时，校园网多设备可能共享出口）：App 已限制自动/手动检查频率并在 403/429 时退避；若仍被限流，更新检查会提示稍后再试，不影响下载 APK 与蓝奏云备用下载
- 诊断日志覆盖学习通同步/解析、更新检查与部分 HUD 异常；未覆盖所有原生崩溃路径，日志不会自动上传

## 贡献者

感谢以下重要贡献者对本项目的帮助（排名不分先后）：

- [Tookiiiii](https://github.com/Tookiiiii)
- [LHM1024](https://github.com/LHM1024)

## 更新记录

### v1.4.1
- 时间提醒到点支持在灵动岛/悬浮提醒中显示：系统胶囊模式（Android 16+）发一条约 15 秒自动消失的临时 `classup_live` 通知，自定义悬浮模式弹悬浮卡片；普通系统本地通知仍保留（双通知为有意保留）
- 新增 `ReminderCapsuleScheduler`：独立 `SharedPreferences` + AlarmManager 排程，支持一次性/每天/每周提醒，开机与系统时间变化后重排
- `OverlayPlugin` 新增 `syncReminderCapsules`、`testCapsule`；App 在提醒增删/启动/回前台时同步提醒胶囊
- 「外观 → 实时胶囊与悬浮提醒」新增「测试胶囊」按钮（系统约 15 秒 / 自定义约 12 秒示例）
- 「设置」页名称保持为「设置」（1.4.0 已由「关于」更名，1.4.1 不变）；使用指导仅更新文案，`GUIDE_VERSION` 仍为 `1.4.0`，已读用户不会再次自动弹出
- `versionCode` 升级为 7；`versionName` 为 `1.4.1`

### v1.4.0
- 底部改为「周课表 / 每日课程 / 学习」三页签 + 右下角无框三横杠方形菜单（导入、分享、提醒、外观、使用指导、诊断反馈）
- 新增首次使用指导（9 步）与「设置 → 使用指导」回放
- 新增诊断与反馈：本机脱敏日志、邮件发送至作者邮箱、GitHub Issue、复制；学习通同步提示可直接「反馈此问题」
- 新增实时胶囊与课前悬浮提醒：默认走 Android 16+ Live Updates/厂商系统胶囊（流体云等），可切换自定义悬浮胶囊兜底；首次使用询问、外观可切换/授权/查看状态
- 新增新版本摘要通知：后台检查 GitHub Release、系统通知摘要、可关闭/调整 6/12/24 小时周期
- 学习迁入底部页签内嵌显示，不再占用菜单/弹层；开屏页默认关闭
- 新增 `OverlayService` 前台服务、`UpdateNotify*` 后台检查组件及对应权限/Receiver；`versionCode` 升级为 6
- 修复：手动检查更新 5 分钟冷却跨重启生效并与原生后台共享最近检查时间；启动弹层改为严格串行（开屏 → 指导 → 实时胶囊首次询问 → 更新弹窗）；`debug.bat` / `release.bat` 打包前先同步前端

### v1.3.0
- 课程拖动、边缘自动滚动、单双周贴纸
- 二维码分享、App 内扫码导入、系统分享修复与二维码图片分享
- 小组件原生状态重算、后台刷新与高精度开关
- 学习通作业/考试只读同步与学习页
- 开屏页默认关闭

### v1.2.0
- 新增开屏页、自定义图片与 3 种样式
- 检测更新弹窗增加蓝奏云备用下载

历史版本与完整说明见 [docs/RELEASE-1.4.1.md](docs/RELEASE-1.4.1.md)、[docs/RELEASE-1.4.0.md](docs/RELEASE-1.4.0.md)、[docs/RELEASE-1.3.0.md](docs/RELEASE-1.3.0.md)、[docs/RELEASE-1.2.0.md](docs/RELEASE-1.2.0.md)、[docs/RELEASE-1.1.1.md](docs/RELEASE-1.1.1.md)、[docs/RELEASE-1.1.md](docs/RELEASE-1.1.md)。
