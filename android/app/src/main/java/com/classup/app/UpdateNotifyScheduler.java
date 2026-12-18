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
import java.util.TimeZone;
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
 * <p><b>网络与隐私边界：</b>只访问 {@link #API_URL} 一个固定地址（不接受任何外部传入的 URL），
 * 只带一个 {User-Agent} 头（用于遵守 GitHub API 的 UA 要求，其中只含版本号），不发送任何账号、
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

    static final String PREFS_NAME = "classup_update_notify";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_CURRENT_VERSION = "currentVersion";
    static final String KEY_INTERVAL_HOURS = "intervalHours";
    static final String KEY_NEXT_CHECK_AT = "nextCheckAt";
    static final String KEY_LAST_CHECK_AT = "lastCheckAt";
    static final String KEY_LAST_ERROR = "lastError";
    static final String KEY_LAST_NOTIFIED_VERSION = "lastNotifiedVersion";
    static final String KEY_LAST_RESULT_VERSION = "lastResultVersion";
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

    /** 连接与读取超时各 15 秒：足够慢速网络完成一次小 GET，又不会把广播拖到 ANR。 */
    private static final int TIMEOUT_MS = 15_000;

    /** 响应体上限：正常 Release JSON 只有几十 KB；超过即视为异常，防止异常响应占用内存。 */
    private static final int MAX_BODY_BYTES = 256 * 1024;

    /** 通知摘要长度上限（字符，按 Unicode 码点计）。 */
    private static final int SUMMARY_MAX_CHARS = 140;

    /** 错过/丢失闹钟后的补检延迟：不立刻联网（可能刚开机、刚换时区），2 分钟后补一次。 */
    private static final long CATCH_UP_DELAY_MS = 2 * 60 * 1000L;

    /** 排程保护：任何情况下不要把触发时间设到「现在或过去」，否则会形成紧密重排循环。 */
    private static final long MIN_TRIGGER_GUARD_MS = 30 * 1000L;

    static final String CHANNEL_ID = "classup-updates";
    private static final int NOTIFICATION_ID = 0x554E4F54; // "UNOT"

    /** 固定 requestCode：同一个 PendingIntent（FLAG_UPDATE_CURRENT）重设即替换旧闹钟，不会叠加。 */
    private static final int REQUEST_CODE_ALARM = 0x554E414C; // "UNAL"
    private static final int REQUEST_CODE_LAUNCH = 0x554E4C4E; // "UNLN"

    private static final Pattern VERSION_NUMBER = Pattern.compile("\\d+(?:\\.\\d+)*");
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
     * 当前 App 版本：优先用 JS 通过 {@code configure} 写入的值（前端最清楚自己在跑哪个版本），
     * 缺失时回退到系统记录的 versionName，避免「当前版本为 0」导致把已安装版本也当更新推送。
     */
    static String currentVersion(Context context) {
        String saved = prefs(context).getString(KEY_CURRENT_VERSION, "");
        if (saved != null && !saved.trim().isEmpty()) {
            return saved.trim();
        }
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo info = manager.getPackageInfo(context.getPackageName(), 0);
            String versionName = info == null ? null : info.versionName;
            return versionName == null ? "" : versionName.trim();
        } catch (Exception ignored) {
            return "";
        }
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
        Integer intervalHours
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
        // 限流退避期内不安排更早的检查（手动/后台都等退避结束）
        long backoffUntil = prefs(context).getLong(KEY_BACKOFF_UNTIL, 0L);
        if (backoffUntil > triggerAt) {
            triggerAt = backoffUntil;
        }
        if (backoffUntil > 0L && backoffUntil <= now) {
            prefs(context).edit().putLong(KEY_BACKOFF_UNTIL, 0L).apply();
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
        long backoffUntil = prefs(context).getLong(KEY_BACKOFF_UNTIL, 0L);
        if (backoffUntil > target) {
            target = backoffUntil;
        }
        if (backoffUntil > 0L && backoffUntil <= now) {
            prefs(context).edit().putLong(KEY_BACKOFF_UNTIL, 0L).apply();
        }
        armAlarm(context, target);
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
        JSObject result = new JSObject();
        result.put("hasUpdate", false);
        if (context == null) {
            result.put("error", "检查更新失败");
            return result;
        }

        SharedPreferences prefs = prefs(context);
        String current = currentVersion(context);
        try {
            long before = System.currentTimeMillis();
            // 限流退避期内不再联网（后台/手动 checkNow 都走这里）
            long backoffUntil = prefs.getLong(KEY_BACKOFF_UNTIL, 0L);
            if (backoffUntil > before) {
                result.put("error", "更新接口访问过于频繁，请稍后再试");
                return result;
            }
            // 最小检查间隔：防止手动连点/多条链路在同一时刻重复请求 GitHub
            long lastCheck = prefs.getLong(KEY_LAST_CHECK_AT, 0L);
            if (lastCheck > 0L && before - lastCheck < MIN_CHECK_GAP_MS) {
                result.put("error", "检查过于频繁，请稍后再试");
                return result;
            }
            Log.d(TAG, "check start");
            ReleaseInfo release = fetchLatestRelease(context);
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

            // 同一版本只通知一次：用户划掉/不理会通知后，下一次检查不会再骚扰；
            // 只有出现更高的版本号才会再次通知。
            String notifiedVersion = prefs.getString(KEY_LAST_NOTIFIED_VERSION, "");
            if (release.version.equals(notifiedVersion)) {
                Log.d(TAG, "check done: already notified");
                return result;
            }
            if (postNotification(context, release.version, release.summary)) {
                prefs.edit().putString(KEY_LAST_NOTIFIED_VERSION, release.version).apply();
                Log.d(TAG, "check done: notified");
            } else {
                // 通知权限被关闭：不记录 lastNotifiedVersion，等用户开启后仍能收到提醒。
                Log.d(TAG, "check done: notify skipped");
            }
            return result;
        } catch (Exception error) {
            String message = describeError(error);
            boolean rateLimited = error instanceof RateLimitFailure;
            prefs
                .edit()
                .putLong(KEY_LAST_CHECK_AT, System.currentTimeMillis())
                .putString(KEY_LAST_ERROR, message)
                .apply();
            if (rateLimited) {
                prefs
                    .edit()
                    .putLong(KEY_BACKOFF_UNTIL, ((RateLimitFailure) error).retryAt)
                    .apply();
            }
            result.put("error", message);
            // 只打印异常类名：响应正文、URL 参数等都不进日志。
            Log.w(TAG, "check failed: " + error.getClass().getSimpleName());
            return result;
        } finally {
            // 成功、失败、以及上面的提前 return 都会走到这里：后台检查链路永不断。
            scheduleNext(context);
        }
    }

    /** 一次 GET + JSON 解析；只访问固定的 {@link #API_URL}。 */
    private static ReleaseInfo fetchLatestRelease(Context context) throws Exception {
        String current = currentVersion(context);
        String userAgent = current.isEmpty()
            ? "ClassUp (Android)"
            : "ClassUp/" + current + " (Android)";
        HttpURLConnection connection = null;
        try {
            // 用 URI → URL 转换而不是 new URL(String)：后者在较新的 JDK/Android SDK 里已标记过时，
            // 而且 URI 会顺便校验这个常量地址的合法性（失败时抛 IllegalArgumentException）。
            URL url = URI.create(API_URL).toURL();
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(true);
            // GitHub API 要求带 User-Agent；UA 只含版本号，不含设备或账号信息。
            connection.setRequestProperty("User-Agent", userAgent);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            connection.setRequestProperty("Cache-Control", "no-cache");

            int status = connection.getResponseCode();
            if (status == 403 || status == 429) {
                throw new RateLimitFailure(statusError(status), rateLimitRetryAt(connection));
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
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Exception ignored) {
                    // 断开失败无需处理，连接会被 GC/连接池回收。
                }
            }
        }
    }

    /**
     * 根据 GitHub 响应头计算限流退避截止时间：
     * Retry-After（秒）优先，其次 X-RateLimit-Reset（UTC epoch 秒），都没有则 1 小时；
     * 结果夹在 [1 分钟, 6 小时]；与前端 src/update-core.ts 的规则保持一致。
     */
    private static long rateLimitRetryAt(HttpURLConnection connection) {
        long now = System.currentTimeMillis();
        long retryAt = now + RATE_LIMIT_DEFAULT_BACKOFF_MS;
        try {
            String retryAfter = connection.getHeaderField("Retry-After");
            if (retryAfter != null) {
                long seconds = Long.parseLong(retryAfter.trim());
                if (seconds > 0L) {
                    retryAt = now + seconds * 1000L;
                }
            } else {
                String reset = connection.getHeaderField("X-RateLimit-Reset");
                if (reset != null) {
                    long epochSeconds = Long.parseLong(reset.trim());
                    if (epochSeconds > 0L) {
                        retryAt = epochSeconds * 1000L;
                    }
                }
            }
        } catch (Exception ignored) {
            // 响应头缺失/格式异常：使用默认退避
        }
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

    /** 从任意文本里取出数字版本号，例如 "v1.2.0" → "1.2.0"；取不到返回空串。 */
    static String extractVersion(String raw) {
        if (raw == null) {
            return "";
        }
        Matcher matcher = VERSION_NUMBER.matcher(raw);
        if (!matcher.find()) {
            return "";
        }
        return matcher.group();
    }

    private static long[] parseVersionSegments(String value) {
        String text = extractVersion(value);
        if (text.isEmpty()) {
            return null;
        }
        String[] parts = text.split("\\.");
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
            // 极端超长数字段（正常 tag 不会出现）：按「非常大」处理，避免解析异常打断比较。
            return Long.MAX_VALUE;
        }
    }

    /** 按数字段逐段比较：缺失的段按 0 补齐（1.2 == 1.2.0）；无法解析时返回 0（视为相同）。 */
    static int compareVersions(String left, String right) {
        long[] a = parseVersionSegments(left);
        long[] b = parseVersionSegments(right);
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
        return 0;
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
            return true;
        } catch (Exception error) {
            Log.w(TAG, "notify failed: " + error.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * 小图标用应用自身图标（带 fallback 到系统图标）：本项目没有独立的单色通知图标资源，
     * 应用图标在各厂商 ROM 上都能正常显示（部分 ROM 会渲染成白色剪影，属正常现象）。
     */
    private static int smallIcon(Context context) {
        try {
            int icon = context.getApplicationInfo().icon;
            if (icon != 0) {
                return icon;
            }
        } catch (Exception ignored) {
            // 取不到就用系统图标兜底。
        }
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
            return manager != null && manager.areNotificationsEnabled();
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
