package com.classup.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import java.util.TimeZone;

/**
 * ClassUp 桌面小组件：今日课程状态、剩余节数、已上/总课数与今日课程时长进度。
 *
 * <p><b>布局：</b>
 * <ul>
 *   <li>顶部：今天周几、日期（MM/DD）、教学周、今日剩余课程数；</li>
 *   <li>主体：今天未结束课程（最多显示前两门，带上午/下午/晚间分组标签与状态前缀）；</li>
 *   <li>底部：已上/总课数 + 今日课程时长进度条。</li>
 * </ul>
 * 只使用 RemoteViews 支持的 LinearLayout / TextView / ProgressBar。</p>
 *
 * <p><b>数据与重算（1.3 起）：</b>前端 {@code src/schedule.ts} 仍负责课表业务规则
 * （周次、校历、当前周、分组、节次作息），并在 payload 中额外写入
 * {@code date}（YYYY-MM-DD）与 {@code todayCourses}（今天全部课程含已结束的起止分钟）。
 * 原生每次刷新用当前本地时间调用 {@link WidgetRecompute#render} 重算：课程状态
 * （进行中/未开始/已结束）、状态前缀、剩余/已上/总节数、今日课程时长进度与空状态文案，
 * 因此 App 退出后小组件也能随时间自动更新，不再停留在最后一次同步的快照。</p>
 *
 * <p><b>兼容与降级：</b>
 * <ul>
 *   <li>旧 payload（1.2 及以前，没有 {@code todayCourses}、{@code date} 为 MM/DD）：
 *       完全回退旧渲染逻辑（{@link WidgetRecompute} 的 legacy 分支），不崩溃；无法判断跨日
 *       是旧数据的固有限制。</li>
 *   <li>日期不匹配（payload 的日期不是今天）：不展示过期课程，标题显示今天真实日期，
 *       顶部显示“今日课程待更新”，主体提示“打开 App 更新今日课程”。</li>
 *   <li>坏 JSON/缺字段/非法分钟数：按空状态或旧字段回退，不向 launcher 抛异常。</li>
 * </ul>
 * </p>
 *
 * <p><b>刷新时机与后台调度：</b>
 * <ul>
 *   <li>App 存活/前台时由前端同步（约每分钟/课表变更）经
 *       {@link ScheduleWidgetPlugin#updateSchedule} 调用 {@link #refreshAll(Context)}；</li>
 *   <li>每次刷新（含 {@link #onUpdate}、自定义闹钟广播、系统状态广播）后都会调用
 *       {@link WidgetRefreshScheduler#scheduleNext(Context)} 自动排下一次；</li>
 *   <li>默认低功耗：{@link WidgetRefreshScheduler} 用 AlarmManager 非精确闹钟在下一课程
 *       开始/结束边界（+3 秒）、次日 00:01、6 小时兜底三者最早时刻触发
 *       {@link WidgetRefreshReceiver}；系统可能延迟几分钟；</li>
 *   <li>高精度（用户开启且授予精确闹钟权限）：精确闹钟 + 进行中课程每分钟刷新进度；
 *       权限缺失自动降级；</li>
 *   <li>系统 {@code updatePeriodMillis=30min}（{@code schedule_widget_info.xml}）与
 *       launcher 重建时的 {@link #onUpdate} 作为额外兜底；无小组件实例时取消闹钟。</li>
 * </ul>
 * 刷新幂等：重复调用只会重绘并重排同一个 PendingIntent 对应的闹钟，不会叠加多个闹钟。</p>
 *
 * <p><b>PendingIntent 安全：</b>点击打开 App 与后台刷新都使用
 * {@code FLAG_UPDATE_CURRENT | FLAG_IMMUTABLE}（Android 12+ 要求）；刷新使用显式组件
 * {@link WidgetRefreshReceiver} + 包内自定义 action，不依赖外部包，其他应用无法伪造。</p>
 */
public class ScheduleWidgetProvider extends AppWidgetProvider {

    // 包内可见，供 ScheduleWidgetPlugin / WidgetRefreshScheduler 读写同一份私有数据；
    // 修改名称/key 时三处必须同步。
    static final String PREFS_NAME = "classup_schedule_widget";
    static final String KEY_PAYLOAD = "payload";
    static final String KEY_PROGRESS = "progress";

    /**
     * 系统在小组件首次添加、launcher 重建或周期更新（30 分钟）时回调。
     * 重绘所有受影响实例，并确保后台刷新闹钟链已启动/已对齐。
     */
    @Override
    public void onUpdate(
        Context context,
        AppWidgetManager appWidgetManager,
        int[] appWidgetIds
    ) {
        if (appWidgetIds == null || appWidgetIds.length == 0) {
            refreshAll(context);
            return;
        }
        render(context, appWidgetManager, appWidgetIds);
        WidgetRefreshScheduler.scheduleNext(context);
    }

    /** 第一个小组件实例被添加时调用：尽早启动后台刷新链路（随后 onUpdate 会再对齐一次）。 */
    @Override
    public void onEnabled(Context context) {
        WidgetRefreshScheduler.scheduleNext(context);
    }

    /** 最后一个小组件实例被移除时调用：取消待触发的刷新闹钟，避免无意义唤醒。 */
    @Override
    public void onDisabled(Context context) {
        WidgetRefreshScheduler.cancel(context);
    }

    /**
     * 重算并重绘当前所有 ClassUp 小组件，然后排下一次后台刷新。
     * 由 {@link ScheduleWidgetPlugin} 写入新数据后、{@link WidgetRefreshReceiver} 收到闹钟/
     * 系统广播后调用；不依赖 App 是否在前台。没有小组件实例时取消闹钟并直接返回。
     */
    static void refreshAll(Context context) {
        if (context == null) {
            return;
        }
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName provider = new ComponentName(context, ScheduleWidgetProvider.class);
        int[] ids = manager.getAppWidgetIds(provider);
        if (ids == null || ids.length == 0) {
            WidgetRefreshScheduler.cancel(context);
            return;
        }
        render(context, manager, ids);
        WidgetRefreshScheduler.scheduleNext(context);
    }

    /**
     * 读取 payload/旧 progress，按“当前时间”重算一次渲染模型，构建 RemoteViews 并更新
     * 所有给定实例。同一个 RemoteViews 对象可安全地用于多个 widgetId（launcher 侧按 id
     * 分别 apply），因此多个同款小组件只解析一次 JSON、只构建一次视图。
     */
    private static void render(
        Context context,
        AppWidgetManager manager,
        int[] appWidgetIds
    ) {
        SharedPreferences prefs = context.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        );
        String payload = prefs.getString(KEY_PAYLOAD, "{}");
        int legacyProgress = prefs.getInt(KEY_PROGRESS, 0);
        long now = System.currentTimeMillis();
        RemoteViews views = buildViews(context, payload, legacyProgress, now);
        for (int appWidgetId : appWidgetIds) {
            manager.updateAppWidget(appWidgetId, views);
        }
        WidgetRefreshScheduler.markRefreshed(context, now);
    }

    /**
     * 把 payload 映射到 {@code widget_schedule.xml} 的固定控件。
     * 所有业务判断都在 {@link WidgetRecompute}（纯 Java、可单测）中完成；这里只负责
     * 文本/进度/可见性/点击事件绑定。空课程、跨日、旧 payload、坏数据都由模型给出
     * 安全的展示值，不会出现负数、越界进度或空白卡片。
     */
    static RemoteViews buildViews(
        Context context,
        String payload,
        int legacyProgress,
        long nowMillis
    ) {
        WidgetRecompute.RenderModel model = WidgetRecompute.render(
            payload,
            legacyProgress,
            nowMillis,
            TimeZone.getDefault()
        );
        RemoteViews views = new RemoteViews(
            context.getPackageName(),
            R.layout.widget_schedule
        );

        // 头部与进度区：模型已格式化/裁剪，直接显示。
        views.setTextViewText(R.id.widget_date, model.dateText);
        views.setTextViewText(R.id.widget_week, model.weekText);
        views.setTextViewText(R.id.widget_remaining, model.remainingText);
        views.setTextViewText(R.id.widget_progress_text, model.progressText);
        int progress = Math.max(0, Math.min(100, model.progress));
        views.setProgressBar(R.id.widget_progress, 100, progress, false);
        // 教室作为整块背景水印；没有可用教室（例如待定/空态）时隐藏，避免挡住文字。
        String watermarkRoom = model.watermarkRoom == null ? "" : model.watermarkRoom;
        views.setTextViewText(R.id.widget_room_watermark, watermarkRoom);
        // RemoteViews 的 autoSizeTextType 在部分桌面不生效（会测不出字高）；按教室显示宽度
        // 手动计算字号，让一组/多组教室号都尽量撑满进度条下方的矩形区域。
        views.setViewVisibility(
            R.id.widget_room_watermark,
            watermarkRoom.isEmpty() ? View.GONE : View.VISIBLE
        );

        // 主体：有可展示课程时显示最多两行；否则显示模型给出的空状态/跨日提示文案。
        int count = model.rows == null ? 0 : model.rows.size();
        boolean hasRows = count > 0;
        views.setViewVisibility(
            R.id.widget_empty,
            hasRows ? View.GONE : View.VISIBLE
        );
        views.setTextViewText(
            R.id.widget_empty,
            model.emptyText == null ? "" : model.emptyText
        );

        int[] rowIds = { R.id.widget_row_1, R.id.widget_row_2 };
        int[] groupIds = { R.id.widget_group_1, R.id.widget_group_2 };
        int[] nameIds = { R.id.widget_name_1, R.id.widget_name_2 };
        int[] metaIds = { R.id.widget_meta_1, R.id.widget_meta_2 };

        for (int i = 0; i < rowIds.length; i++) {
            if (!hasRows || i >= count) {
                views.setViewVisibility(rowIds[i], View.GONE);
                continue;
            }
            WidgetRecompute.Row row = model.rows.get(i);
            if (row == null) {
                views.setViewVisibility(rowIds[i], View.GONE);
                continue;
            }
            views.setViewVisibility(rowIds[i], View.VISIBLE);
            views.setTextViewText(groupIds[i], row.group);
            views.setTextViewText(nameIds[i], row.name);
            views.setTextViewText(metaIds[i], row.meta);
        }

        // 点击整体打开 App。显式 MainActivity Intent，不依赖外部包。
        // FLAG_IMMUTABLE 满足 Android 12+ 要求；FLAG_UPDATE_CURRENT 保证重复刷新时复用/更新
        // 同一个 PendingIntent。Intent 无 extras，固定 requestCode=0 让所有小组件共享同一实例
        // 是安全的；未来若点击要携带 widgetId 跳转不同页面，需要改为按 widgetId 分配 requestCode。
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

    /**
     * 生成小组件预览图，供 {@link AppWidgetManager#requestPinAppWidget} 的
     * {@code EXTRA_APPWIDGET_PREVIEW} 使用。部分厂商桌面不会用 XML 的 previewLayout，
     * 或缺少预览时直接不弹确认框；生成失败时返回 null，不影响主流程。
     */
    static Bitmap buildPreviewBitmap(Context context) {
        if (context == null) {
            return null;
        }
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String payload = prefs.getString(KEY_PAYLOAD, "{}");
            int legacyProgress = prefs.getInt(KEY_PROGRESS, 0);
            RemoteViews views = buildViews(context, payload, legacyProgress, System.currentTimeMillis());
            Context themed = new ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault);
            View view = views.apply(themed, new FrameLayout(themed));
            if (view == null) {
                return null;
            }
            float density = context.getResources().getDisplayMetrics().density;
            int width = Math.max(1, Math.round(250 * density));
            int height = Math.max(1, Math.round(110 * density));
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            );
            view.layout(0, 0, width, height);
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            view.draw(canvas);
            return bitmap;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
