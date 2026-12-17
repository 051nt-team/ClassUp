package com.classup.app;

import android.app.Activity;
import android.content.Intent;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * 调起 Android 系统分享面板发送“课表分享码”（纯文本）。
 *
 * <p>为什么用 {@link Intent#ACTION_SEND} + {@link Intent#createChooser}：
 * 分享目标由用户手机上的应用决定（微信、QQ、备忘录、邮件等），应用不需要逐个集成 SDK，
 * 也不需要申请存储权限或声明包可见性。由于只分享纯文本，不涉及 {@code content://} URI，
 * 因此不需要 FileProvider 或 {@code FLAG_GRANT_READ_URI_PERMISSION}；这比分享文件更轻、
 * 兼容性也更好。分享码内容由前端 {@code src/share-code.ts} 生成并校验，原生侧不解析业务数据。</p>
 *
 * <p><b>线程与生命周期：</b>与 {@link OpenExternalPlugin} 相同，插件方法可能运行在桥接线程，
 * 启动 Activity 需要切主线程；先检查 {@code getActivity() == null} 避免页面销毁时崩溃；
 * {@code startActivity} 抛出的异常（如设备没有分享处理器）会转成 {@code call.reject}。</p>
 *
 * <p><b>为什么启动 chooser 后就 resolve：</b>系统分享面板启动后，App 无法可靠得知用户最终
 * 选择了哪个应用、是否发送成功或是否取消；如果等待结果，插件 Promise 可能长时间挂起。
 * 所以这里以“系统已接收分享请求”为完成条件，前端只需要知道分享面板是否成功打开。
 * 若产品需要“已分享/已取消”的精确反馈，需要改用结果回调/ActivityResult，但那并不能保证
 * 目标 App 真的发送成功，收益有限。</p>
 *
 * <p><b>是否最优：</b>对于纯文本分享，这是 Android 推荐且最通用的方式。标题只用于
 * {@code EXTRA_SUBJECT} 和 chooser 标题，不作为 {@code EXTRA_TITLE} 额外传入（部分接收方
 * 只认 EXTRA_TEXT）。若未来要分享文件（如 ICS 备份），才需要改为 {@code ACTION_SEND} + URI
 * 并处理 FileProvider 授权。</p>
 */
@CapacitorPlugin(name = "ShareTimetable")
public class ShareTimetablePlugin extends Plugin {

    @PluginMethod
    public void shareText(PluginCall call) {
        // getString 的默认值避免 null；但仍保留空内容判断，防止用户触发无意义分享面板。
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
                // 使用 createChooser 强制展示系统选择器；不指定包名，兼容未安装微信/QQ 的设备。
                Intent chooser = Intent.createChooser(send, title);
                activity.startActivity(chooser);
                call.resolve();
            } catch (Exception error) {
                // 没有可处理 ACTION_SEND 的应用、厂商限制等统一转成可展示错误。
                call.reject("无法打开系统分享", error);
            }
        });
    }
}
