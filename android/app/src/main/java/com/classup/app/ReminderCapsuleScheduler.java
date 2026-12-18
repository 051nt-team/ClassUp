package com.classup.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * 时间提醒 → 灵动岛 / 悬浮卡片的原生调度器。
 *
 * <p><b>为什么单独成类：</b>时间提醒的「系统通知」仍由 {@code @capacitor/local-notifications}
 * （JS {@code scheduleReminder}）负责，本类只做<b>额外的</b>「到点展示灵动岛胶囊/悬浮卡片」。
 * 它不触碰 {@link OverlayScheduler} 的课表胶囊闹钟（独立 SharedPreferences、独立 action、独立
 * requestCode），也不依赖 {@link OverlayService} 是否在运行：到点后按当前能力选择展示通道。</p>
 *
 * <p><b>存储布局：</b>独立的 {@code classup_reminder_capsules} SharedPreferences：
 * <ul>
 *   <li>{@code events}：JSON 数组，每项 {@code {id,title,datetime,repeat,nextAt}}；</li>
 *   <li>{@code next_alarm_at} / {@code scheduled_mode}：最近一次排程的诊断信息。</li>
 * </ul>
 * 与课表的 {@code classup_hud}、小组件的 {@code classup_schedule_widget} 完全隔离；
 * 清空提醒列表不会影响课表胶囊，反之亦然。</p>
 *
 * <p><b>排程模型：</b>整个列表只维护<b>一个</b>闹钟，触发点 = 所有事件里最早的
 * {@code nextAt}（固定 requestCode + FLAG_UPDATE_CURRENT 覆盖旧闹钟，不叠加）。
 * 优先使用精确闹钟（{@link AlarmManager#setExactAndAllowWhileIdle}，需要
 * {@code SCHEDULE_EXACT_ALARM} 已被系统允许），未授权或被撤销时自动降级为
 * {@link AlarmManager#setAndAllowWhileIdle} 非精确闹钟（可能延迟数分钟，但不会丢）；
 * 精确闹钟权限判断复用 {@link WidgetRefreshScheduler#canScheduleExactAlarms}。</p>
 *
 * <p><b>到点流程（{@link #handleAlarm}）：</b>
 * <ol>
 *   <li>取出所有 {@code nextAt <= now + FIRE_SLACK_MS} 的事件；</li>
 *   <li>一次性事件消费掉；每天/每周事件用 {@link Schedule#nextOccurrenceAfter} 推进到下一次；</li>
 *   <li><b>先落盘、再展示</b>：即使通知/悬浮卡片抛异常或进程随后被杀，也不会重放同一条提醒；</li>
 *   <li>按当前能力展示：API 36+ 且 {@link OverlayScheduler#canRunSystemIsland} → 临时 Live Update
 *       通知（{@link OverlayService#showTransientReminderCapsule}）；否则若有悬浮窗权限且
 *       {@link OverlayScheduler#canRunCustomIsland} 或 {@link OverlayScheduler#canRunReminder}
 *       → {@link OverlayService#showReminder} 弹悬浮卡片；两者都不可用则跳过（系统通知仍由
 *       LocalNotifications 发出）；</li>
 *   <li>重排下一次闹钟；列表为空则取消闹钟。</li>
 * </ol></p>
 *
 * <p><b>自愈：</b>开机（BOOT_COMPLETED）、应用覆盖安装（MY_PACKAGE_REPLACED）、手动改时间
 * （TIME_SET）、时区变化（TIMEZONE_CHANGED）、日期变化（DATE_CHANGED）后由
 * {@link Receiver} 调用 {@link #reconcile}：按当前本地时区重新计算 daily/weekly 的
 * {@code nextAt}，丢弃已过期的一次性事件，再重排闹钟。重启/改时区后不会永久失效。</p>
 *
 * <p><b>纯时间模型：</b>{@link Schedule} 只依赖 {@code org.json} 与 {@code java.util}，
 * 不含任何 Android 调用，可在普通 JVM 上用 javac/java 直接验证（见
 * {@code .research/reminder-capsule}）。日期时间按设备<b>本地时区</b>解释，支持
 * {@code yyyy-MM-dd'T'HH:mm}、{@code yyyy-MM-dd'T'HH:mm:ss}、{@code yyyy-MM-dd HH:mm[:ss]}
 * 与纯日期 {@code yyyy-MM-dd}（按当天 00:00）——前端 {@code datetime-local} 的格式即
 * {@code yyyy-MM-dd'T'HH:mm}。</p>
 *
 * <p><b>数量上限：</b>默认最多保留 {@value #MAX_EVENTS} 条有效事件（按 {@code nextAt} 升序取最早
 * 的 N 条）；同一 {@code id} 只保留第一条有效项。空列表会清空事件并取消闹钟。</p>
 *
 * <p><b>线程模型：</b>所有方法只读写 SharedPreferences / AlarmManager / NotificationManager，
 * 均为线程安全；插件（桥接线程）与广播接收器（主线程）可直接调用，无需额外加锁。</p>
 */
final class ReminderCapsuleScheduler {

    /** 独立偏好文件：只存时间提醒胶囊事件与排程诊断，不与课表/小组件混用。 */
    static final String PREFS_NAME = "classup_reminder_capsules";
    static final String KEY_EVENTS = "events";
    static final String KEY_NEXT_ALARM_AT = "next_alarm_at";
    static final String KEY_SCHEDULED_MODE = "scheduled_mode";

    /**
     * 显式闹钟 action（由显式 PendingIntent 触发，不需要 manifest intent-filter；
     * 与 {@link OverlayScheduler#ACTION_ALARM} 不同，避免两个调度器互相唤醒）。
     */
    static final String ACTION_ALARM = "com.classup.app.action.REMINDER_CAPSULE_ALARM";

    /** 固定 requestCode：整个应用只有一个「时间提醒胶囊」闹钟；重复设置会替换旧闹钟。 */
    private static final int REQUEST_CODE_ALARM = 0x52454D41; // "REMA"

    /** 默认最多保留的提醒事件数。 */
    static final int MAX_EVENTS = 100;
    /** 闹钟早到几毫秒时的容差：落在该窗口内的事件视为到点。 */
    static final long FIRE_SLACK_MS = 1_000L;
    /** 极端情况下至少 1 秒后再触发，避免立即重排造成死循环。 */
    static final long MIN_RESCHEDULE_DELAY_MS = 1_000L;

    static final String REPEAT_NONE = "none";
    static final String REPEAT_DAILY = "daily";
    static final String REPEAT_WEEKLY = "weekly";

    /** 到点副文（标题 = 提醒标题）。 */
    static final String TEXT_DEFAULT_TITLE = "时间提醒";
    static final String TEXT_BODY_ONE_TIME = "时间提醒 · 时间到了";
    static final String TEXT_BODY_DAILY = "时间提醒 · 每日提醒";
    static final String TEXT_BODY_WEEKLY = "时间提醒 · 每周提醒";

    static final String MODE_EXACT = "exact";
    static final String MODE_INEXACT = "inexact";
    static final String MODE_NONE = "none";

    private ReminderCapsuleScheduler() {}

    // ==================================================================
    // 数据模型
    // ==================================================================

    /** 一条时间提醒事件。{@code datetime} 保留原始本地时间字符串，用于时区变化后重算。 */
    public static final class Event {
        public final String id;
        public final String title;
        public final String datetime;
        public final String repeat;
        /** 下一次触发时间（epoch 毫秒）；一次性事件消费后不再保留。 */
        public long nextAt;

        Event(String id, String title, String datetime, String repeat, long nextAt) {
            this.id = id == null ? "" : id;
            this.title = title == null ? "" : title;
            this.datetime = datetime == null ? "" : datetime;
            this.repeat = repeat == null ? REPEAT_NONE : repeat;
            this.nextAt = Math.max(0L, nextAt);
        }
    }

    /** {@link #sync} 的返回值（由 {@link OverlayPlugin} 转成 JS 对象）。 */
    static final class SyncResult {
        int scheduled;
        long nextTriggerAt;
    }

    // ==================================================================
    // 对外入口（OverlayPlugin / Receiver 使用）
    // ==================================================================

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 最近一次成功排程的闹钟触发时间；0 表示当前没有排程。 */
    static long nextAlarmAt(Context context) {
        if (context == null) {
            return 0L;
        }
        try {
            return prefs(context).getLong(KEY_NEXT_ALARM_AT, 0L);
        } catch (Exception ignored) {
            return 0L;
        }
    }

    /**
     * 全量替换提醒事件并重排闹钟（JS {@code syncReminderCapsules} 的落点）。
     *
     * <p>非法项（非对象、缺 id、datetime 无法解析）与已过期的一次性事件会被跳过；
     * 每天/每周事件总是重算为「严格晚于当前时间」的下一次；空列表清空事件并取消闹钟。
     * 本方法不抛异常：任何失败都退化为 {@code {scheduled:0, nextTriggerAt:0}}。</p>
     */
    static SyncResult sync(Context context, JSONArray reminders) {
        SyncResult result = new SyncResult();
        if (context == null) {
            return result;
        }
        try {
            long now = System.currentTimeMillis();
            TimeZone zone = TimeZone.getDefault();
            List<Event> events = Schedule.buildEvents(reminders, now, zone);
            saveEvents(context, events);
            if (events.isEmpty()) {
                cancelAlarm(context);
                return result;
            }
            scheduleNext(context);
            result.scheduled = events.size();
            result.nextTriggerAt = nextAlarmAt(context);
            return result;
        } catch (Exception error) {
            return result;
        }
    }

    /** 清空全部提醒事件并取消闹钟（测试清理 / 关闭功能时使用）。 */
    static void cancelAll(Context context) {
        if (context == null) {
            return;
        }
        try {
            saveEvents(context, new ArrayList<Event>());
        } catch (Exception ignored) {
            // 忽略：即使写失败也继续取消闹钟。
        }
        cancelAlarm(context);
    }

    /**
     * 重新读取已存事件并设置下一次闹钟（幂等）。
     * 列表为空 / 事件全部无效时取消闹钟；下一次触发严格晚于当前时间。
     */
    static void scheduleNext(Context context) {
        if (context == null) {
            return;
        }
        List<Event> events = loadEvents(context);
        if (events.isEmpty()) {
            cancelAlarm(context);
            return;
        }
        long now = System.currentTimeMillis();
        long earliest = 0L;
        for (Event event : events) {
            if (event.nextAt <= 0L) {
                continue;
            }
            if (earliest == 0L || event.nextAt < earliest) {
                earliest = event.nextAt;
            }
        }
        if (earliest <= 0L) {
            cancelAlarm(context);
            return;
        }
        long triggerAt = Math.max(earliest, now + MIN_RESCHEDULE_DELAY_MS);
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            record(context, 0L, MODE_NONE);
            return;
        }
        PendingIntent pendingIntent = buildAlarmIntent(context);
        boolean exactAllowed = WidgetRefreshScheduler.canScheduleExactAlarms(context);
        try {
            if (exactAllowed) {
                // setExactAndAllowWhileIdle：精确到点（Doze 下允许触发）；需要 SCHEDULE_EXACT_ALARM 已允许。
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                );
                record(context, triggerAt, MODE_EXACT);
            } else {
                // 降级：非精确闹钟，可能被系统延迟几分钟，但不需要精确闹钟权限、不会丢。
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent);
                record(context, triggerAt, MODE_INEXACT);
            }
        } catch (SecurityException revoked) {
            // 精确闹钟权限在检查与设置之间被撤销：降级非精确重排，不崩溃。
            try {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                );
                record(context, triggerAt, MODE_INEXACT);
            } catch (Exception fallbackError) {
                record(context, 0L, MODE_NONE);
            }
        } catch (Exception error) {
            // OEM 限制 / 系统服务异常：记录为未排程，下一次 sync/广播会继续尝试。
            record(context, 0L, MODE_NONE);
        }
    }

    /**
     * 自愈：按当前本地时区重新计算所有事件的 {@code nextAt}（丢弃过期一次性事件）并重排闹钟。
     * 由 {@link Receiver} 在开机、覆盖安装、改时间、换时区、跨日时调用。
     */
    static void reconcile(Context context) {
        if (context == null) {
            return;
        }
        try {
            long now = System.currentTimeMillis();
            List<Event> events = Schedule.parseStored(
                prefs(context).getString(KEY_EVENTS, "[]"),
                now,
                TimeZone.getDefault(),
                true
            );
            saveEvents(context, events);
            if (events.isEmpty()) {
                cancelAlarm(context);
                return;
            }
            scheduleNext(context);
        } catch (Exception ignored) {
            // 自愈失败不崩溃；下次广播/打开 App 再试。
        }
    }

    /**
     * 闹钟到点：消费/推进到点事件、先落盘再展示、最后重排下一次闹钟。
     * 由 {@link Receiver} 在收到 {@link #ACTION_ALARM} 时调用。
     */
    static void handleAlarm(Context context) {
        if (context == null) {
            return;
        }
        long now = System.currentTimeMillis();
        TimeZone zone = TimeZone.getDefault();
        List<Event> events = loadEvents(context);
        if (events.isEmpty()) {
            cancelAlarm(context);
            return;
        }
        List<Event> remaining = new ArrayList<>();
        List<Event> due = new ArrayList<>();
        for (Event event : events) {
            if (event.nextAt > 0L && event.nextAt <= now + FIRE_SLACK_MS) {
                due.add(event);
                if (!REPEAT_NONE.equals(event.repeat)) {
                    long next = Schedule.nextOccurrenceAfter(event.nextAt, event.repeat, now, zone);
                    if (next > 0L) {
                        event.nextAt = next;
                        remaining.add(event);
                    }
                }
            } else {
                remaining.add(event);
            }
        }
        // 先保存再展示：即使下面的通知/悬浮卡片抛异常或进程被杀，也不会重放同一条提醒。
        saveEvents(context, remaining);
        for (Event event : due) {
            fire(context, event);
        }
        scheduleNext(context);
    }

    /**
     * 展示一条到点提醒：按当前能力三选一。
     * 1. API 36+ 且系统胶囊（灵动岛）模式已开启 → 临时 Live Update 通知；
     * 2. 否则已授予悬浮窗权限且（自定义悬浮胶囊或悬浮提醒开启）→ 悬浮卡片；
     * 3. 否则跳过（系统通知仍由 LocalNotifications 负责）。
     */
    static void fire(Context context, Event event) {
        if (context == null || event == null) {
            return;
        }
        try {
            String title = event.title == null ? "" : event.title.trim();
            if (title.isEmpty()) {
                title = TEXT_DEFAULT_TITLE;
            }
            String body = Schedule.bodyForRepeat(event.repeat);
            if (Build.VERSION.SDK_INT >= 36 && OverlayScheduler.canRunSystemIsland(context)) {
                OverlayService.showTransientReminderCapsule(
                    context,
                    title,
                    body,
                    OverlayService.TRANSIENT_CAPSULE_DURATION_MS
                );
                return;
            }
            if (
                OverlayScheduler.canDrawOverlays(context) &&
                (OverlayScheduler.canRunCustomIsland(context) || OverlayScheduler.canRunReminder(context))
            ) {
                OverlayService.showReminder(context, title, body);
                return;
            }
        } catch (Exception ignored) {
            // 展示失败不影响已保存的后续事件与重排。
        }
    }

    // ==================================================================
    // 内部：偏好/闹钟读写
    // ==================================================================

    private static List<Event> loadEvents(Context context) {
        try {
            return Schedule.parseStored(
                prefs(context).getString(KEY_EVENTS, "[]"),
                System.currentTimeMillis(),
                TimeZone.getDefault(),
                false
            );
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private static void saveEvents(Context context, List<Event> events) {
        List<Event> sorted = Schedule.sortAndCap(events);
        prefs(context)
            .edit()
            .putString(KEY_EVENTS, Schedule.eventsToJson(sorted))
            .apply();
    }

    private static void record(Context context, long triggerAt, String mode) {
        try {
            prefs(context)
                .edit()
                .putLong(KEY_NEXT_ALARM_AT, Math.max(0L, triggerAt))
                .putString(KEY_SCHEDULED_MODE, mode == null ? MODE_NONE : mode)
                .apply();
        } catch (Exception ignored) {
            // 忽略：诊断字段写失败不影响闹钟本身。
        }
    }

    private static PendingIntent buildAlarmIntent(Context context) {
        Intent intent = new Intent(context, ReminderCapsuleScheduler.Receiver.class);
        intent.setAction(ACTION_ALARM);
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_ALARM,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static void cancelAlarm(Context context) {
        if (context == null) {
            return;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager != null) {
            try {
                alarmManager.cancel(buildAlarmIntent(context));
            } catch (Exception ignored) {
                // 取消失败不影响主流程；后续 scheduleNext/cancelAll 会继续尝试。
            }
        }
        record(context, 0L, MODE_NONE);
    }

    // ==================================================================
    // 系统广播 / 通知动作接收器
    // ==================================================================

    /**
     * 时间提醒胶囊的广播接收器。
     *
     * <p>Manifest 中声明 {@code exported="false"}，只接收系统受保护广播（BOOT_COMPLETED /
     * MY_PACKAGE_REPLACED / TIME_SET / TIMEZONE_CHANGED / DATE_CHANGED）与显式 PendingIntent
     * （闹钟、临时胶囊的「点击打开」与「知道了」）。其他应用无法伪造触发。</p>
     *
     * <p>整个 {@code onReceive} 包在 try/catch 中：提醒胶囊是辅助能力，任何异常都不应让系统
     * 广播处理崩溃；下一次闹钟/打开 App 会自愈。</p>
     */
    public static class Receiver extends BroadcastReceiver {

        @Override
        public void onReceive(Context context, Intent intent) {
            if (context == null || intent == null) {
                return;
            }
            String action = intent.getAction();
            if (action == null) {
                return;
            }
            try {
                if (OverlayService.ACTION_TRANSIENT_DISMISS.equals(action)) {
                    // 临时胶囊的「知道了」：只取消通知，不打开 App。
                    OverlayService.cancelTransientReminderCapsule(context);
                    return;
                }
                if (OverlayService.ACTION_TRANSIENT_OPEN.equals(action)) {
                    // 临时胶囊点击：先取消通知，再打开 App（通知 PendingIntent 触发的广播
                    // 享有后台启动 Activity 豁免）。
                    OverlayService.cancelTransientReminderCapsule(context);
                    OverlayService.openAppFromReceiver(context);
                    return;
                }
                if (ACTION_ALARM.equals(action)) {
                    handleAlarm(context);
                    return;
                }
                if (
                    Intent.ACTION_BOOT_COMPLETED.equals(action) ||
                    Intent.ACTION_MY_PACKAGE_REPLACED.equals(action) ||
                    Intent.ACTION_TIME_CHANGED.equals(action) ||
                    Intent.ACTION_TIMEZONE_CHANGED.equals(action) ||
                    Intent.ACTION_DATE_CHANGED.equals(action)
                ) {
                    reconcile(context);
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
     * 时间提醒的纯计算模型：解析本地时间、计算下一次触发点、推进重复周期、序列化。
     *
     * <p>不调用任何 Android API，只依赖 {@code org.json} 与 {@code java.util}；
     * 可在普通 JVM 上用 javac/java 直接跑单元测试（见 {@code .research/reminder-capsule}）。</p>
     */
    public static final class Schedule {

        private static final long INVALID = -1L;
        private static final int MAX_LOOP = 200_000;

        private Schedule() {}

        private static final Comparator<Event> EVENT_ORDER = new Comparator<Event>() {
            @Override
            public int compare(Event a, Event b) {
                if (a.nextAt != b.nextAt) {
                    return a.nextAt < b.nextAt ? -1 : 1;
                }
                return a.id.compareTo(b.id);
            }
        };

        /**
         * 校验并构造事件列表（全量替换用）。非法项/过期一次性事件返回 null 被跳过；
         * 同一 id 只保留第一条有效项；结果按 {@code nextAt} 升序并截断到 {@link #MAX_EVENTS}。
         */
        public static List<Event> buildEvents(
            JSONArray reminders,
            long nowMillis,
            TimeZone tz
        ) {
            TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
            List<Event> events = new ArrayList<>();
            if (reminders == null) {
                return events;
            }
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < reminders.length(); i++) {
                JSONObject item = reminders.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                Event event = eventFrom(item, nowMillis, zone, true);
                if (event == null || seen.contains(event.id)) {
                    continue;
                }
                seen.add(event.id);
                events.add(event);
            }
            return sortAndCap(events);
        }

        /**
         * 解析已存储的事件 JSON。
         *
         * @param recompute true = 按当前时间/时区从 datetime+repeat 重算 nextAt（用于 reconcile）；
         *                  false = 优先沿用已存的 nextAt（用于到点/重排，避免把刚到期的事件算到下一次）。
         */
        public static List<Event> parseStored(
            String json,
            long nowMillis,
            TimeZone tz,
            boolean recompute
        ) {
            TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
            List<Event> events = new ArrayList<>();
            String raw = json == null ? "" : json.trim();
            if (raw.isEmpty() || !raw.startsWith("[")) {
                return events;
            }
            try {
                JSONArray array = new JSONArray(raw);
                Set<String> seen = new HashSet<>();
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    Event event = eventFrom(item, nowMillis, zone, recompute);
                    if (event == null || seen.contains(event.id)) {
                        continue;
                    }
                    seen.add(event.id);
                    events.add(event);
                }
            } catch (Exception ignored) {
                // 坏 JSON 按空列表处理：绝不因为一条脏数据让整个提醒调度崩溃。
            }
            return sortAndCap(events);
        }

        private static Event eventFrom(
            JSONObject item,
            long nowMillis,
            TimeZone zone,
            boolean recompute
        ) {
            String id = text(item, "id");
            if (id.isEmpty()) {
                return null;
            }
            String title = text(item, "title");
            if (title.isEmpty()) {
                title = TEXT_DEFAULT_TITLE;
            }
            String datetime = text(item, "datetime");
            String repeat = normalizeRepeat(text(item, "repeat"));
            long nextAt;
            if (recompute) {
                nextAt = computeNextAt(datetime, repeat, nowMillis, zone);
                if (nextAt <= 0L) {
                    return null;
                }
            } else {
                nextAt = optLong(item, "nextAt", 0L);
                if (nextAt <= 0L) {
                    nextAt = computeNextAt(datetime, repeat, nowMillis, zone);
                }
                if (nextAt <= 0L) {
                    return null;
                }
            }
            return new Event(id, title, datetime, repeat, nextAt);
        }

        /** 按 nextAt 升序、id 次序排序，并截断到 {@link #MAX_EVENTS}；返回新列表。 */
        public static List<Event> sortAndCap(List<Event> events) {
            List<Event> copy = new ArrayList<>();
            if (events != null) {
                for (Event event : events) {
                    if (event != null) {
                        copy.add(event);
                    }
                }
            }
            Collections.sort(copy, EVENT_ORDER);
            if (copy.size() > MAX_EVENTS) {
                return new ArrayList<>(copy.subList(0, MAX_EVENTS));
            }
            return copy;
        }

        /** 事件列表 → 存储 JSON 字符串。 */
        public static String eventsToJson(List<Event> events) {
            JSONArray array = new JSONArray();
            if (events != null) {
                for (Event event : events) {
                    if (event == null) {
                        continue;
                    }
                    try {
                        JSONObject item = new JSONObject();
                        item.put("id", event.id);
                        item.put("title", event.title);
                        item.put("datetime", event.datetime);
                        item.put("repeat", event.repeat);
                        item.put("nextAt", event.nextAt);
                        array.put(item);
                    } catch (Exception ignored) {
                        // 单条序列化失败只跳过该条。
                    }
                }
            }
            return array.toString();
        }

        /** 归一化 repeat：仅 daily / weekly 生效，其余（none/空/未知）一律按一次性处理。 */
        public static String normalizeRepeat(String repeat) {
            if (repeat == null) {
                return REPEAT_NONE;
            }
            String value = repeat.trim().toLowerCase(Locale.ROOT);
            if (REPEAT_DAILY.equals(value)) {
                return REPEAT_DAILY;
            }
            if (REPEAT_WEEKLY.equals(value)) {
                return REPEAT_WEEKLY;
            }
            return REPEAT_NONE;
        }

        /** repeat → 到点副文：「时间提醒 · 时间到了/每日提醒/每周提醒」。 */
        public static String bodyForRepeat(String repeat) {
            String normalized = normalizeRepeat(repeat);
            if (REPEAT_DAILY.equals(normalized)) {
                return TEXT_BODY_DAILY;
            }
            if (REPEAT_WEEKLY.equals(normalized)) {
                return TEXT_BODY_WEEKLY;
            }
            return TEXT_BODY_ONE_TIME;
        }

        /**
         * 解析本地日期时间字符串为 epoch 毫秒；无法解析返回 -1。
         *
         * <p>支持：{@code yyyy-MM-dd'T'HH:mm}、{@code yyyy-MM-dd'T'HH:mm:ss}、
         * {@code yyyy-MM-dd HH:mm}、{@code yyyy-MM-dd HH:mm:ss}、{@code yyyy-MM-dd}（00:00）。
         * 按传入时区（本地时区）解释；非法日期（如 2 月 30 日）/越界时间一律拒绝。</p>
         */
        public static long parseDateTime(String datetime, TimeZone tz) {
            if (datetime == null) {
                return INVALID;
            }
            String text = datetime.trim();
            if (text.isEmpty()) {
                return INVALID;
            }
            int sep = text.indexOf('T');
            if (sep < 0) {
                sep = text.indexOf(' ');
            }
            String datePart;
            String timePart = "";
            if (sep < 0) {
                datePart = text;
            } else {
                datePart = text.substring(0, sep).trim();
                timePart = text.substring(sep + 1).trim();
            }
            String[] dateFields = datePart.split("-", -1);
            if (dateFields.length != 3) {
                return INVALID;
            }
            int year = parseDigits(dateFields[0], 4, 4);
            int month = parseDigits(dateFields[1], 1, 2);
            int day = parseDigits(dateFields[2], 1, 2);
            if (
                year < 1970 ||
                year > 9999 ||
                month < 1 ||
                month > 12 ||
                day < 1 ||
                day > daysInMonth(year, month)
            ) {
                return INVALID;
            }
            int hour = 0;
            int minute = 0;
            int second = 0;
            if (sep >= 0 && !timePart.isEmpty()) {
                String[] timeFields = timePart.split(":", -1);
                if (timeFields.length < 2 || timeFields.length > 3) {
                    return INVALID;
                }
                hour = parseDigits(timeFields[0], 1, 2);
                minute = parseDigits(timeFields[1], 1, 2);
                second = timeFields.length == 3 ? parseDigits(timeFields[2], 1, 2) : 0;
                if (hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59) {
                    return INVALID;
                }
            }
            TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
            Calendar cal = Calendar.getInstance(zone);
            cal.clear();
            cal.set(year, month - 1, day, hour, minute, second);
            return cal.getTimeInMillis();
        }

        /**
         * 计算下一次触发时间（epoch 毫秒），保证严格晚于 {@code nowMillis}；无法得到返回 0。
         * <ul>
         *   <li>一次性：datetime 必须在未来，否则视为过期返回 0（跳过）；</li>
         *   <li>每天：只取 datetime 的本地<b>时分秒</b>，从<b>今天</b>的同名时刻开始；若已过/恰好
         *       到点则推进 1 天（与前端 {@code nextTriggerDate} / LocalNotifications 的 on 规则
         *       对齐，datetime 里选的未来日期不作为首次日期）；</li>
         *   <li>每周：只取 datetime 的本地<b>星期几 + 时分秒</b>，从<b>本周（含今天）</b>的目标
         *       星期几开始；若已过/恰好到点则推进 7 天（同样不使用 datetime 里的未来日期）；</li>
         *   <li>推进用 {@link Calendar#add} 而不是固定毫秒数，跨夏令时仍保持本地墙钟时间。</li>
         * </ul>
         */
        public static long computeNextAt(
            String datetime,
            String repeat,
            long nowMillis,
            TimeZone tz
        ) {
            TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
            long base = parseDateTime(datetime, zone);
            if (base < 0L) {
                return 0L;
            }
            String normalized = normalizeRepeat(repeat);
            if (REPEAT_NONE.equals(normalized)) {
                return base > nowMillis ? base : 0L;
            }
            // 重复提醒只继承 datetime 的「时分秒」（每天）或「星期几 + 时分秒」（每周），
            // 日期不参与首触发：与 JS nextTriggerDate 的语义保持一致。
            Calendar anchor = Calendar.getInstance(zone);
            anchor.setTimeInMillis(base);
            Calendar candidate = Calendar.getInstance(zone);
            candidate.setTimeInMillis(nowMillis);
            candidate.set(Calendar.HOUR_OF_DAY, anchor.get(Calendar.HOUR_OF_DAY));
            candidate.set(Calendar.MINUTE, anchor.get(Calendar.MINUTE));
            candidate.set(Calendar.SECOND, anchor.get(Calendar.SECOND));
            candidate.set(Calendar.MILLISECOND, 0);
            boolean weekly = REPEAT_WEEKLY.equals(normalized);
            if (weekly) {
                int dayDelta =
                    (anchor.get(Calendar.DAY_OF_WEEK) - candidate.get(Calendar.DAY_OF_WEEK) + 7) % 7;
                candidate.add(Calendar.DAY_OF_YEAR, dayDelta);
            }
            if (candidate.getTimeInMillis() <= nowMillis) {
                candidate.add(Calendar.DAY_OF_YEAR, weekly ? 7 : 1);
            }
            return candidate.getTimeInMillis();
        }

        /**
         * 已触发的一次性/重复事件推进到下一次：从本次触发点 {@code occurrenceAt} 起按本地日历加
         * 1 天/7 天，直到严格晚于 {@code nowMillis}。一次性事件返回 0（不再重排）。
         * 用于闹钟到点后（{@link #handleAlarm}），也用于处理闹钟迟到/设备休眠多日的情况。
         */
        public static long nextOccurrenceAfter(
            long occurrenceAt,
            String repeat,
            long nowMillis,
            TimeZone tz
        ) {
            String normalized = normalizeRepeat(repeat);
            if (REPEAT_NONE.equals(normalized) || occurrenceAt <= 0L) {
                return 0L;
            }
            TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
            Calendar cal = Calendar.getInstance(zone);
            cal.setTimeInMillis(occurrenceAt);
            int step = REPEAT_WEEKLY.equals(normalized) ? 7 : 1;
            for (int i = 0; i < MAX_LOOP; i++) {
                cal.add(Calendar.DAY_OF_YEAR, step);
                long candidate = cal.getTimeInMillis();
                if (candidate > nowMillis) {
                    return candidate;
                }
            }
            return 0L;
        }

        // ----------------------------------------------------------------
        // 解析工具
        // ----------------------------------------------------------------

        private static int parseDigits(String value, int minLen, int maxLen) {
            if (value == null) {
                return -1;
            }
            int len = value.length();
            if (len < minLen || len > maxLen) {
                return -1;
            }
            for (int i = 0; i < len; i++) {
                char c = value.charAt(i);
                if (c < '0' || c > '9') {
                    return -1;
                }
            }
            try {
                return Integer.parseInt(value);
            } catch (Exception ignored) {
                return -1;
            }
        }

        private static int daysInMonth(int year, int month) {
            switch (month) {
                case 2:
                    boolean leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
                    return leap ? 29 : 28;
                case 4:
                case 6:
                case 9:
                case 11:
                    return 30;
                default:
                    return 31;
            }
        }

        private static String text(JSONObject item, String key) {
            Object value = item.opt(key);
            if (value == null || value == JSONObject.NULL) {
                return "";
            }
            String result = value instanceof String ? (String) value : String.valueOf(value);
            return result == null ? "" : result.trim();
        }

        private static long optLong(JSONObject item, String key, long fallback) {
            Object value = item.opt(key);
            if (value instanceof Number) {
                double numeric = ((Number) value).doubleValue();
                if (!Double.isNaN(numeric) && !Double.isInfinite(numeric)) {
                    return (long) numeric;
                }
                return fallback;
            }
            if (value instanceof String) {
                try {
                    return Long.parseLong(((String) value).trim());
                } catch (Exception ignored) {
                    return fallback;
                }
            }
            return fallback;
        }
    }
}
