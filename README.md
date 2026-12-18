# ClassUp

一个轻量的 Android 课程表应用：从西安邮电大学教务系统导入本学期课表，按周查看和编辑，支持设置开学第一周周一来显示日期和当前周，提供今日课程时长进度与课程状态、课表拖动与单双周贴纸、课表分享码/二维码分享与扫码导入、4×2 桌面小组件（状态自动更新）、上午/下午/晚间分组、竖版每日课程时间轴、学习通作业考试只读同步、自定义壁纸与主题色、液态玻璃外观、可自定义的开屏页、本地时间提醒，以及基于 GitHub Releases 的检测更新。

> 本项目与西安邮电大学官方无关。教务导入仅用于个人学习用途。

## 作者

- **作者**：suiya111
- **邮箱**：2391518106@qq.com
- **GitHub**：[051nt-team/ClassUp](https://github.com/051nt-team/ClassUp)

## 功能

- **周课表**
  - 可设置「开学第一周周一」：表头显示日期，周次面板标出当前周，并可一键「回到本周」
  - 每次重新打开 App 或从后台回到前台，会自动进入当前教学周；未设置校历或不在教学周内时保留上次查看的周次
  - 课表保留 8 个小节行 + 晚间 2 个小节行；每门课占连续两个小节，主页/每日课程左侧时间列按大节显示（如 1-2 节 08:00–09:45、3-4 节 10:15–12:00、9-10 节 18:25–20:10），新建课程默认选中所属的连续两节
  - 长按课程块可拖动到其他星期/节次：标准两小节课程自动吸附到所属大节，靠近课表上下边缘时自动滚动，目标格高亮，冲突时拒绝移动并提示
  - 单双周课程在课程块右上角显示「单周 / 双周」贴纸（每周都上或单双混合的课程不显示）
  - 课表、每日课程、编辑/分享/学习页等容器内容超过可视区域时自动滚动/可滑动，不裁切内容
  - 第 1–30 周，左右滑动课表可切换周次
  - 点击今日进度面板底部的「第 N 周」打开周次跳转与校历设置面板
  - 支持单双周、非连续周次，例如 `1-18`、`1-17单`、`2-18双`、`1-8,10-16`
- **每日课程**
  - 底部通栏页签切换到第二页；在底部页签上左右滑动也可切页
  - 每日课程内左右滑动切换周几，支持循环（周一 ↔ 周日），也可点击星期标签切换
  - 选择星期，按节次竖向排布当天课程，时间、课程块按节次自动对齐
- **课程编辑**
  - 点空白格添加，点课程编辑或删除
  - 冲突检测、老师、教室、自定义颜色（预设色盘 + 自定义颜色）
- **教务课表导入（仅 Android App 内）**
  - 输入学号和密码，通过学校统一身份认证读取本学期个人课表
  - 导入弹窗会提示并校验「开学第一周周一」；未填写时会阻止导入，选择非周一会自动归一到所在周的周一
  - 导入成功后会保存开学第一周周一并跳到当前周；导入弹窗中也提供「用分享码导入（无需登录）」入口
  - 导入前确认覆盖当前课表；没有固定时间的实践课会被跳过
  - 密码只用于本次登录，不保存
- **课表分享（A 分享，B 无需登录）**
  - 底部「分享课表」把当前课表与开学第一周周一生成一段分享内容，内容包含课程名、老师、教室、颜色、星期、节次、周次和第一周周一
  - 点「系统分享」调用手机系统分享面板，可发给微信、QQ、备忘录等；同时提供「复制内容」按钮作为兜底，系统分享失败会显示明确错误
  - 新增「生成二维码」：使用压缩分享码（`CLASSUP-SHARE-QR1.` + zlib + Base64URL）生成二维码，课程过多超出二维码容量时提示改用文本分享；支持把二维码生成图片并通过系统分享
  - 新增 App 内「扫码导入」：在「分享课表 → 用分享码导入」中调用相机扫描二维码，解析后预览课程并确认导入（需要相机权限；仅识别 ClassUp 分享码）
  - B 在「分享课表 → 用分享码导入」中粘贴整段内容，解析后确认第一周周一即可导入，**无需登录教务系统**
  - 导入分享码同样会校验课程字段、节次、周次和数量；导入前会预览课程数并确认覆盖当前课表
  - 分享内容会经过 Base64URL 编码，但**没有加密**，只包含课表信息，不包含学号、密码
- **学习通作业 / 考试（只读同步，1.3 先支持学习通）**
  - 底部「学习」入口打开学习页：登录学习通、同步作业/考试、按待完成/全部筛选、按截止时间/开始时间排序、查看缓存、退出登录
  - 登录使用内置 WebView 手动完成（账号密码 / 验证码 / 扫码 / 学校 SSO 由学习通页面处理），App 不保存账号密码；登录 Cookie 仅保存在本机
  - 只读抓取课程、作业、考试信息；点击任务在带登录态的内置 WebView 打开原页面
  - 同步默认最多抓取 20 门课程（硬上限 30），两次同步间隔约 12 秒；课程更多时会截断并在学习页 warnings 中提示
  - 不提供刷课、刷题、自动答题、自动提交或考试解锁等功能
  - 平台适配器结构预留后续扩展（雨课堂、智慧树等），1.3 只实现学习通
- **时间提醒**
  - 一次性、每天、每周
  - 本地通知，按手机本地时间触发
  - 每天/每周提醒在整分钟触发，不受添加时刻的秒数影响
- **今日进度与课程状态**
  - 顶部进度条按「今天课程总时长」计算：已上课程时长 / 今日课程总时长，并显示已上/总分钟数与今天已上/总课程数
  - 已结束的课程计入完整时长，进行中的课程只计入已经过去的分钟，未开始的课程计 0；课间和没有课的时间不推进进度
  - 已结束课程置灰、降低透明度、课程名加删除线并显示「已结束」
  - 进行中课程高亮描边，显示「进行中 · 剩 N 分」
  - 未开始课程保持正常高对比度
  - 今天的课全部结束后，不再显示「当前课程 / 下一节课」区域，也不显示明天的课
  - 页面每分钟对齐时钟刷新一次，课程开始/结束、日期和下一节课会自动更新
  - 今天之前上过的课全部置灰：设置开学第一周周一时按实际日期判断，因此更早的星期和历史周的课程都会变成「已结束」；未来周的课程不会置灰
  - 未设置开学第一周周一时无法知道实际日期，会按星期和当前时间兜底判断（早于今天的星期视为已结束）
- **上午 / 下午 / 晚间分组**
  - 上午课程：12:00 前结束的节次；下午课程：12:00 后开始的节次；晚间课程：18:00 后开始的节次（默认第 9–10 节）
  - 周课表、每日课程和桌面小组件都按分组展示，课程状态在各自分组内独立生效
  - 默认节次时间见 `src/sample.ts` 的 `PERIODS` / `PERIOD_ENDS`，如学校作息不同可直接调整
- **桌面小组件（4×2）**
  - Android 原生 `AppWidgetProvider` + `RemoteViews`，白底圆角卡片
  - 顶部：周几、日期、教学周、今日剩余未上课程数；已上/总课程数与今日课程时长进度
  - 主体：当天未上课程（最多显示前两门，带上午/下午/晚间标签、课程名、时间段、教室）；已结束课程只计入进度，不展示在列表
  - 点击小组件打开 App；文字超出使用 `ellipsize="end"`
  - 前端通过 `ScheduleWidget` 自定义 Capacitor 插件写入当天摘要与原始课程时间段（含已结束课程）到 `SharedPreferences`，原生 Provider 每次刷新按当前时间重新计算进行中/未开始状态、剩余/已上/总节数、课程时长进度
  - 默认低功耗后台刷新：在课程开始/结束边界、每日零点附近以及兜底周期刷新（Android 闹钟可能延迟几分钟）；App 存活时仍按分钟同步
  - 「外观 → 桌面小组件 → 高精度刷新」可选开关：开启后使用精确闹钟并在上课期间每分钟更新进度，需要系统「闹钟和提醒」权限；未授权自动降级回低功耗，开关保留待授权后生效
  - 跨日后不会展示旧课程：日期不匹配时显示「打开 App 更新今日课程」，打开 App 或后台刷新后恢复
  - 「今日进度」面板提供「＋ 添加桌面小组件」快捷按钮，通过 `requestPinAppWidget` 弹出系统添加确认框；系统桌面不支持时提示手动添加
  - 周次显示位于「今日进度」面板下方、「＋ 添加桌面小组件」右侧；去掉可见边框/背景，但保留原点击范围
- **外观**
  - 自定义壁纸：选择图片后在本机压缩保存，不上传；壁纸会铺满并透出到周课表、每日课程、底栏和弹窗
  - 壁纸显示：支持「铺满屏幕 / 完整显示」、画面焦点（顶部 / 居中 / 底部）和 0–60% 的壁纸淡化；完整显示时用同图模糊背景填满两侧
  - 壁纸画质：优先使用 WebP 压缩，最长边提升到 2560px；大图会自动逐级降质/缩放以适配本地存储
  - 液态玻璃：可在「外观」中开关磨砂玻璃效果；关闭时也保留壁纸和半透明面板
  - 主题色盘：预设色 + 自定义颜色
  - 关于：在「外观」底部展示应用版本、作者、邮箱和 GitHub 仓库
- **开屏页**
  - 默认关闭；可在「外观 → 开屏页」打开「启动时显示」后启用
  - 冷启动先展示开屏页，约 2 秒后自动进入主页；点击开屏页可立即跳过
  - 支持自定义开屏图片：在本机压缩（WebP 优先、最长边 1600px）后保存，不上传
  - 3 种样式：全屏海报（图片铺满 + 底部品牌）、居中卡片（模糊背景 + 居中图片卡）、极简标志（主题色渐变 + ClassUp 标志）
  - 「外观 → 开屏页」可开关「启动时显示」、切换样式、选择/移除图片，并可直接「预览开屏页」；设置和图片都会持久化
- **检测更新**
  - 「外观 → 关于」提供「检查更新」按钮，读取 GitHub 最新正式 Release 并与当前版本比较
  - 启动 App 和回到前台时自动检查，每 24 小时最多请求一次；无更新或失败时静默
  - 发现新版本时弹出更新说明，可打开 APK 资产下载或 GitHub Release 页面；「稍后再说」会记住该版本，不重复自动弹窗
  - 更新弹窗和检查失败后的「关于」页提供备用下载途径（蓝奏云）：`https://wwbng.lanzouq.com/b01jtn2dhg`，提取码 `7fhg`；可一键打开或复制提取码
  - 只读取公开 Release 信息（`tag_name`、说明、`.apk` 资产），不上传任何用户数据，也不会静默安装 APK
- **动效与手势反馈**
  - 周课表左右滑动切周次，带动画过渡并跟随手指位移
  - 每日课程左右滑动切换周几，支持循环，切换时带横向滑入动画
  - 底部页签左右滑动切页，页签指示条随之滑动
  - 按钮、课程格、星期、色盘等点击有水波纹和按压缩放反馈
  - 弹窗、每日课程切换、周次/页面切换均有过渡动画
- **本地数据**
  - 课程、上次查看的周次、开学第一周周一、壁纸显示设置、主题色、壁纸、开屏页图片与样式、液态玻璃开关、提醒全部保存在本机 `localStorage`
  - 无后端、无账号体系、无统计上报

## 操作方式

| 操作 | 位置 |
|---|---|
| 切换周课表 / 每日课程 | 底部通栏页签，或在底部页签上左右滑动 |
| 切换周次 | 在周课表区域左右滑动 |
| 切换周几 | 在每日课程内容内左右滑动（循环切换），或点击星期标签 |
| 跳转周次 / 设置开学第一周周一 | 点击今日进度面板底部、添加小组件右侧的「第 N 周」，在弹窗下方选择开学第一周周一 |
| 回到当前周 | 设置开学日期后，在周次弹窗点击「回到本周」 |
| 自动回到当前周 | 重新打开 App 或从后台回到前台时自动进入当前周（需已设置开学第一周周一并处于教学周内） |
| 查看今日进度 / 当前或下一节课 | 顶部「今日进度」面板 |
| 添加课程 | 点课表空白格 |
| 编辑 / 删除课程 | 点已有课程 |
| 移动课程 | 在周课表长按课程块（约 0.4 秒），拖动到其他星期/节次；拖到课表上下边缘可自动滚动 |
| 单双周贴纸 | 课程设置了单周或双周周次时，自动显示在课程块右上角 |
| 导入课表 | 底部「导入课表」，需要填写或确认开学第一周周一 |
| 分享课表 / 导入分享码 | 底部「分享课表」；或在「导入课表」中点击「用分享码导入」 |
| 二维码分享 / 扫码导入 | 底部「分享课表」→「生成二维码」；导入时进入「用分享码导入」→「扫码导入」 |
| 分享二维码图片 / 复制内容 | 分享弹窗 → 生成二维码后「分享二维码图片」；或分享页「复制内容」 |
| 小组件高精度刷新 | 底部「外观」→「桌面小组件」→「高精度刷新」（需要允许精确闹钟；未授权自动降级） |
| 学习通作业 / 考试 | 底部「学习」→ 登录学习通 → 同步；仅只读查看 |
| 时间提醒 | 底部「时间提醒」 |
| 壁纸、壁纸显示设置、液态玻璃与主题色 | 底部「外观」 |
| 设置开屏页 / 预览开屏页 | 底部「外观」→「开屏页」；启动时点击开屏页可跳过 |
| 查看作者信息 | 底部「外观」→ 最下方「关于」 |
| 检查更新 | 底部「外观」→ 最下方「关于」→「检查更新」 |
| 从蓝奏云备用下载 | 发现新版本的弹窗 → 打开蓝奏云；或检查更新失败后「关于」页 → 打开蓝奏云（提取码 `7fhg`） |
| 添加桌面小组件 | 顶部「今日进度」面板 →「＋ 添加桌面小组件」；或长按桌面 → Widgets / 小组件 → 搜索「ClassUp」→ 添加「ClassUp 今日课程」 |

设置开学日期时，如果选择的不是周一，会自动调整到该日期所在周的周一。未设置开学日期时，不显示具体日期，也不标记当前周。

浏览器 `npm run dev` 预览时，教务导入、原生系统分享/图片分享、扫码导入、小组件后台调度和学习通登录会提示需要在 Android App 内使用；课表分享码、二维码生成、复制分享内容、长按拖动（鼠标长按）、单双周贴纸、课程时长进度、分组、状态样式、自动回到当前周、检测更新和开屏页（含图片选择、样式切换与预览）都可以直接验证（检测更新在预览中同样请求 GitHub API，下载链接用浏览器新标签打开）。

## 技术栈

- Vue 3 + TypeScript + Vite
- Capacitor（Android）
- `@capacitor/local-notifications`（本地通知）
- `qrcode`（生成课表分享二维码） + `fflate`（二维码分享码压缩）
- `com.journeyapps:zxing-android-embedded`（原生二维码扫描）
- 原生 Java 插件：
  - [JwxtImportPlugin.java](android/app/src/main/java/com/classup/app/JwxtImportPlugin.java)（教务登录与课表拉取）
  - [ScheduleWidgetPlugin.java](android/app/src/main/java/com/classup/app/ScheduleWidgetPlugin.java)（小组件数据写入与刷新）
  - [ScheduleWidgetProvider.java](android/app/src/main/java/com/classup/app/ScheduleWidgetProvider.java)（AppWidgetProvider / RemoteViews）
  - `WidgetRefreshScheduler` / `WidgetRefreshReceiver` / `WidgetRecompute`（原生时间重算、低功耗/高精度后台刷新）
  - [ShareTimetablePlugin.java](android/app/src/main/java/com/classup/app/ShareTimetablePlugin.java)（系统分享文本/二维码图片）
  - [QrScanPlugin.java](android/app/src/main/java/com/classup/app/QrScanPlugin.java)（相机扫描课表二维码）
  - `ChaoxingPlugin` / `ChaoxingLoginActivity` / `ChaoxingTaskActivity` / `ChaoxingSession` / `ChaoxingParser`（学习通只读作业/考试同步）
  - [OpenExternalPlugin.java](android/app/src/main/java/com/classup/app/OpenExternalPlugin.java)（用系统浏览器打开 Release / APK 下载地址）
- 无 UI 库、无路由、无状态库，保持最小依赖

原生 Java 插件的线程模型、安全边界、优化取舍与可改进项见 [docs/JAVA-AUDIT.md](docs/JAVA-AUDIT.md)。

## 本地运行	

```powershell
npm install
npm run dev      # 浏览器预览
npm run build    # 类型检查 + 构建到 dist/
npm run sync     # 构建并同步网页到 android/
npm run android  # 构建、同步并打开 Android Studio
npm run icons    # 根据 src/assets/logo.svg 生成安卓图标
```

如果是从其他机器拉取代码或新增了 Capacitor 插件，建议再执行一次：

```powershell
npx cap sync android
```

它会重新生成 Android 的插件注册、`capacitor.build.gradle` 以及 web 资源；仓库里已带有 `android/` 工程时，这一步不可省略。

### 构建 Android 调试包

环境要求：

- Android Studio，含 Android SDK Platform 37 和 Platform-Tools
- **JDK 21**：`@capacitor/local-notifications` 的 Kotlin 工具链要求 JDK 21。如果 Android Studio 自带的 JBR 版本较高导致 Gradle 报 Java toolchain 错误，请在 `Settings → Build, Execution, Deployment → Build Tools → Gradle` 里把 Gradle JDK 设为 JDK 21；把 JDK 21 放在 `%USERPROFILE%\.jdks\` 下可被 Gradle 自动发现。
- 设置 `ANDROID_HOME`，或让 Android Studio 生成 `android/local.properties`

步骤：

```powershell
npm install
npm run sync
```

然后用 Android Studio 打开 `android/` 文件夹，选择设备后点 Run；或命令行：

```powershell
cd android
.\gradlew.bat assembleDebug
```

调试包输出：

```
android/app/build/outputs/apk/debug/app-debug.apk
```

### 构建签名发布包

当前版本：`1.3.0`（`versionCode 5`）。正式发布前请确认 `capacitor.config.ts` 中的 `appId`、`appName` 和 `android/app/build.gradle` 中的 `applicationId` 已最终确定，发布后不要再改 `applicationId`。

1.3.0 的完整发布清单、签名命令、升级验证、GitHub Release 步骤和发布说明草稿见 [docs/RELEASE-1.3.0.md](docs/RELEASE-1.3.0.md)。历史版本发布指南见 [docs/RELEASE-1.2.0.md](docs/RELEASE-1.2.0.md)、[docs/RELEASE-1.1.1.md](docs/RELEASE-1.1.1.md)、[docs/RELEASE-1.1.md](docs/RELEASE-1.1.md)。上一公开版本为 `1.2.0`（`versionCode 4`，Release 已有 `ClassUp-v1.2.0.apk`），当前 `1.3.0`（`versionCode 5`）可直接作为升级版本。

> 检测更新会读取 GitHub 最新 Release 的 `tag_name`，并在**最新 Release 的资产中寻找 `.apk` 文件**。发布新版本时请把签名 APK 作为 Release 资产上传，并在 Release 正文填写更新说明，否则更新弹窗只能跳转 Release 页面。

1. 创建并妥善保存 release keystore（不要提交到 Git，也不要放进项目目录）。
2. 在 Android Studio 中执行 `Build → Generate Signed App Bundle or APK → APK → release`，选择自己的 keystore；生成后把文件改名为 `ClassUp-v1.3.0.apk`。
3. 或使用自己的 keystore 通过 `apksigner` 签名；签名后可用以下命令验证：

   ```powershell
   apksigner verify --verbose --print-certs ClassUp-v1.3.0.apk
   ```

4. 把签名包上传到 GitHub Releases 或其他分发渠道，**不要把 APK/AAB 提交到 Git**。

签名包通常输出在 `android/app/release/app-release.apk`；该目录（包括 `mapping.txt`、`output-metadata.json` 和 APK）已被 `.gitignore` 忽略。`mapping.txt` 建议自己备份，用于分析 release 崩溃堆栈，但不要公开上传。

## 目录结构

```
src/
  App.vue       主页面：周课表、每日课程、今日进度、当前课程、弹窗、手势
  room.ts       教室号提取（面板与小组件展示用）：去掉校区前缀、空白和“教室”后缀
  schedule.ts   节次/分组、上午下午晚间、课程状态、课程时长进度、小组件摘要生成
  widget.ts     ScheduleWidget 插件注册与前端同步封装
  share-code.ts 分享码生成/解析、字段校验（纯函数）
  share.ts      分享码导出 + ShareTimetable 插件封装
  share-qr.ts   二维码分享：压缩载荷、容量判断与二维码图片生成
  share-native.ts 原生扫码、二维码图片分享封装
  chaoxing.ts   学习通原生插件封装
  learning.ts   学习平台适配器、任务缓存与筛选整理
  LearningSheet.vue 学习页（学习通登录、作业/考试同步与只读查看）
  update-core.ts 检测更新：版本比较、Release 解析、GitHub API 请求与缓存（纯函数）
  update.ts     检测更新入口 + OpenExternal 插件封装
  colors.ts     色盘与颜色工具
  semester.ts   开学第一周周一、当前周与日期计算
  storage.ts    localStorage：课程、设置、壁纸、开屏页
  weeks.ts      周次解析、格式化与冲突判断
  timetable.ts  教务课表 JSON → 本应用课程
  reminders.ts  提醒数据结构与本地时间工具
  notify.ts     通知权限、调度与旧提醒迁移
  wallpaper.ts  壁纸图片压缩
  splash.ts     开屏页样式、时长、图片大小限制与默认值
  sample.ts     节次时间与示例课程
  types.ts      数据类型
  styles.css    全局样式
android/        Capacitor Android 工程
  app/src/main/java/com/classup/app/JwxtImportPlugin.java  原生教务登录与课表拉取
  app/src/main/java/com/classup/app/ScheduleWidgetPlugin.java  小组件数据写入插件
  app/src/main/java/com/classup/app/ScheduleWidgetProvider.java  AppWidgetProvider
  app/src/main/java/com/classup/app/ShareTimetablePlugin.java  系统分享面板插件
  app/src/main/java/com/classup/app/QrScanPlugin.java  原生二维码扫描插件
  app/src/main/java/com/classup/app/WidgetRecompute.java  小组件原生状态/进度重算
  app/src/main/java/com/classup/app/WidgetRefreshScheduler.java  小组件后台刷新调度
  app/src/main/java/com/classup/app/WidgetRefreshReceiver.java  开机/时间变化/定时刷新接收器
  app/src/main/java/com/classup/app/ChaoxingPlugin.java  学习通登录/抓取插件
  app/src/main/java/com/classup/app/ChaoxingLoginActivity.java  内置学习通登录 WebView
  app/src/main/java/com/classup/app/ChaoxingTaskActivity.java  带登录态打开任务原页
  app/src/main/java/com/classup/app/ChaoxingParser.java  学习通课程/作业/考试解析
  app/src/main/java/com/classup/app/ChaoxingSession.java  学习通会话与 Cookie 存储
  app/src/main/java/com/classup/app/OpenExternalPlugin.java  系统浏览器打开链接插件
  app/src/main/res/layout/widget_schedule.xml  4×2 小组件布局（LinearLayout/TextView/ProgressBar）
  app/src/main/res/xml/schedule_widget_info.xml  AppWidget 元数据
  app/src/main/res/drawable/widget_background.xml  圆角白卡片背景
  app/src/main/res/drawable/widget_progress.xml    ProgressBar 进度条样式
  app/src/main/res/drawable/widget_group_bg.xml    上午/下午/晚间标签背景
scripts/gen-icons.mjs  从 logo 生成 Android 图标
docs/RELEASE-1.1.md   1.1 版本发布指南、签名与验收清单
docs/RELEASE-1.1.1.md 1.1.1 小版本（检测更新）发布指南
docs/RELEASE-1.2.0.md 1.2.0（开屏页）发布指南与验收清单
docs/RELEASE-1.3.0.md 1.3.0（拖动/二维码/学习通）发布指南与验收清单
docs/JAVA-AUDIT.md    原生 Java 代码审计说明与设计取舍
capacitor.config.ts    Capacitor 配置
vite.config.ts         Vite 配置
```

`dist/`、`node_modules/`、`android/app/build/`、`android/app/release/`、`android/local.properties`、`android/app/src/main/assets/public/` 等均为生成文件，已被 `.gitignore` 忽略。

## 教务导入实现说明

`JwxtImportPlugin` 在原生侧完成：

1. GET `https://zfjw.xupt.edu.cn/sso/xiyoulogin`，跟随重定向到统一身份认证页
2. 从 `https://auth.xupt.edu.cn/esc-sso/api/v3/auth/policy` 获取 RSA 公钥，使用 PKCS#1 v1.5 加密密码
3. POST `https://auth.xupt.edu.cn/esc-sso/api/v3/auth/doLogin`（`authType: webLocalAuth`）
4. 跟随 SSO 票据回调进入教务系统
5. GET `/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151` 解析当前学年和学期
6. POST `/jwglxt/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151` 获取课表 JSON，再交给前端映射

实现基于 2026-12 的实际抓取。学校系统升级后接口路径或登录方式可能变化，届时需要更新插件。

导入弹窗中的「开学第一周周一」用于计算教学周、日期和“已结束”状态。导入成功后会把该日期保存到设置，并跳到当前周；如果日期不在周一，会先归一到该日期所在周的周一。导入弹窗中的「用分享码导入（无需登录）」可直接切到分享码导入，不需要教务账号。

## 课表分享与分享码导入

**A 分享给 B 的流程**

1. A 打开底部「分享课表」，默认在「分享给同学」页签，页面会生成包含当前课表与开学第一周周一的分享内容。
2. A 点击「系统分享」调起 Android 系统分享面板，发送到微信/QQ/备忘录等；也可以长按/全选 readonly 文本框手动复制整段内容。
3. B 打开 ClassUp →「分享课表」→「用分享码导入」（或从「导入课表」里的「用分享码导入（无需登录）」进入）。
4. B 粘贴整段分享内容 →「解析分享码」→ 确认或选择「开学第一周周一」→「导入并覆盖」。
5. B 无需登录教务系统，也不会使用或保存任何学号、密码；导入成功后会跳到当前周。

**分享码格式与校验**

- 分享码前缀为 `CLASSUP-SHARE-V1.`，正文是 UTF-8 JSON 的 Base64URL 编码；单条分享码可直接放在一段说明文字中，解析时会自动提取。
- 分享载荷包含：`app=ClassUp`、版本 `v=1`、导出时间、`semesterStart`（无则为 `null`）和课程数组；课程字段包括名称、老师、教室、颜色、星期、起始/结束节次、周次。
- 解析时会校验版本、课程数量（最多 200 门）、第一周周一、星期（1–7）、节次（1–10 且起 ≤ 止）、周次（1–30）、课程名长度等；异常会给出中文错误提示，不会改动现有课表。
- 分享内容不加密（Base64URL 只是编码），任何拿到分享码的人都可以导入；不要通过不可信渠道公开自己的课表。分享内容不包含学号、密码、提醒、壁纸或主题设置。
- 原生分享由 [ShareTimetablePlugin.java](android/app/src/main/java/com/classup/app/ShareTimetablePlugin.java) 调用 `Intent.ACTION_SEND` 系统分享面板完成；浏览器预览里会尝试 `navigator.share`，不支持时可在文本框手动复制。

## 桌面小组件与数据同步

**文件位置**

- `android/app/src/main/java/com/classup/app/ScheduleWidgetPlugin.java`：Capacitor 插件，接收 `payload`（当天未上课程摘要 JSON）和 `progress`（百分比），写入 `SharedPreferences`（`classup_schedule_widget`）并刷新小组件；同时提供 `requestPinWidget`，供 App 内一键请求把小组件固定到桌面。
- `android/app/src/main/java/com/classup/app/ScheduleWidgetProvider.java`：读取 SharedPreferences，用 `RemoteViews` 渲染小组件；点击整体通过 `PendingIntent` 打开 `MainActivity`。
- `android/app/src/main/res/layout/widget_schedule.xml`：4×2 布局，只使用 `LinearLayout`、`TextView`、`ProgressBar`；文本均 `ellipsize="end"`。
- `android/app/src/main/res/xml/schedule_widget_info.xml`：4×2 元数据（`minWidth=250dp`、`minHeight=110dp`、`updatePeriodMillis=1800000`）。
- `android/app/src/main/res/drawable/widget_background.xml`：白色圆角卡片 + 细边框。
- `android/app/src/main/res/drawable/widget_progress.xml`、`widget_group_bg.xml`：进度条和上午/下午/晚间标签背景。
- `android/app/src/main/AndroidManifest.xml`：`ScheduleWidgetProvider` 的 `APPWIDGET_UPDATE` Receiver 注册。
- `MainActivity.java`：注册 `ScheduleWidgetPlugin` 和 `ShareTimetablePlugin`。
- `src/widget.ts`：前端 `ScheduleWidget` 插件封装；`src/schedule.ts` 生成摘要和进度。

**运行步骤**

1. 安装依赖并同步原生工程：

   ```powershell
   npm install
   npx cap sync android
   ```

2. 用 Android Studio 打开 `android/` 并安装到手机/模拟器（或 `npm run sync` 后 `.\gradlew.bat assembleDebug`）。
3. 打开 ClassUp App 一次，让前端将当天摘要写入小组件（App 在前台时每分钟同步一次；在后台存活时定时器通常也会继续，但可能被系统节流；回到前台时会立即刷新）。
4. 在「今日进度」面板点「＋ 添加桌面小组件」：Android 8.0+ 且桌面支持时，会弹出系统添加确认框；如果桌面不支持，会提示改用长按桌面 → Widgets / 小组件 → 搜索 `ClassUp` → 添加「ClassUp 今日课程」。
5. 添加后若数据为空，重新打开一次 App 即可；小组件数据在 App 完全退出后保留最后一次同步结果。

**分组与状态规则**

- 默认节次（按学校实际作息）：第 1 节 08:00–08:50、第 2 节 08:55–09:45、第 3 节 10:15–11:05、第 4 节 11:10–12:00、第 5 节 14:30–15:20、第 6 节 15:25–16:15、第 7 节 16:35–17:25、第 8 节 17:30–18:20；晚间第 9 节 18:25–19:15、第 10 节 19:20–20:10。修改 `src/sample.ts` 的 `PERIODS` 和 `PERIOD_ENDS` 即可；分组会自动按“12:00 前结束 / 12:00 后开始 / 18:00 后开始”重新计算。
- 课表上「一节课」= 连续两小节，即上午 2 大节、下午 2 大节、晚间 1 大节：第 1 大节（1-2 节）08:00–09:45、第 2 大节（3-4 节）10:15–12:00、第 3 大节（5-6 节）14:30–16:15、第 4 大节（7-8 节）16:35–18:20、晚间第 5 大节（9-10 节）18:25–20:10。网格保留 8 个小节行 + 晚间 2 行，课程块跨连续两行；**主页和每日课程左侧的时间列按这 5 个大节显示时间范围**，与小组件/今日进度面板一致；课程时长进度、状态、下一节课和小组件都按合并后的起止时间计算。
- 课程状态按实际日期判断：今天之前（包括更早的星期和更早的周）全部为「已结束」并置灰；未来周的课程保持正常。未设置开学日期时，按星期和当前时间兜底判断。
- 今日课程时长进度 = 已上课程分钟数 / 今日课程总分钟数；课间和没有课的时间不计入，进行中的课程只计入已经过去的分钟；小组件始终使用实际当前周，未设置校历时退回当前查看的周。
- 小组件只显示未结束课程，已结束课程只计入 `已上/总` 数字；摘要中的课程顺序为按时间排序的前两门。
- 「今日剩余 N 节」按未结束课程统计，包含正在进行的课程；`已上` 只统计已经结束的课程。

## 隐私

- 教务账号密码只在导入这一次登录过程中使用，不写入本地存储、不写入日志
- Capacitor 原生桥日志已在 `capacitor.config.ts` 中关闭（`loggingBehavior: 'none'`），避免插件调用参数（学号、密码）被写入 Android logcat
- 导入后的课程、提醒、主题和壁纸都只保存在本机
- 壁纸只在本机压缩，不会上传
- 开屏页图片只在本机压缩保存，不会上传；开屏页设置（开关、样式）和图片都只保存在本机 `localStorage`
- 小组件摘要（课程名、教室、时间、进度）只写入 App 私有 `SharedPreferences`，桌面小组件不联网
- 课表分享码只包含课表信息和开学第一周周一，不包含学号、密码、提醒、壁纸或主题设置；分享通过系统分享面板或用户手动复制完成，不经过服务器
- 分享码是 Base64URL 编码而非加密，拿到分享码的人可以导入；请只分享给信任的人
- 检测更新只请求公开的 GitHub Releases API（`api.github.com`）和 GitHub 下载页，不携带学号、密码、课表或设备标识；检查时间、忽略的版本号只保存在本机 `localStorage`；下载 APK 由系统浏览器完成
- 蓝奏云备用下载由系统浏览器打开分享页，App 不向蓝奏云发送课表或账号信息；提取码固定写在 App 内并显示在更新弹窗中
- 扫码导入只使用相机识别二维码内容，图片/视频不会上传或保存；二维码分享内容与文本分享码相同，不包含学号、密码
- 学习通登录在 App 内置 WebView 内完成，不保存账号密码；登录 Cookie 只保存在本机（尽量加密），仅用于读取本人课程、作业和考试信息，不发送到任何第三方服务器
- 学习通同步为只读，不自动提交作业、不答题、不参加或操作考试；作业/考试数据只缓存在本机
- 应用不包含统计、广告或第三方数据上报

## 已知限制

- 仅适配西安邮电大学当前教务系统；其他学校需要改导入插件
- 没有固定时间的实践课不会导入（导入完成后的提示会说明数量）
- 目前只有自定义时间提醒，尚未自动按课表生成“上课前提醒”
- 提醒可能受系统省电策略影响；如未开启「闹钟和提醒」权限，触发时间可能延迟
- 安卓没有统一的“灵动岛”接口，本应用发送的是标准本地通知；小米超级岛、OPPO 流体云、vivo 原子岛等需要各厂商适配，不能保证被系统展示成灵动岛
- 小组件状态由原生按当前时间重算，默认低功耗后台刷新在课程开始/结束边界和每日零点附近触发，可能因 Android Doze/省电策略延迟几分钟；App 完全退出且长时间跨日后可能显示「打开 App 更新今日课程」。可在「外观 → 桌面小组件」开启高精度刷新（需要精确闹钟权限）
- App 内「添加桌面小组件」依赖桌面启动器支持 `requestPinAppWidget`（Android 8.0+）；部分第三方桌面可能不支持，此时会提示手动添加
- 课表分享码在聊天软件中可能被截断或改写；如果解析失败，请重新复制完整分享内容。分享内容没有加密，长度也会随课程数量增加
- 二维码分享受二维码容量限制（默认 M 级纠错，分享码上限 2200 字符；实测约 100 门普通课程可生成，200 门会超限回退文本分享）；课程很多时会提示改用文本分享。扫码需要相机权限，只支持 ClassUp 分享码
- 系统分享/二维码图片分享最终由 Android 分享面板和目标 App 决定；部分目标 App 可能不接受纯文本或图片，失败时会提示并可用「复制内容」兜底
- 课程拖动使用长按手势（约 0.4 秒）；课程块上设置了 `touch-action: none` 以避免拖动时误滚动，滚动课表请从空白格或时间列开始滑动
- 学习通同步为非官方只读抓取：接口/页面结构可能随学习通改版变化，登录可能遇到验证码/滑块/学校 SSO/风控，且没有真实账号完成全量验证；1.3 只内置学习通，其他平台需后续适配。同步默认最多抓 20 门课（硬上限 30），两次同步间隔至少约 15 秒；课程更多时会截断并在 warnings 提示，接口异常会给出提示并保留上次缓存
- 学习通作业/考试以平台返回内容为准，部分作业可能只有“剩余 X 天”需要估算截止时间；考试状态、时间可能因教师设置或接口变化而不完整
- 原生扫码使用 zxing-android-embedded 自带 `CaptureActivity`（横屏、旧 Camera1 API）；个别新设备若不支持 Camera1，需要改用 CameraX/ML Kit 或自定义扫描页
- 教务导入和分享码导入都必须确认「开学第一周周一」；没有开课日历时无法计算准确日期
- 「重新进入 App 自动回到当前周」需要已设置「开学第一周周一」且当前处于教学周内；未设置校历、学期未开始或已结束时保留上次查看的周次
- 检测更新依赖 GitHub 可访问性与 GitHub API 未认证频率限制（约 60 次/小时/IP）；启动自动检查每 24 小时最多一次，手动检查不受此限制；失败不会影响 App 使用
- 检测更新读取 GitHub 最新正式 Release（非 draft、非 prerelease）的 `tag_name` 与 `.apk` 资产：发布新版本时必须递增版本号/Tag，并把签名 APK 上传为 Release 资产，同时填写 Release 正文作为更新说明；没有 `.apk` 资产时只能跳转 Release 页面
- 蓝奏云只作为检测到新版本后的**备用下载**，不参与版本检测；如果 GitHub API 本身不可访问，自动/手动检查仍会失败，可在失败后的「关于」页打开蓝奏云手动下载。备用链接和提取码当前写在 `src/update-core.ts` 的 `FALLBACK_UPDATE` 中，更换后需要重新发版
- 检测更新从 1.1.1 开始提供；1.0.0 / 1.1.0 用户需要手动安装一次 1.1.1 后才能自动发现后续版本。APK 下载和安装由系统浏览器/安装器完成，App 不静默安装
- 开屏页是 App 内的开屏页面：Android 系统启动画面（默认应用图标/背景）之后、WebView 加载完成后展示；开屏页展示约 2 秒，点击可跳过。自定义图片限制最长边 1600px、压缩后约 1.2MB 以内，与壁纸共享 localStorage 空间
- 开屏页的「极简标志」样式不使用自定义图片；自定义图片仅在「全屏海报」和「居中卡片」中显示
- 默认节次时间见 `src/sample.ts`：第 1–8 节每节 50 分钟；晚间第 9–10 节合为第 5 大节 18:25–20:10（按 9 节 18:25–19:15、10 节 19:20–20:10 拆分）；如学校作息不同请调整 `PERIODS` 和 `PERIOD_ENDS`

## 后续计划

- 自动按课表生成上课前提醒
- JSON 文件备份与恢复
- Android 16 Live Updates / 厂商灵动岛适配
- 更多学习平台适配器（雨课堂、智慧树等）
- 学习通作业截止提醒

## 更新记录

### v1.3.0

- 课程拖动：周课表长按课程拖动换天/换节，标准两小节课程吸附连续两节，边缘自动滚动，冲突回退并提示
- 内容超过可视区域时可滚动/滑动；单双周课程显示「单周 / 双周」贴纸
- 分享课表新增二维码生成、App 内扫码导入、二维码图片分享；分享码压缩为 `CLASSUP-SHARE-QR1.` 并保留旧 V1 文本码兼容
- 修复/加固系统分享：明确错误提示，新增「复制内容」兜底与二维码图片分享
- 小组件原生按当前时间重算状态、剩余/已上/总节数和进度；默认低功耗后台刷新，新增「外观 → 桌面小组件 → 高精度刷新」开关与精确闹钟权限引导
- 新增学习通只读同步：内置 WebView 登录、作业/考试抓取、学习页筛选/缓存/打开原页；不保存密码，不刷课/刷题/自动提交
- 新增 `QrScanPlugin`、`ChaoxingPlugin`、学习通登录/任务 Activity 与小组件后台调度组件；引入 `qrcode`、`fflate`、`zxing-android-embedded`
- 开屏页默认改为关闭（仍可在外观中手动开启）
- `versionCode` 升级为 5

### v1.2.0

- 新增开屏页：冷启动展示约 2 秒，点击可立即跳过
- 支持自定义开屏图片，本机压缩为 WebP（最长边 1600px）后保存，不上传
- 新增 3 种开屏样式：全屏海报 / 居中卡片 / 极简标志
- 「外观 → 开屏页」支持选择/移除图片、切换样式、开关「启动时显示」、直接预览开屏页
- 开屏页设置和图片保存在本机，重启后保持；极简标志样式忽略自定义图片
- 检测更新弹窗增加蓝奏云备用下载途径（`https://wwbng.lanzouq.com/b01jtn2dhg`，提取码 `7fhg`），支持一键打开与复制提取码；检查更新失败后的「关于」页也可使用备用下载
- `versionCode` 升级为 4

### v1.1.1

- 新增检测更新：关于页手动检查、启动/回前台自动检查（24 小时内最多一次）、更新说明弹窗、APK/Release 跳转、稍后提醒与版本忽略
- 新增 `OpenExternalPlugin`，用系统浏览器打开 GitHub Release 与 APK 下载地址
- 修正第 1–8 节课时间：08:00–08:50、08:55–09:45、10:15–11:05、11:10–12:00、14:30–15:20、15:25–16:15、16:35–17:25、17:30–18:20；晚间第 5 大节（9–10 节）为 18:25–20:10
- 明确课表「一节课 = 连续两小节」：课程块跨连续两行、时间按两小节合并；点击空白格新建课程时默认选中所属的连续两节
- 主页与每日课程左侧时间列改为大节时间块（1-2 节 08:00–09:45、3-4 节 10:15–12:00、5-6 节 14:30–16:15、7-8 节 16:35–18:20、9-10 节 18:25–20:10），与小组件中的时间一致
- `versionCode` 升级为 3

### v1.1.0

- 外观中新增「关于」，展示版本、作者、邮箱和 GitHub 仓库
- 壁纸画质提升：优先 WebP 压缩，最长边从 1600px 提升到 2560px
- 新增壁纸显示设置：铺满屏幕 / 完整显示、顶部 / 居中 / 底部焦点、0–60% 壁纸淡化
- 完整显示时用同一张壁纸的模糊背景填满两侧
- 新增「今日进度」时间线面板、已结束/进行中/未开始课程状态和每分钟刷新
- 今日进度改为按课程总时长计算（已上分钟 / 今日课程总分钟），不再按 08:00–22:00 的时间流逝计算
- 今天之前上过的课全部置灰：按课程实际日期判断，历史周和本周较早的星期都会显示「已结束」
- 新增 4×2 原生桌面小组件（今日未上课程、进度、教学周、点击打开 App）
- 「今日进度」面板新增「＋ 添加桌面小组件」快捷按钮，通过系统 `requestPinAppWidget` 添加
- 周课表、每日课程和小组件按上午/下午/晚间分组展示
- 教务导入新增「开学第一周周一」必填提示，导入成功后跳转到当前周
- 新增课表分享码：A 通过系统分享发送，B 在 App 内粘贴即可导入，无需登录教务系统
- 每日课程支持左右滑动切换周几并循环
- 今日课程全部结束后不再显示当前/下一节课，也不显示明天的课
- 重新打开 App 或从后台回到前台时自动进入当前教学周
- 顶部周次栏合并到今日进度面板底部，位于「＋ 添加桌面小组件」右侧；去掉可见边框/背景但保留原点击范围
- `versionCode` 升级为 2

### v1.0.0

- 首个版本：双页课表、滑动切周、每日课程、教务导入、提醒、壁纸与液态玻璃外观
