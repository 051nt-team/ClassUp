# ClassUp 1.1 发布指南

> **归档**：本指南对应 ClassUp 1.1（历史）；当前版本见 [1.4.2 发布指南](RELEASE-1.4.2.md)。v1.0.0 tag 与发布包的版本/权限记录不完全一致；回滚建议的后续版本号以实际发布为准。

> 本指南对应 1.1.0（`versionCode 2`）发布。加入检测更新后的 1.1.1 补丁发布请见 [RELEASE-1.1.1.md](RELEASE-1.1.1.md)。

本指南用于把当前代码作为 **ClassUp 1.1** 正式发布。建议对外展示名为 **ClassUp 1.1**，版本号保持 `1.1.0`，Git Tag 使用 `v1.1.0`。

## 当前状态

| 项目 | 值 |
|---|---|
| 应用版本 | `package.json` → `1.1.0` |
| Android 版本 | `android/app/build.gradle` → `versionName "1.1.0"` / `versionCode 2` |
| applicationId | `com.classup.app` |
| 上一公开版本 | `1.0.0`（`versionCode 1`） |
| 当前未签名包 | 根目录 `ClassUp-v1.1.0-unsigned.apk` |
| 当前调试包 | 根目录 `ClassUp-v1.1.0-debug.apk` |

`versionCode 2` 高于已公开的 `1.0.0`（`versionCode 1`），可直接作为升级版本发布。**如果此前已经对外分发过任何签名的 `1.1.0` 包，不要复用 `versionCode 2`**，应先把 `versionCode` 加到 `3` 并调整 `versionName`（例如 `1.1.1`）后重新构建。

## 发布前检查

- [ ] 确认 `package.json`、`android/app/build.gradle` 的版本号和 `applicationId` 与上表一致
- [ ] 确认仍使用与 `1.0.0` 相同的 release keystore；更换 keystore 会导致老用户无法覆盖安装
- [ ] 确认 keystore、密码、`android/local.properties`、`android/app/release/`、`mapping.txt`、APK 没有被提交到 Git
- [ ] 确认 `npx cap sync android` 已执行，`android/app/src/main/assets/public/` 是本次构建的最新前端产物
- [ ] 在真机或模拟器上完成下面的“签名包验收”清单
- [ ] 如果用户此前没有设置「开学第一周周一」，提醒他们在「第 N 周」弹窗或重新导入时补设；否则自动回到当前周、历史周按日期置灰不会生效

## 1. 构建发布包

环境：Android SDK Platform 37、Build-Tools 36.0.0、JDK 21。

```powershell
npm install
npm run sync

$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'
cd android
.\gradlew.bat clean :app:assembleRelease --console=plain
```

输出：

```text
android/app/build/outputs/apk/release/app-release-unsigned.apk
```

根目录的 `ClassUp-v1.1.0-unsigned.apk` 是同类未签名产物，正式分发前必须使用自己的 release keystore 重新签名。

## 2. 签名

### 方式 A：Android Studio（推荐）

1. 用 Android Studio 打开项目的 `android/` 目录，等待 Gradle Sync 完成。
2. 选择 `Build → Generate Signed App Bundle or APK → APK → Next`。
3. 选择已有 release keystore（例如 `C:\Users\Administrator\keystores\classup-release.jks`），alias 填 `classup`，输入 keystore/key 密码。
4. 选择 `release` 变体，完成签名。
5. 把生成文件复制到项目根目录并命名为 `ClassUp-v1.1.0.apk`。不要提交到 Git。

> 一定要使用 `1.0.0` 发布时的同一把 keystore，alias 和密码也需保持一致，否则已安装 1.0.0 的用户无法通过覆盖安装升级。

### 方式 B：命令行 apksigner

不要把密码写进脚本或 Git。下面通过环境变量传入密码：

```powershell
$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'
$bt = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
$env:CLASSUP_KS_PASS = '<keystore 密码>'
$env:CLASSUP_KEY_PASS = '<key 密码>'

& "$bt\zipalign.exe" -f -p 4 `
  android\app\build\outputs\apk\release\app-release-unsigned.apk `
  ClassUp-v1.1.0-aligned.apk

& "$bt\apksigner.bat" sign `
  --ks 'C:\Users\Administrator\keystores\classup-release.jks' `
  --ks-key-alias classup `
  --ks-pass env:CLASSUP_KS_PASS `
  --key-pass env:CLASSUP_KEY_PASS `
  --out ClassUp-v1.1.0.apk `
  ClassUp-v1.1.0-aligned.apk

Remove-Item Env:CLASSUP_KS_PASS, Env:CLASSUP_KEY_PASS
```

### 签名验证

```powershell
$bt = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
& "$bt\apksigner.bat" verify --verbose --print-certs ClassUp-v1.1.0.apk
& "$bt\aapt.exe" dump badging ClassUp-v1.1.0.apk | Select-Object -First 1
Get-FileHash ClassUp-v1.1.0.apk -Algorithm SHA256
```

期望结果：

- 第一行包含 `package: name='com.classup.app' versionCode='2' versionName='1.1.0'`
- 签名验证成功，证书指纹与 `1.0.0` 发布包一致
- 记录 SHA-256，写入发布说明

## 3. 签名包验收

安装前注意：

- 手机上如果装的是 debug 包，需要先卸载（debug/release 签名不同），再安装正式签名包。
- 如果已安装签名的 `1.0.0`，直接 `adb install -r ClassUp-v1.1.0.apk`，确认可以覆盖升级且原课表保留。

```powershell
adb install -r ClassUp-v1.1.0.apk
```

在真机或模拟器上逐项检查：

- [ ] 首次打开/重新打开 App，有开学第一周周一时自动进入当前周
- [ ] 顶部不再有单独周次栏；周次显示位于今日进度面板底部、「＋ 添加桌面小组件」右侧
- [ ] 周次显示无可见边框/背景，但点击文字及其周围原范围内可打开周次弹窗
- [ ] 今日进度按课程总时长计算（分钟数和百分比），课间不推进
- [ ] 今天课程全部结束后，不再显示当前/下一节课，也不显示明天的课
- [ ] 今天之前的课程全部置灰；历史周按日期置灰；未来周正常
- [ ] 教务导入弹窗要求选择「开学第一周周一」；导入成功后跳到当前周
- [ ] 从「导入课表」可进入「用分享码导入」，B 不登录可导入
- [ ] A 的「分享课表 → 系统分享」可调起系统分享面板并发送完整内容
- [ ] 分享码解析、预览、覆盖确认、缺少第一周周一时提示均正常
- [ ] 「＋ 添加桌面小组件」会弹出系统添加确认框；取消后不会重复添加
- [ ] 每日课程内左右滑可切换周几并循环；底部页签仍可切页
- [ ] 原有功能抽查：课程新增/编辑/删除、周次跳转、提醒、壁纸、液态玻璃、关于页

## 4. 提交代码与打标签

只提交源码、配置和文档，不提交 APK、keystore、mapping 或 `local.properties`：

```powershell
git status
git add README.md docs/RELEASE-1.1.md src android package.json package-lock.json tsconfig.json .gitignore
git commit -m "发布 ClassUp 1.1"
git tag v1.1.0
git push origin main
git push origin v1.1.0
```

提交前请自己再检查 `git status`，确认 `ClassUp-*.apk`、`*.jks`、`*.keystore` 没有被纳入暂存区。

## 5. GitHub Release

1. 在 GitHub 仓库打开 Releases → Draft a new release。
2. Tag 选择刚推送的 `v1.1.0`，标题填 **ClassUp 1.1**。
3. 上传**已签名**的 `ClassUp-v1.1.0.apk`；不要上传 debug 包或 unsigned 包。
4. 正文粘贴下面的发布说明，并补充 SHA-256。
5. 保留上一版 `ClassUp-v1.0.0.apk` 作为回滚包，不要删除。

### 发布说明草稿

```markdown
## ClassUp 1.1

### 新增
- 今日进度改为按“今日课程总时长”计算（已上分钟 / 今日课程总分钟），显示百分比与分钟数
- 今天之前上过的课全部置灰；设置开学第一周周一时按实际日期判断，历史周和本周较早的星期都会显示“已结束”
- 今日进度面板新增“＋ 添加桌面小组件”快捷按钮（系统支持时弹出添加确认框）
- 教务导入新增“开学第一周周一”必填提示，导入成功后保存并跳到当前周
- 新增课表分享码：A 通过系统分享发送，B 在 App 内粘贴即可导入，无需登录教务系统
- 每日课程支持左右滑动切换周几并循环；底部页签仍可切换页面
- 重新打开 App 或回到前台时，自动进入当前教学周
- 周次显示移动到今日进度面板底部，放在“添加桌面小组件”右侧（无可见边框，保留点击区域）

### 优化
- 今日课程全部结束后不再显示当前/下一节课，也不显示明天的课
- 顶部周次栏合并进今日进度面板，为课表腾出更多空间

### 说明
- 课表分享码为 Base64URL 编码（未加密），只包含课表信息和开学第一周周一；请只分享给信任的人
- 桌面小组件由 App 侧同步数据；App 完全退出后不会重新计算剩余课程/进度
- 已有课表建议在周次弹窗中补设“开学第一周周一”，以启用自动回到当前周和按日期置灰
```

## 6. 回滚策略

- 保留 `ClassUp-v1.0.0.apk` 和 release keystore。
- Android 不允许降级安装高于当前 `versionCode` 的包；如果 1.1 出现严重问题，应修复后发布更高 `versionCode` 的版本（例如 `1.1.1 / versionCode 3`），不要尝试让用户装回旧包。
- 如果只是需要撤回 GitHub Release，可先下架附件并发布公告，同时修复版本。
