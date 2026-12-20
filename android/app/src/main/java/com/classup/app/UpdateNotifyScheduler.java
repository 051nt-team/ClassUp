package com.classup.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import com.getcapacitor.JSObject;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

/**
 * 「新版本摘要推送」的原生后台调度与检查核心：定时访问 GitHub Releases，发现严格更新的版本时
 * 发一条带更新摘要的系统通知，点通知打开 App。全程不依赖后端，也不向任何服务器上传数据。
 *
 * <p><b>为什么用 AlarmManager 而不是 WorkManager：</b>本项目的硬约束是不新增 Gradle 依赖
 * （WorkManager 会带来一个额外库和它的初始化开销）。这里只需要「每隔 N 小时唤醒一次然后发一个
 * HTTP GET」，{@link AlarmManager} + {@link UpdateNotifyReceiver} 约 40 行就能做到，且行为可预测、
 * 易审计。代价是没有 WorkManager 的网络约束与指数退避；这两点用「失败只记录 lastError、
 * 下一次照常排程」做了简化处理（见 {@link #runCheck(Context)}）。</p>
 *
 * <p><b>为什么只用 {@link AlarmManager#setAndAllowWhileIdle}（非精确）：</b>精确闹钟在 Android 12+
 * 需要 {@code SCHEDULE_EXACT_ALARM} 特殊权限（本项目已为小组件申请，但那是给课程边界用的），
 * 「检查更新」对时间精度毫无要求，延迟几分钟甚至几小时都无所谓。非精确闹钟允许系统合并且
 * 不需要任何权限，是这里唯一合理的选择。绝不使用 {@code setExact*}。</p>
 *
 * <p><b>为什么用 HttpURLConnection + org.json：</b>不引入 OkHttp/Retrofit/Gson，请求只有一次
 * GET 加一次 JSON 解析，平台 API 完全够用；代价是手写读流与字段容错（见 {@link #readBody}、
 * {@link #parseRelease}），代码量比 OkHttp 多一点，但依赖数为 0，便于审计和长期维护。</p>
 *
 * <p><b>网络与隐私边界：</b>只访问 {@link #API_URL} 与限流兜底 {@link #ATOM_URL} 两个固定地址
 * （不接受任何外部传入的 URL），只带一个 {User-Agent} 头（其中只含版本号），不发送任何账号、
 * 设备或课表数据，不保存响应正文。日志只记录阶段与异常类名（例如 {@code "check failed:
 * UnknownHostException"}），绝不打印响应内容或 URL 之外的信息。</p>
 *
 * <p><b>线程模型：</b>{@link #runCheck(Context)} 会阻塞到网络请求结束，只能在工作线程调用
 * （{@link UpdateNotifyReceiver} 用 {@code goAsync()} + 后台线程，插件 {@code checkNow()} 也新建
 * 线程）。其余方法（读写 SharedPreferences、设置/取消闹钟、读取通知权限、构建状态）都是轻量的
 * 平台调用，线程安全，可在 Capacitor 桥接线程直接执行。</p>
 *
 * <p><b>状态存放：</b>独立的 {@code classup_update_notify} SharedPreferences，避免与课表、小组件
 * 数据混在一起被清空；字段见下方 {@code KEY_*} 常量。用 {@code apply()} 是因为内存立即可见、
 * 磁盘异步落盘，且这些状态丢了也只是「多检查一次/少检查一次」，不影响正确性。</p>
 *
 * <p><b>已知限制：</b>Doze/省电策略下系统可能把非精确闹钟推迟到数小时之后（这是省电的代价）；
 * 设备无网络或 GitHub 域名不可达时检查会失败，只记录 lastError，等下一次检查再试；App 被用户
 * 「强行停止」后所有闹钟会被系统清除，直到用户再次打开 App（{@code configure}/{@code getStatus}
 * 会重新排程）。这些限制在交付说明中列出，不通过额外权限/前台服务去对抗系统策略。</p>
 */
final class UpdateNotifyScheduler {

    private static final String TAG = "UpdateNotify";

    /** 自定义检查 action：由显式 PendingIntent 触发，包内语义，不需要 Manifest intent-filter。 */
    static final String ACTION_CHECK = "com.classup.app.action.UPDATE_CHECK";
    /** 点击更新通知启动/唤回 MainActivity 时携带的标记。 */
    static final String EXTRA_OPEN_UPDATE = "classup_open_update";

    private static final AtomicBoolean CHECK_IN_FLIGHT = new AtomicBoolean(false);

    static final String PREFS_NAME = "classup_update_notify";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_CURRENT_VERSION = "currentVersion";
    static final String KEY_INTERVAL_HOURS = "intervalHours";
    static final String KEY_NEXT_CHECK_AT = "nextCheckAt";
    static final String KEY_LAST_CHECK_AT = "lastCheckAt";
    static final String KEY_LAST_ERROR = "lastError";
    static final String KEY_LAST_NOTIFIED_VERSION = "lastNotifiedVersion";
    static final String KEY_LAST_RESULT_VERSION = "lastResultVersion";
    /** 「忽略此版本」：该版本不再发后台通知，出现更新版本后仍会通知 */
    static final String KEY_IGNORED_VERSION = "ignoredVersion";
    /** GitHub 403/429 限流后的退避截止时间（epoch 毫秒） */
    static final String KEY_BACKOFF_UNTIL = "backoffUntil";

    /**
     * 默认 12 小时；允许 6/12/24 三档（与 {@code src/update-notify.ts} 的
     * {@code UPDATE_NOTIFY_INTERVALS} 一致），小于 6 小时按 6 处理：既是省电下限，
     * 也避免高频请求 GitHub 未授权接口（60 次/小时）而触发限流。
     */
    static final int DEFAULT_INTERVAL_HOURS = 12;

    /**
     * 两次真实联网检查的最小间隔（含手动 checkNow / 后台补检）。
     * 5 分钟最多 12 次；结合后台 6/12/24 小时间隔与 403/429 退避，远低于 GitHub
     * 未认证接口 60 次/小时/IP 的限制，避免校园网多设备共用出口时被整体限流。
     */
    static final long MIN_CHECK_GAP_MS = 5 * 60 * 1000L;
    /** 被 403/429 限流且无 Retry-After / X-RateLimit-Reset 时的默认退避 */
    private static final long RATE_LIMIT_DEFAULT_BACKOFF_MS = 60 * 60 * 1000L;
    /** 退避上限 6 小时，避免异常响应头造成长期不检查 */
    private static final long RATE_LIMIT_MAX_BACKOFF_MS = 6 * 60 * 60 * 1000L;

	/** GitHub 官方接口；固定常量，插件不接收外部 URL，避免被复用时变成任意请求器。 */
	static final String API_URL = "https://api.github.com/repos/051nt-team/ClassUp/releases/latest";
	/**
	 * GitHub Releases Atom 订阅：不消耗 API 配额，作为 API 被 403/429 限流时的只读兜底。
	 * 只用于获取最新版本号/标题/摘要/发布页，不含 APK 资产直链（前端模态会提示前往 Release）。
	 */
	static final String ATOM_URL = "https://github.com/051nt-team/ClassUp/releases.atom";
	private static final String RELEASES_PAGE_URL = "https://github.com/051nt-team/ClassUp/releases";

    /** 手动 checkNow 连接/读取超时；广播 Receiver 模式使用更短的硬预算避免触发 10s Broadcast ANR。 */
    private static final int TIMEOUT_MS = 10_000;
    private static final int BROADCAST_CONNECT_TIMEOUT_MS = 3_500;
    private static final int BROADCAST_READ_TIMEOUT_MS = 3_500;
    static final long BROADCAST_DEADLINE_MS = 7_500L;

    /** 响应体上限：正常 Release JSON 只有几十 KB；超过即视为异常，防止异常响应占用内存。 */
    private static final int MAX_BODY_BYTES = 256 * 1024;

    /** 通知摘要长度上限（字符，按 Unicode 码点计）。 */
    private static final int SUMMARY_MAX_CHARS = 140;

    /** 错过/丢失闹钟后的补检延迟：不立刻联网（可能刚开机、刚换时区），2 分钟后补一次。 */
    private static final long CATCH_UP_DELAY_MS = 2 * 60 * 1000L;

    /** 排程保护：任何情况下不要把触发时间设到「现在或过去」，否则会形成紧密重排循环。 */
    private static final long MIN_TRIGGER_GUARD_MS = 30 * 1000L;

	/**
	 * 更新摘要渠道（1.5.0 起 v2）：渠道本身不振动，由全局「通知震动」通过原生 Vibrator 控制；
	 * 使用新 id 是为了绕过旧渠道已固化的振动设置，保证关闭全局震动后更新通知也不再震动。
	 */
	static final String CHANNEL_ID = "classup-updates-v2";
    private static final int NOTIFICATION_ID = 0x554E4F54; // "UNOT"

    /** 固定 requestCode：同一个 PendingIntent（FLAG_UPDATE_CURRENT）重设即替换旧闹钟，不会叠加。 */
    private static final int REQUEST_CODE_ALARM = 0x554E414C; // "UNAL"
    private static final int REQUEST_CODE_LAUNCH = 0x554E4C4E; // "UNLN"

    private static final Pattern VERSION_NUMBER = Pattern.compile(
        "(?i)(?:^|[^a-z0-9])v?(\\d+(?:\\.\\d+)+)(?:-([0-9a-z.-]+))?"
    );
    private static final Pattern VERSION_FALLBACK = Pattern.compile("\\d+(?:\\.\\d+)*");
    private static final Pattern MD_CODE_FENCE = Pattern.compile("```[a-zA-Z0-9+#._-]*");
    private static final Pattern MD_IMAGE = Pattern.compile("!\\[[^\\]]*\\]\\([^)]*\\)");
    private static final Pattern MD_LINK = Pattern.compile("\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern MD_HTML_TAG = Pattern.compile("<[^>]{1,200}>");
    private static final Pattern MD_HR = Pattern.compile("(?m)^\\s*(?:-{3,}|\\*{3,}|_{3,}|={3,})\\s*$");
    private static final Pattern MD_LINE_MARKER = Pattern.compile(
        "(?m)^\\s{0,3}(?:#{1,6}\\s*|>\\s*|[-*+]\\s+|\\d{1,2}[.)]\\s+)"
    );
    private static final Pattern MD_UNDERSCORE = Pattern.compile("_([^_\\n]{1,80})_");
    private static final Pattern MD_SYMBOLS = Pattern.compile("[*`#~]+");
	private static final Pattern WHITESPACE = Pattern.compile("[\\s\\u00a0]+");
	private static final Pattern ATOM_ENTRY = Pattern.compile("(?is)<entry\\b[^>]*>(.*?)</entry>");
	private static final Pattern ATOM_TITLE = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
	private static final Pattern ATOM_LINK = Pattern.compile(
		"(?is)<link[^>]*rel=[\"']alternate[\"'][^>]*href=[\"']([^\"']+)[\"']"
	);
	private static final Pattern ATOM_CONTENT = Pattern.compile(
		"(?is)<content\\b[^>]*>(.*?)</content>"
	);
	private static final Pattern XML_ENTITY = Pattern.compile("&(#x[0-9a-fA-F]+|#\\d+|lt|gt|quot|apos|amp);");

    private UpdateNotifyScheduler() {}

    // ---------------------------------------------------------------------
    // 存储与开关
    // ---------------------------------------------------------------------

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 后台检查总开关：默认开启（用户装了 App 就是想要更新提醒），可随时关闭。 */
    static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, true);
    }

    /** 把任意小时数归一到 6/12/24 三档：<=0 视为无效输入，退回默认 12。 */
    static int normalizeIntervalHours(int hours) {
        if (hours <= 0) {
            return DEFAULT_INTERVAL_HOURS;
        }
        if (hours < 9) {
            return 6;
        }
        if (hours < 18) {
            return 12;
        }
        return 24;
    }

    static int intervalHours(Context context) {
        return normalizeIntervalHours(prefs(context).getInt(KEY_INTERVAL_HOURS, DEFAULT_INTERVAL_HOURS));
    }

    private static long intervalMillis(Context context) {
        return intervalHours(context) * 60L * 60L * 1000L;
    }

    /**
     * 当前 App 版本：读取 PackageInfo.versionName 与配置版本，若安装包版本严格更新（APK 覆盖升级后
     * 尚未打开 App）则优先使用 PackageInfo.versionName，避免旧偏好把已装版本误报为新版本。
     */
    static String currentVersion(Context context) {
        String saved = prefs(context).getString(KEY_CURRENT_VERSION, "");
        String savedTrim = saved == null ? "" : saved.trim();
        String pkgVersion = "";
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo info = manager.getPackageInfo(context.getPackageName(), 0);
            if (info != null && info.versionName != null) {
                pkgVersion = info.versionName.trim();
            }
        } catch (Exception ignored) {
            pkgVersion = "";
        }
        if (!pkgVersion.isEmpty() && (savedTrim.isEmpty() || compareVersions(pkgVersion, savedTrim) > 0)) {
            return pkgVersion;
        }
        return !savedTrim.isEmpty() ? savedTrim : pkgVersion;
    }

    /** 覆盖安装后清理可能滞后的版本号偏好，下次读取立即使用新 APK 的 versionName。 */
    static void onPackageReplaced(Context context) {
        if (context == null) {
            return;
        }
        prefs(context).edit().remove(KEY_CURRENT_VERSION).apply();
    }

    // ---------------------------------------------------------------------
    // 排程
    // ---------------------------------------------------------------------

    /**
     * 保存前端传入的配置并立即重排，返回最新状态。
     *
     * <p>为什么不是每次都把下一次检查重置为「现在 + 周期」：如果用户每天打开 App 好几次，
     * 每次 configure 都重置，后台检查就永远不会真正触发。这里只在「从关闭切到开启」或
     * 「周期档位变化」时重置，其余情况只重新设置同一个时间点（顺带修复重启/清进程后丢失的闹钟）。</p>
     */
    static JSObject configure(
        Context context,
        String currentVersion,
        Boolean enabled,
        Integer intervalHours,
        String ignoredVersion
    ) {
        boolean wasEnabled = isEnabled(context);
        int previousInterval = intervalHours(context);

        SharedPreferences.Editor editor = prefs(context).edit();
        if (currentVersion != null && !currentVersion.trim().isEmpty()) {
            editor.putString(KEY_CURRENT_VERSION, currentVersion.trim());
        }
        if (enabled != null) {
            editor.putBoolean(KEY_ENABLED, enabled.booleanValue());
        }
        if (intervalHours != null) {
            editor.putInt(KEY_INTERVAL_HOURS, normalizeIntervalHours(intervalHours.intValue()));
        }
        if (ignoredVersion != null) {
            editor.putString(KEY_IGNORED_VERSION, ignoredVersion.trim());
        }
        editor.apply();

        boolean switchedOn = isEnabled(context) && !wasEnabled;
        boolean intervalChanged = intervalHours(context) != previousInterval;
        applySchedule(context, switchedOn || intervalChanged);
        return buildStatus(context);
    }

    /** 开关切换：关闭时取消闹钟，开启时立即排下一次（视为一次显式的「我要开始检查」）。 */
    static JSObject setEnabled(Context context, boolean enabled) {
        boolean wasEnabled = isEnabled(context);
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
        applySchedule(context, enabled && !wasEnabled);
        return buildStatus(context);
    }

    /**
     * 轻量自愈：读取状态、开机、覆盖安装、改时间后调用。
     * - 关闭状态：清理残留闹钟与 nextCheckAt；
     * - 已有未来排程：只把同一个时间点重新交给 AlarmManager（修复重启/清进程后丢失的闹钟）；
     * - 排程已过期（设备关机、被强停）：2 分钟后补检一次，而不是再等一整个周期；
     * - 从未排程：从现在起算一个周期。
     */
    static void reconcile(Context context) {
        if (context == null) {
            return;
        }
        applySchedule(context, false);
    }

    private static void applySchedule(Context context, boolean reset) {
        if (!isEnabled(context)) {
            cancel(context);
            return;
        }
        if (reset) {
            scheduleNext(context);
            return;
        }
        long now = System.currentTimeMillis();
        long nextAt = prefs(context).getLong(KEY_NEXT_CHECK_AT, 0L);
        long triggerAt;
        if (nextAt > now) {
            triggerAt = nextAt;
        } else if (nextAt > 0L) {
            triggerAt = now + CATCH_UP_DELAY_MS;
        } else {
            triggerAt = now + intervalMillis(context);
        }
        // 限流退避期内不安排更早的检查（手动/后台都等退避结束）；时钟回拨时夹回上限
        long backoffUntil = sanitizeBackoffUntil(context, now);
        if (backoffUntil > triggerAt) {
            triggerAt = backoffUntil;
        }
        armAlarm(context, triggerAt);
    }

    /** 从现在起算一个完整周期（检查完成后调用，保证每条链路都排下一次）。 */
    static void scheduleNext(Context context) {
        if (context == null) {
            return;
        }
        if (!isEnabled(context)) {
            cancel(context);
            return;
        }
        long now = System.currentTimeMillis();
        long target = now + intervalMillis(context);
        long backoffUntil = sanitizeBackoffUntil(context, now);
        if (backoffUntil > target) {
            target = backoffUntil;
        }
        armAlarm(context, target);
    }

    private static long sanitizeBackoffUntil(Context context, long now) {
        SharedPreferences prefs = prefs(context);
        long backoffUntil = prefs.getLong(KEY_BACKOFF_UNTIL, 0L);
        if (backoffUntil <= 0L) {
            return 0L;
        }
        if (backoffUntil <= now) {
            prefs.edit().putLong(KEY_BACKOFF_UNTIL, 0L).apply();
            return 0L;
        }
        long maxAllowed = now + RATE_LIMIT_MAX_BACKOFF_MS;
        if (backoffUntil > maxAllowed) {
            prefs.edit().putLong(KEY_BACKOFF_UNTIL, maxAllowed).apply();
            return maxAllowed;
        }
        return backoffUntil;
    }

    /** 取消待触发的检查闹钟（用户关闭开关），并把 nextCheckAt 清零，让状态显示「无」。 */
    static void cancel(Context context) {
        if (context == null) {
            return;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager != null) {
            try {
                alarmManager.cancel(buildCheckPendingIntent(context));
            } catch (Exception ignored) {
                // 取消失败不影响逻辑：PendingIntent 是同一个，下次设置会覆盖。
            }
        }
        recordNextCheckAt(context, 0L);
    }

    private static void armAlarm(Context context, long triggerAt) {
        long target = Math.max(triggerAt, System.currentTimeMillis() + MIN_TRIGGER_GUARD_MS);
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            recordNextCheckAt(context, 0L);
            return;
        }
        try {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                target,
                buildCheckPendingIntent(context)
            );
            recordNextCheckAt(context, target);
        } catch (SecurityException denied) {
            // 理论上非精确闹钟不需要特殊权限；个别 OEM 限制更严，降级为普通闹钟再试一次。
            try {
                alarmManager.set(AlarmManager.RTC_WAKEUP, target, buildCheckPendingIntent(context));
                recordNextCheckAt(context, target);
            } catch (Exception fallbackError) {
                Log.w(TAG, "arm failed: " + fallbackError.getClass().getSimpleName());
                recordNextCheckAt(context, 0L);
            }
        } catch (Exception error) {
            Log.w(TAG, "arm failed: " + error.getClass().getSimpleName());
            recordNextCheckAt(context, 0L);
        }
    }

    private static void recordNextCheckAt(Context context, long triggerAt) {
        prefs(context).edit().putLong(KEY_NEXT_CHECK_AT, Math.max(0L, triggerAt)).apply();
    }

    /**
     * 闹钟 PendingIntent：显式组件 + 包内自定义 action，FLAG_IMMUTABLE 满足 Android 12+ 对
     * PendingIntent 可变性的强制要求（可变 PendingIntent 会被系统直接拒绝）。
     */
    private static PendingIntent buildCheckPendingIntent(Context context) {
        Intent intent = new Intent(context, UpdateNotifyReceiver.class);
        intent.setAction(ACTION_CHECK);
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_ALARM,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    /**
     * 通知点击后的启动 PendingIntent：显式指向 MainActivity（launchMode=singleTask，会把已有实例
     * 带到前台而不是新建栈），因此不需要任何深链或额外 Intent 数据。
     */
    private static PendingIntent buildLaunchPendingIntent(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.setAction(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.putExtra(EXTRA_OPEN_UPDATE, true);
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
        );
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE_LAUNCH,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    // ---------------------------------------------------------------------
    // 检查（网络，必须在工作线程调用）
    // ---------------------------------------------------------------------

    /**
     * 检查一次最新版本：成功则记录 lastResultVersion，必要时发通知；失败只记录 lastError。
     * <b>无论成功失败，都会在 finally 里重排下一次检查</b>，避免任何一条路径导致后台链路中断。
     *
     * <p>返回值字段：{@code hasUpdate}（boolean）、{@code version}/{@code summary}/{@code htmlUrl}
     * （成功时）、{@code error}（失败时的简短中文原因）。这里不 reject、不抛异常：后台接收器
     * 与插件都直接使用同一个结果结构。</p>
     */
    static JSObject runCheck(Context context) {
        return runCheck(context, false, null);
    }

    static JSObject runCheck(
        Context context,
        boolean fromReceiver,
        AtomicReference<HttpURLConnection> activeConnectionRef
    ) {
        JSObject result = new JSObject();
        result.put("hasUpdate", false);
        if (context == null) {
            result.put("error", "检查更新失败");
            return result;
        }
        if (fromReceiver && !isEnabled(context)) {
            cancel(context);
            return result;
        }
        if (!CHECK_IN_FLIGHT.compareAndSet(false, true)) {
            result.put("error", "正在检查更新，请稍候");
            return result;
        }

        SharedPreferences prefs = prefs(context);
        String current = currentVersion(context);
        boolean didNetworkRequest = false;
        try {
            if (fromReceiver) {
                // 先重排下一次闹钟再发起网络请求：即使在弱网被系统终止，后台检查链路也不断。
                scheduleNext(context);
            }
            long before = System.currentTimeMillis();
            long backoffUntil = sanitizeBackoffUntil(context, before);
            if (backoffUntil > before) {
                result.put("error", "更新接口访问过于频繁，请稍后再试");
                return result;
            }
            long lastCheck = prefs.getLong(KEY_LAST_CHECK_AT, 0L);
            if (lastCheck > before) {
                // 系统时钟回拨：重置过期时间戳，避免永久锁死检查冷却。
                prefs.edit().putLong(KEY_LAST_CHECK_AT, 0L).apply();
                lastCheck = 0L;
            }
            if (lastCheck > 0L && before - lastCheck < MIN_CHECK_GAP_MS) {
                result.put("error", "检查过于频繁，请稍后再试");
                return result;
            }
            didNetworkRequest = true;
            Log.d(TAG, "check start");
            int connectMs = fromReceiver ? BROADCAST_CONNECT_TIMEOUT_MS : TIMEOUT_MS;
            int readMs = fromReceiver ? BROADCAST_READ_TIMEOUT_MS : TIMEOUT_MS;
            ReleaseInfo release = fetchLatestRelease(context, connectMs, readMs, activeConnectionRef);
            long now = System.currentTimeMillis();
            prefs
                .edit()
                .putLong(KEY_LAST_CHECK_AT, now)
                .putString(KEY_LAST_RESULT_VERSION, release.version)
                .putString(KEY_LAST_ERROR, "")
                .putLong(KEY_BACKOFF_UNTIL, 0L)
                .apply();

            result.put("version", release.version);
            result.put("summary", release.summary);
            result.put("htmlUrl", release.htmlUrl);

            boolean hasUpdate = isNewerVersion(release.version, current);
            result.put("hasUpdate", hasUpdate);
            if (!hasUpdate) {
                Log.d(TAG, "check done: no update");
                return result;
            }

            String ignoredVersion = prefs.getString(KEY_IGNORED_VERSION, "");
            if (release.version.equals(ignoredVersion)) {
                Log.d(TAG, "check done: ignored version");
                return result;
            }
            String notifiedVersion = prefs.getString(KEY_LAST_NOTIFIED_VERSION, "");
            if (release.version.equals(notifiedVersion)) {
                Log.d(TAG, "check done: already notified");
                return result;
            }
            if (postNotification(context, release.version, release.summary)) {
                prefs.edit().putString(KEY_LAST_NOTIFIED_VERSION, release.version).apply();
                Log.d(TAG, "check done: notified");
            } else {
                Log.d(TAG, "check done: notify skipped");
            }
            return result;
        } catch (Exception error) {
            String message = describeError(error);
            boolean rateLimited = error instanceof RateLimitFailure;
            boolean localNetworkFailure = isLocalNetworkFailure(error);
            SharedPreferences.Editor editor = prefs.edit().putString(KEY_LAST_ERROR, message);
            // 纯断网/DNS/超时不写入 5 分钟冷却时间戳，用户恢复网络后可立即手动重试。
            if (!localNetworkFailure) {
                editor.putLong(KEY_LAST_CHECK_AT, System.currentTimeMillis());
            }
            if (rateLimited) {
                editor.putLong(KEY_BACKOFF_UNTIL, ((RateLimitFailure) error).retryAt);
            }
            editor.apply();
            result.put("error", message);
            Log.w(TAG, "check failed: " + error.getClass().getSimpleName());
            return result;
        } finally {
            try {
                // 仅当实际发起了检查或是后台闹钟唤醒时刷新排程（包含更新退避时间），
                // 手动 checkNow 命中冷却提前返回时不把已有后台闹钟整体推后。
                if (fromReceiver || didNetworkRequest) {
                    scheduleNext(context);
                }
            } finally {
                CHECK_IN_FLIGHT.set(false);
            }
        }
    }

    private static boolean isLocalNetworkFailure(Exception error) {
        return (
            error instanceof UnknownHostException ||
            error instanceof ConnectException ||
            error instanceof SocketTimeoutException ||
            error instanceof SSLException
        );
    }

    /** 一次 GET + JSON 解析；只访问固定的 {@link #API_URL}。 */
    private static ReleaseInfo fetchLatestRelease(
        Context context,
        int connectTimeoutMs,
        int readTimeoutMs,
        AtomicReference<HttpURLConnection> activeConnectionRef
    ) throws Exception {
        String current = currentVersion(context);
        String userAgent = current.isEmpty()
            ? "ClassUp (Android)"
            : "ClassUp/" + current + " (Android)";
        HttpURLConnection connection = null;
        try {
            URL url = URI.create(API_URL).toURL();
            connection = (HttpURLConnection) url.openConnection();
            if (activeConnectionRef != null) {
                activeConnectionRef.set(connection);
            }
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(connectTimeoutMs);
            connection.setReadTimeout(readTimeoutMs);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", userAgent);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            connection.setRequestProperty("Cache-Control", "no-cache");

            int status = connection.getResponseCode();
		if (status == 403 || status == 429) {
			// API 限流（GitHub 未认证 60 次/小时）时，改用不消耗 API 配额的 Releases Atom 订阅。
			// 若兜底也失败，仍按原限流错误返回，前端/后台会显示冷却时间，不会误报已是最新。
			RateLimitFailure limit = new RateLimitFailure(
				statusError(status),
				rateLimitRetryAt(connection)
			);
			try {
				return fetchLatestReleaseFromAtom(context, connectTimeoutMs, readTimeoutMs, activeConnectionRef);
			} catch (Exception atomError) {
				Log.w(TAG, "atom fallback failed: " + atomError.getClass().getSimpleName());
				throw limit;
			}
		}
            if (status != 200) {
                throw new CheckFailure(statusError(status));
            }
            String body;
            try (InputStream input = connection.getInputStream()) {
                body = readBody(input);
            }
            return parseRelease(body);
        } finally {
            if (activeConnectionRef != null) {
                activeConnectionRef.compareAndSet(connection, null);
            }
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Exception ignored) {
                    // 忽略。
                }
            }
	}
}

/**
 * 从 GitHub Releases Atom 订阅读取最新 Release：不消耗 API 配额，不解析资产直链。
 * 只接受 Atom 中第一个 entry（GitHub 按发布时间倒序），失败抛异常由调用方决定是否回退限流错误。
 */
private static ReleaseInfo fetchLatestReleaseFromAtom(
	Context context,
	int connectTimeoutMs,
	int readTimeoutMs,
	AtomicReference<HttpURLConnection> activeConnectionRef
) throws Exception {
	String current = currentVersion(context);
	String userAgent = current.isEmpty()
		? "ClassUp (Android)"
		: "ClassUp/" + current + " (Android)";
	HttpURLConnection connection = null;
	try {
		URL url = URI.create(ATOM_URL).toURL();
		connection = (HttpURLConnection) url.openConnection();
		if (activeConnectionRef != null) {
			activeConnectionRef.set(connection);
		}
		connection.setRequestMethod("GET");
		connection.setConnectTimeout(connectTimeoutMs);
		connection.setReadTimeout(readTimeoutMs);
		connection.setUseCaches(false);
		connection.setInstanceFollowRedirects(true);
		connection.setRequestProperty("User-Agent", userAgent);
		connection.setRequestProperty("Accept", "application/atom+xml, application/xml;q=0.9");
		connection.setRequestProperty("Cache-Control", "no-cache");
		int status = connection.getResponseCode();
		if (status != 200) {
			throw new CheckFailure("Atom HTTP " + status);
		}
		String body;
		try (InputStream input = connection.getInputStream()) {
			body = readBody(input);
		}
		return parseAtomRelease(body);
	} finally {
		if (activeConnectionRef != null) {
			activeConnectionRef.compareAndSet(connection, null);
		}
		if (connection != null) {
			try {
				connection.disconnect();
			} catch (Exception ignored) {
				// 忽略。
			}
		}
	}
}

/** 解析 Atom XML 的第一个 entry（固定只来自 ATOM_URL）。 */
private static ReleaseInfo parseAtomRelease(String xml) throws Exception {
	Matcher entryMatcher = ATOM_ENTRY.matcher(xml == null ? "" : xml);
	if (!entryMatcher.find()) {
		throw new CheckFailure("Atom 中未找到 Release");
	}
	String entry = entryMatcher.group(1);
	String title = extractAtomTag(entry, ATOM_TITLE);
	String htmlUrl = extractAtomTag(entry, ATOM_LINK);
	String content = extractAtomTag(entry, ATOM_CONTENT);
	String version = extractVersion(title);
	if (version.isEmpty()) {
		version = extractVersion(htmlUrl);
	}
	if (version.isEmpty()) {
		throw new CheckFailure("Atom 版本号无法识别");
	}
	if (!htmlUrl.startsWith("https://github.com/")) {
		htmlUrl = RELEASES_PAGE_URL;
	}
	String name = title == null || title.trim().isEmpty() ? ("ClassUp v" + version) : title.trim();
	String summarySource = unescapeXmlEntities(content == null ? "" : content);
	String summary = plainSummary(summarySource, name);
	Log.d(TAG, "release from atom: " + version);
	return new ReleaseInfo(version, name, summary, htmlUrl, false);
}

private static String extractAtomTag(String block, Pattern pattern) {
	if (block == null) {
		return "";
	}
	Matcher matcher = pattern.matcher(block);
	if (!matcher.find()) {
		return "";
	}
	String value = matcher.group(1);
	return value == null ? "" : value.trim();
}

/** 解码 Atom content 中的 XML 转义字符（&lt;p&gt; 等），再由 plainSummary 去掉 HTML 标签。 */
private static String unescapeXmlEntities(String text) {
	if (text == null || text.indexOf('&') < 0) {
		return text == null ? "" : text;
	}
	Matcher matcher = XML_ENTITY.matcher(text);
	StringBuffer out = new StringBuffer();
	while (matcher.find()) {
		String entity = matcher.group(1);
		String replacement;
		if ("lt".equals(entity)) {
			replacement = "<";
		} else if ("gt".equals(entity)) {
			replacement = ">";
		} else if ("quot".equals(entity)) {
			replacement = "\"";
		} else if ("apos".equals(entity)) {
			replacement = "'";
		} else if ("amp".equals(entity)) {
			replacement = "&";
		} else {
			try {
				int codePoint = entity.startsWith("#x") || entity.startsWith("#X")
					? Integer.parseInt(entity.substring(2), 16)
					: Integer.parseInt(entity.substring(1));
				replacement = new String(Character.toChars(codePoint));
			} catch (Exception error) {
				replacement = matcher.group(0);
			}
		}
		matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
	}
	matcher.appendTail(out);
	return out.toString();
}

private static boolean isRateLimitResponse(HttpURLConnection connection) {
        String retryAfter = connection.getHeaderField("Retry-After");
        if (retryAfter != null && !retryAfter.trim().isEmpty()) {
            return true;
        }
        String remaining = connection.getHeaderField("X-RateLimit-Remaining");
        return "0".equals(remaining == null ? "" : remaining.trim());
    }

    /**
     * 根据 GitHub 响应头计算限流退避截止时间：
     * Retry-After（秒或 HTTP-date）优先，其次 X-RateLimit-Reset（按服务端 Date 修正时钟偏差），
     * 都没有则 1 小时；结果夹在 [1 分钟, 6 小时]。
     */
    private static long rateLimitRetryAt(HttpURLConnection connection) {
        long now = System.currentTimeMillis();
        Long resolved = null;
        String retryAfter = connection.getHeaderField("Retry-After");
        if (retryAfter != null && !retryAfter.trim().isEmpty()) {
            String trimmed = retryAfter.trim();
            try {
                long seconds = Long.parseLong(trimmed);
                if (seconds > 0L) {
                    resolved = now + seconds * 1000L;
                }
            } catch (NumberFormatException notSeconds) {
                try {
                    SimpleDateFormat fmt = new SimpleDateFormat(
                        "EEE, dd MMM yyyy HH:mm:ss z",
                        Locale.US
                    );
                    Date parsedDate = fmt.parse(trimmed);
                    if (parsedDate != null) {
                        long serverNow = connection.getDate();
                        long base = serverNow > 0L ? serverNow : now;
                        long delta = parsedDate.getTime() - base;
                        if (delta > 0L) {
                            resolved = now + delta;
                        }
                    }
                } catch (Exception ignored) {
                    // 退回到 X-RateLimit-Reset
                }
            }
        }
        if (resolved == null) {
            String reset = connection.getHeaderField("X-RateLimit-Reset");
            if (reset != null && !reset.trim().isEmpty()) {
                try {
                    long epochSeconds = Long.parseLong(reset.trim());
                    if (epochSeconds > 0L) {
                        long serverNow = connection.getDate();
                        long base = serverNow > 0L ? serverNow : now;
                        long delta = epochSeconds * 1000L - base;
                        resolved = now + delta;
                    }
                } catch (Exception ignored) {
                    // 使用默认退避
                }
            }
        }
        long retryAt = resolved != null ? resolved : (now + RATE_LIMIT_DEFAULT_BACKOFF_MS);
        return Math.min(
            now + RATE_LIMIT_MAX_BACKOFF_MS,
            Math.max(now + 60_000L, retryAt)
        );
    }

    /** 读响应体，硬上限 {@link #MAX_BODY_BYTES}，超限按异常处理而不是继续读。 */
    private static String readBody(InputStream input) throws IOException {
        if (input == null) {
            throw new IOException("empty body");
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int total = 0;
        int read;
        while ((read = input.read(chunk)) != -1) {
            total += read;
            if (total > MAX_BODY_BYTES) {
                throw new IOException("body too large");
            }
            buffer.write(chunk, 0, read);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * 解析 Release JSON：tag_name / name / body / html_url / assets。
     * 字段全部做容错（缺字段、类型不对都不抛到底层），只有「版本号完全无法识别」才视为失败。
     */
    private static ReleaseInfo parseRelease(String json) throws Exception {
        JSONObject data = new JSONObject(json);
        String tagName = data.optString("tag_name", "").trim();
        String version = extractVersion(tagName);
        if (version.isEmpty()) {
            throw new CheckFailure("版本号无法识别");
        }

        String name = data.optString("name", "").trim();
        String body = data.optString("body", "");
        String htmlUrl = data.optString("html_url", "").trim();
        if (!htmlUrl.startsWith("https://github.com/")) {
            // 只接受仓库页链接，异常数据不进入状态、也不会被用来做跳转。
            htmlUrl = "";
        }

        // assets 只用于判断有没有 APK 资产（诊断日志用）；通知与打开页面都不直接依赖它，
        // 用户点通知只打开 App，下载仍走前端更新的既有页面。
        boolean hasApk = false;
        JSONArray assets = data.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) {
                    continue;
                }
                String assetName = asset.optString("name", "");
                if (assetName.toLowerCase().endsWith(".apk")) {
                    hasApk = true;
                    break;
                }
            }
        }
        Log.d(TAG, "release " + version + (hasApk ? " (apk)" : " (no apk)"));

        String fallback = name.isEmpty() ? tagName : name;
        String summary = plainSummary(body, fallback);
        return new ReleaseInfo(version, name, summary, htmlUrl, hasApk);
    }

    // ---------------------------------------------------------------------
    // 版本比较（纯函数，便于自测）
    // ---------------------------------------------------------------------

    /** 从任意文本里取出 SemVer 版本号，例如 "v1.4.0" → "1.4.0"、"1.4.0-beta.1" → "1.4.0-beta.1"。 */
    static String extractVersion(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        Matcher matcher = VERSION_NUMBER.matcher(trimmed);
        if (matcher.find()) {
            String core = matcher.group(1);
            String pre = matcher.group(2);
            return pre == null || pre.isEmpty() ? core : (core + "-" + pre);
        }
        Matcher fallback = VERSION_FALLBACK.matcher(trimmed);
        return fallback.find() ? fallback.group() : "";
    }

    private static long[] parseVersionSegments(String core) {
        if (core == null || core.isEmpty()) {
            return null;
        }
        String[] parts = core.split("\\.");
        long[] segments = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            segments[i] = parseSegment(parts[i]);
        }
        return segments;
    }

    private static long parseSegment(String raw) {
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException overflow) {
            return Long.MAX_VALUE;
        }
    }

    /** 按 SemVer 比较：先比主数字段，再比预发布后缀（正式版严格大于同号预发布版）。 */
    static int compareVersions(String left, String right) {
        String aStr = extractVersion(left);
        String bStr = extractVersion(right);
        if (aStr.isEmpty() || bStr.isEmpty()) {
            return 0;
        }
        int aDash = aStr.indexOf('-');
        int bDash = bStr.indexOf('-');
        String aCore = aDash >= 0 ? aStr.substring(0, aDash) : aStr;
        String bCore = bDash >= 0 ? bStr.substring(0, bDash) : bStr;
        String aPre = aDash >= 0 ? aStr.substring(aDash + 1) : "";
        String bPre = bDash >= 0 ? bStr.substring(bDash + 1) : "";

        long[] a = parseVersionSegments(aCore);
        long[] b = parseVersionSegments(bCore);
        if (a == null || b == null) {
            return 0;
        }
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            long x = i < a.length ? a[i] : 0L;
            long y = i < b.length ? b[i] : 0L;
            if (x != y) {
                return x > y ? 1 : -1;
            }
        }
        if (aPre.isEmpty() && bPre.isEmpty()) {
            return 0;
        }
        if (aPre.isEmpty()) {
            return 1;
        }
        if (bPre.isEmpty()) {
            return -1;
        }
        return aPre.compareToIgnoreCase(bPre);
    }

    /** 只有严格大于当前版本才算有更新（相等或无法解析都不通知）。 */
    static boolean isNewerVersion(String latest, String current) {
        return compareVersions(latest, current) > 0;
    }

    // ---------------------------------------------------------------------
    // 摘要（纯函数，便于自测）
    // ---------------------------------------------------------------------

    /**
     * 把 Release 正文转成纯文本摘要（约 140 字符）：去掉 Markdown 标记（# * ` ~ 列表符号、
     * 引用、分隔线、链接与图片语法）、HTML 标签，把换行折叠成空格，超长截断加省略号。
     * 正文为空时退回 {@code fallback}（Release 名称或 tag），保证通知正文不会是空白。
     */
    static String plainSummary(String body, String fallback) {
        String text = body == null ? "" : body;
        // 代码块只去掉围栏标记，保留里面的文字（更新说明里偶尔会贴配置片段）。
        text = MD_CODE_FENCE.matcher(text).replaceAll(" ");
        text = MD_IMAGE.matcher(text).replaceAll(" ");
        text = MD_LINK.matcher(text).replaceAll("$1");
        text = MD_HTML_TAG.matcher(text).replaceAll(" ");
        text = MD_HR.matcher(text).replaceAll(" ");
        text = MD_LINE_MARKER.matcher(text).replaceAll("");
        text = MD_UNDERSCORE.matcher(text).replaceAll("$1");
        text = MD_SYMBOLS.matcher(text).replaceAll("");
        text = WHITESPACE.matcher(text).replaceAll(" ").trim();
        if (text.isEmpty()) {
            text = fallback == null ? "" : fallback.trim();
        }
        return truncate(text, SUMMARY_MAX_CHARS);
    }

    /** 按 Unicode 码点截断，避免把代理对（emoji）切成半个字符。 */
    private static String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        if (text.codePointCount(0, text.length()) <= maxChars) {
            return text;
        }
        int end = text.offsetByCodePoints(0, maxChars);
        String cut = text.substring(0, end).trim();
        return cut.isEmpty() ? "" : cut + "…";
    }

    // ---------------------------------------------------------------------
    // 通知
    // ---------------------------------------------------------------------

    /**
     * 发一条「有新版本」通知。
     *
     * <p>渠道 {@code classup-updates}（重要性 default：有提示音但不打断），重复创建同 id 渠道是
     * 幂等操作——系统会保留用户对该渠道做的调整（重要性、静音等），所以我们每次都创建一次而不是
     * 先查询。用户关闭了通知（Android 13+ 的 POST_NOTIFICATIONS 或渠道关闭）时直接跳过并返回
     * false，调用方不会记录 lastNotifiedVersion，等用户重新开启后仍能收到提醒。</p>
     */
    private static boolean postNotification(Context context, String version, String summary) {
        NotificationManager manager = (NotificationManager) context.getSystemService(
            Context.NOTIFICATION_SERVICE
        );
        if (manager == null) {
            return false;
        }
        try {
		NotificationChannel channel = new NotificationChannel(
			CHANNEL_ID,
			"版本更新",
			NotificationManager.IMPORTANCE_DEFAULT
		);
		channel.setDescription("发现 ClassUp 新版本时推送更新摘要");
		channel.enableVibration(false);
		manager.createNotificationChannel(channel);
        } catch (Exception ignored) {
            // 渠道创建失败不阻塞通知（极少见）；下一步会因无渠道而失败并被外层 catch 捕获。
        }
        if (!notificationsAllowed(context)) {
            return false;
        }

        String text = summary == null || summary.isEmpty() ? "有新版本可用，点击查看" : summary;
        try {
            Notification notification = new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(smallIcon(context))
                .setContentTitle("ClassUp v" + version + " 可用")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .setContentIntent(buildLaunchPendingIntent(context))
                .build();
		manager.notify(NOTIFICATION_ID, notification);
		// 全局通知震动：更新摘要走原生 300ms 震动；关闭全局震动时不震。
		NotificationVibration.vibrate(context);
		return true;
        } catch (Exception error) {
            Log.w(TAG, "notify failed: " + error.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * 使用系统单色下载图标作为通知小图标，避免直接传入全幅 <adaptive-icon> 桌面图标在状态栏糊成纯白块。
     */
    private static int smallIcon(Context context) {
        return android.R.drawable.stat_sys_download_done;
    }

    /** 通知权限状态：granted / denied（Android 13+ 未授权）/ blocked（系统或渠道关闭）/ unknown。 */
    static String notificationPermission(Context context) {
        if (context == null) {
            return "unknown";
        }
        if (!notificationsAllowed(context)) {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
                ? "denied"
                : "blocked";
        }
        return "granted";
    }

    private static boolean notificationsAllowed(Context context) {
        if (context == null) {
            return false;
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false;
        }
        try {
            NotificationManager manager = (NotificationManager) context.getSystemService(
                Context.NOTIFICATION_SERVICE
            );
            if (manager == null || !manager.areNotificationsEnabled()) {
                return false;
            }
            NotificationChannel channel = manager.getNotificationChannel(CHANNEL_ID);
            if (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE) {
                return false;
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    // ---------------------------------------------------------------------
    // 状态与设置页
    // ---------------------------------------------------------------------

    /**
     * 组装给前端的完整状态（与 {@code src/update-notify.ts} 的 {@code UpdateNotifyStatus} 一一对应）。
     * 时间字段都是 epoch 毫秒；{@code nextCheckLabel} 复用 {@link WidgetRecompute#formatRefreshLabel}
     * 的「今天/明天/MM-dd HH:mm」格式化，避免同一套时间文案在原生侧出现两份实现。
     */
    static JSObject buildStatus(Context context) {
        SharedPreferences prefs = prefs(context);
        long now = System.currentTimeMillis();
        boolean enabled = prefs.getBoolean(KEY_ENABLED, true);
        // 关闭状态下不展示「下一次检查」：闹钟已经被取消，避免前端显示一个不会发生的时间。
        long nextCheckAt = enabled ? prefs.getLong(KEY_NEXT_CHECK_AT, 0L) : 0L;

        JSObject result = new JSObject();
        result.put("platform", "android");
        result.put("enabled", enabled);
        result.put("intervalHours", intervalHours(context));
        result.put("nextCheckAt", nextCheckAt);
        result.put(
            "nextCheckLabel",
            WidgetRecompute.formatRefreshLabel(nextCheckAt, now, TimeZone.getDefault())
        );
        result.put("lastCheckAt", prefs.getLong(KEY_LAST_CHECK_AT, 0L));
        result.put("lastResultVersion", prefs.getString(KEY_LAST_RESULT_VERSION, ""));
        result.put("lastError", prefs.getString(KEY_LAST_ERROR, ""));
        result.put("lastNotifiedVersion", prefs.getString(KEY_LAST_NOTIFIED_VERSION, ""));
        result.put("rateLimitedUntil", prefs.getLong(KEY_BACKOFF_UNTIL, 0L));
        result.put("currentVersion", currentVersion(context));
        result.put("notifyPermission", notificationPermission(context));
        return result;
    }

    /**
     * 打开系统的「应用通知」设置页（Android 8.0+ 的 {@code ACTION_APP_NOTIFICATION_SETTINGS}）。
     * 个别 ROM 没有该页面时回退到应用详情页；两者都打不开时返回 {@code opened=false} 与原因，
     * 由前端提示用户手动进入系统设置。返回结构对应 TS 的 {@code OpenNotificationSettingsResult}。
     */
    static JSObject openNotificationSettings(Context context) {
        JSObject result = new JSObject();
        if (context == null) {
            result.put("opened", false);
            result.put("reason", "error");
            return result;
        }
        String packageUri = "package:" + context.getPackageName();
        try {
            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            result.put("opened", true);
            return result;
        } catch (ActivityNotFoundException noNotificationPage) {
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
        } catch (SecurityException denied) {
            // 少数 ROM 对后台启动 Activity 有额外限制：明确失败，不崩溃。
            result.put("opened", false);
            result.put("reason", "not_allowed");
            return result;
        } catch (Exception error) {
            result.put("opened", false);
            result.put("reason", "error");
            return result;
        }
    }

    // ---------------------------------------------------------------------
    // 错误归类
    // ---------------------------------------------------------------------

    /** 把网络/解析异常归一成简短、可展示、不含敏感信息的中文原因。 */
    private static String describeError(Exception error) {
        if (error instanceof SocketTimeoutException) {
            return "连接更新服务器超时";
        }
        if (error instanceof UnknownHostException) {
            return "无法解析更新服务器地址";
        }
        if (error instanceof ConnectException) {
            return "无法连接更新服务器";
        }
        if (error instanceof SSLException) {
            return "安全连接失败";
        }
        if (error instanceof JSONException) {
            return "版本信息解析失败";
        }
        if (error instanceof CheckFailure) {
            String message = error.getMessage();
            return message == null || message.isEmpty() ? "检查更新失败" : message;
        }
        if (error instanceof IOException) {
            return "网络请求失败";
        }
        return "检查更新失败";
    }

    private static String statusError(int status) {
        if (status == 404) {
            return "仓库暂无已发布的版本";
        }
        if (status == 403 || status == 429) {
            return "更新接口访问过于频繁";
        }
        if (status >= 500) {
            return "更新服务器暂时不可用";
        }
        return "检查更新失败（HTTP " + status + "）";
    }

    /** 带简短中文原因的检查失败（HTTP 状态、字段异常），与底层 IO 异常区分开。 */
    private static class CheckFailure extends Exception {

        private static final long serialVersionUID = 1L;

        CheckFailure(String message) {
            super(message);
        }
    }

    /** GitHub 403/429 限流：携带退避截止时间，由 runCheck 写入 backoffUntil。 */
    private static final class RateLimitFailure extends CheckFailure {

        private static final long serialVersionUID = 1L;
        final long retryAt;

        RateLimitFailure(String message, long retryAt) {
            super(message);
            this.retryAt = retryAt;
        }
    }

    /** 一次成功解析的 Release 信息；只在本类内部流转，不写入 SharedPreferences。 */
    private static final class ReleaseInfo {

        final String version;
        final String name;
        final String summary;
        final String htmlUrl;
        final boolean hasApk;

        ReleaseInfo(String version, String name, String summary, String htmlUrl, boolean hasApk) {
            this.version = version;
            this.name = name;
            this.summary = summary;
            this.htmlUrl = htmlUrl;
            this.hasApk = hasApk;
        }
    }
}
