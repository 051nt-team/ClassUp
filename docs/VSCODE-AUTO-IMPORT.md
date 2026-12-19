# VS Code 自动导入 Android Java 项目

用 VS Code 打开**仓库根目录**，安装推荐的 `redhat.java`（以及 `Vue.volar`）扩展后，等待 Java 扩展完成首次导入即可。不需要运行 `sync-vscode.bat`、不需要手工生成或提交 `.vscode-libs`，也不需要把本机 JDK 路径写进用户设置。

## 它是怎样工作的

1. `redhat.java` 1.59.0 默认用扩展自带的 JRE 25 启动 Java 语言服务器，并用同一个运行时作为 Buildship 的 Gradle daemon JVM。这个内嵌 JRE 没有 `jlink.exe`。
2. `android/gradle/jdt-android-agp9.gradle` 只在 Eclipse 模型请求期间生效：
   - 通过 `gradle.afterProject` 注册 `eclipse.synchronizationTasks`（字符串任务路径，不提前创建变体任务）：
     - `:app:processDebugResources`：生成含真实资源 ID 的 runtime `R.jar`；
     - Capacitor 库模块的 `:...:generateDebugRFile`：AGP 9.5.3 的库模块没有 `processDebugResources` 任务。
   - 导入期间**不注册任何 `JavaCompile` 任务**。AGP 只在配置 Java 编译任务时才请求 `JdkImageTransform`（唯一要求 `jlink` 的环节），因此默认内嵌 JRE 也能完成首次同步。
   - 补齐源码目录、debug/release/单元测试/androidTest 编译配置、项目引用、AAR 解出的 `classes.jar` 和**一份** debug runtime `R.jar`。
   - 按**类**（不是整个包）过滤 Android SDK，只剔除当前运行 JDK 已经提供的类，保留 Android 独有的 API。兼容 jar 的文件名带当前 JDK 指纹：`android-37.0-jdk-compat-<指纹>.jar`，不会把不同 JDK 生成的缓存混用。
3. `android/settings.gradle` 在 `node_modules/@capacitor/...` 缺失、完成标记缺失，或 `package.json`/`package-lock.json` 的哈希变化时，自动在仓库根目录运行 `npm ci --include=dev --no-audit --no-fund`：
   - 使用跨进程文件锁 `.node-install.lock`，拿到锁后会再次检查，避免 VS Code 与命令行同时安装；
   - 会移除 `NODE_ENV`、`npm_config_omit`、`npm_config_production` 等可能丢掉构建工具链的环境变量；
   - 失败时显示 npm 的 stderr/stdout 并抛出可读错误（退出码会保留），成功且 Capacitor 目录存在后才写入 `node_modules/.classup-npm-ci` 完成标记；
   - 因此上一次中断留下的半成品不会让下一次误判为“已安装”。
   - 可用 `-Pclassup.skipNpmAutoInstall=true` 或环境变量 `CLASSUP_SKIP_NPM_AUTOINSTALL=1` 关闭自动安装；此时请先自行运行 `npm ci --include=dev`。
4. 导入产物 `android/build/jdt-android-compat/`、`android/build/jdt-android-aar/<模块>/`、各模块 build 目录里的 R.jar/元数据都被忽略，不提交。AAR 解出的 `classes.jar` 放在根 `android/build` 下，不在 `app/build` 里，因此 `:app:clean` 不会删掉这些仍被 Eclipse classpath 引用的 jar；重新 `assembleDebug` 会重建 runtime `R.jar`。

`java.gradle.buildServer.enabled: "off"` 强制使用 Buildship 导入器，`gradle.autoDetect: "off"` 关闭独立的 Gradle for Java 扩展的任务自动发现，避免两个扩展同时启动 Gradle。`.vscode-libs` 只对旧的 `java.project.referencedLibraries` 手工方案有意义；当前仓库设置不会读取它，所以它**不是**新方案可直接使用的回退。`-SyncVscode` / `sync-vscode.bat` 也只服务于旧方案。

## 新电脑的前置条件

- VS Code，且已安装 `redhat.java` 和 `Vue.volar`（推荐弹窗里安装）。
- Node.js **>=24.0.0**（带 `npm`，且在 `PATH` 中）。这是锁定的 `@capacitor/cli@9.2.0` 的 `engines.node` 要求；低于该版本 npm 可能只警告，但 Capacitor 构建可能失败。`build.ps1` 的 Vite 检查仍允许 `^20.19.0` / `>=22.12.0` 并对 `<24` 给出警告，但准备新电脑时请直接使用 Node 24+。
- Android SDK（Platform 37、Platform-Tools、Build-Tools，许可已接受）：在仓库外设置 `ANDROID_HOME`，或在被忽略的 `android/local.properties` 中写入 `sdk.dir=...`。
- 首次导入需要网络下载 Gradle 9.9.4、AGP、AndroidX、Capacitor 等依赖，并执行 `npm ci`（也可以预置 Gradle/npm 缓存）。
- 工作区必须处于**信任模式**（VS Code 会询问）；Restricted Mode 下扩展不会执行 Gradle/npm。
- **JDK 21 是实际构建 APK 的前提，不是 VS Code 首次导入的前提。** 导入阶段不编译 Java，所以不需要 `JAVA_HOME`、不需要 `java.import.gradle.java.home`，也不需要用户级 `java.jdt.ls.java.home`。真正运行 `.\build.ps1` / `gradlew :app:assembleDebug` 时，仍需完整 JDK 21（带 `jlink`）：用 `build.ps1 -Install`，或在终端把 `JAVA_HOME` 指向 JDK 21，或让 foojay 把 JDK 21 作为 Gradle toolchain 下载；注意 foojay 提供的是 toolchain JVM，不会替换 IDE 导入使用的 Gradle daemon JVM（本方案导入时不需替换）。

> 如果改了 `ANDROID_HOME`、`GRADLE_USER_HOME` 或其他进程环境变量后 VS Code 仍使用旧值，请完全退出并重新启动 VS Code（只 Reload Window 不会更新进程环境）。`GRADLE_USER_HOME` 应指向可写且有 Gradle caches/wrapper 的目录；只有未完成的 wrapper 下载会导致首次导入失败。

## 若首次导入被中断

命令面板执行 `Java: Clean Java Language Server Workspace` 后重载，或执行 `Developer: Reload Window`。等右下角 Java/Gradle 导入进度结束再打开源文件。若 `npm ci` 中断，下一次 Gradle 配置会发现 `node_modules/.classup-npm-ci` 缺失或不匹配并重新安装；若 Gradle 同步任务中断，重新加载即可再次运行 `processDebugResources` / `generateDebugRFile`。

## 验证记录（2026-12-19，隔离副本）

以下结果来自只读复核后的独立副本，不依赖作者本机的用户级 `java.jdt.ls.java.home` 或 `java.import.gradle.user.home`：

- **内嵌 JRE 资源同步**：Gradle 9.9.4 + AGP 9.5.3，daemon JVM = `redhat.java` 1.59.0 自带 JRE 25（无 `jlink.exe`），`JAVA_HOME` 指向完整 JDK 21；删掉 `app/build` 后 `:app:processDebugResources` 成功（约 10 秒），没有 `JdkImageTransform`，生成 240,931 B 的 runtime `R.jar`（含 `com.classup.app.R` 与真实非零资源 ID）。两个 Capacitor 库的 `generateDebugRFile` 也成功，没有 Java 编译任务或 `jlink` 报错。
- **Buildship 顺序的 Tooling API 同步**：干净仓库（无 `node_modules`、无 `android/build`、无 `app/build`）下运行 phased build action：`projectsLoaded` 请求 `RunEclipseSynchronizationTasks`，`forTasks()` 执行资源同步任务，`buildFinished` 查询 `EclipseProject`；同步任务实际只运行资源/清单处理（40 个任务，Java 编译相关任务 0 个，`jlink` 0 次）。模型结果：
  - `app`：61 个 lib、缺失 0、1 份 R.jar、1 份兼容 android.jar、2 个项目引用；
  - `capacitor-android`：69 个 lib、缺失 0、1 份 R.jar、1 份兼容 android.jar；
  - `capacitor-local-notifications`：56 个 lib、缺失 0、1 份 R.jar、1 份兼容 android.jar。
  - 该次干净运行同时自动执行了 `npm ci --include=dev`，并写入了完成标记。
- **clean 后模型不失效**：完整 JDK 21 下执行 `clean :app:assembleDebug` 成功（69 个 action，提前放置的 34 个 app AAR `classes.jar` 和兼容 android.jar 仍在，`assembleDebug` 重建 runtime R.jar）；之后再次按 Buildship 顺序查询模型，缺失 lib 仍为 0。
- **npm 失败路径**：用返回退出码 3 的假 npm 测试，stderr/stdout 均显示在错误中，并得到 `npm ci failed (exit code 3)`；不写完成标记。`-Pclassup.skipNpmAutoInstall=true` 和 `CLASSUP_SKIP_NPM_AUTOINSTALL=1` 均能跳过自动安装。
- **未完成的最终门槛**：本环境无法启动/取得授权的独立 VS Code 图形实例，因此没有在真实“全新 VS Code profile”的 Problems 面板上完成最后的 UI 级取证；目前不能把它宣称成已在真实 UI 中验收。模型/资源层证据如上。已存在的 `JwxtImportPlugin.java` 源文件仍有 6 条 `java.net.URL` 构造器弃用 warning（属于源码层，非导入错误；要完全零问题时另行处理）。
