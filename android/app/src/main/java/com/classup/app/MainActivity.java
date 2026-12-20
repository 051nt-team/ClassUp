package com.classup.app;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import androidx.activity.EdgeToEdge;
import com.getcapacitor.BridgeActivity;

/**
 * ClassUp 的 Android 入口 Activity。
 *
 * <p>为什么在 {@code super.onCreate()} 之前注册插件：
 * Capacitor 的 {@link BridgeActivity#onCreate(Bundle)} 会初始化 Bridge、加载 WebView
 * 并扫描插件表；自定义插件必须先通过 {@code registerPlugin(...)} 注册，之后前端
 * {@code registerPlugin('Xxx')} 才能通过原生桥找到对应实现。注册顺序不影响查找，
 * 但必须都发生在 {@code super.onCreate()} 之前。</p>
 *
 * <p>当前注册的原生插件：
 * <ul>
 *   <li>{@link JwxtImportPlugin}：教务登录与课表拉取（网络/RSA，后台线程）。</li>
 *   <li>{@link ScheduleWidgetPlugin}：桌面小组件数据同步、系统一键添加小组件。</li>
 *   <li>{@link ShareTimetablePlugin}：调起系统分享面板发送课表分享码。</li>
 *   <li>{@link QrScanPlugin}：相机扫描课表二维码（zxing-android-embedded）。</li>
 *   <li>{@link ChaoxingPlugin}：学习通作业/考试只读同步（内置 WebView 登录）。</li>
 *   <li>{@link UpdateNotifyPlugin}：后台检查 GitHub 新版本并发送摘要通知。</li>
 *   <li>{@link OverlayPlugin}：悬浮窗提醒与「灵动岛」胶囊的开关/授权/课表同步。</li>
 *   <li>{@link OpenExternalPlugin}：用系统浏览器打开更新 Release / APK 下载页。</li>
 *   <li>{@link ClipboardPlugin}：原生写入剪贴板（复制提取码/分享内容等）。</li>
 *   <li>{@link WorkshopPlugin}：创意工坊（桌面图标预设切换）。</li>
 * </ul>
 * 这些类都带 {@code @CapacitorPlugin}，由 Capacitor 的 consumer ProGuard 规则保留，
 * release 混淆后方法名仍可被反射调用（见 {@code android/app/build.gradle} 的压缩配置）。</p>
 *
 * <p>{@link EdgeToEdge#enable(EdgeToEdge)} 用于配合前端 CSS 的 safe-area 适配，
 * 让内容延伸到状态栏/导航栏区域；放在 {@code super.onCreate()} 之后调用是因为此时
 * 窗口已经创建完成。</p>
 */
public class MainActivity extends BridgeActivity {

    @Override
	protected void onCreate(Bundle savedInstanceState) {
		// 必须在 super.onCreate() 前完成注册，Bridge 初始化后才能建立 JS → 原生映射。
		cleanupRemovedReminderFeature();
		WorkshopPlugin.ensureLauncherIcon(this);
		registerPlugin(JwxtImportPlugin.class);
        registerPlugin(ScheduleWidgetPlugin.class);
        registerPlugin(ShareTimetablePlugin.class);
        registerPlugin(QrScanPlugin.class);
        registerPlugin(ChaoxingPlugin.class);
        registerPlugin(UpdateNotifyPlugin.class);
        registerPlugin(OverlayPlugin.class);
        registerPlugin(OpenExternalPlugin.class);
		registerPlugin(ClipboardPlugin.class);
		registerPlugin(WorkshopPlugin.class);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
    }

    /**
     * 时间提醒功能已移除：清理旧版本可能留下的提醒闹钟、SharedPreferences 与通知渠道，
     * 避免升级后系统通知设置里继续出现「课程提醒」。只清理旧功能专用数据，不影响 HUD/更新通知。
     */
    private void cleanupRemovedReminderFeature() {
        try {
            Intent oldIntent = new Intent("com.classup.app.action.REMINDER_CAPSULE_ALARM");
            oldIntent.setClassName(getPackageName(), "com.classup.app.ReminderCapsuleScheduler$Receiver");
            PendingIntent oldPending = PendingIntent.getBroadcast(
                this,
                0x52454D41,
                oldIntent,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
            );
            if (oldPending != null) {
                AlarmManager alarmManager = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
                if (alarmManager != null) {
                    alarmManager.cancel(oldPending);
                }
                oldPending.cancel();
            }
            getSharedPreferences("classup_reminder_capsules", Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply();
            NotificationManager notificationManager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (notificationManager != null) {
                for (String channelId : new String[] {
                    "classup-reminders",
                    "classup-reminders-v2",
                    "classup-reminders-silent",
                    "classup-reminders-silent-v2",
                }) {
                    notificationManager.deleteNotificationChannel(channelId);
                }
            }
        } catch (Throwable ignored) {
            // 清历史数据失败不应影响启动
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(UpdateNotifyScheduler.EXTRA_OPEN_UPDATE, false)) {
            UpdateNotifyPlugin.dispatchNotificationTap(getBridge());
        }
    }
}
