package com.classup.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.RemoteViews;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * ClassUp 桌面小组件：
 * - 顶部：今天周几、日期、教学周、今日剩余课程数
 * - 主体：当天未上课程（最多显示前两门，带上午/下午/晚间分组标签）
 * - 底部：已上/总课数 + 今日课程时长进度条
 *
 * <p><b>数据来源与边界：</b>本类不访问网络、不读课表数据库、不计算课程状态；
 * 它只读取 {@link ScheduleWidgetPlugin} 写入的 SharedPreferences JSON 摘要并渲染。
 * 所有业务规则（哪些课未结束、分组、已上/总课数、课程时长进度、空状态文案）都由前端
 * {@code src/schedule.ts} 计算后传入，避免原生与 Web 两端算法不一致。这个摘要 JSON 当前
 * 只用于小组件展示，损坏时按空状态渲染即可，不影响 App 使用。</p>
 *
 * <p><b>RemoteViews 限制：</b>桌面小组件运行在 launcher 进程，只能使用 RemoteViews 支持的
 * 有限 View（LinearLayout、TextView、ProgressBar 等），不能放 WebView、自定义 View 或任意
 * 列表 Adapter。因此布局固定为最多两行课程；更新需要通过 {@link AppWidgetManager#updateAppWidget}
 * 重新发送整个 RemoteViews，而不是直接修改 View 属性。布局和逻辑都保持轻量，避免每次刷新
 * 创建大量对象。</p>
 *
 * <p><b>刷新时机：</b>正常情况下由 App 前台/存活时的前端同步（每分钟或课表变更）触发
 * {@link #refreshAll(Context)}；launcher 在添加、重建等时也会回调 {@link #onUpdate}。
 * 系统 {@code updatePeriodMillis} 最短 30 分钟，只重新渲染 SharedPreferences 中已存在的数据，
 * 不会重新计算课程状态；若 App 完全退出，小组件可能显示最后一次同步结果，直到重新打开 App。
 * 这是“由前端负责计算”架构的已知取舍：换来的是只有一套业务逻辑；若需要后台分钟级准确刷新，
 * 需要额外接入 WorkManager/AlarmManager，并在原生侧存储原始课程时间再重算，复杂度显著增加。</p>
 *
 * <p><b>是否最优/可改进：</b>对 4×2 固定两行小组件，固定布局 + 直接 setTextViewText 是
 * 最简单稳定且性能最优的方案，不需要 RemoteViewsService/集合视图。当前每个 widgetId 都
 * 独立读取一次 SharedPreferences 并解析同一份 JSON；如果用户同时放多个同款小组件，可以在
 * onUpdate/refreshAll 中读一次并复用解析结果。但这通常只有 1 个实例，收益极小，保持简单更好。
 * PendingIntent 使用固定 requestCode=0，所有小组件点击都打开同一个 MainActivity，没有额外
 * extras，故共享同一 PendingIntent 是安全的；未来若点击要带 widgetId 跳转到不同页面，需要
 * 为每个 widgetId 使用不同 requestCode。</p>
 *
 * <p>只使用 RemoteViews 支持的 LinearLayout / TextView / ProgressBar。
 */
public class ScheduleWidgetProvider extends AppWidgetProvider {

    // 包内可见，供 ScheduleWidgetPlugin 读写同一份私有数据；修改名称/key 时两边必须同步。
    static final String PREFS_NAME = "classup_schedule_widget";
    static final String KEY_PAYLOAD = "payload";
    static final String KEY_PROGRESS = "progress";

    /**
     * 系统在小组件首次添加、launcher 重建或周期更新时回调。
     * 逐个 widgetId 刷新，避免用一份 RemoteViews 复用（不同实例可能被 launcher 重新布局，
     * 虽然当前内容相同，但 updateAppWidget 按 id 调用更符合 API 约定）。
     */
    @Override
    public void onUpdate(
        Context context,
        AppWidgetManager appWidgetManager,
        int[] appWidgetIds
    ) {
        for (int appWidgetId : appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId);
        }
    }

    /**
     * 由 {@link ScheduleWidgetPlugin} 在写入新数据后调用（以及 clearSchedule 后）。
     * 查询当前所有属于本 Provider 的 widgetId 并刷新，不依赖 App 是否在前台。
     * 注意：这里只把 SharedPreferences 中的最新摘要重绘出去，不会重新计算课程状态。
     */
    static void refreshAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName provider = new ComponentName(context, ScheduleWidgetProvider.class);
        int[] ids = manager.getAppWidgetIds(provider);
        for (int id : ids) {
            updateWidget(context, manager, id);
        }
    }

    /**
     * 读取一份摘要并更新单个小组件。
     * SharedPreferences 读取很快；buildViews 内部会捕获 JSON 解析异常，保证坏数据不会让
     * launcher 的广播接收过程崩溃。
     */
    private static void updateWidget(
        Context context,
        AppWidgetManager manager,
        int appWidgetId
    ) {
        SharedPreferences prefs = context.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        );
        String payload = prefs.getString(KEY_PAYLOAD, "{}");
        int progress = prefs.getInt(KEY_PROGRESS, 0);
        RemoteViews views = buildViews(context, payload, progress);
        manager.updateAppWidget(appWidgetId, views);
    }

    /**
     * 把摘要 JSON 映射到 {@code widget_schedule.xml} 的固定控件。
     * 设计原则：
     * - JSON 字段全部用 opt* 读取，给默认值，任何缺字段/坏数据都退化为空状态；
     * - 进度、剩余/已上数量都做边界 clamp，避免 ProgressBar 或文案出现负数/越界；
     * - 固定两个课程行，超过两门时只展示前两门，顶部“今日剩余 N 节”仍显示真实总数；
     * - 已结束课程不会出现在 courses 数组（前端过滤），这里无需判断 ended。
     */
    private static RemoteViews buildViews(
        Context context,
        String payload,
        int progress
    ) {
        RemoteViews views = new RemoteViews(
            context.getPackageName(),
            R.layout.widget_schedule
        );

        String weekday = "";
        String date = "";
        String weekLabel = "";
        String emptyText = "暂无课程数据";
        int remainingCount = 0;
        int doneCount = 0;
        int totalCount = 0;
        JSONArray courses = null;

        try {
            // 坏 JSON 不应影响小组件显示：字段保持上面定义的默认空状态。
            JSONObject data = new JSONObject(payload == null ? "{}" : payload);
            weekday = data.optString("weekday", "");
            date = data.optString("date", "");
            weekLabel = data.optString("weekLabel", "");
            emptyText = data.optString("emptyText", emptyText);
            remainingCount = data.optInt("remainingCount", 0);
            doneCount = data.optInt("doneCount", 0);
            totalCount = data.optInt("totalCount", 0);
            courses = data.optJSONArray("courses");
        } catch (Exception ignored) {
            // 数据损坏时显示空状态，避免小组件崩溃
        }

        // 头部：日期/周几、教学周；空字段使用降级文案，避免出现空白卡片。
        String dateText = weekday;
        if (!date.isEmpty()) {
            dateText = weekday.isEmpty() ? date : weekday + " · " + date;
        }
        views.setTextViewText(
            R.id.widget_date,
            dateText.isEmpty() ? "ClassUp" : dateText
        );
        views.setTextViewText(
            R.id.widget_week,
            weekLabel.isEmpty() ? "未设置校历" : weekLabel
        );
        views.setTextViewText(
            R.id.widget_remaining,
            "今日剩余 " + Math.max(0, remainingCount) + " 节"
        );
        views.setTextViewText(
            R.id.widget_progress_text,
            "已上 " + Math.max(0, doneCount) + "/" + Math.max(0, totalCount) +
                " · " + Math.max(0, Math.min(100, progress)) + "%"
        );
        views.setProgressBar(
            R.id.widget_progress,
            100,
            Math.max(0, Math.min(100, progress)),
            false
        );

        // 主体：有未结束课程时展示最多两行；无课程时展示前端传入的 emptyText。
        // 这里用课程数决定空状态，而不是用 remainingCount，避免空课程 array 却显示行的问题。
        int count = courses == null ? 0 : courses.length();
        boolean hasCourses = count > 0;
        views.setViewVisibility(
            R.id.widget_empty,
            hasCourses ? View.GONE : View.VISIBLE
        );
        views.setTextViewText(
            R.id.widget_empty,
            emptyText.isEmpty() ? "今天没有课" : emptyText
        );

        int[] rowIds = { R.id.widget_row_1, R.id.widget_row_2 };
        int[] groupIds = { R.id.widget_group_1, R.id.widget_group_2 };
        int[] nameIds = { R.id.widget_name_1, R.id.widget_name_2 };
        int[] metaIds = { R.id.widget_meta_1, R.id.widget_meta_2 };

        for (int i = 0; i < rowIds.length; i++) {
            if (!hasCourses || i >= count) {
                views.setViewVisibility(rowIds[i], View.GONE);
                continue;
            }
            views.setViewVisibility(rowIds[i], View.VISIBLE);
            JSONObject course = courses.optJSONObject(i);
            if (course == null) {
                views.setViewVisibility(rowIds[i], View.GONE);
                continue;
            }

            String group = course.optString("group", "");
            String name = course.optString("name", "");
            String time = course.optString("time", "");
            String room = course.optString("room", "");
            String status = course.optString("status", "upcoming");

            // 分组短标签（上午/下午/晚间）、课程名、时间段/教室/进行中状态。
            views.setTextViewText(
                groupIds[i],
                group.isEmpty() ? "课程" : group
            );
            views.setTextViewText(
                nameIds[i],
                name.isEmpty() ? "未命名课程" : name
            );
            StringBuilder meta = new StringBuilder();
            // 只把“进行中”放在 meta 前缀；已结束课程不会进入 courses。
            if ("ongoing".equals(status)) {
                meta.append("进行中 · ");
            }
            meta.append(time);
            if (!room.isEmpty()) {
                meta.append(" · ").append(room);
            }
            views.setTextViewText(metaIds[i], meta.toString());
        }

        // 点击整体打开 App。使用显式 MainActivity Intent，不依赖外部包。
        // FLAG_IMMUTABLE 是 Android 12+ 对 PendingIntent 的要求（我们不需要 launcher 修改
        // Intent）；FLAG_UPDATE_CURRENT 保证重复刷新时更新已有的 PendingIntent。
        // 现有 Intent 没有 extras，固定 requestCode=0 让所有小组件共享同一 PendingIntent，
        // 既减少对象数量也符合“都打开同一个入口”的语义。
        Intent launchIntent = new Intent(context, MainActivity.class);
        launchIntent.setFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK |
                Intent.FLAG_ACTIVITY_CLEAR_TOP |
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        );
        PendingIntent pendingIntent = PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        views.setOnClickPendingIntent(R.id.widget_root, pendingIntent);
        return views;
    }
}
