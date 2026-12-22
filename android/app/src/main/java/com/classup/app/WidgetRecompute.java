package com.classup.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.TimeZone;

/**
 * 小组件纯 Java 重算与后台刷新规划逻辑。
 *
 * <p><b>为什么单独成类：</b>本类不依赖任何 Android API（只用 {@code org.json} 与
 * {@code java.util}），因此可以在普通 JVM 上用 {@code javac/java} 直接跑单元测试，
 * 不需要启动模拟器或 Gradle。{@link ScheduleWidgetProvider} 负责把结果映射到
 * {@code RemoteViews}，{@link WidgetRefreshScheduler} 负责把 {@link #nextRefreshAt}
 * 设置成 AlarmManager 闹钟；两处都只做很薄的适配。</p>
 *
 * <p><b>数据契约：</b>{@code payload} 是前端 {@code buildWidgetData} 生成的 JSON。
 * - 新 payload（1.3+）：{@code date} 为本地日期 {@code yyyy-MM-dd}，
 *   {@code todayCourses} 为今天全部课程（含已结束），每项含 {@code name/room/group/time/
 *   startMinutes/endMinutes}。原生据此按“当前本地时间”重算状态、计数、进度与空状态。
 * - 旧 payload（1.2 及以前）：没有 {@code todayCourses}，{@code date} 为 {@code MM/DD}；
 *   此时完全回退到旧字段渲染，行为与旧版一致（无法判断是否跨日，这是旧数据的固有限制）。
 * - 日期不匹配：新 payload 的 {@code date} 与当前本地日期不同时进入 stale 模式，
 *   不展示过期课程，提示“打开 App 更新今日课程”。</p>
 *
 * <p><b>业务语义与前端保持一致：</b>
 * - 课程状态：{@code now >= end → ended}，{@code now >= start → ongoing}，否则 upcoming；
 * - 剩余课程：{@code end > now} 的课程（进行中计入剩余，与 {@code src/schedule.ts} 一致）；
 * - 今日课程时长进度：总时长 = Σ(结束-开始)，已过时长 = Σ(clamp(now - 开始, 0, 时长))，
 *   四舍五入为 0–100 的整数百分比；课间不计入进度；</p>
 *
 * <p><b>调度规划：</b>{@link #nextRefreshAt} 计算下一次刷新时间：
 * - 低功耗（默认）：下一个课程开始/结束边界（+3 秒误差保护）、下一个本地 00:01（跨日刷新）、
 *   以及 6 小时兜底周期三者取最早；
 * - 高精度：在低功耗基础上，若当前有进行中课程，额外每分钟（对齐到 :01）刷新一次进度；
 *   （高精度只缩短“边界/进度”的响应时间，兜底周期仍为 6 小时，避免无意义的空闲唤醒。）
 * - 所有候选都必须严格晚于 now；边界触发时间 = 边界 + 3 秒，避免闹钟早到几毫秒时重复命中同一
 *   边界造成循环；即使被提前触发一次，下一次候选也会推进到下一分钟/下一节课边界，不会死循环。</p>
 */
public final class WidgetRecompute {

    /** 高精度模式：进行中课程期间每分钟 tick 的秒偏移（对齐到 hh:mm:01）。 */
    static final long MINUTE_TICK_OFFSET_MS = 1_000L;
    /**
     * 课程边界触发时间相对边界时刻的偏移：边界后 3 秒。
     * 既保证状态已经真正切换（now >= start/end），也避免闹钟早到几毫秒时反复命中同一时刻。
     */
    static final long BOUNDARY_SLACK_MS = 3_000L;
    /**
     * 兜底周期：即使没有课程边界/跨日（例如空课日、旧 payload、stale payload），
     * 也最多 6 小时刷新一次，用于系统漏发广播/时间异常后的自愈。低功耗与高精度共用。
     */
    static final long FALLBACK_INTERVAL_MS = 6L * 60L * 60L * 1000L;
    /** 极端情况下（计算异常/时钟回拨）至少 1 分钟后再试，避免立即重排死循环。 */
    static final long RETRY_GUARD_MS = 60L * 1000L;

    static final String[] WEEKDAY_NAMES = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    static final String STATUS_ONGOING = "进行中";
    static final String STATUS_UPCOMING = "未开始";
    static final String STATUS_ENDED = "已结束";

    static final String TEXT_ROOM_FALLBACK = "教室待定";
    static final String TEXT_GROUP_FALLBACK = "课程";
    static final String TEXT_NAME_FALLBACK = "未命名课程";
    static final String TEXT_WEEK_UNSET = "未设置校历";
    static final String TEXT_NO_DATA = "暂无课程数据";
    static final String TEXT_EMPTY_DEFAULT = "今天没有课";
    static final String TEXT_ALL_DONE = "今天的课已全部上完";
    /** 日期不匹配（跨日）时的提示：不展示过期课程，引导用户打开 App 刷新今日课表。 */
    static final String TEXT_STALE_EMPTY = "打开 App 更新今日课程";
    static final String TEXT_STALE_REMAINING = "今日课程待更新";
    static final String TEXT_STALE_PROGRESS = "待更新";
    static final String TEXT_STALE_WEEK = "待更新";

    private static final int MAX_MINUTES_OF_DAY = 24 * 60;

    private WidgetRecompute() {}

    /** 一门今天的课程（原生重算只需要起止分钟与展示字段）。 */
    public static final class Course {
        public final String name;
        public final String room;
        public final String group;
        public final String time;
        public final int startMinutes;
        public final int endMinutes;

        Course(
            String name,
            String room,
            String group,
            String time,
            int startMinutes,
            int endMinutes
        ) {
            this.name = name;
            this.room = room;
            this.group = group;
            this.time = time;
            this.startMinutes = startMinutes;
            this.endMinutes = endMinutes;
        }
    }

    /** 小组件主体的一行（最多展示两行，由 Provider 截断）。 */
    public static final class Row {
        public final String group;
        public final String name;
        public final String meta;

        Row(String group, String name, String meta) {
            this.group = group;
            this.name = name;
            this.meta = meta;
        }
    }

    /** 一次渲染所需的全部文案与数值（已 clamp、已格式化，Provider 直接 setText）。 */
    public static final class RenderModel {
        /** 日期不匹配（payload 不是今天的） */
        public final boolean stale;
        /** 是否按 todayCourses 原始数据重算 */
        public final boolean recomputed;
        /** 是否走旧 payload 回退渲染 */
        public final boolean legacy;
        public final String dateText;
        public final String weekText;
        public final String remainingText;
        public final String progressText;
        public final String emptyText;
        public final int progress;
        public final int remainingCount;
        public final int doneCount;
        public final int totalCount;
        public final List<Row> rows;
        /** 第一门未结束课程的教室号，作为整块小组件的水印背景；没有可用教室时为空。 */
        public final String watermarkRoom;

        RenderModel(
            boolean stale,
            boolean recomputed,
            boolean legacy,
            String dateText,
            String weekText,
            String remainingText,
            String progressText,
            String emptyText,
            int progress,
            int remainingCount,
            int doneCount,
            int totalCount,
            List<Row> rows,
            String watermarkRoom
        ) {
            this.stale = stale;
            this.recomputed = recomputed;
            this.legacy = legacy;
            this.dateText = dateText;
            this.weekText = weekText;
            this.remainingText = remainingText;
            this.progressText = progressText;
            this.emptyText = emptyText;
            this.progress = progress;
            this.remainingCount = remainingCount;
            this.doneCount = doneCount;
            this.totalCount = totalCount;
            this.rows = rows == null ? Collections.<Row>emptyList() : rows;
            this.watermarkRoom = watermarkRoom == null ? "" : watermarkRoom;
        }
    }

    /** 解析结果：包含原始 JSON 与可选的原始课程列表。 */
    private static final class ParsedPayload {
        final JSONObject data;
        /** todayCourses 可用（数组存在且为空，或至少有一条有效记录） */
        boolean rawMode;
        String isoDate = "";
        List<Course> courses = new ArrayList<>();
        /** 1.5.2 payload 是否携带了可用的明天课程（即使明天没课也有效）。 */
        boolean hasTomorrow;
        String tomorrowDate = "";
        String tomorrowWeekLabel = "";
        String tomorrowEmptyText = "";
        List<Course> tomorrowCourses = new ArrayList<>();

        ParsedPayload(JSONObject data) {
            this.data = data;
        }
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
     * 按给定时刻（本地时区）重算小组件应显示的全部内容。
     *
     * @param payloadJson    SharedPreferences 中的 payload 字符串；null/空/坏 JSON 均按空状态处理
     * @param legacyProgress 旧字段 progress（0–100）；仅在旧 payload 回退时使用
     * @param nowMillis      当前时间戳（毫秒）
     * @param tz             设备本地时区；null 时使用默认时区
     */
    public static RenderModel render(
        String payloadJson,
        int legacyProgress,
        long nowMillis,
        TimeZone tz
    ) {
        TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
        Calendar cal = Calendar.getInstance(zone);
        cal.setTimeInMillis(nowMillis);
        ParsedPayload parsed = parsePayload(payloadJson);

        if (parsed.rawMode) {
            String todayIso = formatIsoDate(cal);
            if (parsed.isoDate.equals(todayIso)) {
                return recomputedModel(cal, parsed, false);
            }
            if (parsed.hasTomorrow && parsed.tomorrowDate.equals(todayIso)) {
                return recomputedModel(cal, parsed, true);
            }
            return staleModel(cal);
        }
        return legacyModel(cal, parsed.data, legacyProgress);
    }

    private static RenderModel staleModel(Calendar cal) {
        // 日期已变化：payload 里只有昨天的课程，不能继续展示；标题用今天真实日期，内容提示打开 App。
        return new RenderModel(
            true,
            false,
            false,
            weekdayName(cal) + " · " + formatMonthDay(cal),
            TEXT_STALE_WEEK,
            TEXT_STALE_REMAINING,
            TEXT_STALE_PROGRESS,
            TEXT_STALE_EMPTY,
            0,
            0,
            0,
            0,
            Collections.<Row>emptyList(),
            ""
        );
    }

    private static RenderModel recomputedModel(
        Calendar cal,
        ParsedPayload parsed,
        boolean useTomorrowAsToday
    ) {
        double nowMinutes = minutesOfDay(cal);
        List<Row> rows = new ArrayList<>();
        String watermarkRoom = "";
        int totalMinutes = 0;
        double elapsedMinutes = 0.0;
        List<Course> sourceCourses = useTomorrowAsToday ? parsed.tomorrowCourses : parsed.courses;

        for (Course course : sourceCourses) {
            int duration = Math.max(0, course.endMinutes - course.startMinutes);
            totalMinutes += duration;
            if (duration > 0) {
                double before = nowMinutes - course.startMinutes;
                if (before > 0.0) {
                    elapsedMinutes += Math.min(duration, before);
                }
            }
            if (nowMinutes >= course.endMinutes) {
                continue; // 已结束课程不进入主体列表，但计入 doneCount/totalCount 与进度
            }
            boolean ongoing = nowMinutes >= course.startMinutes;
            String prefix = ongoing ? STATUS_ONGOING : STATUS_UPCOMING;
            String group = course.group.isEmpty() ? TEXT_GROUP_FALLBACK : course.group;
            String name = course.name.isEmpty() ? TEXT_NAME_FALLBACK : course.name;
            String room = course.room.isEmpty() ? TEXT_ROOM_FALLBACK : course.room;
            String time = course.time.isEmpty()
                ? formatClock(course.startMinutes) + "–" + formatClock(course.endMinutes)
                : course.time;
            // 教室不再挤在行尾：第一门未结束课程的教室会作为整块背景水印。
            if (rows.isEmpty() && !room.isEmpty() && !TEXT_ROOM_FALLBACK.equals(room)) {
                watermarkRoom = room;
            }
            String meta = prefix + " · " + time;
            rows.add(new Row(group, name, meta));
        }

        int total = sourceCourses.size();
        int remaining = rows.size();
        int done = total - remaining;
        int progress = 0;
        if (totalMinutes > 0) {
            progress = (int) Math.round((elapsedMinutes / totalMinutes) * 100.0);
            progress = Math.max(0, Math.min(100, progress));
        }

        String emptyText;
        if (total == 0) {
            // 新 payload 里空课原因由前端写入 emptyText（“今天没有课”/“不在教学周内”）。
            String provided = useTomorrowAsToday
                ? parsed.tomorrowEmptyText
                : optText(parsed.data, "emptyText", "");
            emptyText = provided.isEmpty() ? TEXT_EMPTY_DEFAULT : provided;
        } else if (remaining == 0) {
            emptyText = TEXT_ALL_DONE;
        } else {
            emptyText = "";
        }

        // 今天有课且全部结束：立即切到明天课程预览，而不是等到 00:01。
        // 若当前已经是 payload 的明天，则 useTomorrowAsToday=true，不再继续切后天（没有数据）。
        if (!useTomorrowAsToday && remaining == 0 && total > 0 && parsed.hasTomorrow) {
            return tomorrowPreviewModel(cal, parsed);
        }

        String weekLabel = useTomorrowAsToday
            ? parsed.tomorrowWeekLabel
            : optText(parsed.data, "weekLabel", "");
        String weekText = weekLabel.isEmpty() ? TEXT_WEEK_UNSET : weekLabel;

        return new RenderModel(
            false,
            true,
            false,
            weekdayName(cal) + " · " + formatMonthDay(cal),
            weekText,
            "今日剩余 " + remaining + " 节",
            "已上 " + done + "/" + total + " · " + progress + "%",
            emptyText,
            progress,
            remaining,
            done,
            total,
            rows,
            watermarkRoom
        );
    }

    /** 今天课程全部结束后立刻展示“明天的课”：日期/周次切到明天，全部按未开始预览。 */
    private static RenderModel tomorrowPreviewModel(Calendar cal, ParsedPayload parsed) {
        List<Row> rows = new ArrayList<>();
        String watermarkRoom = "";
        for (Course course : parsed.tomorrowCourses) {
            String group = course.group.isEmpty() ? TEXT_GROUP_FALLBACK : course.group;
            String name = course.name.isEmpty() ? TEXT_NAME_FALLBACK : course.name;
            String room = course.room.isEmpty() ? TEXT_ROOM_FALLBACK : course.room;
            String time = course.time.isEmpty()
                ? formatClock(course.startMinutes) + "–" + formatClock(course.endMinutes)
                : course.time;
            if (rows.isEmpty() && !room.isEmpty() && !TEXT_ROOM_FALLBACK.equals(room)) {
                watermarkRoom = room;
            }
            rows.add(new Row(group, name, STATUS_UPCOMING + " · " + time));
        }

        int total = rows.size();
        String provided = parsed.tomorrowEmptyText;
        String emptyText = total > 0
            ? ""
            : (provided.isEmpty() ? "明天没有课" : provided);
        String weekText = parsed.tomorrowWeekLabel.isEmpty()
            ? TEXT_WEEK_UNSET
            : parsed.tomorrowWeekLabel;

        Calendar tomorrow = (Calendar) cal.clone();
        tomorrow.add(Calendar.DAY_OF_YEAR, 1);
        return new RenderModel(
            false,
            true,
            false,
            weekdayName(tomorrow) + " · " + formatMonthDay(tomorrow),
            weekText,
            "明日剩余 " + total + " 节",
            "已上 0/" + total + " · 0%",
            emptyText,
            0,
            total,
            0,
            total,
            rows,
            watermarkRoom
        );
    }

    /**
     * 旧 payload 回退：完全复刻 1.2 的渲染规则（只展示旧字段，不重算时间）。
     * 旧 payload 没有完整日期，无法判断是否跨日；这是兼容旧数据的已知限制。
     */
    private static RenderModel legacyModel(Calendar cal, JSONObject data, int legacyProgress) {
        String weekday = optText(data, "weekday", "");
        String rawDate = optText(data, "date", "");
        String dateLabel = optText(data, "dateLabel", "");
        String displayDate = !dateLabel.isEmpty()
            ? dateLabel
            : isIsoDate(rawDate)
                ? formatMonthDayFromIso(rawDate)
                : rawDate;
        String dateText = weekday;
        if (!displayDate.isEmpty()) {
            dateText = weekday.isEmpty() ? displayDate : weekday + " · " + displayDate;
        }
        if (dateText.isEmpty()) {
            dateText = "ClassUp";
        }

        String weekLabel = optText(data, "weekLabel", "");
        String weekText = weekLabel.isEmpty() ? TEXT_WEEK_UNSET : weekLabel;
        String emptyText = optText(data, "emptyText", TEXT_NO_DATA);
        if (emptyText.isEmpty()) {
            emptyText = TEXT_EMPTY_DEFAULT;
        }
        int remainingCount = Math.max(0, data.optInt("remainingCount", 0));
        int doneCount = Math.max(0, data.optInt("doneCount", 0));
        int totalCount = Math.max(0, data.optInt("totalCount", 0));
        int progress = Math.max(0, Math.min(100, legacyProgress));

        List<Row> rows = new ArrayList<>();
        String watermarkRoom = "";
        JSONArray courses = data.optJSONArray("courses");
        if (courses != null) {
            for (int i = 0; i < courses.length(); i++) {
                JSONObject course = courses.optJSONObject(i);
                if (course == null) {
                    continue;
                }
                String group = optText(course, "group", "");
                String name = optText(course, "name", "");
                String time = optText(course, "time", "");
                String room = optText(course, "room", "");
                String status = optText(course, "status", "upcoming");
                // 旧版只在“进行中”前加前缀；未开始课程没有前缀，保持旧观感。
                StringBuilder meta = new StringBuilder();
                if ("ongoing".equals(status)) {
                    meta.append(STATUS_ONGOING).append(" · ");
                }
                meta.append(time);
                if (rows.isEmpty() && !room.isEmpty() && !TEXT_ROOM_FALLBACK.equals(room)) {
                    watermarkRoom = room;
                }
                rows.add(
                    new Row(
                        group.isEmpty() ? TEXT_GROUP_FALLBACK : group,
                        name.isEmpty() ? TEXT_NAME_FALLBACK : name,
                        meta.toString()
                    )
                );
            }
        }

        return new RenderModel(
            false,
            false,
            true,
            dateText,
            weekText,
            "今日剩余 " + remainingCount + " 节",
            "已上 " + doneCount + "/" + totalCount + " · " + progress + "%",
            emptyText,
            progress,
            remainingCount,
            doneCount,
            totalCount,
            rows,
            watermarkRoom
        );
    }

    /**
     * 计算下一次后台刷新时间（epoch 毫秒）。
     *
     * <p>始终返回严格大于 {@code nowMillis} 的值（极端异常时退回 now + 1 分钟），
     * 调用方可以直接交给 AlarmManager，不会出现“立即触发 → 再排同一时刻”的死循环。</p>
     *
     * @param payloadJson   当前 payload；null/坏 JSON/旧 payload 时只排跨日与兜底周期
     * @param nowMillis     当前时间戳（毫秒）
     * @param highPrecision 用户是否开启高精度（决定兜底周期与是否每分钟 tick）
     * @param tz            设备本地时区；null 时使用默认时区
     */
    public static long nextRefreshAt(
        String payloadJson,
        long nowMillis,
        boolean highPrecision,
        TimeZone tz
    ) {
        TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
        Calendar cal = Calendar.getInstance(zone);
        cal.setTimeInMillis(nowMillis);

        long fallbackAt = nowMillis + FALLBACK_INTERVAL_MS;
        long rolloverAt = nextRolloverAt(zone, nowMillis);
        long best = Math.min(fallbackAt, rolloverAt);

        ParsedPayload parsed = parsePayload(payloadJson);
        String todayIso = formatIsoDate(cal);
        boolean todayMode = parsed.rawMode && parsed.isoDate.equals(todayIso);
        boolean tomorrowAsToday =
            parsed.rawMode && parsed.hasTomorrow && parsed.tomorrowDate.equals(todayIso);
        if (todayMode || tomorrowAsToday) {
            // 1) 今天所有课程的开始/结束边界（含已结束课程，只要触发时间还没到就纳入；
            //    已过去的边界自动被 startAt > nowMillis 过滤掉）。
            List<Course> currentCourses = tomorrowAsToday ? parsed.tomorrowCourses : parsed.courses;
            for (Course course : currentCourses) {
                long startAt = localTimeAt(cal, zone, course.startMinutes) + BOUNDARY_SLACK_MS;
                long endAt = localTimeAt(cal, zone, course.endMinutes) + BOUNDARY_SLACK_MS;
                if (startAt > nowMillis) {
                    best = Math.min(best, startAt);
                }
                if (endAt > nowMillis) {
                    best = Math.min(best, endAt);
                }
            }
            // 1.5.2：今天课程结束前后都要及时切到明天，因此把明天的开始/结束边界也纳入；
            // 跨过 00:01 后，这些边界会按“明天作为今天”的日期正常命中。
            if (todayMode && parsed.hasTomorrow) {
                Calendar tomorrowCal = (Calendar) cal.clone();
                tomorrowCal.add(Calendar.DAY_OF_YEAR, 1);
                for (Course course : parsed.tomorrowCourses) {
                    long startAt =
                        localTimeAt(tomorrowCal, zone, course.startMinutes) + BOUNDARY_SLACK_MS;
                    long endAt =
                        localTimeAt(tomorrowCal, zone, course.endMinutes) + BOUNDARY_SLACK_MS;
                    if (startAt > nowMillis) {
                        best = Math.min(best, startAt);
                    }
                    if (endAt > nowMillis) {
                        best = Math.min(best, endAt);
                    }
                }
            }
            // 2) 高精度模式：进行中课程每分钟刷新一次，让进度条/剩余节数保持分钟级更新。
            //    低功耗模式刻意不加 tick：只在边界刷新，换取最少唤醒。
            if (highPrecision) {
                double nowMinutes = minutesOfDay(cal);
                boolean hasOngoing = false;
                for (Course course : currentCourses) {
                    if (nowMinutes >= course.startMinutes && nowMinutes < course.endMinutes) {
                        hasOngoing = true;
                        break;
                    }
                }
                if (hasOngoing) {
                    long nextMinute = (nowMillis / 60_000L + 1L) * 60_000L;
                    long tickAt = nextMinute + MINUTE_TICK_OFFSET_MS;
                    if (tickAt > nowMillis) {
                        best = Math.min(best, tickAt);
                    }
                }
            }
        }

        if (best <= nowMillis) {
            best = nowMillis + RETRY_GUARD_MS;
        }
        return best;
    }

    /**
     * 把下一次刷新时间格式化为“今天 10:15 / 明天 00:01 / 12-20 10:15 / 无”，
     * 供 getWidgetRefreshStatus 返回给前端展示。
     */
    public static String formatRefreshLabel(long epochMillis, long nowMillis, TimeZone tz) {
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

    // ---------------------------------------------------------------------
    // 解析
    // ---------------------------------------------------------------------

    private static ParsedPayload parsePayload(String payloadJson) {
        JSONObject data;
        try {
            String text = payloadJson == null ? "" : payloadJson.trim();
            data = new JSONObject(text.isEmpty() ? "{}" : text);
        } catch (Exception ignored) {
            data = new JSONObject();
        }
        ParsedPayload parsed = new ParsedPayload(data);
        String isoDate = optText(data, "date", "");
        if (!isIsoDate(isoDate)) {
            // 旧 payload：date 是 MM/DD（或缺失），没有可靠完整日期，走旧字段回退。
            return parsed;
        }
        Object rawValue = data.opt("todayCourses");
        if (!(rawValue instanceof JSONArray)) {
            return parsed;
        }
        JSONArray array = (JSONArray) rawValue;
        List<Course> courses = parseCourseList(array);
        if (array.length() > 0 && courses.isEmpty()) {
            // 数组存在但没有一条可解析：不能当成“今天没课”，回退旧字段更安全。
            return parsed;
        }
        Collections.sort(courses, COURSE_ORDER);
        parsed.rawMode = true;
        parsed.isoDate = isoDate;
        parsed.courses = courses;

        // 1.5.2：可选的明天课程。空数组也是有效数据（明天没课）。
        String tomorrowIso = optText(data, "tomorrowDate", "");
        Object tomorrowValue = data.opt("tomorrowCourses");
        if (isIsoDate(tomorrowIso) && tomorrowValue instanceof JSONArray) {
            JSONArray tomorrowArray = (JSONArray) tomorrowValue;
            List<Course> tomorrowCourses = parseCourseList(tomorrowArray);
            if (tomorrowArray.length() == 0 || !tomorrowCourses.isEmpty()) {
                parsed.hasTomorrow = true;
                parsed.tomorrowDate = tomorrowIso;
                parsed.tomorrowCourses = tomorrowCourses;
                parsed.tomorrowWeekLabel = optText(data, "tomorrowWeekLabel", "");
                parsed.tomorrowEmptyText = optText(data, "tomorrowEmptyText", "");
            }
        }
        return parsed;
    }

    /** 解析原始课程数组；非法项跳过，排序由调用方完成。 */
    private static List<Course> parseCourseList(JSONArray array) {
        List<Course> courses = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) {
                continue;
            }
            int start = optMinutes(item, "startMinutes");
            int end = optMinutes(item, "endMinutes");
            // 合法区间：0 <= start <= end <= 1440（允许 start == end 的零时长课程，
            // 与前端 totalCount 计数一致；时长 <= 0 的课程在进度计算中自动忽略）。
            if (start < 0 || end < 0 || start > end || end > MAX_MINUTES_OF_DAY) {
                continue;
            }
            String name = optText(item, "name", "");
            String room = optText(item, "room", "");
            String group = optText(item, "group", "");
            String time = optText(item, "time", "");
            if (time.isEmpty()) {
                time = formatClock(start) + "–" + formatClock(end);
            }
            courses.add(new Course(name, room, group, time, start, end));
        }
        Collections.sort(courses, COURSE_ORDER);
        return courses;
    }

    /** 规避 Android org.json.JSONObject.optString 遇到 JSON null 返回字面量 "null" 的坑。 */
    private static String optText(JSONObject obj, String key, String fallback) {
        if (obj == null || obj.isNull(key)) {
            return fallback;
        }
        String value = obj.optString(key, fallback);
        return value == null ? fallback : value;
    }

    /** 只接受 JSON 数字（避免字符串/布尔被 optInt 静默转成 0 后误判为合法课程）。 */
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

    // ---------------------------------------------------------------------
    // 时间工具
    // ---------------------------------------------------------------------

    /** 下一次本地 00:01（严格晚于 now）；用于日期跨日刷新。 */
    private static long nextRolloverAt(TimeZone zone, long nowMillis) {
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
     * 把“当天分钟数”映射为当前本地日期的 epoch 毫秒。
     * 用 Calendar 逐字段设置而不是“当天 0 点 + 分钟数”，这样夏令时切换日也能得到正确的本地墙钟时间。
     */
    private static long localTimeAt(Calendar base, TimeZone zone, int minutesOfDay) {
        Calendar target = Calendar.getInstance(zone);
        target.setTimeInMillis(base.getTimeInMillis());
        target.set(Calendar.HOUR_OF_DAY, minutesOfDay / 60);
        target.set(Calendar.MINUTE, minutesOfDay % 60);
        target.set(Calendar.SECOND, 0);
        target.set(Calendar.MILLISECOND, 0);
        return target.getTimeInMillis();
    }

    /** 当前本地时间距当天 00:00 的分钟数（含秒/毫秒小数，用于进度计算）。 */
    private static double minutesOfDay(Calendar cal) {
        return (
            cal.get(Calendar.HOUR_OF_DAY) * 60.0 +
            cal.get(Calendar.MINUTE) +
            cal.get(Calendar.SECOND) / 60.0 +
            cal.get(Calendar.MILLISECOND) / 60000.0
        );
    }

    /** 公历日期对应的 epoch day（不依赖 java.time，避免 Android API 级别差异）。 */
    private static long epochDay(Calendar cal) {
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

    private static String weekdayName(Calendar cal) {
        int dayOfWeek = cal.get(Calendar.DAY_OF_WEEK); // 1 = Sunday … 7 = Saturday
        return WEEKDAY_NAMES[(dayOfWeek + 5) % 7];
    }

    private static String formatIsoDate(Calendar cal) {
        return (
            four(cal.get(Calendar.YEAR)) +
            "-" +
            two(cal.get(Calendar.MONTH) + 1) +
            "-" +
            two(cal.get(Calendar.DAY_OF_MONTH))
        );
    }

    private static String formatMonthDay(Calendar cal) {
        return two(cal.get(Calendar.MONTH) + 1) + "/" + two(cal.get(Calendar.DAY_OF_MONTH));
    }

    private static String formatMonthDayFromIso(String isoDate) {
        // 调用前已通过 isIsoDate 校验长度与数字，这里直接截取 MM/DD。
        return isoDate.substring(5, 7) + "/" + isoDate.substring(8, 10);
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

    private static boolean isIsoDate(String value) {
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
