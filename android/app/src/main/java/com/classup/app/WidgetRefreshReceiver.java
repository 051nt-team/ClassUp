package com.classup.app;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 小组件后台刷新广播接收器。
 *
 * <p><b>两类来源：</b>
 * <ol>
 *   <li><b>自定义刷新闹钟：</b>{@link WidgetRefreshScheduler} 通过显式 PendingIntent
 *       发送 {@link WidgetRefreshScheduler#REFRESH_ACTION}（包内自定义 action
 *       {@code com.classup.app.action.WIDGET_REFRESH}），到点后重算并重绘小组件；</li>
 *   <li><b>系统状态变化：</b>开机、手动改时间、切换时区、跨日、应用覆盖安装、精确闹钟权限
 *       被授予时，系统发送下列受保护广播（需在 AndroidManifest.xml 注册本 receiver 与
 *       {@code RECEIVE_BOOT_COMPLETED} 权限），收到后立即按当前时间重算并重排下一次闹钟。</li>
 * </ol>
 * 每次处理都调用 {@link ScheduleWidgetProvider#refreshAll(Context)}，其中会重新计算
 * 下一次触发时间，因此不存在“收到广播后不再排下一次”的断链问题。</p>
 *
 * <p><b>安全/边界：</b>
 * - receiver 在 manifest 中声明为 {@code exported="false"}：只接收系统广播与本应用显式
 *   PendingIntent；系统广播和本应用 PendingIntent 不受影响，其他应用无法伪造触发。</p>
 * - 只处理白名单 action，忽略其他广播，避免被无关广播唤醒。
 * - 整个处理包在 try/catch 中：小组件是辅助功能，任何异常都不应让系统广播接收过程崩溃；
 *   异常后下一次闹钟、30 分钟系统更新周期或打开 App 同步都会自愈。
 * - 不做耗时 IO/网络，onReceive 内同步完成，无需 goAsync()。
 * - Android 8+ 对部分隐式广播（如手动改时间/跨日的 TIME_SET、DATE_CHANGED）有后台限制，
 *   可能不投递到 manifest receiver；此时由 00:01 跨日闹钟、30 分钟系统更新周期、
 *   6 小时兜底以及打开 App 时的同步兜底（详见 README/交付说明的已知限制）。</p>
 */
public class WidgetRefreshReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (!isHandledAction(intent.getAction())) {
            return;
        }
        try {
            // refreshAll 内部会：按当前时间重算并重绘所有小组件 + 按当前精度重排下一次闹钟。
            ScheduleWidgetProvider.refreshAll(context);
        } catch (Exception ignored) {
            // 吞掉异常：避免系统广播接收器崩溃；下一次触发/打开 App 会自愈。
        }
    }

    private static boolean isHandledAction(String action) {
        if (action == null) {
            return false;
        }
        return (
            WidgetRefreshScheduler.REFRESH_ACTION.equals(action) ||
            Intent.ACTION_BOOT_COMPLETED.equals(action) ||
            Intent.ACTION_TIME_CHANGED.equals(action) ||
            Intent.ACTION_TIMEZONE_CHANGED.equals(action) ||
            Intent.ACTION_DATE_CHANGED.equals(action) ||
            Intent.ACTION_MY_PACKAGE_REPLACED.equals(action) ||
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)
        );
    }
}
