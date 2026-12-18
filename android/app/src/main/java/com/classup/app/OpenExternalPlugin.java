package com.classup.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.Locale;

/**
 * 用系统浏览器/默认处理器打开外部链接，服务于“检查更新”中的 GitHub Release 页面、
 * APK 下载页以及诊断反馈中的邮件（mailto:）与 GitHub Issue。
 */
@CapacitorPlugin(name = "OpenExternal")
public class OpenExternalPlugin extends Plugin {

    @PluginMethod
    public void openUrl(PluginCall call) {
        String raw = call.getString("url", "");
        String url = raw == null ? "" : raw.trim();
        if (url.isEmpty() || containsWhitespaceOrControl(url)) {
            call.reject("不支持的链接地址", "INVALID_URL");
            return;
        }

        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean isHttp = "https".equals(scheme) || "http".equals(scheme);
        boolean isMailto = "mailto".equals(scheme);
        if (!isHttp && !isMailto) {
            call.reject("不支持的链接地址", "UNSUPPORTED_SCHEME");
            return;
        }
        if (isHttp) {
            String host = uri.getHost();
            if (host == null || host.trim().isEmpty()) {
                call.reject("不支持的链接地址", "INVALID_URL");
                return;
            }
        } else {
            String ssp = uri.getSchemeSpecificPart();
            if (ssp == null || ssp.trim().isEmpty()) {
                call.reject("不支持的邮件地址", "INVALID_URL");
                return;
            }
        }

        Activity activity = getActivity();
        if (!isActivityUsable(activity)) {
            call.reject("当前无法打开链接", "NO_ACTIVITY");
            return;
        }

        activity.runOnUiThread(() -> {
            if (!isActivityUsable(activity)) {
                call.reject("当前无法打开链接", "NO_ACTIVITY");
                return;
            }
            try {
                Intent intent = new Intent(isMailto ? Intent.ACTION_SENDTO : Intent.ACTION_VIEW, uri);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(intent);
            } catch (ActivityNotFoundException notFound) {
                call.reject(isMailto ? "没有找到可用的邮件应用" : "没有找到可打开链接的应用", "NO_HANDLER");
                return;
            } catch (Exception error) {
                call.reject("无法打开链接", "OPEN_FAILED");
                return;
            }
            call.resolve();
        });
    }

    private static boolean containsWhitespaceOrControl(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch <= 0x20 || ch == 0x7f) {
                return true;
            }
        }
        return false;
    }

    private static boolean isActivityUsable(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }
}
