package com.classup.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * 写入系统剪贴板。
 *
 * <p>Android WebView 的 {@code navigator.clipboard.writeText} 与 {@code execCommand('copy')}
 * 在部分系统/WebView 上会被拒绝（无剪贴板权限），导致「复制提取码」「复制分享内容」等失败。
 * 通过原生 {@link ClipboardManager} 写入可稳定工作；仅接受纯文本参数，不读取剪贴板。</p>
 */
@CapacitorPlugin(name = "Clipboard")
public class ClipboardPlugin extends Plugin {

    @PluginMethod
    public void copy(PluginCall call) {
        String text = call.getString("text");
        if (text == null) {
            call.reject("缺少 text 参数", "INVALID_ARGUMENT");
            return;
        }
        try {
            Context context = getContext();
            ClipboardManager manager = (ClipboardManager) context.getSystemService(
                Context.CLIPBOARD_SERVICE
            );
            if (manager == null) {
                call.reject("剪贴板不可用", "UNAVAILABLE");
                return;
            }
            manager.setPrimaryClip(ClipData.newPlainText("ClassUp", text));
            JSObject result = new JSObject();
            result.put("copied", true);
            call.resolve(result);
        } catch (Exception error) {
            call.reject("复制失败", "COPY_FAILED");
        }
    }
}
