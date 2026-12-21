package com.classup.app;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import com.getcapacitor.JSObject;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.TimeZone;

/**
 * 悬浮提醒 + 「灵动岛」的调度与状态中枢（AlarmManager 排程 + 纯时间模型 + 系统广播自愈）。
 *
 * <p><b>为什么单独成类：</b>与 {@link WidgetRefreshScheduler} / {@link WidgetRecompute} 的分层一致：
 * <ul>
 *   <li>{@link Timeline}（本文件的静态内部类）只依赖 {@code org.json} 与 {@code java.util}，
 *       不含任何 Android 调用，因此可以在普通 JVM 上用 {@code javac/java} 直接跑单元测试；
 *       它负责「按当前本地时间算出该显示什么」以及「下一次值得唤醒的时刻」。</li>
 *   <li>本类的其余部分负责 AlarmManager 排程、SharedPreferences 偏好、系统设置页跳转、
 *       以及把状态组装成前端可读的 JSONObject。</li>
 *   <li>{@link OverlayService} 只做「把模型渲染到 WindowManager 窗口」和「分钟 tick」，
 *       不重复任何时间判断逻辑。</li>
 * </ul>
 * 为什么不把这些逻辑拆成更多文件：本次交付的写入范围被限制为三个 Java 文件，
 * 因此纯模型以静态内部类形式内联在此，测试用 {@code com.classup.app.OverlayScheduler$Timeline} 访问。</p>
 *
 * <p><b>提醒准时性：</b>课前 30 分钟提醒对时间敏感，优先使用
 * {@link AlarmManager#setExactAndAllowWhileIdle}；只有系统未允许「精确闹钟」时，
 * 才降级为 {@link AlarmManager#setAndAllowWhileIdle}（触发可能晚几分钟，但不会丢）。
 * 仅使用精确调度，不设置闹钟铃声/通知样式；提醒仍走 {@link OverlayService} 的普通
 * 悬浮卡片与通知渠道，不会像系统闹钟那样响铃。真正需要「分钟级准」的文案（剩余分钟、
 * 倒计时）由 {@link OverlayService} 在显示期间的主线程 Handler 每分钟 tick 完成。</p>
 *
 * <p><b>为什么用 getForegroundService 而不是自定义 BroadcastReceiver 触发：</b>
 * 闹钟直接拉起前台服务，省掉一个「接收器 → startForegroundService」的中间环节，
 * 减少一次进程内跳转与竞态；{@link PendingIntent#getForegroundService} 自 API 26 起可用
 * （本应用 minSdk 26）。服务在 {@code onCreate} 里立刻 {@code startForeground}，
 * 满足 Android 8+ 对后台启动前台服务的 5 秒限制。</p>
 *
 * <p><b>Android 12+ 后台启动前台服务的限制：</b>从后台启动 FGS 一般被禁止，但系统给出的豁免
 * 清单里包括「应用持有 {@code SYSTEM_ALERT_WINDOW} 权限」——本功能本来就要求悬浮权限，
 * 因此闹钟拉起服务在授予悬浮权限的设备上是合法的。若用户撤销悬浮权限，服务会在下次
 * {@code refresh()} 时立即 {@code stopSelf}，不会出现「无权限却常驻」的服务。</p>
 *
 * <p><b>电费取舍：</b>没有任何开关打开时不设置任何闹钟、不启动任何服务；开关打开时只维护
 * <b>一个</b>低频闹钟（固定 requestCode，用 FLAG_UPDATE_CURRENT 覆盖旧闹钟，不叠加），
 * 触发点是「今天剩下的课程开始/结束/课前 N 分钟」中最接近的一个，再加「次日 00:01」与
 * 「6 小时兜底」两个保险。服务本身不持有 WakeLock，不联网，不做磁盘扫描（数据已经在内存里）。</p>
 *
 * <p><b>线程模型：</b>所有方法都是无状态的静态方法，只读写 SharedPreferences 与 AlarmManager，
 * 两者本身线程安全。因此插件（桥接线程）、服务（主线程）、广播接收器（主线程）都可以直接调用，
 * 不需要额外加锁；{@code Timeline} 是纯函数，天然并发安全。</p>
 *
 * <p><b>存储布局：</b>单独使用 {@code classup_hud} 这份 SharedPreferences，与小组件的
 * {@code classup_schedule_widget} 完全隔离：两者的 payload 结构、清理时机都不同
 * （小组件清空不应该关掉悬浮提醒，反之亦然）。数据量只有几 KB，写入频率 ≤1 次/分钟，
 * 用 {@code apply()} 异步落盘，不阻塞桥接线程。</p>
 */
final class OverlayScheduler {

    /** 闹钟触发用的显式 action（包内语义；由显式 PendingIntent 触发，不需要 manifest intent-filter）。 */
    static final String ACTION_ALARM = "com.classup.app.action.HUD_ALARM";

    /** 悬浮提醒 / 灵动岛共用的偏好文件。 */
    static final String PREFS_NAME = "classup_hud";
    /** 课表 payload（{@code {date:"yyyy-MM-dd", courses:[...]}}），由 JS {@code syncSchedule} 写入。 */
    static final String KEY_PAYLOAD = "payload";
    static final String KEY_ISLAND_ENABLED = "island_enabled";
    /**
     * 灵动岛呈现方式：
     * - {@link #MODE_SYSTEM}（默认）：走 Android 16+ Live Updates / 厂商系统实时胶囊（推广型常驻通知），
     *   不绘制悬浮窗，也不需要 SYSTEM_ALERT_WINDOW；
     * - {@link #MODE_CUSTOM}：旧版自定义顶部悬浮胶囊（需要悬浮窗权限，兼容旧系统/不支持的机型）。
     */
    static final String KEY_ISLAND_MODE = "island_mode";
	static final String MODE_SYSTEM = "system";
	static final String MODE_CUSTOM = "custom";
	/** 自定义悬浮胶囊的视觉风格（创意工坊）；系统胶囊由系统渲染，不受此设置影响。 */
	static final String KEY_ISLAND_STYLE = "island_style";
	static final String ISLAND_STYLE_CLASSIC = "classic";
	static final String ISLAND_STYLE_LIGHT = "light";
	static final String ISLAND_STYLE_ACCENT = "accent";
	/** App 主题色（用于「主题色灵动岛」）；由前端 setAccent 同步。 */
	static final String KEY_ACCENT = "accent";
	static final String DEFAULT_ACCENT = "#4F8CFF";
    static final String KEY_REMINDER_ENABLED = "reminder_enabled";
    /** 开机后自动恢复后台胶囊/课前提醒服务（不打开 App 界面）；默认开启。 */
    static final String KEY_AUTO_START_ENABLED = "auto_start_enabled";
    /** 首次使用询问是否已经弹过（首次询问只弹一次）。 */
    static final String KEY_PROMPTED = "prompted";
    /** 课前提前量（分钟）：胶囊「课前 N 分钟」出现与原生课前提醒共用。 */
    static final String KEY_LEAD_MINUTES = "lead_minutes";
    static final String KEY_SCHEDULED_AT = "scheduled_at";
    static final String KEY_LAST_SYNC_AT = "last_sync_at";
    /** 已经弹过原生课前提醒的课程 key（同一天同一节课只提醒一次）。 */
    static final String KEY_REMINDED_KEYS = "reminded_keys";

    /** 默认课前提前量：10 分钟（与前端默认文案一致）。 */
    static final int DEFAULT_LEAD_MINUTES = 30;
    static final int MIN_LEAD_MINUTES = 0;
    static final int MAX_LEAD_MINUTES = 60;

    /** 边界触发相对边界时刻的偏移：2 秒，避免闹钟早到几毫秒时反复命中同一时刻。 */
    static final long BOUNDARY_SLACK_MS = 2_000L;
    /** 兜底周期：6 小时（与小组件一致），用于系统漏发广播 / 进程被杀后的自愈。 */
    static final long FALLBACK_INTERVAL_MS = 6L * 60L * 60L * 1000L;
    /** 极端情况下至少 1 分钟后再试，避免立即重排造成死循环。 */
    static final long RETRY_GUARD_MS = 60L * 1000L;

    /**
     * 固定 requestCode：整个应用只有一个「HUD 唤醒」闹钟，重复设置会替换旧闹钟；
     * 取消时也取消同一个，因此不会出现多闹钟叠加。
     */
    private static final int REQUEST_CODE_ALARM = 0x48554441; // "HUDA"

    private OverlayScheduler() {}

    // ------------------------------------------------------------------
    // 偏好读写
    // ------------------------------------------------------------------

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * 是否已获得「显示在其他应用的上层」（悬浮窗）权限。
     * 所有入口都必须通过本方法判断，而不是缓存一个 boolean：用户随时可能在系统设置里撤销权限。
     * 用 try-catch 包住是因为部分定制 ROM 的 Settings 实现会抛异常，此时按「无权限」处理，
     * 绝不让状态查询把 App 弄崩。
     */
    static boolean canDrawOverlays(Context context) {
        if (context == null) {
            return false;
        }
        try {
            return Settings.canDrawOverlays(context);
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 本机是否具备「自定义悬浮胶囊」能力（API 26 起有 TYPE_APPLICATION_OVERLAY）。 */
    static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O;
    }

    static boolean isIslandEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ISLAND_ENABLED, false);
    }

    static boolean isReminderEnabled(Context context) {
        return prefs(context).getBoolean(KEY_REMINDER_ENABLED, false);
    }

    static boolean isAutoStartEnabled(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_START_ENABLED, true);
    }

    static void setAutoStartEnabled(Context context, boolean enabled) {
        if (context == null) {
            return;
        }
        prefs(context).edit().putBoolean(KEY_AUTO_START_ENABLED, enabled).apply();
    }

    /**
     * 把 {@link Build#MANUFACTURER} / {@link Build#BRAND} 归一为有限的 OEM 分类：
     * {@code oneplus / oppo / xiaomi / vivo / honor / huawei / samsung / google / other}。
     *
     * <p>只做小写子串匹配，不依赖任何厂商 SDK：oneplus 优先于 oppo（一加与 OPPO 同源，
     * 但品类不同）；realme 归入 oppo；redmi 归入 xiaomi；iqoo 归入 vivo。模拟器
     * （Google / generic / unknown）落为 google 或 other。</p>
     */
    static String oem() {
        String manufacturer;
        String brand;
        try {
            manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(java.util.Locale.ROOT);
            brand = Build.BRAND == null ? "" : Build.BRAND.toLowerCase(java.util.Locale.ROOT);
        } catch (Throwable ignored) {
            return "other";
        }
        String probe = manufacturer + " " + brand;
        if (probe.contains("oneplus")) {
            return "oneplus";
        }
        if (probe.contains("oppo") || probe.contains("realme")) {
            return "oppo";
        }
        if (probe.contains("xiaomi") || probe.contains("redmi")) {
            return "xiaomi";
        }
        if (probe.contains("vivo") || probe.contains("iqoo")) {
            return "vivo";
        }
        if (probe.contains("honor")) {
            return "honor";
        }
        if (probe.contains("huawei")) {
            return "huawei";
        }
        if (probe.contains("samsung")) {
            return "samsung";
        }
        if (probe.contains("google")) {
            return "google";
        }
        return "other";
    }

    /** 会受限系统胶囊能力影响、但普遍支持或可回退到自定义悬浮卡片的 OEM。 */
    static boolean isCustomCapsuleFriendlyOem(String oem) {
        if (oem == null) {
            return false;
        }
        return (
            "oneplus".equals(oem) ||
            "oppo".equals(oem) ||
            "xiaomi".equals(oem) ||
            "vivo".equals(oem) ||
            "honor".equals(oem) ||
            "huawei".equals(oem) ||
            "samsung".equals(oem)
        );
    }

    /**
     * 是否建议优先使用自定义悬浮胶囊/悬浮卡片，而不是系统实时胶囊：
     * <ul>
     *   <li>API &lt; 36：没有系统 Live Updates 通道；</li>
     *   <li>系统未允许发布推广型常驻通知（{@link #canPostPromotedNotifications}）；</li>
     *   <li>OEM 属于 oneplus / oppo(realme) / xiaomi(redmi) / vivo(iqoo) / honor / huawei / samsung
     *       —— 这些厂商对第三方推广型通知/流体云的放行不稳定，优先自定义悬浮更可靠。</li>
     * </ul>
     * Google（含模拟器）且允许 promoted 时返回 false：系统胶囊可用，无需悬浮窗。
     */
    static boolean suggestCustomCapsule(Context context) {
        try {
            if (Build.VERSION.SDK_INT < 36) {
                return true;
            }
            if (!canPostPromotedNotifications(context)) {
                return true;
            }
            return isCustomCapsuleFriendlyOem(oem());
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** 是否已忽略电池优化（只读查询；不申请 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 权限）。 */
    static boolean isIgnoringBatteryOptimizations(Context context) {
        if (context == null) {
            return false;
        }
        try {
            PowerManager powerManager =
                (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return powerManager != null && powerManager.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 读取灵动岛模式；未知/旧值一律按系统胶囊处理（1.4.0 之前没有该字段）。 */
    static String islandMode(Context context) {
        String mode = prefs(context).getString(KEY_ISLAND_MODE, MODE_SYSTEM);
        return MODE_CUSTOM.equals(mode) ? MODE_CUSTOM : MODE_SYSTEM;
    }

static void setIslandMode(Context context, String mode) {
String value = MODE_CUSTOM.equals(mode) ? MODE_CUSTOM : MODE_SYSTEM;
prefs(context).edit().putString(KEY_ISLAND_MODE, value).apply();
}

/** 读取自定义悬浮胶囊风格；未知/旧值回退经典深色。 */
static String islandStyle(Context context) {
if (context == null) {
return ISLAND_STYLE_CLASSIC;
}
try {
	String style = prefs(context).getString(KEY_ISLAND_STYLE, ISLAND_STYLE_CLASSIC);
	if (ISLAND_STYLE_LIGHT.equals(style) || ISLAND_STYLE_ACCENT.equals(style)) {
		return style;
}
} catch (Throwable ignored) {
// 回退默认
}
return ISLAND_STYLE_CLASSIC;
}

static void setIslandStyle(Context context, String style) {
if (context == null) {
return;
}
	String value = ISLAND_STYLE_CLASSIC;
	if (ISLAND_STYLE_LIGHT.equals(style) || ISLAND_STYLE_ACCENT.equals(style)) {
		value = style;
	}
	prefs(context).edit().putString(KEY_ISLAND_STYLE, value).apply();
}

/** App 主题色（#RRGGBB），用于「主题色灵动岛」；异常/旧值回退默认蓝。 */
static String accent(Context context) {
	if (context == null) {
		return DEFAULT_ACCENT;
	}
	try {
		String value = prefs(context).getString(KEY_ACCENT, DEFAULT_ACCENT);
		if (value != null && value.matches("#[0-9a-fA-F]{6}")) {
			return value;
		}
	} catch (Throwable ignored) {
		// 回退默认
	}
	return DEFAULT_ACCENT;
}

static void setAccent(Context context, String color) {
	if (context == null) {
		return;
	}
	String value = color != null && color.matches("#[0-9a-fA-F]{6}")
		? color
		: DEFAULT_ACCENT;
	prefs(context).edit().putString(KEY_ACCENT, value).apply();
}

    /** 是否有任一能力需要悬浮窗权限：课前悬浮提醒或「自定义悬浮胶囊」模式。 */
    static boolean needsOverlayPermission(Context context) {
        if (isReminderEnabled(context)) {
            return true;
        }
        return isIslandEnabled(context) && MODE_CUSTOM.equals(islandMode(context));
    }

    /** 系统实时胶囊模式（Android 16+ Live Updates / 厂商胶囊，不需要悬浮窗权限）。 */
    static boolean canRunSystemIsland(Context context) {
        return isIslandEnabled(context) && MODE_SYSTEM.equals(islandMode(context));
    }

    /** 自定义悬浮胶囊模式（需要悬浮窗权限）。 */
    static boolean canRunCustomIsland(Context context) {
        return (
            isIslandEnabled(context) &&
            MODE_CUSTOM.equals(islandMode(context)) &&
            canDrawOverlays(context)
        );
    }

    /** 课前悬浮提醒卡片（需要悬浮窗权限）。 */
    static boolean canRunReminder(Context context) {
        return isReminderEnabled(context) && canDrawOverlays(context);
    }

    /** 任一需要悬浮窗视图的能力当前是否具备运行条件。 */
    static boolean canRunOverlay(Context context) {
        return canRunCustomIsland(context) || canRunReminder(context);
    }

    /** 当前配置是否至少有一项能力具备运行条件（各能力独立判定，开启提醒缺权限不杀系统胶囊）。 */
    static boolean canRun(Context context) {
        return canRunSystemIsland(context) || canRunOverlay(context);
    }

    /**
     * Android 16+ 是否允许本应用发布「推广型常驻通知」（Live Updates）。
     * 反射调用，避免低版本/厂商裁剪时出现 NoSuchMethodError；不支持或异常一律 false。
     */
    static boolean canPostPromotedNotifications(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 36) {
            return false;
        }
        try {
            NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return false;
            }
            Object value = NotificationManager.class
                .getMethod("canPostPromotedNotifications")
                .invoke(manager);
            return Boolean.TRUE.equals(value);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isPrompted(Context context) {
        return prefs(context).getBoolean(KEY_PROMPTED, false);
    }

    static void markPrompted(Context context) {
        prefs(context).edit().putBoolean(KEY_PROMPTED, true).apply();
    }

    /** 读课前提前量，异常值统一夹到 [0, 60] 分钟。 */
    static int leadMinutes(Context context) {
        int value = prefs(context).getInt(KEY_LEAD_MINUTES, DEFAULT_LEAD_MINUTES);
        if (value < MIN_LEAD_MINUTES) {
            return MIN_LEAD_MINUTES;
        }
        if (value > MAX_LEAD_MINUTES) {
            return MAX_LEAD_MINUTES;
        }
        return value;
    }

    static void setLeadMinutes(Context context, int minutes) {
        int clamped = Math.max(MIN_LEAD_MINUTES, Math.min(MAX_LEAD_MINUTES, minutes));
        prefs(context).edit().putInt(KEY_LEAD_MINUTES, clamped).apply();
    }

    static String payload(Context context) {
        return prefs(context).getString(KEY_PAYLOAD, "{}");
    }

    /**
     * 写入课表 payload（JS → 原生）并记录同步时间。
     * 只做格式校验（必须是 JSON 对象），不做业务校验：真正的过滤/周次/分组规则仍只在前端一份，
     * 原生只按 startMinutes/endMinutes 与当前时间做纯计算。
     */
    static void setPayload(Context context, String payloadJson, long nowMillis) {
        String text = payloadJson == null ? "{}" : payloadJson.trim();
        if (!text.startsWith("{")) {
            text = "{}";
        }
        prefs(context)
            .edit()
            .putString(KEY_PAYLOAD, text)
            .putLong(KEY_LAST_SYNC_AT, nowMillis)
            .apply();
    }

    static long lastSyncAt(Context context) {
        return prefs(context).getLong(KEY_LAST_SYNC_AT, 0L);
    }

    static long scheduledAt(Context context) {
        return prefs(context).getLong(KEY_SCHEDULED_AT, 0L);
    }

    /** 任一开关打开时才知道是否需要服务在跑。 */
    static boolean anyEnabled(Context context) {
        return isIslandEnabled(context) || isReminderEnabled(context);
    }

    // ------------------------------------------------------------------
    // 排程
    // ------------------------------------------------------------------

    /**
     * 重新计算并设置下一次 HUD 唤醒闹钟。可被任意入口重复调用（幂等）。
     *
     * <p>没有任何开关时取消闹钟（不排空闹钟）；没有悬浮权限时同样取消——服务启动后会立刻
     * stopSelf，排闹钟只会白唤醒进程。触发点严格晚于当前时间，刷新后会重新计算下一次，
     * 因此不存在「同一个时刻反复重排」的死循环。</p>
     */
    static void scheduleNext(Context context) {
        if (context == null) {
            return;
        }
        if (!canRun(context)) {
            cancel(context);
            return;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            record(context, 0L);
            return;
        }
        long now = System.currentTimeMillis();
        long triggerAt = Timeline.nextTriggerAt(
            payload(context),
            now,
            TimeZone.getDefault(),
            leadMinutes(context),
            canRunSystemIsland(context) || canRunCustomIsland(context),
            canRunReminder(context)
        );
        PendingIntent pendingIntent = buildAlarmIntent(context);
        try {
            // 课前提醒优先使用精确调度；未允许「精确闹钟」时回退到非精确，避免提醒丢失。
            if (WidgetRefreshScheduler.canScheduleExactAlarms(context)) {
                try {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAt,
                        pendingIntent
                    );
                } catch (SecurityException ignored) {
                    // 授权在检查后被撤销：退回普通后台定时，不崩溃、不丢提醒。
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAt,
                        pendingIntent
                    );
                }
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                );
            }
            record(context, triggerAt);
        } catch (Exception error) {
            // 权限被撤销 / OEM 限制 / 系统服务不可用：记录为「未排程」，下一次入口会继续尝试。
            record(context, 0L);
        }
    }

    /** 取消待触发的 HUD 闹钟（两个开关都关掉、或用户撤销悬浮权限时）。 */
    static void cancel(Context context) {
        if (context == null) {
            return;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager != null) {
            try {
                alarmManager.cancel(buildAlarmIntent(context));
            } catch (Exception ignored) {
                // 取消失败不影响主流程；后续 scheduleNext/cancel 会继续尝试。
            }
            try {
                // 兼容清理旧版本使用 getForegroundService 排的残留闹钟。
                alarmManager.cancel(buildLegacyServiceAlarmIntent(context));
            } catch (Exception ignored) {
                // 忽略。
            }
        }
        record(context, 0L);
    }

    /**
     * 读取状态前的轻量自愈：开关关闭或没权限却还留着闹钟 → 取消；
     * 开关打开但排程已过期/缺失 → 立即重排。保证前端看到的 {@code nextTriggerAt} 与真实闹钟一致。
     */
    static void reconcile(Context context) {
        if (context == null) {
            return;
        }
        boolean active = canRun(context);
        long scheduledAt = scheduledAt(context);
        if (!active) {
            if (scheduledAt != 0L) {
                cancel(context);
            }
            return;
        }
        if (scheduledAt <= System.currentTimeMillis()) {
            scheduleNext(context);
        }
    }

    private static PendingIntent buildAlarmIntent(Context context) {
        // 统一经 SystemReceiver 广播唤醒：
        // - 需要悬浮窗（已持 SYSTEM_ALERT_WINDOW）时可安全拉起 OverlayService；
        // - 仅系统实时胶囊（无悬浮窗权限）时直接由 NotificationManager 更新通知，
        //   彻底规避 Android 12–17 后台启动 ForegroundServiceStartNotAllowedException。
        Intent intent = new Intent(context, SystemReceiver.class);
        intent.setAction(ACTION_ALARM);
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_ALARM,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static PendingIntent buildLegacyServiceAlarmIntent(Context context) {
        Intent intent = new Intent(context, OverlayService.class);
        intent.setAction(ACTION_ALARM);
        return PendingIntent.getForegroundService(
            context,
            REQUEST_CODE_ALARM,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static void record(Context context, long triggerAt) {
        prefs(context).edit().putLong(KEY_SCHEDULED_AT, Math.max(0L, triggerAt)).apply();
    }

    // ------------------------------------------------------------------
    // 状态 / 设置页
    // ------------------------------------------------------------------

    /**
     * 组装给前端的 HUD 状态（{@code getStatus} 以及所有 setter 的返回值）。
     * 字段与 {@code src/hud.ts} 的 {@code HudStatus} 一一对应。
     *
     * <p>这是前端<b>唯一可信来源</b>：前端不要自己缓存「有没有悬浮权限」，
     * 因为用户可能在任何时刻到系统设置里撤销。所有字段都在 try-catch 内计算，
     * 任何系统调用异常都退化为「不可用」，不会 reject。</p>
     */
    static JSObject buildStatus(Context context) {
        SharedPreferences prefs = prefs(context);
        boolean overlayAllowed = canDrawOverlays(context);
        boolean islandEnabled = prefs.getBoolean(KEY_ISLAND_ENABLED, false);
        boolean reminderEnabled = prefs.getBoolean(KEY_REMINDER_ENABLED, false);
        boolean supported = isSupported();
        long now = System.currentTimeMillis();
        long scheduledAt = scheduledAt(context);

        JSObject result = new JSObject();
        result.put("platform", "android");
        // supported：本机是否具备自定义悬浮能力（API >= 26）。与权限无关，权限看 overlayAllowed。
        result.put("supported", supported);
        result.put("overlayAllowed", overlayAllowed);
        result.put("islandEnabled", islandEnabled);
	result.put("reminderEnabled", reminderEnabled);
	result.put("autoStartEnabled", isAutoStartEnabled(context));
	result.put("notificationVibrationEnabled", NotificationVibration.isEnabled(context));
	result.put("islandMode", islandMode(context));
	result.put("islandStyle", islandStyle(context));
	result.put("accent", accent(context));
        result.put("prompted", prefs.getBoolean(KEY_PROMPTED, false));
        // 只有「课前悬浮提醒」或「自定义悬浮胶囊」需要悬浮窗权限；系统胶囊模式不需要。
        result.put(
            "needsOverlayPermission",
            needsOverlayPermission(context) && !overlayAllowed
        );
        result.put("leadMinutes", leadMinutes(context));
        result.put("serviceRunning", OverlayService.isRunning());
        result.put("islandVisible", OverlayService.isIslandVisible());
        result.put("liveUpdateActive", OverlayService.isLiveActive());
        long effectiveTriggerAt = canRun(context) ? scheduledAt : 0L;
        result.put("nextTriggerAt", effectiveTriggerAt);
        result.put(
            "nextTriggerLabel",
            Timeline.formatTriggerLabel(effectiveTriggerAt, now, TimeZone.getDefault())
        );
        result.put("lastSyncAt", prefs.getLong(KEY_LAST_SYNC_AT, 0L));
        result.put("lastError", OverlayService.lastError());
        // Android 16（API 36）起才有系统 Live Updates（ProgressStyle + 推广型常驻通知）。
        // promotedAllowed 表示系统是否允许本应用发布推广型常驻通知（用户可在系统设置中开启）；
        // 不同 OEM（如一加流体云等）是否把该通知显示为系统胶囊由厂商决定。
        result.put("liveUpdateSupported", Build.VERSION.SDK_INT >= 36);
        result.put("promotedAllowed", canPostPromotedNotifications(context));
        result.put("oem", oem());
        result.put("suggestCustomCapsule", suggestCustomCapsule(context));
        return result;
    }

    /**
     * 打开系统「电池优化」设置页（应用列表），失败时回退到本应用详情页。
     * 返回 {@code {opened, reason?}}；不申请 {@code REQUEST_IGNORE_BATTERY_OPTIMIZATIONS} 权限，
     * 由用户在系统页面自行把本应用设为「不优化」。
     */
    static JSObject openBatteryOptimizationSettings(Context context) {
        JSObject result = new JSObject();
        result.put("opened", false);
        if (context == null) {
            result.put("reason", "no_context");
            return result;
        }
        String packageUri = "package:" + context.getPackageName();
        try {
            Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            result.put("opened", true);
            return result;
        } catch (Exception noBatteryPage) {
            try {
                Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                fallback.setData(Uri.parse(packageUri));
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
                result.put("opened", true);
                result.put("reason", "app_details");
                return result;
            } catch (Exception error) {
                result.put("opened", false);
                result.put("reason", "no_settings_activity");
                return result;
            }
        }
    }

    /**
     * 打开系统「闹钟和提醒」（精确闹钟）授权页。Android 12+ 使用
     * {@code ACTION_REQUEST_SCHEDULE_EXACT_ALARM + package:}；页面不存在时回退应用详情页。
     * 返回 {@code {opened, exactAlarmAllowed, reason?}}；Android 11 及以下无需授权。
     */
    static JSObject openExactAlarmSettings(Context context) {
        JSObject result = new JSObject();
        boolean allowed = WidgetRefreshScheduler.canScheduleExactAlarms(context);
        result.put("exactAlarmAllowed", allowed);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            result.put("opened", false);
            result.put("reason", "not_required");
            return result;
        }
        if (context == null) {
            result.put("opened", false);
            result.put("reason", "no_context");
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
        } catch (Exception noExactAlarmPage) {
            try {
                Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                fallback.setData(Uri.parse(packageUri));
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
                result.put("opened", true);
                result.put("reason", "app_details");
                return result;
            } catch (Exception error) {
                result.put("opened", false);
                result.put("reason", "no_settings_activity");
                return result;
            }
        }
    }

    /**
     * 打开系统「显示在其他应用的上层」设置页。
     * 不同 OEM 的入口不同：优先用 {@code ACTION_MANAGE_OVERLAY_PERMISSION + package:}（直接定位到本应用），
     * 没有该页面时回退应用详情页；仍失败时返回结构化原因，由前端提示手动路径：
     * 系统设置 → 应用 → ClassUp →「显示在其他应用的上层 / 悬浮窗」。
     *
     * <p>没有使用 ActivityResult 回调：悬浮权限不是运行时权限，没有 onRequestPermissionsResult，
     * 用户返回 App 后由前端重新调用 {@code getStatus()} 判断即可。</p>
     */
    static JSObject openOverlaySettings(Context context) {
        JSObject result = new JSObject();
        boolean allowed = canDrawOverlays(context);
        result.put("overlayAllowed", allowed);
        if (allowed) {
            // 已经有权限：不需要跳转，前端可以直接开启开关。
            result.put("opened", false);
            result.put("reason", "already_allowed");
            return result;
        }
        if (!isSupported()) {
            result.put("opened", false);
            result.put("reason", "unsupported");
            return result;
        }
        String packageUri = "package:" + context.getPackageName();
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
            intent.setData(Uri.parse(packageUri));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            result.put("opened", true);
            return result;
        } catch (ActivityNotFoundException noOverlayPage) {
            try {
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
     * 打开系统「实时更新 / Live updates」授权页（Android 16+）。
     *
     * <p>Android 16 起，应用可以发布「推广型常驻通知」，由系统显示为状态栏/锁屏实时胶囊
     * （Pixel 的 Live Updates、部分厂商的流体云/超级岛/原子岛等可能使用该通道）。用户可在
     * 系统设置里关闭本应用的实时更新；{@link #canPostPromotedNotifications(Context)} 可查询当前
     * 是否允许。这里优先打开专门的 promotion 设置页，失败回退到应用通知设置页。</p>
     */
    static JSObject openLiveUpdateSettings(Context context) {
        JSObject result = new JSObject();
        result.put("opened", false);
        if (context == null || Build.VERSION.SDK_INT < 36) {
            result.put("reason", "unsupported");
            return result;
        }
        String packageName = context.getPackageName();
        try {
            Intent intent = new Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS");
            intent.putExtra("android.provider.extra.APP_PACKAGE", packageName);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            result.put("opened", true);
            return result;
        } catch (Exception noPromotionPage) {
            try {
                Intent fallback = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                fallback.putExtra(Settings.EXTRA_APP_PACKAGE, packageName);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
                result.put("opened", true);
                result.put("reason", "app_notification_settings");
                return result;
            } catch (Exception error) {
                result.put("opened", false);
                result.put("reason", "no_settings_activity");
                return result;
            }
        }
    }

    // ==================================================================
    // 系统广播自愈
    // ==================================================================

    /**
     * 开机 / 换时区 / 手动改时间 / 覆盖安装后的自愈接收器。
     *
     * <p><b>为什么必须要有：</b>AlarmManager 里的闹钟在重启、清后台、覆盖安装后会丢失，
     * 若不重建，用户开了灵动岛但一重启就再也不出现，只能打开 App 才恢复。
     * 这里收到系统广播后只做两件事：重排闹钟（{@link OverlayScheduler#scheduleNext}）
     * 与在开关打开时把服务拉起来（{@link OverlayService#startSafely}）。</p>
     *
     * <p><b>为什么是嵌套类：</b>本次交付的写入范围限定为三个 Java 文件，不再新增接收器文件；
     * 嵌套的 {@code public static class} 可以被系统通过 {@code .OverlayScheduler$SystemReceiver}
     * 正常反射实例化。manifest 声明见交付说明。</p>
     *
     * <p><b>安全边界：</b>manifest 中声明 {@code exported="false"}：只接收系统受保护广播，
     * 其他应用无法伪造触发起服务。整个 {@code onReceive} 包在 try/catch 中——
     * 悬浮功能是辅助能力，任何异常都不应该让系统广播处理崩溃；下一次闹钟/打开 App 会自愈。</p>
     */
    public static class SystemReceiver extends BroadcastReceiver {

        @Override
        public void onReceive(Context context, Intent intent) {
            if (context == null || intent == null) {
                return;
            }
            String action = intent.getAction();
            if (action == null) {
                return;
            }
            if (OverlayService.ACTION_STOP.equals(action)) {
                try {
                    prefs(context)
                        .edit()
                        .putBoolean(KEY_ISLAND_ENABLED, false)
                        .putBoolean(KEY_REMINDER_ENABLED, false)
                        .apply();
                    cancel(context);
                    OverlayService.cancelSystemLiveNotification(context);
                    OverlayService.requestStop(context);
                } catch (Exception ignored) {
                    // 忽略。
                }
                return;
            }
            if (
                !ACTION_ALARM.equals(action) &&
                !Intent.ACTION_BOOT_COMPLETED.equals(action) &&
                !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action) &&
                !Intent.ACTION_TIME_CHANGED.equals(action) &&
                !Intent.ACTION_TIMEZONE_CHANGED.equals(action) &&
                !Intent.ACTION_DATE_CHANGED.equals(action)
            ) {
                return;
            }
            try {
                if (!canRun(context)) {
                    // 开关关闭/权限被撤销：顺手清掉可能残留的闹钟与常驻通知，不做任何启动。
                    cancel(context);
                    OverlayService.cancelSystemLiveNotification(context);
                    OverlayService.requestStop(context);
                    return;
                }
                // 先重排下一次心跳，避免后续异常断链。
                scheduleNext(context);
                // 开机/覆盖安装：关闭「开机自启动」时只保留闹钟，不主动拉起服务。
                if (
                    (Intent.ACTION_BOOT_COMPLETED.equals(action) ||
                        Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) &&
                    !isAutoStartEnabled(context)
                ) {
                    return;
                }
                if (canRunOverlay(context)) {
                    // 持有 SYSTEM_ALERT_WINDOW：可合法在后台拉起前台服务渲染悬浮窗/提醒卡片。
                    boolean started = OverlayService.startSafely(context);
                    if (!started && canRunSystemIsland(context)) {
                        OverlayService.syncSystemLiveNotification(context);
                    }
                } else if (canRunSystemIsland(context)) {
                    // 仅系统实时胶囊：不依赖后台启动 FGS，直接通过 NotificationManager 刷新通知，
                    // 若前台服务当前已在运行则顺带同步刷新一次。
                    if (OverlayService.isRunning()) {
                        if (!OverlayService.startSafely(context)) {
                            OverlayService.syncSystemLiveNotification(context);
                        }
                    } else {
                        OverlayService.syncSystemLiveNotification(context);
                    }
                }
            } catch (Exception ignored) {
                // 吞掉异常：避免系统广播接收器崩溃；下一次触发或打开 App 会自愈。
            }
        }
    }

    // ==================================================================
    // 纯时间模型（无 Android 依赖，可在普通 JVM 上测试）
    // ==================================================================

    /**
     * 纯 Java 时间模型：把 payload + 当前时间 + 提前量换算成「现在该显示什么」。
     *
     * <p><b>为什么纯：</b>与 {@link WidgetRecompute} 同样的理由——不依赖 Android API，
     * 可以在普通 JVM 上用 javac/java 跑单元测试（见 {@code .research/hud}），
     * 不需要模拟器就能覆盖边界时刻、跨日 stale、空课、拖堂、提前量等用例。</p>
     *
     * <p><b>数据契约（payload）：</b>{@code {"date":"yyyy-MM-dd","courses":[{"name":"高等数学",
     * "room":"FF303","startMinutes":480,"endMinutes":585,"startTime":"08:00","endTime":"09:45"}]}}。
     * - {@code date} 必须是本地日期 ISO 格式；与「今天」不一致时进入 stale 模式，
     *   不展示过期课程，只提示「打开 App 更新」（需求明确要求）。
     * - {@code startMinutes}/{@code endMinutes} 为当天分钟数（0–1440），是唯一可信的时间来源；
     *   {@code startTime}/{@code endTime} 只是展示用的兜底文案，缺失时由分钟数格式化补齐。
     * - 非法项（负数、start&gt;end、end&gt;1440、缺字段）直接跳过，绝不因为一条坏数据整体失效。</p>
     *
     * <p><b>显示规则：</b>
     * <ul>
     *   <li>进行中课程（{@code start <= now < end}）优先显示；</li>
     *   <li>否则若下一节课在「课前 N 分钟」窗口内（{@code now >= start - N}）显示倒计时；</li>
     *   <li>两者都不满足 → 胶囊隐藏（{@code islandVisible=false}）；</li>
     *   <li>当天课程全部结束 → 隐藏；没有 payload → 隐藏；payload 跨日 → 显示「课表待更新」。</li>
     * </ul></p>
     */
    public static final class Timeline {

        static final String TEXT_STALE_TITLE = "课表待更新";
        static final String TEXT_STALE_TRAILING = "打开 App";
        static final String TEXT_STALE_META = "打开 App 同步今日课程";
        static final String TEXT_ROOM_FALLBACK = "教室待定";
        static final String TEXT_NAME_FALLBACK = "未命名课程";
        static final String TEXT_NOW_STARTING = "即将开始";

        private static final int MAX_MINUTES_OF_DAY = 24 * 60;

        private Timeline() {}

        /** 一节课（原生只需要起止分钟与三个展示字段）。 */
        public static final class Course {
            public final String name;
            public final String room;
            public final String startTime;
            public final String endTime;
            public final int startMinutes;
            public final int endMinutes;

            Course(
                String name,
                String room,
                String startTime,
                String endTime,
                int startMinutes,
                int endMinutes
            ) {
                this.name = name == null ? "" : name;
                this.room = room == null ? "" : room;
                this.startMinutes = startMinutes;
                this.endMinutes = endMinutes;
                this.startTime = startTime == null || startTime.isEmpty()
                    ? formatClock(startMinutes)
                    : startTime;
                this.endTime = endTime == null || endTime.isEmpty()
                    ? formatClock(endMinutes)
                    : endTime;
            }

            /** 例如 {@code 08:00–09:45}。 */
            String timeRange() {
                return startTime + "–" + endTime;
            }

            int durationMinutes() {
                return Math.max(0, endMinutes - startMinutes);
            }
        }

        /**
         * 一次渲染所需的全部文案与数值（已 clamp、已格式化）。
         * 服务层只做 {@code setText}，不再做任何判断，避免「逻辑散落在 UI 代码里」。
         */
        public static final class Snapshot {
            /** payload 存在且能解析出今天的课表（含空课日） */
            public final boolean hasData;
            /** payload 存在但日期不是今天（跨日未同步） */
            public final boolean stale;
            /** 今天确实没有课 */
            public final boolean empty;
            public final String payloadDate;
            public final Course ongoing;
            public final Course next;
            public final int leadMinutes;
            /** 胶囊是否应该显示 */
            public final boolean islandVisible;
            /** 胶囊主文案（课程名，或 stale 提示） */
            public final String islandTitle;
            /** 胶囊副文案（「剩 25 分」/「8 分后」） */
            public final String islandTrailing;
            /** 展开卡片：课程名 / 待更新标题 */
            public final String panelTitle;
            /** 展开卡片：时间 · 教室 */
            public final String panelMeta;
            /** 展开卡片：进度描述 */
            public final String panelStatus;
            /** 展开卡片：进度百分比 0–100（进行中课程按时间推进；课前倒计时按提前量推进） */
            public final int progress;
            /** 下一节课还有多少分钟开始（无下一节为 -1） */
            public final int minutesToNext;
            /** 进行中课程还剩多少分钟（无进行中为 -1） */
            public final int remainingMinutes;
            /**
             * 下一次「显示内容会变化」的时刻（epoch 毫秒）；0 表示当前不需要任何 tick。
             * 服务层据此设置分钟 tick，避免在无内容时空转。
             */
            public final long nextChangeAt;

            Snapshot(
                boolean hasData,
                boolean stale,
                boolean empty,
                String payloadDate,
                Course ongoing,
                Course next,
                int leadMinutes,
                boolean islandVisible,
                String islandTitle,
                String islandTrailing,
                String panelTitle,
                String panelMeta,
                String panelStatus,
                int progress,
                int minutesToNext,
                int remainingMinutes,
                long nextChangeAt
            ) {
                this.hasData = hasData;
                this.stale = stale;
                this.empty = empty;
                this.payloadDate = payloadDate == null ? "" : payloadDate;
                this.ongoing = ongoing;
                this.next = next;
                this.leadMinutes = leadMinutes;
                this.islandVisible = islandVisible;
                this.islandTitle = islandTitle == null ? "" : islandTitle;
                this.islandTrailing = islandTrailing == null ? "" : islandTrailing;
                this.panelTitle = panelTitle == null ? "" : panelTitle;
                this.panelMeta = panelMeta == null ? "" : panelMeta;
                this.panelStatus = panelStatus == null ? "" : panelStatus;
                this.progress = Math.max(0, Math.min(100, progress));
                this.minutesToNext = minutesToNext;
                this.remainingMinutes = remainingMinutes;
                this.nextChangeAt = Math.max(0L, nextChangeAt);
            }
        }

        private static final class Parsed {
            boolean valid;
            String isoDate = "";
            List<Course> courses = new ArrayList<>();
        }

        private static final Comparator<Course> COURSE_ORDER = new Comparator<Course>() {
            @Override
            public int compare(Course a, Course b) {
                if (a.startMinutes != b.startMinutes) {
                    return a.startMinutes < b.startMinutes ? -1 : 1;
                }
                return a.name.compareTo(b.name);
            }
        };

        /**
         * 计算当前应显示的内容。
         *
         * @param payloadJson  SharedPreferences 中的 payload；null/空/坏 JSON 一律按「无数据」处理
         * @param nowMillis    当前时间戳（毫秒）
         * @param tz           设备本地时区；null 时用默认时区
         * @param leadMinutes  课前提前量（分钟），负数按 0 处理
         */
        public static Snapshot resolve(
            String payloadJson,
            long nowMillis,
            TimeZone tz,
            int leadMinutes
        ) {
            TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
            int lead = Math.max(0, leadMinutes);
            Calendar cal = Calendar.getInstance(zone);
            cal.setTimeInMillis(nowMillis);
            Parsed parsed = parse(payloadJson);

            if (!parsed.valid) {
                // 从未同步过课表：什么都不显示，也不打扰用户。
                return new Snapshot(
                    false,
                    false,
                    false,
                    "",
                    null,
                    null,
                    lead,
                    false,
                    "",
                    "",
                    "",
                    "",
                    "",
                    0,
                    -1,
                    -1,
                    0L
                );
            }

            if (!parsed.isoDate.equals(formatIsoDate(cal))) {
                // 跨日：payload 里是昨天（或更早）的课，绝不能继续显示；只提示更新。
                long rollover = nextRolloverAt(zone, nowMillis);
                return new Snapshot(
                    true,
                    true,
                    false,
                    parsed.isoDate,
                    null,
                    null,
                    lead,
                    true,
                    TEXT_STALE_TITLE,
                    TEXT_STALE_TRAILING,
                    TEXT_STALE_TITLE,
                    TEXT_STALE_META,
                    "",
                    0,
                    -1,
                    -1,
                    rollover
                );
            }

            double nowMinutes = minutesOfDay(cal);
            Course ongoing = null;
            Course next = null;
            for (Course course : parsed.courses) {
                if (nowMinutes >= course.startMinutes && nowMinutes < course.endMinutes) {
                    if (ongoing == null) {
                        ongoing = course;
                    }
                    continue;
                }
                if (nowMinutes < course.startMinutes && next == null) {
                    next = course;
                }
            }

            if (ongoing == null && next == null) {
                // 今天没课，或课已全部结束：隐藏胶囊（不加常驻提示，避免干扰）。
                return new Snapshot(
                    true,
                    false,
                    parsed.courses.isEmpty(),
                    parsed.isoDate,
                    null,
                    null,
                    lead,
                    false,
                    "",
                    "",
                    "",
                    "",
                    "",
                    0,
                    -1,
                    -1,
                    0L
                );
            }

            String name = displayName(ongoing != null ? ongoing : next);
            String room = displayRoom(ongoing != null ? ongoing : next);

            if (ongoing != null) {
                int duration = Math.max(0, ongoing.durationMinutes());
                // 已上分钟向下取整（「已上 12 分钟」不能虚报），剩余分钟向上取整
                // （只剩 20 秒时说「剩 1 分」比「剩 0 分」更符合直觉）。
                int elapsed = Math.max(0, (int) Math.floor(nowMinutes - ongoing.startMinutes));
                if (duration > 0 && elapsed > duration) {
                    elapsed = duration;
                }
                int remaining = Math.max(0, (int) Math.ceil(ongoing.endMinutes - nowMinutes));
                int progress = 0;
                if (duration > 0) {
                    progress = (int) Math.round((elapsed * 100.0) / duration);
                }
                String meta = ongoing.timeRange() + " · " + room;
                String status = "已上 " + elapsed + " 分钟 · 还剩 " + remaining + " 分钟";
                return new Snapshot(
                    true,
                    false,
                    false,
                    parsed.isoDate,
                    ongoing,
                    next,
                    lead,
                    true,
                    name,
                    "剩 " + remaining + " 分",
                    name,
                    meta,
                    status,
                    progress,
                    next == null
                        ? -1
                        : Math.max(0, (int) Math.ceil(next.startMinutes - nowMinutes)),
                    remaining,
                    nextMinuteBoundary(nowMillis, upcomingBoundaryAt(cal, zone, next))
                );
            }

            int minutesToNext = Math.max(0, (int) Math.ceil(next.startMinutes - nowMinutes));
            long nextStartEpoch = localTimeAt(cal, zone, next.startMinutes);
            long leadStartEpoch = nextStartEpoch - lead * 60_000L;
            boolean inLeadWindow = nowMillis >= leadStartEpoch;
            if (!inLeadWindow) {
                // 还没进入课前窗口：胶囊隐藏，但在窗口开启的那一刻（+BOUNDARY_SLACK_MS）需要被唤醒。
                long showAt = leadStartEpoch + BOUNDARY_SLACK_MS;
                if (showAt <= nowMillis) {
                    showAt = nowMillis + RETRY_GUARD_MS;
                }
                return new Snapshot(
                    true,
                    false,
                    false,
                    parsed.isoDate,
                    null,
                    next,
                    lead,
                    false,
                    "",
                    "",
                    "",
                    "",
                    "",
                    0,
                    minutesToNext,
                    -1,
                    showAt
                );
            }

            String meta = next.timeRange() + " · " + room;
            int progress = 0;
            if (lead > 0) {
                // 课前倒计时进度：从「进入窗口」到「上课」线性填充，避免空进度条看起来像坏了。
                int passed = lead - Math.min(lead, minutesToNext);
                progress = (int) Math.round((passed * 100.0) / lead);
            }
            String trailing = minutesToNext <= 0 ? TEXT_NOW_STARTING : minutesToNext + " 分后";
            String status = minutesToNext <= 0
                ? TEXT_NOW_STARTING + " · " + meta
                : "还有 " + minutesToNext + " 分钟开始 · " + meta;
            return new Snapshot(
                true,
                false,
                false,
                parsed.isoDate,
                null,
                next,
                lead,
                true,
                name,
                trailing,
                name,
                meta,
                status,
                progress,
                minutesToNext,
                -1,
                nextMinuteBoundary(nowMillis, localTimeAt(cal, zone, next.startMinutes))
            );
        }

        /**
         * 计算下一次需要唤醒服务的时刻（epoch 毫秒），始终严格大于 {@code nowMillis}。
         *
         * <p>候选集合：下一节课的「课前 N 分钟」开始点、每节课的开始/结束边界（+2 秒）、
         * 次日 00:01 跨日、6 小时兜底，取最早。为什么课前点也要单独排：
         * 那时胶囊要「从无到有」出现，而服务可能已经因为无事可做而退出（省电），
         * 必须由闹钟把它拉起来。</p>
         *
         * @param islandEnabled   灵动岛开关（决定是否需要「课前 N 分钟出现」这个触发点）
         * @param reminderEnabled 悬浮提醒开关（决定是否需要「课前 N 分钟弹卡片」这个触发点）
         */
        public static long nextTriggerAt(
            String payloadJson,
            long nowMillis,
            TimeZone tz,
            int leadMinutes,
            boolean islandEnabled,
            boolean reminderEnabled
        ) {
            TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
            int lead = Math.max(0, leadMinutes);
            Calendar cal = Calendar.getInstance(zone);
            cal.setTimeInMillis(nowMillis);

            long best = Math.min(nowMillis + FALLBACK_INTERVAL_MS, nextRolloverAt(zone, nowMillis));

            Parsed parsed = parse(payloadJson);
            if (parsed.valid && parsed.isoDate.equals(formatIsoDate(cal))) {
                for (Course course : parsed.courses) {
                    long startAt = localTimeAt(cal, zone, course.startMinutes);
                    long endAt = localTimeAt(cal, zone, course.endMinutes);
                    best = minFuture(best, startAt + BOUNDARY_SLACK_MS, nowMillis);
                    best = minFuture(best, endAt + BOUNDARY_SLACK_MS, nowMillis);
                    // 课前 N 分钟：胶囊出现 + 原生课前提醒，加 BOUNDARY_SLACK_MS 避免早醒 1ms 被 Doze 节流。
                    if (islandEnabled || reminderEnabled) {
                        best = minFuture(
                            best,
                            startAt - lead * 60_000L + BOUNDARY_SLACK_MS,
                            nowMillis
                        );
                    }
                }
            }

            if (best <= nowMillis) {
                best = nowMillis + RETRY_GUARD_MS;
            }
            return best;
        }

        /** 把触发时间格式化为「今天 10:15 / 明天 00:01 / 12-20 10:15 / 无」，用于前端状态展示。 */
        public static String formatTriggerLabel(long epochMillis, long nowMillis, TimeZone tz) {
            if (epochMillis <= 0L) {
                return "无";
            }
            TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
            Calendar target = Calendar.getInstance(zone);
            target.setTimeInMillis(epochMillis);
            Calendar now = Calendar.getInstance(zone);
            now.setTimeInMillis(nowMillis);
            String clock =
                two(target.get(Calendar.HOUR_OF_DAY)) + ":" + two(target.get(Calendar.MINUTE));
            long dayDiff = epochDay(target) - epochDay(now);
            if (dayDiff == 0L) {
                return "今天 " + clock;
            }
            if (dayDiff == 1L) {
                return "明天 " + clock;
            }
            return two(target.get(Calendar.MONTH) + 1) +
                "-" +
                two(target.get(Calendar.DAY_OF_MONTH)) +
                " " +
                clock;
        }

        /**
         * 原生课前提醒的去重 key：同一天同一节课只提醒一次。
         * 用「日期|开始分钟|课程名」而不是下标，课表顺序变化时不会重复提醒。
         */
        public static String reminderKey(Snapshot snapshot) {
            if (snapshot == null || snapshot.next == null) {
                return "";
            }
            return snapshot.payloadDate +
                "|" +
                snapshot.next.startMinutes +
                "|" +
                snapshot.next.name;
        }

        // ----------------------------------------------------------------
        // 解析与工具
        // ----------------------------------------------------------------

        private static Parsed parse(String payloadJson) {
            Parsed parsed = new Parsed();
            JSONObject data;
            try {
                String text = payloadJson == null ? "" : payloadJson.trim();
                if (text.isEmpty()) {
                    return parsed;
                }
                data = new JSONObject(text);
            } catch (Exception ignored) {
                return parsed;
            }
            String isoDate = data.optString("date", "");
            if (!isIsoDate(isoDate)) {
                return parsed;
            }
            Object rawCourses = data.opt("courses");
            JSONArray array = rawCourses instanceof JSONArray ? (JSONArray) rawCourses : new JSONArray();
            List<Course> courses = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                int start = optMinutes(item, "startMinutes");
                int end = optMinutes(item, "endMinutes");
                if (start < 0 || end < 0 || start > end || end > MAX_MINUTES_OF_DAY) {
                    continue;
                }
                courses.add(
                    new Course(
                        item.optString("name", ""),
                        item.optString("room", ""),
                        item.optString("startTime", ""),
                        item.optString("endTime", ""),
                        start,
                        end
                    )
                );
            }
            Collections.sort(courses, COURSE_ORDER);
            parsed.valid = true;
            parsed.isoDate = isoDate;
            parsed.courses = courses;
            return parsed;
        }

        /** 只接受 JSON 数字，避免字符串被 optInt 静默转成 0 后误判成合法课程。 */
        private static int optMinutes(JSONObject item, String key) {
            Object value = item.opt(key);
            if (!(value instanceof Number)) {
                return -1;
            }
            double numeric = ((Number) value).doubleValue();
            if (Double.isNaN(numeric) || Double.isInfinite(numeric)) {
                return -1;
            }
            return (int) Math.round(numeric);
        }

        private static String displayName(Course course) {
            if (course == null || course.name.trim().isEmpty()) {
                return TEXT_NAME_FALLBACK;
            }
            return course.name;
        }

        private static String displayRoom(Course course) {
            if (course == null || course.room.trim().isEmpty()) {
                return TEXT_ROOM_FALLBACK;
            }
            return course.room;
        }

        /**
         * 下一次「分钟级」刷新时刻：对齐到下一分钟的 :01，让「剩 N 分钟」在整分时更新，
         * 而不是每 60 秒漂移一次。加 1 秒是为了避开闹钟/Handler 早到几毫秒导致同一分钟重复 tick。
         */
        public static long nextMinuteBoundary(long nowMillis) {
            long nextMinute = (nowMillis / 60_000L + 1L) * 60_000L;
            return nextMinute + 1_000L;
        }

        /** 同时受分钟 tick 与「下一节课开始」两个约束：取两者更早的那个。 */
        private static long nextMinuteBoundary(long nowMillis, long boundaryAt) {
            long minuteTick = nextMinuteBoundary(nowMillis);
            if (boundaryAt <= nowMillis) {
                return minuteTick;
            }
            return Math.min(minuteTick, boundaryAt + BOUNDARY_SLACK_MS);
        }

        private static long upcomingBoundaryAt(Calendar base, TimeZone zone, Course course) {
            if (course == null) {
                return 0L;
            }
            return localTimeAt(base, zone, course.startMinutes);
        }

        private static long minFuture(long best, long candidate, long nowMillis) {
            if (candidate > nowMillis && candidate < best) {
                return candidate;
            }
            return best;
        }

        /** 下一次本地 00:01（严格晚于 now）：跨日时让 stale 提示与当天课表切换。 */
        static long nextRolloverAt(TimeZone zone, long nowMillis) {
            Calendar rollover = Calendar.getInstance(zone);
            rollover.setTimeInMillis(nowMillis);
            rollover.set(Calendar.HOUR_OF_DAY, 0);
            rollover.set(Calendar.MINUTE, 1);
            rollover.set(Calendar.SECOND, 0);
            rollover.set(Calendar.MILLISECOND, 0);
            if (rollover.getTimeInMillis() <= nowMillis) {
                rollover.add(Calendar.DAY_OF_YEAR, 1);
            }
            return rollover.getTimeInMillis();
        }

        /**
         * 把「当天分钟数」映射为当前本地日期的 epoch 毫秒。
         * 用 Calendar 逐字段设置而不是「当天 0 点 + 分钟数」，夏令时切换日也能得到正确的本地墙钟时间。
         */
        static long localTimeAt(Calendar base, TimeZone zone, int minutesOfDay) {
            Calendar target = Calendar.getInstance(zone);
            target.setTimeInMillis(base.getTimeInMillis());
            target.set(Calendar.HOUR_OF_DAY, minutesOfDay / 60);
            target.set(Calendar.MINUTE, minutesOfDay % 60);
            target.set(Calendar.SECOND, 0);
            target.set(Calendar.MILLISECOND, 0);
            return target.getTimeInMillis();
        }

        /** 当前本地时间距当天 00:00 的分钟数（含秒/毫秒小数，用于进度与倒计时计算）。 */
        static double minutesOfDay(Calendar cal) {
            return (
                cal.get(Calendar.HOUR_OF_DAY) * 60.0 +
                cal.get(Calendar.MINUTE) +
                cal.get(Calendar.SECOND) / 60.0 +
                cal.get(Calendar.MILLISECOND) / 60000.0
            );
        }

        /** 公历日期对应的 epoch day（不依赖 java.time，避免 Android API 级别差异）。 */
        static long epochDay(Calendar cal) {
            int year = cal.get(Calendar.YEAR);
            int month = cal.get(Calendar.MONTH) + 1;
            int day = cal.get(Calendar.DAY_OF_MONTH);
            int y = month <= 2 ? year - 1 : year;
            long era = (y >= 0 ? y : y - 399) / 400;
            long yoe = y - era * 400;
            long doy = (153L * (month + (month > 2 ? -3 : 9)) + 2) / 5 + day - 1;
            long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
            return era * 146097 + doe - 719468;
        }

        static String formatIsoDate(Calendar cal) {
            return (
                four(cal.get(Calendar.YEAR)) +
                "-" +
                two(cal.get(Calendar.MONTH) + 1) +
                "-" +
                two(cal.get(Calendar.DAY_OF_MONTH))
            );
        }

        static String formatClock(int minutes) {
            int normalized = ((minutes % 1440) + 1440) % 1440;
            return two(normalized / 60) + ":" + two(normalized % 60);
        }

        private static String two(int value) {
            return value < 10 ? "0" + value : String.valueOf(value);
        }

        private static String four(int value) {
            String text = String.valueOf(value);
            while (text.length() < 4) {
                text = "0" + text;
            }
            return text;
        }

        static boolean isIsoDate(String value) {
            if (value == null || value.length() != 10) {
                return false;
            }
            if (value.charAt(4) != '-' || value.charAt(7) != '-') {
                return false;
            }
            for (int i = 0; i < 10; i++) {
                if (i == 4 || i == 7) {
                    continue;
                }
                if (!Character.isDigit(value.charAt(i))) {
                    return false;
                }
            }
            int month = Integer.parseInt(value.substring(5, 7));
            int day = Integer.parseInt(value.substring(8, 10));
            return month >= 1 && month <= 12 && day >= 1 && day <= 31;
        }
    }
}
