package com.classup.app;

import android.app.Activity;
import android.content.Intent;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * 调用 Android 系统分享面板发送课表分享码（纯文本），
 * 对方收到后可在 ClassUp 的「分享课表 → 用分享码导入」中粘贴导入。
 */
@CapacitorPlugin(name = "ShareTimetable")
public class ShareTimetablePlugin extends Plugin {

    @PluginMethod
    public void shareText(PluginCall call) {
        String text = call.getString("text", "");
        String title = call.getString("title", "分享课表");
        if (text == null || text.trim().isEmpty()) {
            call.reject("分享内容为空");
            return;
        }

        Activity activity = getActivity();
        if (activity == null) {
            call.reject("当前无法打开系统分享");
            return;
        }

        activity.runOnUiThread(() -> {
            try {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, text);
                send.putExtra(Intent.EXTRA_SUBJECT, title);
                Intent chooser = Intent.createChooser(send, title);
                activity.startActivity(chooser);
                call.resolve();
            } catch (Exception error) {
                call.reject("无法打开系统分享", error);
            }
        });
    }
}
