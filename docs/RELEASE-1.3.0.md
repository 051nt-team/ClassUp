# ClassUp 1.3.0 发布指南

> **归档**：本指南对应 ClassUp 1.3.0（历史）；当前版本见 [1.4.2 发布指南](RELEASE-1.4.2.md)。历史回滚建议的 1.3.1 未发布（versionCode 6 实际由 1.4.0 使用）。

本指南用于发布 **ClassUp 1.3.0**：课程拖动/滚动适配、单双周贴纸、二维码分享与扫码导入、系统分享修复、小组件状态自动更新、学习通作业/考试只读同步。

## 版本状态

| 项目 | 值 |
|---|---|
| 应用版本 | `package.json` → `1.3.0` |
| Android 版本 | `android/app/build.gradle` → `versionName "1.3.0"` / `versionCode 5` |
| applicationId | `com.classup.app` |
| 上一公开版本 | `1.2.0`（`versionCode 4`） |
| 建议 Git Tag | `v1.3.0` |
| 建议发布标题 | **ClassUp 1.3.0** |
| 目标签名包名 | `ClassUp-v1.3.0.apk` |

`versionCode 5` 高于 `1.2.0`（`versionCode 4`），可直接覆盖升级；1.2.0 用户可通过检测更新发现 1.3.0。

## 新增与修复

- 课程拖动：周课表长按约 0.4 秒拖动课程换天/换节；标准两小节课程吸附到所属大节；靠近课表上下边缘自动滚动；目标格高亮，冲突回退并提示
- 内容超过可视区域时可滚动/滑动；单双周课程显示「单周 / 双周」贴纸
- 二维码分享：使用压缩载荷（`CLASSUP-SHARE-QR1.`），兼容旧文本分享码；超出容量提示改用文本分享
- App 内扫码导入：`QrScanPlugin` + zxing；解析后预览、确认导入
- 系统分享修复/加固：明确错误提示；新增「复制内容」；新增二维码 PNG 图片分享（FileProvider）
- 小组件原生按当前时间重算状态、剩余/已上/总节数与课程时长进度；默认低功耗后台刷新；「外观 → 桌面小组件」提供高精度刷新开关和精确闹钟权限引导
- 学习通只读同步：内置 WebView 登录、抓取课程/作业/考试、学习页筛选/缓存/打开原页；不保存密码、不自动提交、不刷课刷题
- 开屏页默认改为关闭（可在「外观 → 开屏页」手动开启「启动时显示」）；学习页精简只读提示文案
- 新增权限/组件：`CAMERA`、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`、`QrScanPlugin`、`ChaoxingPlugin`、学习通两个 Activity、小组件刷新 Receiver
- 新依赖：`qrcode`、`fflate`、`com.journeyapps:zxing-android-embedded:4.3.0`
- `versionCode` 升级为 5

## 1. 构建与签名

```powershell
npm install
npm run sync

$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'
cd android
.\gradlew.bat clean :app:assembleRelease --console=plain
```

输出：`android/app/build/outputs/apk/release/app-release-unsigned.apk`。

使用与 1.2.0 相同的 release keystore 签名；必须使用同一把 keystore，否则无法覆盖升级。

```powershell
$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'
$bt = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
$env:CLASSUP_KS_PASS = '<keystore 密码>'
$env:CLASSUP_KEY_PASS = '<key 密码>'

& "$bt\zipalign.exe" -f -p 4 `
  android\app\build\outputs\apk\release\app-release-unsigned.apk `
  ClassUp-v1.3.0-aligned.apk

& "$bt\apksigner.bat" sign `
  --ks 'C:\Users\Administrator\keystores\classup-release.jks' `
  --ks-key-alias classup `
  --ks-pass env:CLASSUP_KS_PASS `
  --key-pass env:CLASSUP_KEY_PASS `
  --out ClassUp-v1.3.0.apk `
  ClassUp-v1.3.0-aligned.apk

Remove-Item Env:CLASSUP_KS_PASS, Env:CLASSUP_KEY_PASS
```

验证：

```powershell
$bt = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
& "$bt\apksigner.bat" verify --verbose --print-certs ClassUp-v1.3.0.apk
& "$bt\aapt.exe" dump badging ClassUp-v1.3.0.apk | Select-Object -First 1
& "$bt\aapt.exe" dump permissions ClassUp-v1.3.0.apk
Get-FileHash ClassUp-v1.3.0.apk -Algorithm SHA256
```

期望第一行包含 `versionCode='5' versionName='1.3.0'`，权限包含 `INTERNET`、`CAMERA`、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`。发布前抽查 `mapping.txt` 保留 `QrScanPlugin`、`ChaoxingPlugin`、`ShareTimetablePlugin`、`ScheduleWidgetPlugin` 及 `scan`/`login`/`fetchTasks`/`shareImage` 等方法。

## 2. 签名包验收清单

### 课表与分享

- [ ] 已安装 1.2.0 正式签名包时 `adb install -r ClassUp-v1.3.0.apk` 可覆盖升级，课表/提醒/壁纸/开屏页保留
- [ ] 周课表长按课程约 0.4 秒可拖动到其他天/节；第 4 节上松手吸附为 3-4 节；拖到上下边缘自动滚动；冲突时回退并提示
- [ ] 短按课程仍打开编辑弹窗；左右滑切周不被破坏
- [ ] 单周课程显示「单周」、双周课程显示「双周」、每周/单双混合不显示贴纸（周课表 + 每日课程）
- [ ] 分享弹窗「生成二维码」显示二维码；「复制二维码文本」得到 `CLASSUP-SHARE-QR1.` 码；用「用分享码导入」粘贴可解析
- [ ] 用另一台设备/模拟器在 App 内「扫码导入」扫描二维码，可预览课程并导入（需要允许相机权限）
- [ ] 课程很多时二维码超过容量会提示改用文本分享（约 100 门普通课程可生成）
- [ ] 系统分享可打开分享面板；「复制内容」可复制 V1 分享文本；二维码「分享二维码图片」可把 PNG 发给其他 App
- [ ] 取消扫码不显示红色错误；相机权限被拒有中文提示

### 小组件

- [ ] 添加小组件后，课程开始/结束状态、剩余节数、已上/总节数和进度能在 App 关闭后自动更新（默认可能延迟几分钟）
- [ ] 「外观 → 桌面小组件」显示下次刷新时间；高精度开关可切换
- [ ] 未授权精确闹钟时开启高精度，会提示已自动降级为低功耗，并可点「去开启」跳到系统设置；授权后返回 App 生效
- [ ] 跨日后小组件不显示旧课程（显示“打开 App 更新今日课程”），打开 App 或后台刷新后恢复

### 学习通（需用真实测试账号验证）

- [ ] 底部「学习」可打开学习页；未登录时引导登录
- [ ] 「登录学习通」打开内置 WebView，可完成账号密码/验证码/扫码/学校 SSO；取消不报错
- [ ] 登录后同步能列出课程、作业、考试；可切换待完成/全部、按截止/开始时间排序
- [ ] 作业/考试缓存到本机；重启 App 后能显示缓存；退出登录清除会话
- [ ] 点击任务可在带登录态的内置 WebView 打开原页（只读，不自动提交）
- [ ] 网络失败/登录过期/页面改版时有中文错误或 warnings，不崩溃
- [ ] 确认没有任何刷课、刷题、自动答题、自动提交、考试解锁行为
- [ ] 学习通同步默认最多 20 门课程（硬上限 30），12 秒内重复同步会被限流；课程多时 warnings 显示截断

> 学习通接口为非官方只读抓取，当前开发环境没有真实账号完成端到端验证；发布前务必用测试账号按上表完整走一遍，尤其确认登录 Cookie、作业/考试接口和考试解析是否适配当前学校/账号。若考试解析不符，可先保留作业功能并记录 warnings，再发补丁修复。
> 另外：课程内考试接口结构未确认时，代码会尝试全校考试表兜底并在 warnings 说明；作业截止时间可能由“剩余 X 天”估算，精确时间以学习通详情页为准。

### 已有功能回归

- [ ] 开学第一周周一、自动当前周、历史课程置灰、今晚/下一节课隐藏、时间提醒、教务导入、桌面小组件添加、外观/开屏页、检测更新与蓝奏云备用下载

## 3. 上传 Release

1. 推送代码并打 Tag：

   ```powershell
   git status
   git add README.md docs src android package.json package-lock.json
   git commit -m "发布 ClassUp 1.3.0"
   git tag v1.3.0
   git push origin main
   git push origin v1.3.0
   ```

2. 在 GitHub 新建 Release：Tag `v1.3.0`，标题 `ClassUp 1.3.0`，上传签名后的 `ClassUp-v1.3.0.apk`，正文填写发布说明。

### 发布说明草稿

```markdown
## ClassUp 1.3.0

### 新增
- 长按课程拖动调整时间：自动吸附连续两节、边缘自动滚动、冲突提示
- 单双周贴纸：课程块显示「单周 / 双周」
- 课表二维码分享与 App 内扫码导入；二维码图片可分享
- 学习通只读同步作业/考试（登录后在学习页查看，不刷课/不自动提交）
- 小组件状态后台自动更新；外观可开启高精度刷新

### 修复
- 加固系统分享，增加错误提示与「复制内容」兜底
- 内容超出屏幕可正常滚动

### 说明
- 蓝奏云备用下载：https://wwbng.lanzouq.com/b01jtn2dhg 提取码 7fhg
- 学习通为非官方只读抓取，接口可能随平台改版；首次使用需在 App 内登录学习通
- 高精度小组件刷新需要系统“闹钟和提醒”权限，未授权会自动降级
```

3. 发布后确认：资产含 `ClassUp-v1.3.0.apk`；`releases/latest` 返回 `tag_name: v1.3.0`；用 1.2.0 安装包「检查更新」可发现 1.3.0。

## 4. 回滚与限制

- 当前线上为 1.2.0；若 1.3.0 有严重问题，修复后发布 1.3.1 / versionCode 6，不要降级。
- 学习通登录/抓取为非官方接口，可能因平台改版失效；必须先真实账号验收。
- zxing 自带扫描页为横屏 Camera1；部分新设备可能需改用 CameraX/ML Kit。
- 精确闹钟权限在 Android 14+ 默认未授予；未授权时小组件高精度自动降级，不影响低功耗刷新。
- 二维码默认 M 级、上限 2200 字符；超限自动提示文本分享。
- 相机、小组件后台刷新、学习通登录等行为需在真机/模拟器实测；build 环境无法替代账号验证。
