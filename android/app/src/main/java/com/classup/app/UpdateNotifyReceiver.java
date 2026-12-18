package com.classup.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 后台检查更新广播接收器。
 *
 * <p><b>两类来源：</b>
 * <ol>
 *   <li><b>自定义检查闹钟：</b>{@link UpdateNotifyScheduler} 用显式 PendingIntent 发送
 *       {@link UpdateNotifyScheduler#ACTION_CHECK}（包内自定义 action
 *       {@code com.classup.app.action.UPDATE_CHECK}）。这类广播不需要在 Manifest 里写
 *       intent-filter，显式组件即可投递（Manifest 只负责声明 receiver 本体）。</li>
 *   <li><b>系统状态变化：</b>开机（{@code BOOT_COMPLETED}，需要 {@code RECEIVE_BOOT_COMPLETED}）、
 *       应用覆盖安装（{@code MY_PACKAGE_REPLACED}）、手动改时间/换时区（{@code TIME_SET} /
 *       {@code TIMEZONE_CHANGED}）。这些场景下系统会清空或错乱既有的 AlarmManager 闹钟，
 *       因此收到后重排，缺失时尽快补检一次（见
 *       {@link UpdateNotifyScheduler#reconcile(Context)}）。</li>
 * </ol>
 * </p>
 *
 * <p><b>为什么用 {@code goAsync()} + 后台线程：</b>网络请求不能在主线程做，{@code onReceive}
 * 返回后进程随时可能被回收，所以必须用 {@code goAsync()} 拿到 {@code PendingResult}，在工作线程
 * 里完成检查后 {@code finish()}。系统给广播接收器的执行窗口约为 10 秒，正常情况下单次 GET
 * 远快于此；超时上限按需求设为 15 秒，极端慢速网络下可能超出窗口而被系统提前回收——这属于
 * 可接受的失败（没有副作用，下一次检查照常进行），因此不为此引入前台 Service 或 WorkManager。</p>
 *
 * <p><b>安全与健壮性：</b></p>
 * <ul>
 *   <li>Manifest 中声明为 {@code exported="false"}：只接收系统广播与本应用显式 PendingIntent，
 *       其他应用无法伪造触发（既不能诱导联网，也不能干扰排程）；</li>
 *   <li>只处理白名单 action，其余广播直接忽略，避免被无关广播唤醒；</li>
 *   <li>整条链路 try/catch：检查更新是辅助功能，任何异常都不应让系统广播接收过程崩溃；
 *       即使工作线程里出现意外，也会在 finally 里重排下一次检查，保证后台链路不断。</li>
 * </ul>
 */
public class UpdateNotifyReceiver extends BroadcastReceiver {

    private static final String TAG = "UpdateNotify";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!isHandledAction(action)) {
            return;
        }
        try {
            if (UpdateNotifyScheduler.ACTION_CHECK.equals(action)) {
                runCheckAsync(context);
            } else {
                // 开机/覆盖安装/改时间：闹钟可能已被系统清空，按当前时间重排（过期则 2 分钟后补检）。
                UpdateNotifyScheduler.reconcile(context);
            }
        } catch (Exception error) {
            // 吞掉异常：广播接收器崩溃会被系统记录甚至影响后续广播投递；下一次触发/打开 App 会自愈。
            Log.w(TAG, "receive failed: " + error.getClass().getSimpleName());
        }
    }

    /**
     * 在工作线程跑一次检查。{@code runCheck} 内部已经把网络与解析异常全部捕获，并通过
     * finally 重排下一次闹钟；这里的 try/catch 只兜底「连 finally 都没跑到」的极端情况。
     */
    private void runCheckAsync(final Context context) {
        final PendingResult pendingResult = goAsync();
        if (pendingResult == null) {
            // 极少数情况下系统不再接受异步广播（进程正在退出）；直接重排，不做网络请求。
            UpdateNotifyScheduler.reconcile(context);
            return;
        }
        Thread worker = new Thread(
            () -> {
                try {
                    UpdateNotifyScheduler.runCheck(context);
                } catch (Exception error) {
                    Log.w(TAG, "check crashed: " + error.getClass().getSimpleName());
                    UpdateNotifyScheduler.scheduleNext(context);
                } finally {
                    try {
                        pendingResult.finish();
                    } catch (Exception ignored) {
                        // finish 失败说明系统已经回收，无需处理。
                    }
                }
            },
            "classup-update-check"
        );
        // 非 daemon：进程要活到检查结束（goAsync 期间系统会保持进程，但显式声明意图更清晰）。
        worker.start();
    }

    private static boolean isHandledAction(String action) {
        if (action == null) {
            return false;
        }
        return (
            UpdateNotifyScheduler.ACTION_CHECK.equals(action) ||
            Intent.ACTION_BOOT_COMPLETED.equals(action) ||
            Intent.ACTION_MY_PACKAGE_REPLACED.equals(action) ||
            Intent.ACTION_TIME_CHANGED.equals(action) ||
            Intent.ACTION_TIMEZONE_CHANGED.equals(action)
        );
    }
}
