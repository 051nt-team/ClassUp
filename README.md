# ClassUp

一个轻量的 Android 课程表应用：从西安邮电大学教务系统导入本学期课表，按周查看和编辑，支持设置开学第一周周一来显示日期和当前周，提供竖版每日课程时间轴、自定义壁纸与主题色、液态玻璃外观，以及本地时间提醒。

> 本项目与西安邮电大学官方无关。教务导入仅用于个人学习用途，请遵守学校相关规定。

## 功能

- **周课表**
  - 可设置「开学第一周周一」：表头和顶部显示日期，周次面板标出当前周，并可一键「回到本周」
  - 第 1–30 周，左右滑动课表可切换周次
  - 点击顶部「第 N 周」打开周次跳转与校历设置面板
  - 支持单双周、非连续周次，例如 `1-18`、`1-17单`、`2-18双`、`1-8,10-16`
- **每日课程**
  - 底部通栏页签切换到第二页；在底部页签、顶部区域或每日课程内容上左右滑动也可切页
  - 选择星期，按节次竖向排布当天课程，时间、课程块按节次自动对齐
- **课程编辑**
  - 点空白格添加，点课程编辑或删除
  - 冲突检测、老师、教室、自定义颜色（预设色盘 + 自定义颜色）
- **教务课表导入（仅 Android App 内）**
  - 输入学号和密码，通过学校统一身份认证读取本学期个人课表
  - 导入前确认覆盖当前课表；没有固定时间的实践课会被跳过
  - 密码只用于本次登录，不保存
- **时间提醒**
  - 一次性、每天、每周
  - 本地通知，按手机本地时间触发
  - 每天/每周提醒在整分钟触发，不受添加时刻的秒数影响
- **外观**
  - 自定义壁纸：选择图片后在本机压缩保存，不上传；壁纸会铺满并透出到周课表、每日课程、底栏和弹窗
  - 液态玻璃：可在「外观」中开关磨砂玻璃效果；关闭时也保留壁纸和半透明面板
  - 主题色盘：预设色 + 自定义颜色
- **动效与手势反馈**
  - 周课表左右滑动切周次，带动画过渡并跟随手指位移
  - 底部页签左右滑动切页，页签指示条随之滑动
  - 按钮、课程格、星期、色盘等点击有水波纹和按压缩放反馈
  - 弹窗、每日课程切换、周次/页面切换均有过渡动画
- **本地数据**
  - 课程、上次查看的周次、开学第一周周一、主题色、壁纸、液态玻璃开关、提醒全部保存在本机 `localStorage`
  - 无后端、无账号体系、无统计上报

## 操作方式

| 操作 | 位置 |
|---|---|
| 切换周课表 / 每日课程 | 底部通栏页签，或在底部页签 / 顶部区域 / 每日课程内容左右滑动 |
| 切换周次 | 在周课表区域左右滑动 |
| 跳转周次 / 设置开学第一周周一 | 点击顶部「第 N 周」，在弹窗下方选择开学第一周周一 |
| 回到当前周 | 设置开学日期后，在周次弹窗点击「回到本周」 |
| 添加课程 | 点课表空白格 |
| 编辑 / 删除课程 | 点已有课程 |
| 导入课表 | 底部「导入课表」 |
| 时间提醒 | 底部「时间提醒」 |
| 壁纸、液态玻璃与主题色 | 底部「外观」 |

设置开学日期时，如果选择的不是周一，会自动调整到该日期所在周的周一。未设置开学日期时，不显示具体日期，也不标记当前周。

浏览器 `npm run dev` 预览时，导入课表和提醒会提示需要在 Android App 内使用。

## 技术栈

- Vue 3 + TypeScript + Vite
- Capacitor（Android）
- `@capacitor/local-notifications`（本地通知）
- 原生 Java 插件：[JwxtImportPlugin.java](android/app/src/main/java/com/classup/app/JwxtImportPlugin.java)
- 无 UI 库、无路由、无状态库，保持最小依赖

## 本地运行	

```powershell
npm install
npm run dev      # 浏览器预览
npm run build    # 类型检查 + 构建到 dist/
npm run sync     # 构建并同步网页到 android/
npm run android  # 构建、同步并打开 Android Studio
npm run icons    # 根据 src/assets/logo.svg 生成安卓图标
```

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

正式发布前请：

- 把 `capacitor.config.ts` 中的 `appId` 和 `appName` 换成自己的
- 创建自己的 release keystore 并配置签名（keystore 不要提交到 Git）
- 测试 release 包

## 目录结构

```
src/
  App.vue       主页面：周课表、每日课程、弹窗、手势
  colors.ts     色盘与颜色工具
  semester.ts   开学第一周周一、当前周与日期计算
  storage.ts    localStorage：课程、设置、壁纸
  weeks.ts      周次解析、格式化与冲突判断
  timetable.ts  教务课表 JSON → 本应用课程
  reminders.ts  提醒数据结构与本地时间工具
  notify.ts     通知权限、调度与旧提醒迁移
  wallpaper.ts  壁纸图片压缩
  sample.ts     节次时间与示例课程
  types.ts      数据类型
  styles.css    全局样式
android/        Capacitor Android 工程
  app/src/main/java/com/classup/app/JwxtImportPlugin.java  原生教务登录与课表拉取
scripts/gen-icons.mjs  从 logo 生成 Android 图标
capacitor.config.ts    Capacitor 配置
vite.config.ts         Vite 配置
```

`dist/`、`node_modules/`、`android/app/build/`、`android/local.properties`、`android/app/src/main/assets/public/` 等均为生成文件，已被 `.gitignore` 忽略。

## 教务导入实现说明

`JwxtImportPlugin` 在原生侧完成：

1. GET `https://zfjw.xupt.edu.cn/sso/xiyoulogin`，跟随重定向到统一身份认证页
2. 从 `https://auth.xupt.edu.cn/esc-sso/api/v3/auth/policy` 获取 RSA 公钥，使用 PKCS#1 v1.5 加密密码
3. POST `https://auth.xupt.edu.cn/esc-sso/api/v3/auth/doLogin`（`authType: webLocalAuth`）
4. 跟随 SSO 票据回调进入教务系统
5. GET `/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151` 解析当前学年和学期
6. POST `/jwglxt/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151` 获取课表 JSON，再交给前端映射

实现基于 2026-12 的实际抓取。学校系统升级后接口路径或登录方式可能变化，届时需要更新插件。

## 隐私

- 教务账号密码只在导入这一次登录过程中使用，不写入本地存储、不写入日志
- Capacitor 原生桥日志已在 `capacitor.config.ts` 中关闭（`loggingBehavior: 'none'`），避免插件调用参数（学号、密码）被写入 Android logcat
- 导入后的课程、提醒、主题和壁纸都只保存在本机
- 壁纸只在本机压缩，不会上传
- 应用不包含统计、广告或第三方数据上报

## 已知限制

- 仅适配西安邮电大学当前教务系统；其他学校需要改导入插件
- 没有固定时间的实践课不会导入（导入完成后的提示会说明数量）
- 目前只有自定义时间提醒，尚未自动按课表生成“上课前提醒”
- 提醒可能受系统省电策略影响；如未开启「闹钟和提醒」权限，触发时间可能延迟
- 安卓没有统一的“灵动岛”接口，本应用发送的是标准本地通知；小米超级岛、OPPO 流体云、vivo 原子岛等需要各厂商适配，不能保证被系统展示成灵动岛

## 后续计划

- 自动按课表生成上课前提醒
- JSON 课程导入导出与备份
- Android 16 Live Updates / 厂商灵动岛适配
