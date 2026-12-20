package com.classup.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

/**
 * 全局通知震动开关与原生震动入口。
 *
 * <p>「通知震动」是全局偏好：版本更新摘要、课程实时胶囊/悬浮提醒都读取这里；
 * 关闭后所有通知不再震动。课程胶囊、更新摘要等统一调用
 * {@link #vibrate(Context)} 的原生 Vibrator。</p>
 */
final class NotificationVibration {

    static final String PREFS_NAME = "classup_notifications";
    static final String KEY_VIBRATION_ENABLED = "vibration_enabled";
    private static final long VIBRATION_DURATION_MS = 300L;

    private NotificationVibration() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 全局通知震动是否开启（默认关闭）。 */
    static boolean isEnabled(Context context) {
        if (context == null) {
            return false;
        }
        try {
            return prefs(context).getBoolean(KEY_VIBRATION_ENABLED, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 保存全局通知震动开关。 */
    static void setEnabled(Context context, boolean enabled) {
        if (context == null) {
            return;
        }
        try {
            prefs(context).edit().putBoolean(KEY_VIBRATION_ENABLED, enabled).apply();
        } catch (Throwable ignored) {
            // 忽略本地存储异常
        }
    }

    /**
     * 发一次约 300ms 的通知震动；全局开关关闭或设备不支持时静默忽略。
     * 仅用于没有可切换振动渠道的通知（课程胶囊、更新摘要等）。
     */
    static void vibrate(Context context) {
        if (context == null || !isEnabled(context)) {
            return;
        }
        try {
            VibrationEffect effect = VibrationEffect.createOneShot(
                VIBRATION_DURATION_MS,
                VibrationEffect.DEFAULT_AMPLITUDE
            );
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager manager = (VibratorManager) context.getSystemService(
                    Context.VIBRATOR_MANAGER_SERVICE
                );
                if (manager == null) {
                    return;
                }
                Vibrator vibrator = manager.getDefaultVibrator();
                if (vibrator == null || !vibrator.hasVibrator()) {
                    return;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    VibrationAttributes attributes = new VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_NOTIFICATION)
                        .build();
                    vibrator.vibrate(effect, attributes);
                } else {
                    vibrator.vibrate(effect);
                }
            } else {
                Vibrator vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
                if (vibrator != null && vibrator.hasVibrator()) {
                    vibrator.vibrate(effect);
                }
            }
        } catch (Throwable ignored) {
            // 无振动器/ROM 限制/权限异常：不影响通知展示
        }
    }
}
