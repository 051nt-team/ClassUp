package com.classup.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.net.HttpURLConnection;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 后台检查更新广播接收器。
 *
 * <p>使用 {@code goAsync()} + 后台线程，并配合 7.5 秒硬看门狗及时断开阻塞连接并调用
 * {@code pendingResult.finish()}，防止弱网/校园网下超出 10 秒广播上限触发真实 Broadcast ANR。</p>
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
            if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
                UpdateNotifyScheduler.onPackageReplaced(context);
            }
            if (UpdateNotifyScheduler.ACTION_CHECK.equals(action)) {
                if (!UpdateNotifyScheduler.isEnabled(context)) {
                    UpdateNotifyScheduler.cancel(context);
                    return;
                }
                runCheckAsync(context.getApplicationContext());
            } else {
                UpdateNotifyScheduler.reconcile(context);
            }
        } catch (Exception error) {
            Log.w(TAG, "receive failed: " + error.getClass().getSimpleName());
        }
    }

    private void runCheckAsync(final Context context) {
        final PendingResult pendingResult = goAsync();
        if (pendingResult == null) {
            UpdateNotifyScheduler.reconcile(context);
            return;
        }
        final AtomicBoolean finished = new AtomicBoolean(false);
        final AtomicReference<HttpURLConnection> activeConnection = new AtomicReference<>();
        final Runnable finishOnce = () -> {
            if (finished.compareAndSet(false, true)) {
                try {
                    pendingResult.finish();
                } catch (Exception ignored) {
                    // 系统已回收时忽略。
                }
            }
        };
        final Handler watchdog = new Handler(Looper.getMainLooper());
        final Runnable abortTimeout = () -> {
            HttpURLConnection conn = activeConnection.getAndSet(null);
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                    // 忽略。
                }
            }
            finishOnce.run();
        };
        watchdog.postDelayed(abortTimeout, UpdateNotifyScheduler.BROADCAST_DEADLINE_MS);

        Thread worker = new Thread(
            () -> {
                try {
                    UpdateNotifyScheduler.runCheck(context, true, activeConnection);
                } catch (Exception error) {
                    Log.w(TAG, "check crashed: " + error.getClass().getSimpleName());
                    UpdateNotifyScheduler.scheduleNext(context);
                } finally {
                    watchdog.removeCallbacks(abortTimeout);
                    finishOnce.run();
                }
            },
            "classup-update-check"
        );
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
