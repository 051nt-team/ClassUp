# ClassUp 1.1.1 发布指南（小版本更新）

> **归档**：本指南对应 ClassUp 1.1.1（历史）；当前版本见 [1.4.2 发布指南](RELEASE-1.4.2.md)。1.1.2 从未发布（versionCode 4 实际由 1.2.0 使用）。

本指南用于发布 **ClassUp 1.1.1**，本次只新增「检测更新」功能。

## 版本状态

| 项目 | 值 |
|---|---|
| 应用版本 | `package.json` → `1.1.1` |
| Android 版本 | `android/app/build.gradle` → `versionName "1.1.1"` / `versionCode 3` |
| applicationId | `com.classup.app` |
| 上一公开版本 | `1.1.0`（`versionCode 2`，GitHub Release 已有 `ClassUp-v1.1.0.apk`） |
| 更早版本 | `1.0.0`（`versionCode 1`） |
| 建议 Git Tag | `v1.1.1` |
| 建议发布标题 | **ClassUp 1.1.1** |
| 目标签名包名 | `ClassUp-v1.1.1.apk` |

`versionCode 3` 高于已公开的 `1.1.0`（`versionCode 2`），可直接覆盖升级。

> 检测更新读取 `https://api.github.com/repos/051nt-team/ClassUp/releases/latest`，
> 比较 Release 的 `tag_name` 与 App 内 `package.json` 的 `version`。
> 因此发布 1.1.1 时必须：
> 1. 新建 `v1.1.1` Release，并把签名后的 `ClassUp-v1.1.1.apk` 作为 **Release 资产**上传；
> 2. 在 Release 正文填写更新说明（App 的更新弹窗会直接展示 `body`）；
> 3. 不要只上传到网盘或聊天群——这样 App 无法直接给出「下载 APK」按钮。

## 1. 构建与签名

```powershell
npm install
npm run sync

$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'
cd android
.\gradlew.bat clean :app:assembleRelease --console=plain
```

输出：`android/app/build/outputs/apk/release/app-release-unsigned.apk`。

使用与 `1.1.0` 相同的 release keystore 签名。**必须使用同一把 keystore**，否则已安装 1.1.0 的用户无法覆盖升级。

Android Studio 方式：

1. 打开 `android/` 目录；
2. `Build → Generate Signed App Bundle or APK → APK → Next`；
3. 选择 release keystore，alias 填 `classup`，输入密码；
4. 选择 `release`，完成后把文件复制为 `ClassUp-v1.1.1.apk`。

命令行方式（密码用环境变量传入，不要写进脚本或提交）：

```powershell
$env:JAVA_HOME='C:\Users\Administrator\.jdks\microsoft-jdk-21'
$bt = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
$env:CLASSUP_KS_PASS = '<keystore 密码>'
$env:CLASSUP_KEY_PASS = '<key 密码>'

& "$bt\zipalign.exe" -f -p 4 `
  android\app\build\outputs\apk\release\app-release-unsigned.apk `
  ClassUp-v1.1.1-aligned.apk

& "$bt\apksigner.bat" sign `
  --ks 'C:\Users\Administrator\keystores\classup-release.jks' `
  --ks-key-alias classup `
  --ks-pass env:CLASSUP_KS_PASS `
  --key-pass env:CLASSUP_KEY_PASS `
  --out ClassUp-v1.1.1.apk `
  ClassUp-v1.1.1-aligned.apk

Remove-Item Env:CLASSUP_KS_PASS, Env:CLASSUP_KEY_PASS
```

验证：

```powershell
$bt = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
& "$bt\apksigner.bat" verify --verbose --print-certs ClassUp-v1.1.1.apk
& "$bt\aapt.exe" dump badging ClassUp-v1.1.1.apk | Select-Object -First 1
Get-FileHash ClassUp-v1.1.1.apk -Algorithm SHA256
```

期望第一行包含：

```text
package: name='com.classup.app' versionCode='3' versionName='1.1.1'
```

## 2. 签名包验收

- [ ] 已安装 1.1.0 正式签名包时，`adb install -r ClassUp-v1.1.1.apk` 可以覆盖升级且课表数据保留
- [ ] 如果设备装的是 debug 包，先卸载再安装（签名不同）
- [ ] 打开「外观 → 关于」，版本显示 `v1.1.1`，有「检查更新」按钮
- [ ] 节次时间显示为：第 1 节 08:00–08:50、第 2 节 08:55–09:45、第 3 节 10:15–11:05、第 4 节 11:10–12:00、第 5 节 14:30–15:20、第 6 节 15:25–16:15、第 7 节 16:35–17:25、第 8 节 17:30–18:20
- [ ] 课表保留 8 个小节行（晚间保留 9–10 节）；课程块跨连续两行；**主页和每日课程左侧时间列显示大节时间块**（1-2: 08:00–09:45、3-4: 10:15–12:00、5-6: 14:30–16:15、7-8: 16:35–18:20、9-10: 18:25–20:10）；9-10 节课程卡显示 18:25–20:10；点击空白格新建课程默认选中所属的连续两节
- [ ] 手动点击「检查更新」，在 1.1.1 已发布前会提示已是最新（GitHub 最新仍是 1.1.0 时）；发布 1.1.1 后会比较到 1.1.1，仍提示已是最新
- [ ] 点「检查更新」时按钮进入「检查中…」，网络失败/限流会在关于页显示错误原因，不会卡住界面
- [ ] 自动检查启动后约 1.5 秒执行；24 小时内不会重复请求；从后台回到前台时如缓存过期会复查
- [ ] 用一个测试用的更高版本 Release（或临时 mock）验证「发现新版本」弹窗、更新说明、下载 APK、查看发布页、稍后再说
- [ ] 在一个真实更高版本 Release（如 1.2.0）发布后，用 1.1.1 安装包验证可发现新版本并跳转下载
- [ ] 原有功能抽查：第一周周一提示、分享码、桌面小组件、每日滑动、自动当前周、提醒、壁纸

> 发布 1.1.1 后，App 内自动检查看到的「最新版本」就是 1.1.1，因此不会提示有更新；要端到端验证「发现新版本」，需要临时发布一个更高的版本（如 1.2.0，或使用测试环境/mock）。不要为了测试发布一个不完整的版本给所有用户。

## 3. 上传 Release（关键）

1. 推送代码并打 Tag：

   ```powershell
   git status
   git add README.md docs src android package.json package-lock.json
   git commit -m "发布 ClassUp 1.1.1：新增检测更新"
   git tag v1.1.1
   git push origin main
   git push origin v1.1.1
   ```

2. 在 GitHub 新建 Release：
   - Tag：`v1.1.1`
   - 标题：`ClassUp 1.1.1`
   - 上传资产：`ClassUp-v1.1.1.apk`（**必须是签名后的 APK**）
   - **同时上传 `ClassUp-v1.1.1.apk` 并确认文件名以 `.apk` 结尾**；App 会从 Release assets 中寻找第一个 `.apk` 文件，没有资产时更新弹窗只显示「前往 GitHub Releases」。
   - 正文填写下面的发布说明。App 的更新弹窗直接展示这段正文（建议保持简洁、用纯文本/Markdown 短列表）。

### 发布说明草稿

```markdown
## ClassUp 1.1.1

### 新增
- 「关于」页新增「检查更新」按钮，可手动检查 GitHub Releases 上的新版本
- 启动 App 和回到前台时自动检查更新，每 24 小时最多请求一次
- 发现新版本时展示 Release 更新说明，可直接打开 APK 下载或 Release 页面
- 「稍后再说」会记住本次忽略的版本，不重复弹窗；手动检查仍可再次查看
- 修正第 1–8 节课的上课时间（第 1 节 08:00–08:50 至第 8 节 17:30–18:20）；晚间第 5 大节（9–10 节）为 18:25–20:10
- 明确课表「一节课 = 连续两小节」：课程块跨连续两行并按两小节合并显示时间，新建课程默认选中连续两节
- 主页与每日课程左侧时间列改为大节时间块，与小组件/今日进度面板一致

### 说明
- 更新检测只读取公开的 GitHub Release，不发送学号、课表或其他个人数据
- 下载 APK 后会打开系统浏览器，按系统提示安装；App 不会静默安装
- 自动检查受网络与 GitHub API 频率限制影响；失败时不会打断使用
```

3. 发布后确认：
   - 资产列表中能看到 `ClassUp-v1.1.1.apk`
   - Release 正文非空
   - `https://api.github.com/repos/051nt-team/ClassUp/releases/latest` 返回 `tag_name: v1.1.1`

## 4. 回滚与注意事项

- 当前线上是 `1.1.0`；如果 1.1.1 有严重问题，修复后发布 `1.1.2 / versionCode 4`，不要让用户降级。
- 建议保留 `ClassUp-v1.1.0.apk` 作为回滚参考包。
- `1.0.0` 和 `1.1.0` 用户没有检测更新模块，需要手动安装一次 1.1.1；从 1.1.1 起才能自动发现后续版本。
- GitHub Release 页面的最新正式版本（非 draft、非 prerelease）才会被读取；预发布版本不会提示给普通用户。
