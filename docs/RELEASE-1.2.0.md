# ClassUp 1.2.0 发布指南（开屏页）

> **归档**：本指南对应 ClassUp 1.2.0（历史）；当前版本见 [1.4.2 发布指南](RELEASE-1.4.2.md)。v1.2.0 tag 的 `package.json` 仍为 1.1.1（发布包由工作树构建）；回滚建议的 1.2.1 未发布（versionCode 5 实际由 1.3.0 使用）。

本指南用于发布 **ClassUp 1.2.0**，本次新增可自定义图片和样式的开屏页。

## 版本状态

| 项目 | 值 |
|---|---|
| 应用版本 | `package.json` → `1.2.0` |
| Android 版本 | `android/app/build.gradle` → `versionName "1.2.0"` / `versionCode 4` |
| applicationId | `com.classup.app` |
| 上一公开版本 | `1.1.1`（`versionCode 3`，GitHub Release 已有 `ClassUp-v1.1.1.apk`） |
| 更早版本 | `1.1.0`（`versionCode 2`）、`1.0.0`（`versionCode 1`） |
| 建议 Git Tag | `v1.2.0` |
| 建议发布标题 | **ClassUp 1.2.0** |
| 目标签名包名 | `ClassUp-v1.2.0.apk` |

`versionCode 4` 高于 `1.1.1`（`versionCode 3`），可直接覆盖升级；1.1.1 及之后的用户可通过检测更新发现 1.2.0。

## 本次更新内容

- 新增开屏页：冷启动展示约 2 秒，点击可立即跳过
- 自定义开屏图片：本地压缩（WebP 优先、最长边 1600px、约 1.2MB 内），不上传
- 3 种样式：全屏海报 / 居中卡片 / 极简标志
- 「外观 → 开屏页」：选择/移除图片、切换样式、开关「启动时显示」、预览开屏页
- 开屏设置和图片保存在本机；重启后保持
- 更新弹窗增加蓝奏云备用下载途径（`https://wwbng.lanzouq.com/b01jtn2dhg`，提取码 `7fhg`）；检查更新失败后的「关于」页也可打开蓝奏云或复制提取码
- `versionCode` 升级为 4

> 开屏页是 App 内的页面：Android 系统启动画面之后、WebView 加载完成后显示；自定义图片只作用于 App 内开屏页，不改变系统启动画面。

## 1. 构建与签名

```powershell
npm install
npm run sync

$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'
cd android
.\gradlew.bat clean :app:assembleRelease --console=plain
```

输出：`android/app/build/outputs/apk/release/app-release-unsigned.apk`。

使用与 `1.1.0/1.1.1` 相同的 release keystore 签名；**必须使用同一把 keystore**，否则无法覆盖升级。

Android Studio 方式：

1. 打开 `android/` 目录；
2. `Build → Generate Signed App Bundle or APK → APK → Next`；
3. 选择 release keystore，alias 填 `classup`，输入密码；
4. 选择 `release`，完成后把文件复制为 `ClassUp-v1.2.0.apk`。

命令行方式（密码通过环境变量传入，不要写进脚本或提交）：

```powershell
$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'
$bt = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
$env:CLASSUP_KS_PASS = '<keystore 密码>'
$env:CLASSUP_KEY_PASS = '<key 密码>'

& "$bt\zipalign.exe" -f -p 4 `
  android\app\build\outputs\apk\release\app-release-unsigned.apk `
  ClassUp-v1.2.0-aligned.apk

& "$bt\apksigner.bat" sign `
  --ks 'C:\Users\Administrator\keystores\classup-release.jks' `
  --ks-key-alias classup `
  --ks-pass env:CLASSUP_KS_PASS `
  --key-pass env:CLASSUP_KEY_PASS `
  --out ClassUp-v1.2.0.apk `
  ClassUp-v1.2.0-aligned.apk

Remove-Item Env:CLASSUP_KS_PASS, Env:CLASSUP_KEY_PASS
```

验证：

```powershell
$bt = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
& "$bt\apksigner.bat" verify --verbose --print-certs ClassUp-v1.2.0.apk
& "$bt\aapt.exe" dump badging ClassUp-v1.2.0.apk | Select-Object -First 1
Get-FileHash ClassUp-v1.2.0.apk -Algorithm SHA256
```

期望第一行包含 `versionCode='4' versionName='1.2.0'`。

## 2. 签名包验收

- [ ] 已安装 1.1.1 正式签名包时，`adb install -r ClassUp-v1.2.0.apk` 可以覆盖升级且课表/设置保留
- [ ] 冷启动先显示开屏页（默认全屏海报/主题色渐变，无自定义图片时显示 C 标志与 ClassUp），约 2 秒后自动进入主页
- [ ] 开屏页显示时点击任意位置可立即跳过
- [ ] 「外观 → 开屏页」可选择图片、移除图片、切换 3 种样式、预览开屏页
- [ ] 选择一张普通照片后：预览和重启均显示自定义图片，图片被压缩保存；无图片时回退到主题色渐变
- [ ] 切到「居中卡片」：背景模糊、图片在居中卡片中；切到「极简标志」：不使用自定义图片
- [ ] 关闭「启动时显示」后重启不再出现开屏页；重新开启后恢复
- [ ] 「关于」版本显示 `v1.2.0`；检测更新可用（发布 1.2.0 后 1.1.1 可发现）
- [ ] 发现新版本弹窗中有「蓝奏云备用下载」区域：提取码 `7fhg`、打开蓝奏云、复制提取码均可用
- [ ] 模拟网络失败后，关于页显示错误提示与蓝奏云备用下载入口
- [ ] 原有功能抽查：课表/时间、大节时间列、连续两小节配对、检测更新、分享码、桌面小组件、提醒、壁纸

## 3. 上传 Release（关键）

1. 推送代码并打 Tag：

   ```powershell
   git status
   git add README.md docs src android package.json package-lock.json
   git commit -m "发布 ClassUp 1.2.0：新增开屏页"
   git tag v1.2.0
   git push origin main
   git push origin v1.2.0
   ```

2. 在 GitHub 新建 Release：
   - Tag：`v1.2.0`
   - 标题：`ClassUp 1.2.0`
   - 上传资产：**签名后的 `ClassUp-v1.2.0.apk`**
   - 正文：填写下面的发布说明

### 发布说明草稿

```markdown
## ClassUp 1.2.0

### 新增
- 新增开屏页：冷启动展示约 2 秒，点击可跳过
- 支持自定义开屏图片，本机压缩保存，不上传
- 3 种开屏样式：全屏海报 / 居中卡片 / 极简标志
- 「外观 → 开屏页」支持开关启动显示、切换样式、选择/移除图片和预览
- 检测更新弹窗提供蓝奏云备用下载途径（提取码 7fhg），GitHub 下载慢或打不开时可使用

### 说明
- 开屏页为 App 内页面，位于系统启动画面之后
- 自定义图片仅用于全屏海报和居中卡片；极简标志使用主题色渐变
- 开屏设置与图片只保存在本机
- 蓝奏云备用下载：https://wwbng.lanzouq.com/b01jtn2dhg 提取码：7fhg（仅作下载备用，不参与版本检测）
```

3. 发布后确认：
   - 资产列表有 `ClassUp-v1.2.0.apk`
   - Release 正文非空
   - `https://api.github.com/repos/051nt-team/ClassUp/releases/latest` 返回 `tag_name: v1.2.0`
   - 用 1.1.1 安装包点「检查更新」能发现 1.2.0 并下载或跳转

## 4. 回滚与注意事项

- 当前线上是 `1.1.1`；如果 1.2.0 有严重问题，修复后发布 `1.2.1 / versionCode 5`，不要降级。
- 建议保留 `ClassUp-v1.1.1.apk` 作为回滚参考包。
- 开屏页依赖的图片保存在本机 `localStorage`；与壁纸一起受浏览器存储上限约束，图片过大时会提示换一张更小的图片。
- 开屏页默认开启；用户可在「外观 → 开屏页」中关闭「启动时显示」，也可随时预览。
