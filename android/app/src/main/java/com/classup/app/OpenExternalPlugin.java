package com.classup.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * 用系统浏览器/默认处理器打开外部链接，服务于“检查更新”中的 GitHub Release 页面与 APK 下载。
 *
 * <p><b>为什么单独写一个原生插件，而不是直接用 WebView 的 {@code window.open}？</b>
 * 本项目优先保持轻量、不额外引入 {@code @capacitor/browser} 依赖；而 Android WebView 对
 * {@code window.open} / {@code <a target="_blank">} 的处理会受 WebViewClient、弹窗拦截和
 * 页面生命周期影响，行为不如显式 {@link Intent#ACTION_VIEW} 稳定。当前只做“打开 https 链接”
 * 这一个动作，自建插件约 40 行，便于审计和维护。</p>
 *
 * <p><b>权限与包可见性：</b>用隐式 {@code ACTION_VIEW} 启动系统浏览器不需要新增运行时权限，
 * 也不需要 {@code <queries>}（只有查询“谁能处理这个 Intent”时才需要声明 package 可见性）；
 * 本类不调用 {@code resolveActivity}、不显式指定浏览器包名，把选择权交给系统默认浏览器。
 * 若以后要改成 Chrome Custom Tabs，需要引入 AndroidX Browser 依赖，属于体验优化而非功能必需。</p>
 *
 * <p><b>安全边界：</b>前端 {@code src/update.ts} 已只允许 {@code https://github.com/...} 链接；
 * 原生侧仍再校验一次 {@code http(s)://} 前缀，防止被其他调用方复用插件时传入 {@code file://}、
 * {@code javascript:} 或自定义 scheme。这是防御性校验，不是重复劳动。</p>
 *
 * <p><b>线程模型：</b>Capacitor 的 {@code @PluginMethod} 可能在桥接工作线程被调用，而
 * {@code startActivity} 应在主线程执行，所以这里切到 {@code runOnUiThread}，并在主线程内
 * 调用 {@code call.resolve()/reject()}。Capacitor 的 PluginCall 完成方法本身是线程安全的，
 * 但把 UI 操作和结果回调放在同一线程更易推理。</p>
 *
 * <p><b>是否最优：</b>对于“打开一个 https 链接”这个需求，这是最小且稳定的实现；不下载 APK、
 * 不保存文件、不申请存储/安装权限，下载和安装交给系统浏览器/安装器。这样无法得到“用户是否
 * 完成安装”的结果，但检测更新的目标只是把用户引导到正确页面，这属于有意的取舍。若未来需要
 * 静默下载或应用内安装，必须用 DownloadManager/FileProvider 和 REQUEST_INSTALL_PACKAGES，
 * 并增加安装权限说明和更多兼容性测试，当前版本不建议。</p>
 */
@CapacitorPlugin(name = "OpenExternal")
public class OpenExternalPlugin extends Plugin {

    @PluginMethod
    public void openUrl(PluginCall call) {
        String url = call.getString("url", "");
        // 第一道校验在 JS；这里做第二道防线，拒绝非 http(s)，防止 file:// 或自定义 scheme。
        if (
            url == null ||
            !(url.startsWith("https://") || url.startsWith("http://"))
        ) {
            call.reject("不支持的链接地址");
            return;
        }

        // BridgeActivity 正常运行时 activity 不应为空；若页面正在销毁，给出明确错误而不是崩溃。
        Activity activity = getActivity();
        if (activity == null) {
            call.reject("当前无法打开链接");
            return;
        }

        activity.runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                // 从 Activity 发起通常无需 NEW_TASK；加上可避免某些 OEM 在 Activity 已暂停/
                // 特殊启动栈下报错，对浏览器类外部 Activity 也符合跨任务启动的预期。
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(intent);
                // 只要系统成功接收 Intent 就 resolve；不等待用户从浏览器返回，因为插件调用
                // 不需要阻塞前端，用户返回后前端仍可继续使用更新弹窗。
                call.resolve();
            } catch (Exception error) {
                // 典型情况：设备没有任何浏览器/处理器（ActivityNotFoundException）或厂商限制。
                // 统一转成可展示的中文错误，通过 JS 在弹窗里提示用户手动访问 GitHub Releases。
                call.reject("无法打开链接", error);
            }
        });
    }
}
