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
 * - 底部：已上/总课数 + 教学时段进度条
 *
 * 只使用 RemoteViews 支持的 LinearLayout / TextView / ProgressBar。
 */
public class ScheduleWidgetProvider extends AppWidgetProvider {

    static final String PREFS_NAME = "classup_schedule_widget";
    static final String KEY_PAYLOAD = "payload";
    static final String KEY_PROGRESS = "progress";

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

    /** 由 ScheduleWidgetPlugin 在写入新数据后调用 */
    static void refreshAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName provider = new ComponentName(context, ScheduleWidgetProvider.class);
        int[] ids = manager.getAppWidgetIds(provider);
        for (int id : ids) {
            updateWidget(context, manager, id);
        }
    }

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

            views.setTextViewText(
                groupIds[i],
                group.isEmpty() ? "课程" : group
            );
            views.setTextViewText(
                nameIds[i],
                name.isEmpty() ? "未命名课程" : name
            );
            StringBuilder meta = new StringBuilder();
            if ("ongoing".equals(status)) {
                meta.append("进行中 · ");
            }
            meta.append(time);
            if (!room.isEmpty()) {
                meta.append(" · ").append(room);
            }
            views.setTextViewText(metaIds[i], meta.toString());
        }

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
