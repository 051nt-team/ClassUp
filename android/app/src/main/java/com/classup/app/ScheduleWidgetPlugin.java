package com.classup.app;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * 前端（Vue）与桌面小组件之间的数据/控制桥。
 *
 * <p><b>数据流：</b>前端 {@code buildWidgetData} 生成 payload（旧摘要字段 + 1.3 新增的
 * {@code date} 与今天全部课程原始起止分钟 {@code todayCourses}），通过
 * {@link #updateSchedule(PluginCall)} 写入 App 私有 SharedPreferences，再调用
 * {@link ScheduleWidgetProvider#refreshAll(Context)} 让所有 ClassUp 小组件按当前本地时间
 * 重算并立即重绘，同时由 {@link WidgetRefreshScheduler} 排下一次后台刷新。
 * 课表过滤/周次/校历/分组等业务规则仍只在前端维护一份；原生只做“按当前时间重算状态、
 * 计数、进度”的纯函数计算（{@link WidgetRecompute}），不联网、不读课表数据库。</p>
 *
 * <p><b>存储布局：</b>
 * <ul>
 *   <li>{@code classup_schedule_widget}：payload JSON 与旧版 progress（{@link #clearSchedule}
 *       只清这一份，不影响用户的高精度偏好）；</li>
 *   <li>{@code classup_widget_refresh}：高精度开关、下一次排程时间/模式、最近刷新时间
 *       （由 {@link WidgetRefreshScheduler} 独占读写）。</li>
 * </ul>
 * 数据量只有几 KB，写入频率最多每分钟一次，因此 SharedPreferences 足够；使用
 * {@code apply()} 让内存立即可见、磁盘异步落盘，避免阻塞桥接线程。小组件数据是可随时
 * 重新生成的缓存，极端情况下最后一次写入丢失可接受。</p>
 *
 * <p><b>1.3 新增后台刷新控制：</b>
 * <ul>
 *   <li>{@link #setWidgetPrecision(PluginCall)}：保存“高精度刷新”开关（默认关闭 = 低功耗），
 *       立即重排闹钟并返回最新状态；若系统未授予精确闹钟权限则自动降级为非精确，开关保留，
 *       待授权后自动生效；</li>
 *   <li>{@link #getWidgetRefreshStatus(PluginCall)}：返回开关、系统是否允许精确闹钟、实际生效
 *       精度、下一次刷新时间、最近刷新时间、小组件数量等；读取前做一次轻量自愈重排；</li>
 *   <li>{@link #openExactAlarmSettings(PluginCall)}：Android 12+ 打开系统“闹钟和提醒”设置页
 *       （OEM 无该页面时回退应用详情页）；Android 11 及以下无需授权，返回 not_required。</li>
 * </ul>
 * 对应 JS 封装与推荐文案见 {@code src/widget.ts} 及交付说明；方法名与
 * {@code @CapacitorPlugin(name = "ScheduleWidget")} 已注册（MainActivity 无需改动）。</p>
 *
 * <p><b>线程模型：</b>Capacitor 插件方法在桥接线程执行。SharedPreferences、
 * AppWidgetManager、AlarmManager 都是线程安全的，且不涉及 UI（打开系统设置用
 * FLAG_ACTIVITY_NEW_TASK 的 startActivity），因此不需要切主线程；刷新逻辑很轻，
 * 不会阻塞桥接线程。</p>
 *
 * <p><b>错误边界：</b>小组件同步/排程异常不应影响 App 主流程；JS 封装会捕获异常并返回
 * 安全默认值。{@link #setWidgetPrecision} 缺少参数时明确 reject，便于开发期发现调用错误。</p>
 */
@CapacitorPlugin(name = "ScheduleWidget")
public class ScheduleWidgetPlugin extends Plugin {

    /**
     * 写入当天 payload 与旧版进度，并立即刷新所有 ClassUp 小组件、重排下一次后台刷新。
     * <p>参数：{@code payload} 为前端生成的 payload JSON 字符串；{@code progress} 为 0–100
     * 的旧版进度（原生重算模式下由原生重新计算，仅旧 payload 回退时使用）。进度在原生侧
     * 再次 clamp，防止异常数据导致 ProgressBar 越界。</p>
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

        // 刷新所有已添加的小组件实例（按当前时间重算）并排下一次闹钟；
        // 若尚未添加任何小组件，内部会取消闹钟，安全。
        ScheduleWidgetProvider.refreshAll(getContext());
        call.resolve();
    }

    /**
     * 清空小组件数据并刷新，使界面回到空状态。
     * <p>只清 payload/progress；高精度开关存放在独立的 refresh SharedPreferences 中，
     * 不会因清除课表数据而被重置。清除后 Provider 显示默认空态，并继续按兜底周期排程。</p>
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
     * 保存“高精度刷新”开关并立即生效，返回保存后的真实状态。
     *
     * <p>参数：{@code highPrecision}（boolean，必填；默认关闭 = 低功耗）。
     * 返回字段与 {@code src/widget.ts} 的 {@code WidgetRefreshStatus} 对应：
     * {@code highPrecision}、{@code exactAlarmAllowed}/{@code canScheduleExactAlarms}、
     * {@code highPrecisionActive}、{@code needsExactAlarmPermission}、
     * {@code effectivePrecision}、{@code scheduledMode}、{@code nextRefreshAt}、
     * {@code nextRefreshLabel}、{@code lastRefreshAt}、{@code widgetCount}、{@code platform}。</p>
     *
     * <p>若开启高精度但系统未授予 {@code SCHEDULE_EXACT_ALARM}：保存开关、实际使用非精确
     * 闹钟，返回 {@code exactAlarmAllowed=false}、{@code effectivePrecision="inexact"}、
     * {@code needsExactAlarmPermission=true}；JS 应提示用户并可通过
     * {@link #openExactAlarmSettings(PluginCall)} 打开系统设置。用户授权后系统广播
     * （{@code ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED}）或下次读取状态/打开
     * App 同步时会自动切换到精确闹钟。</p>
     */
    @PluginMethod
    public void setWidgetPrecision(PluginCall call) {
        Boolean highPrecision = call.getBoolean("highPrecision");
        if (highPrecision == null) {
            call.reject("缺少 highPrecision 参数", "INVALID_ARGUMENT");
            return;
        }
        Context context = getContext();
        WidgetRefreshScheduler.setHighPrecision(context, highPrecision);
        // 立即按新精度重算重绘并重排下一次闹钟（无小组件时 refreshAll 会取消闹钟）。
        ScheduleWidgetProvider.refreshAll(context);
        call.resolve(WidgetRefreshScheduler.buildStatus(context));
    }

    /**
     * 读取小组件后台刷新状态。
     * <p>读取前先做一次轻量自愈（{@link WidgetRefreshScheduler#reconcile}）：若排程已过期、
     * 或保存的闹钟模式与当前开关/权限不一致（例如用户刚在系统设置里授权/撤销精确闹钟），
     * 会先重排再返回，保证前端看到的状态与真实闹钟一致。</p>
     */
    @PluginMethod
    public void getWidgetRefreshStatus(PluginCall call) {
        Context context = getContext();
        WidgetRefreshScheduler.reconcile(context);
        call.resolve(WidgetRefreshScheduler.buildStatus(context));
    }

    /**
     * 打开系统“闹钟和提醒”（精确闹钟）设置页，返回是否成功打开及当前授权状态。
     * <p>Android 12+ 使用 {@code Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM}；OEM 没有
     * 该页面时回退到应用详情页（{@code reason="app_details"}）。Android 11 及以下无需
     * 该权限，返回 {@code opened=false, reason="not_required"}。无法打开任何设置页时返回
     * {@code opened=false, reason="no_settings_activity"}，由前端提示手动路径：系统设置 →
     * 应用 → 特殊应用权限 → 闹钟和提醒 → ClassUp。</p>
     */
    @PluginMethod
    public void openExactAlarmSettings(PluginCall call) {
        // 使用 Application/Activity Context 均可：Intent 已带 FLAG_ACTIVITY_NEW_TASK，
        // 即使宿主 Context 不是 Activity 也能打开系统设置页。
        call.resolve(WidgetRefreshScheduler.openExactAlarmSettings(getContext()));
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
     * 添加由 launcher 和用户决定；App 不能绕过。请求时传入非空 extras 与小组件预览图，
     * 兼容部分只在有预览时才弹确认框的厂商桌面；vivo/iQOO 桌面若接受了请求但不主动
     * 把桌面拉到前台，则主动回到桌面让确认框有机会显示，仍失败时返回 {@code homeOpened}
     * 供前端提示手动添加。成功回调不需要，是因为小组件数据已提前写入，添加后 launcher
     * 会触发 Provider 的 onUpdate（其中会重绘并排下一次闹钟）。</p>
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
            // 传非 null extras 和预览图：部分 vivo/OPPO 桌面在缺少 extras/preview 时
            // 不会弹出确认框；即使桌面忽略预览，也不影响标准实现。
            Bundle extras = new Bundle();
            try {
                Bitmap preview = ScheduleWidgetProvider.buildPreviewBitmap(getContext());
                if (preview != null) {
                    extras.putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, preview);
                }
            } catch (Throwable ignored) {
                // 预览失败继续用空 extras 请求
            }
            boolean requested = manager.requestPinAppWidget(provider, extras, null);
            result.put("supported", true);
            result.put("requested", requested);
            boolean homeOpened = false;
            if (requested && "vivo".equals(OverlayScheduler.oem())) {
                // 部分 OriginOS 版本会接受请求但不主动把桌面拉到前台；
                // 主动回桌面，让系统确认框有机会显示；若仍未显示，用户可立即长按桌面手动添加。
                try {
                    Intent home = new Intent(Intent.ACTION_MAIN);
                    home.addCategory(Intent.CATEGORY_HOME);
                    home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    getContext().startActivity(home);
                    homeOpened = true;
                } catch (Exception ignored) {
                    // 打不开桌面不影响返回 requested，前端仍会提示手动添加
                }
            }
            result.put("homeOpened", homeOpened);
            call.resolve(result);
        } catch (Exception error) {
            // 与“launcher 不支持”等价处理：让前端提示手动添加，避免崩溃或卡住加载态。
            result.put("supported", true);
            result.put("requested", false);
            call.resolve(result);
        }
    }
}
