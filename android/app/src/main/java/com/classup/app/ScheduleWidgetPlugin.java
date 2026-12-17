package com.classup.app;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * 前端（Vue）与桌面小组件之间的数据桥。
 *
 * <p><b>数据流：</b>前端计算“今天未结束课程摘要 + 今日课程时长进度”后序列化为 JSON，
 * 通过 {@link #updateSchedule(PluginCall)} 写入 App 私有 {@link SharedPreferences}，
 * 再调用 {@link ScheduleWidgetProvider#refreshAll(Context)} 让所有 ClassUp 小组件立即重绘。
 * 小组件本身不解析课表规则、不联网、不访问数据库，只负责把摘要渲染成 {@code RemoteViews}。
 * 这样课程状态、分组、进度算法只在前端维护一份，避免 Java 与 TypeScript 两套逻辑漂移。</p>
 *
 * <p><b>为什么用 SharedPreferences 而不是文件/SQLite：</b>数据只有几 KB 的 JSON 和一个 int，
 * 读写频率最多每分钟一次；SharedPreferences 是同一 App 进程内最快、最简单的共享通道，
 * Provider 也在同一包内可直接读取。数据量若增长到大量课程全文，才需要考虑文件或数据库。</p>
 *
 * <p><b>为什么用 {@code apply()} 而不是 {@code commit()}：</b>{@code apply()} 会同步更新
 * 内存中的 SharedPreferences 并异步落盘；同一进程内的 {@link ScheduleWidgetProvider} 立刻
 * 就能读到新值，不会阻塞桥接线程。代价是若进程在落盘前被杀，最后一次更新可能丢失；
 * 小组件数据属于可重新生成的缓存，这个代价可以接受。若将来要求“强一致”再评估 {@code commit()}。</p>
 *
 * <p><b>线程模型：</b>Capacitor 插件方法在桥接线程执行。SharedPreferences 与
 * {@link AppWidgetManager#updateAppWidget} 都是线程安全的，且不涉及 UI 操作；因此这里
 * 不需要切主线程，也就避免了额外 Handler 开销。{@code requestPinAppWidget} 同理，
 * 它只是请求 launcher 弹确认框，不是直接操作本应用 View。</p>
 *
 * <p><b>是否最优/可改进：</b>当前实现对 1 个或少量小组件完全足够；{@link #updateSchedule}
 * 每次都触发一次全量刷新，若用户同时放了很多个同款小组件，可考虑把 payload 解析结果缓存
 * 在内存中再复用（Provider 目前每个 widgetId 都读一次 SharedPreferences 并解析 JSON）。
 * 这是可测量的低风险优化，但在当前数据规模下收益很小，优先保持简单。另：payload 大小没有
 * 在原生侧做严格上限校验，它来自本 App 的前端；若未来允许外部数据写入，应在边界处加大小限制。</p>
 */
@CapacitorPlugin(name = "ScheduleWidget")
public class ScheduleWidgetPlugin extends Plugin {

    /**
     * 写入当天摘要与进度，并立即刷新所有 ClassUp 小组件。
     * <p>参数：{@code payload} 为前端生成的摘要 JSON 字符串；{@code progress} 为 0–100 的整数。
     * 进度在原生侧再次 clamp，防止异常数据导致 ProgressBar 越界。</p>
     */
    @PluginMethod
    public void updateSchedule(PluginCall call) {
        String payload = call.getString("payload", "{}");
        int progress = call.getInt("progress", 0);
        progress = Math.max(0, Math.min(100, progress));

        // 与 ScheduleWidgetProvider 共用同一文件名和 key，保证 Provider 能读到这份数据。
        SharedPreferences prefs = getContext().getSharedPreferences(
            ScheduleWidgetProvider.PREFS_NAME,
            Context.MODE_PRIVATE
        );
        // 使用 apply()：内存立即可见，磁盘异步写入；Provider 在同一进程内刷新，无需等待磁盘。
        prefs
            .edit()
            .putString(ScheduleWidgetProvider.KEY_PAYLOAD, payload)
            .putInt(ScheduleWidgetProvider.KEY_PROGRESS, progress)
            .apply();

        // 刷新所有已添加的小组件实例；若尚未添加任何小组件，内部循环 0 次，安全。
        ScheduleWidgetProvider.refreshAll(getContext());
        call.resolve();
    }

    /**
     * 清空小组件数据并刷新，使界面回到空状态。
     * <p>当前前端未主动调用，保留给未来的“退出登录/清除课表”或调试使用；清除后 Provider
     * 会显示默认空状态文案，不会崩溃。</p>
     */
    @PluginMethod
    public void clearSchedule(PluginCall call) {
        SharedPreferences prefs = getContext().getSharedPreferences(
            ScheduleWidgetProvider.PREFS_NAME,
            Context.MODE_PRIVATE
        );
        prefs.edit().clear().apply();
        ScheduleWidgetProvider.refreshAll(getContext());
        call.resolve();
    }

    /**
     * 应用内「＋ 添加桌面小组件」按钮的原生实现。
     *
     * <p><b>为什么先判断 API 与 launcher 支持：</b>{@code requestPinAppWidget} 从 Android 8.0
     * (API 26) 才有；并且只有支持固定小组件的 launcher 才能弹出确认框。本应用 minSdk 为 26，
     * 但仍保留 Build 版本判断以表达兼容边界。不支持时返回 {@code supported=false}，由前端提示
     * 用户改用手动长按桌面添加，而不是直接抛异常打断体验。</p>
     *
     * <p><b>为什么不让系统直接静默添加：</b>Android 只提供“请求用户确认”的官方 API，最终是否
     * 添加由 launcher 和用户决定；App 不能绕过。传入 {@code null} 作为 {@code successCallback}
     * 是因为小组件数据已提前写入，添加后 launcher 会触发 Provider 的 onUpdate，无需额外回调；
     * 若需要知道“用户是否点了添加”，可传入 PendingIntent，但当前 UI 不需要该结果。</p>
     *
     * <p><b>异常处理：</b>部分 OEM launcher 在实现该 API 时可能抛异常；捕获后返回
     * {@code requested=false} 而不是让 JS Promise reject，让前端统一走“请长按桌面手动添加”的提示。
     * 这是宽容降级，不是掩盖错误；操作失败原因对用户而言都等同于“系统没有弹出确认框”。</p>
     */
    @PluginMethod
    public void requestPinWidget(PluginCall call) {
        JSObject result = new JSObject();
        if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            !AppWidgetManager.getInstance(getContext()).isRequestPinAppWidgetSupported()
        ) {
            result.put("supported", false);
            result.put("requested", false);
            call.resolve(result);
            return;
        }

        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(getContext());
            ComponentName provider = new ComponentName(
                getContext(),
                ScheduleWidgetProvider.class
            );
            boolean requested = manager.requestPinAppWidget(provider, null, null);
            result.put("supported", true);
            result.put("requested", requested);
            call.resolve(result);
        } catch (Exception error) {
            // 与“launcher 不支持”等价处理：让前端提示手动添加，避免崩溃或卡住加载态。
            result.put("supported", true);
            result.put("requested", false);
            call.resolve(result);
        }
    }
}
