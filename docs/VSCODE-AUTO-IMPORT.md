# VS Code 自动导入 Android Java 项目

用 VS Code 打开**仓库根目录**，安装推荐的 `redhat.java`（以及 `Vue.volar`）扩展后，等待 Java 扩展完成首次导入即可。不需要运行 `sync-vscode.bat`，也不需要手工生成或提交 `.vscode-libs`。

## 首次打开时自动发生的事

1. `redhat.java` 通过 Gradle wrapper 导入 `android/` 下的多模块 Gradle 构建。
2. `android/settings.gradle` 发现 `node_modules/@capacitor/...` 不存在时，会在仓库根目录自动执行一次 `npm ci`（使用已提交的 `package-lock.json`），为 Capacitor 的两个 Android 子项目准备源码。
3. `android/build.gradle` 加载 `android/gradle/jdt-android-agp9.gradle`。它只在 Buildship/JDT LS 请求 Eclipse 模型时补齐 AGP 9 不再提供的模型信息：Java 源码目录、编译配置、R.jar、AAR 内的 `classes.jar`，以及把 Android SDK 的 `android.jar` 过滤成与 JDT 的 JDK 模块不冲突的 `android-37.0-jdk-compat.jar`。普通 Gradle 构建不受影响。
4. `android/build/jdt-android-compat/`、`android/app/build/aarLibraries/`、R.jar、`.classpath` 等都由导入生成，均被 `.gitignore` 忽略，不会提交。

`java.gradle.buildServer.enabled: "off"` 强制使用 Buildship 导入器，`gradle.autoDetect: "off"` 关闭独立的 Gradle for Java 扩展的任务自动发现，避免两个扩展同时启动 Gradle。手动生成的 `sync-vscode.bat` 任务仍保留，但不再需要。

## 新电脑的前置条件

- VS Code，且已安装扩展 `redhat.java`（推荐弹窗里安装）和 `Vue.volar`。
- Node.js `^20.19.0` 或 `>=22.12.0`（带 `npm`，且位于 `PATH`）。
- JDK 21。可以在打开前把 `JAVA_HOME` 指到 JDK 21；`android/gradle.properties` 的 `org.gradle.java.installations.fromEnv=JAVA_HOME` 会识别它。没有本地 JDK 21 时，`android/settings.gradle` 的 foojay resolver 会尝试按需下载（需要网络）。
- Android SDK（Platform 37、Platform-Tools、Build-Tools，许可已接受）：在仓库外设置 `ANDROID_HOME`，或在被忽略的 `android/local.properties` 中写入 `sdk.dir=...`。
- 首次导入需要网络下载 Gradle 9.9.4、AGP、AndroidX、Capacitor 等依赖，以及执行 `npm ci`。

> 如果改了 `JAVA_HOME`、`ANDROID_HOME` 或 `GRADLE_USER_HOME` 后 VS Code 仍使用旧值，请完全退出并重新启动 VS Code（只 Reload Window 不会更新进程环境）。`GRADLE_USER_HOME` 应当指向已有的 Gradle 缓存目录；不要让它在只有未完成 wrapper 下载的目录中。

## 若首次导入被中断

命令面板执行 `Java: Clean Java Language Server Workspace` 后重载，或执行 `Developer: Reload Window`。等右下角 Java/Gradle 导入进度结束再打开源文件。

## 验证结果（2026-12-19，全新 JDT 工作区）

- 从 0 个 Java 项目开始，Gradle 自动同步后导入 `app`、`capacitor-android`、`capacitor-local-notifications` 等项目。
- `app` 的 Buildship classpath 包含 `android-37.0-jdk-compat.jar`、R.jar、AAR 解出的 `classes.jar` 以及 Gradle 依赖。
- `JwxtImportPlugin.java` 的诊断：0 个 error；6 个 warning 均为 `java.net.URL` 构造器在 JDK 20+ 的弃用提示，不影响导入。
