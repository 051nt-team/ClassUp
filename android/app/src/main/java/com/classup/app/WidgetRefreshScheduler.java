package com.classup.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import com.getcapacitor.JSObject;
import java.util.TimeZone;

/**
 * 小组件后台刷新调度器：使用 AlarmManager 在课程边界 / 跨日 / 兜底周期触发
 * {@link WidgetRefreshReceiver}，不引入 WorkManager 或任何新 Gradle 依赖。
 *
 * <p><b>低功耗（默认）：</b>使用 {@link AlarmManager#setAndAllowWhileIdle} 设置非精确闹钟；
 * 触发点是下一课程开始/结束边界（+3 秒）、次日 00:01、6 小时兜底三者中最早的一个。
 * 非精确闹钟允许系统合并/延迟（Doze 下通常延迟几分钟），因此更省电；这也是默认模式。</p>
 *
 * <p><b>高精度（用户显式开启）：</b>使用 {@link AlarmManager#setExactAndAllowWhileIdle}
 * 设置精确闹钟（Android 12+ 需要用户授予 {@code SCHEDULE_EXACT_ALARM} 特殊权限）。
 * 除边界/跨日/6 小时兜底外，进行中课程期间每分钟（对齐 :01）刷新一次进度。
 * 若权限未授予或调用时抛出 {@link SecurityException}，自动降级为非精确闹钟，不会崩溃；
 * 开关仍保留，待用户授权后（系统广播/回到 App）自动切换到精确模式。</p>
 *
 * <p><b>防死循环：</b>所有触发点都严格晚于当前时间；边界触发点是“边界 + 3 秒”，
 * 从 {@link WidgetRecompute#nextRefreshAt} 返回；每次刷新后重新计算下一次，而不是
 * 在同一个时刻反复重排。极端情况下至少延迟 1 分钟再试。</p>
 *
 * <p><b>状态存放：</b>高精度开关与排程诊断信息放在独立的
 * {@code classup_widget_refresh} SharedPreferences 中，避免 {@code clearSchedule()}
 * 清空小组件数据时误清用户的高精度偏好。payload/progress 仍在
 * {@link ScheduleWidgetProvider#PREFS_NAME} 中。</p>
 */
final class WidgetRefreshScheduler {

    /** 自定义刷新 action（包内私有语义，由显式 PendingIntent 触发，不需要 manifest intent-filter）。 */
    static final String REFRESH_ACTION = "com.classup.app.action.WIDGET_REFRESH";

    static final String PREFS_NAME = "classup_widget_refresh";
    static final String KEY_HIGH_PRECISION = "high_precision";
    static final String KEY_SCHEDULED_AT = "scheduled_at";
    static final String KEY_SCHEDULED_MODE = "scheduled_mode";
    static final String KEY_LAST_REFRESH_AT = "last_refresh_at";

    static final String MODE_EXACT = "exact";
    static final String MODE_INEXACT = "inexact";
    static final String MODE_NONE = "none";

    /**
     * 固定 requestCode：本应用只有一个“下一次小组件刷新”闹钟，重复设置用同一个
     * PendingIntent（FLAG_UPDATE_CURRENT）会替换旧闹钟，不会叠加多个；取消时也取消同一个。
     */
    private static final int REQUEST_CODE = 0x57494447; // "WIDG"

    private WidgetRefreshScheduler() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    static boolean isHighPrecision(Context context) {
        return prefs(context).getBoolean(KEY_HIGH_PRECISION, false);
    }

    static void setHighPrecision(Context context, boolean highPrecision) {
        prefs(context).edit().putBoolean(KEY_HIGH_PRECISION, highPrecision).apply();
    }

    /**
     * 系统是否允许使用精确闹钟。
     * Android 12（API 31）起受 {@code SCHEDULE_EXACT_ALARM} 特殊权限控制；Android 11 及以下恒为 true。
     */
    static boolean canScheduleExactAlarms(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            return false;
        }
        try {
            return alarmManager.canScheduleExactAlarms();
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 记录最近一次小组件刷新时间，供前端状态展示与排查。 */
    static void markRefreshed(Context context, long nowMillis) {
        prefs(context).edit().putLong(KEY_LAST_REFRESH_AT, nowMillis).apply();
    }

    /**
     * 重新计算并设置下一次刷新闹钟；没有小组件实例时取消已有闹钟。
     * 可被 Provider 刷新、插件方法、系统广播接收器重复调用（幂等）。
     */
    static void scheduleNext(Context context) {
        if (context == null) {
            return;
        }
        int widgetCount = widgetCount(context);
        if (widgetCount == 0) {
            cancel(context);
            return;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            record(context, 0L, MODE_NONE);
            return;
        }

        SharedPreferences widgetPrefs = context.getSharedPreferences(
            ScheduleWidgetProvider.PREFS_NAME,
            Context.MODE_PRIVATE
        );
        String payload = widgetPrefs.getString(ScheduleWidgetProvider.KEY_PAYLOAD, "{}");
        long now = System.currentTimeMillis();
        boolean highPrecision = isHighPrecision(context);
        boolean exactAllowed = canScheduleExactAlarms(context);
        boolean useExact = highPrecision && exactAllowed;
        long triggerAt = WidgetRecompute.nextRefreshAt(
            payload,
            now,
            useExact,
            TimeZone.getDefault()
        );

        PendingIntent pendingIntent = buildPendingIntent(context);
        try {
            if (useExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                );
                record(context, triggerAt, MODE_EXACT);
                return;
            }
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent);
            record(context, triggerAt, MODE_INEXACT);
        } catch (SecurityException revoked) {
            // 权限在检查与设置之间被撤销（或 OEM 额外限制）：按低功耗非精确模式重算触发时间再降级。
            try {
                long fallbackTriggerAt = WidgetRecompute.nextRefreshAt(
                    payload,
                    now,
                    false,
                    TimeZone.getDefault()
                );
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    fallbackTriggerAt,
                    pendingIntent
                );
                record(context, fallbackTriggerAt, MODE_INEXACT);
            } catch (Exception fallbackError) {
                record(context, 0L, MODE_NONE);
            }
        } catch (Exception error) {
            record(context, 0L, MODE_NONE);
        }
    }

    /** 取消待触发的刷新闹钟（没有小组件时/用户移除最后一个小组件时）。 */
    static void cancel(Context context) {
        if (context == null) {
            return;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager != null) {
            try {
                alarmManager.cancel(buildPendingIntent(context));
            } catch (Exception ignored) {
                // 取消失败不影响主流程；下一次 scheduleNext/cancel 会继续尝试。
            }
        }
        record(context, 0L, MODE_NONE);
    }

    /**
     * 在读取状态前做一次轻量自愈：
     * - 没有小组件：清理残留闹钟与排程状态；
     * - 有小组件：若排程已过期，或保存的模式与当前权限/开关应有的模式不一致
     *   （例如用户刚在系统设置里授予/撤销精确闹钟权限），立即重排。
     */
    static void reconcile(Context context) {
        if (context == null) {
            return;
        }
        SharedPreferences prefs = prefs(context);
        if (widgetCount(context) == 0) {
            if (!MODE_NONE.equals(prefs.getString(KEY_SCHEDULED_MODE, MODE_NONE))) {
                cancel(context);
            } else {
                prefs.edit().putLong(KEY_SCHEDULED_AT, 0L).apply();
            }
            return;
        }
        boolean highPrecision = isHighPrecision(context);
        boolean useExact = highPrecision && canScheduleExactAlarms(context);
        String expectedMode = useExact ? MODE_EXACT : MODE_INEXACT;
        long now = System.currentTimeMillis();
        long scheduledAt = prefs.getLong(KEY_SCHEDULED_AT, 0L);
        String savedMode = prefs.getString(KEY_SCHEDULED_MODE, MODE_NONE);
        int savedBootCount = prefs.getInt(KEY_SCHEDULED_BOOT_COUNT, -1);
        int currentBootCount = currentBootCount(context);
        boolean bootChanged = currentBootCount >= 0 && savedBootCount != currentBootCount;
        boolean clockOrBoundaryMismatch = false;
        if (scheduledAt > now) {
            SharedPreferences widgetPrefs = context.getSharedPreferences(
                ScheduleWidgetProvider.PREFS_NAME,
                Context.MODE_PRIVATE
            );
            String payload = widgetPrefs.getString(ScheduleWidgetProvider.KEY_PAYLOAD, "{}");
            long expectedNext = WidgetRecompute.nextRefreshAt(
                payload,
                now,
                useExact,
                TimeZone.getDefault()
            );
            clockOrBoundaryMismatch = scheduledAt - expectedNext > 60_000L;
        }
        if (
            scheduledAt <= now ||
            !expectedMode.equals(savedMode) ||
            bootChanged ||
            clockOrBoundaryMismatch
        ) {
            scheduleNext(context);
        }
    }

    /**
     * 组装给前端的刷新状态（{@code getWidgetRefreshStatus} / {@code setWidgetPrecision} 的返回值）。
     * 字段与 {@code src/widget.ts} 的 {@code WidgetRefreshStatus} 一一对应。
     */
    static JSObject buildStatus(Context context) {
        SharedPreferences prefs = prefs(context);
        long now = System.currentTimeMillis();
        boolean highPrecision = prefs.getBoolean(KEY_HIGH_PRECISION, false);
        boolean exactAllowed = canScheduleExactAlarms(context);
        boolean highPrecisionActive = highPrecision && exactAllowed;
        int widgetCount = widgetCount(context);
        long scheduledAt = widgetCount > 0 ? prefs.getLong(KEY_SCHEDULED_AT, 0L) : 0L;
        String scheduledMode = widgetCount > 0
            ? prefs.getString(KEY_SCHEDULED_MODE, MODE_NONE)
            : MODE_NONE;

        JSObject result = new JSObject();
        result.put("platform", "android");
        result.put("highPrecision", highPrecision);
        result.put("exactAlarmAllowed", exactAllowed);
        result.put("canScheduleExactAlarms", exactAllowed);
        result.put("highPrecisionActive", highPrecisionActive);
        result.put("needsExactAlarmPermission", highPrecision && !exactAllowed);
        result.put("effectivePrecision", highPrecisionActive ? MODE_EXACT : MODE_INEXACT);
        result.put("scheduledMode", scheduledMode);
        result.put("nextRefreshAt", scheduledAt);
        result.put(
            "nextRefreshLabel",
            WidgetRecompute.formatRefreshLabel(scheduledAt, now, TimeZone.getDefault())
        );
        result.put("lastRefreshAt", prefs.getLong(KEY_LAST_REFRESH_AT, 0L));
        result.put("widgetCount", widgetCount);
        return result;
    }

    /**
     * 打开系统“闹钟和提醒”（精确闹钟）设置页。
     * Android 12+ 使用 {@code ACTION_REQUEST_SCHEDULE_EXACT_ALARM}；OEM 没有该页面时回退到应用详情页。
     * 返回结构与 {@code src/widget.ts} 的 {@code OpenExactAlarmSettingsResult} 对应。
     */
    static JSObject openExactAlarmSettings(Context context) {
        JSObject result = new JSObject();
        boolean allowed = canScheduleExactAlarms(context);
        result.put("exactAlarmAllowed", allowed);
        result.put("needsExactAlarmPermission", !allowed);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            // Android 11 及以下设置精确闹钟不需要特殊权限，无需跳转。
            result.put("opened", false);
            result.put("reason", "not_required");
            return result;
        }
        String packageUri = "package:" + context.getPackageName();
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
            intent.setData(Uri.parse(packageUri));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            result.put("opened", true);
            return result;
        } catch (ActivityNotFoundException noAlarmPage) {
            try {
                // 部分 OEM 没有独立的“闹钟和提醒”页面：退回应用详情页，用户可在此找到权限开关。
                Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                fallback.setData(Uri.parse(packageUri));
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
                result.put("opened", true);
                result.put("reason", "app_details");
                return result;
            } catch (Exception fallbackError) {
                result.put("opened", false);
                result.put("reason", "no_settings_activity");
                return result;
            }
        } catch (Exception error) {
            result.put("opened", false);
            result.put("reason", "error");
            return result;
        }
    }

    /**
     * 构造闹钟与系统广播共用的刷新 PendingIntent。
     * 显式组件 + 包内自定义 action；FLAG_IMMUTABLE 满足 Android 12+ 对 PendingIntent 可变性的要求。
     */
    private static PendingIntent buildPendingIntent(Context context) {
        Intent intent = new Intent(context, WidgetRefreshReceiver.class);
        intent.setAction(REFRESH_ACTION);
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static final String KEY_SCHEDULED_BOOT_COUNT = "scheduled_boot_count";

    private static int currentBootCount(Context context) {
        try {
            return Settings.Global.getInt(
                context.getContentResolver(),
                Settings.Global.BOOT_COUNT,
                -1
            );
        } catch (Exception ignored) {
            return -1;
        }
    }

    private static void record(Context context, long triggerAt, String mode) {
        SharedPreferences.Editor editor = prefs(context)
            .edit()
            .putLong(KEY_SCHEDULED_AT, Math.max(0L, triggerAt))
            .putString(KEY_SCHEDULED_MODE, mode == null ? MODE_NONE : mode);
        int bootCount = currentBootCount(context);
        if (bootCount >= 0) {
            editor.putInt(KEY_SCHEDULED_BOOT_COUNT, bootCount);
        }
        editor.apply();
    }

    private static int widgetCount(Context context) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            ComponentName provider = new ComponentName(context, ScheduleWidgetProvider.class);
            int[] ids = manager.getAppWidgetIds(provider);
            return ids == null ? 0 : ids.length;
        } catch (Exception ignored) {
            return 0;
        }
    }
}
