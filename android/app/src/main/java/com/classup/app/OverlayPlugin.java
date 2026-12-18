package com.classup.app;

import android.content.Context;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 前端（Vue）与「悬浮提醒 / 灵动岛」之间的控制桥。
 *
 * <p><b>职责边界：</b>本插件只做四件事——<b>询问与授权</b>（打开悬浮窗设置页）、
 * <b>保存开关</b>、<b>同步课表数据</b>、<b>报告状态</b>。真正的窗口渲染、分钟刷新、
 * 闹钟排程分别由 {@link OverlayService} 与 {@link OverlayScheduler} 负责。
 * 首次使用询问的 UI 文案与流程由前端实现，原生只保证「只弹一次」的语义
 * （{@link #markPrompted} + {@link #getStatus} 的 {@code prompted} 字段）。</p>
 *
 * <p><b>为什么所有方法都返回状态而不是 void：</b>悬浮窗权限是「随时可能被系统或用户撤销」的
 * 特殊权限，前端每一次操作后都必须重新拿到真实状态（{@code overlayAllowed}、服务是否在跑、
 * 下一次唤醒时间等），否则 UI 会出现「开关是开的但什么都没发生」的假象。
 * 因此 {@code setXxx} / {@code syncSchedule} 都直接返回完整的 {@link OverlayScheduler#buildStatus}
 * 结构，前端一次调用即可刷新界面。</p>
 *
 * <p><b>线程模型：</b>Capacitor 插件方法在桥接线程执行。这里只调用
 * SharedPreferences / AlarmManager / Context.startForegroundService / startActivity，
 * 全部线程安全且不触碰 View（View 只属于服务主线程），因此不需要切主线程。
 * 注册方式是 {@code @CapacitorPlugin(name = "Overlay")}，由 MainActivity 显式 registerPlugin。</p>
 *
 * <p><b>错误边界（重要）：</b>
 * <ul>
 *   <li>缺少悬浮权限时<b>绝不崩溃</b>：{@code setIslandEnabled(true)} 会先保存开关，
 *       然后返回 {@code needsOverlayPermission=true}、{@code overlayAllowed=false}，
 *       前端据此引导用户点「去授权」，而不是 reject；</li>
 *   <li>系统设置页打不开（OEM 裁剪）时返回 {@code opened=false} 与原因字符串；</li>
 *   <li>缺少必填参数属于开发期错误，明确 reject（{@code INVALID_ARGUMENT}），便于定位；</li>
 *   <li>任何系统调用异常都退化成「不可用」的默认状态，保证 {@code getStatus} 永不 reject。</li>
 * </ul></p>
 */
@CapacitorPlugin(name = "Overlay")
public class OverlayPlugin extends Plugin {

    /**
     * 读取 HUD 状态（唯一可信来源）。
     *
     * <p>字段与 {@code src/hud.ts} 的 {@code HudStatus} 一一对应：
     * {@code supported}、{@code overlayAllowed}、{@code islandEnabled}、{@code reminderEnabled}、
     * {@code prompted}、{@code needsOverlayPermission}、{@code leadMinutes}、
     * {@code serviceRunning}、{@code islandVisible}、{@code nextTriggerAt}、
     * {@code nextTriggerLabel}、{@code lastSyncAt}、{@code lastError}、{@code liveUpdateSupported}。</p>
     *
     * <p>读取前做两件自愈：重排过期/缺失的闹钟（{@link OverlayScheduler#reconcile}），
     * 以及「开关开着、有权限、但服务没在跑」时把服务拉起来——用户刚在系统设置里授权后
     * 返回 App，前端只要调用一次 {@code getStatus()} 就能自动生效，不需要额外步骤。</p>
     */
    @PluginMethod
    public void getStatus(PluginCall call) {
        Context context = getContext();
        try {
            OverlayScheduler.reconcile(context);
            // 即使服务已在运行也发一次刷新：用户从系统「实时更新」设置页返回后，
            // 重新 post 通知才能让系统按新的推广权限重新评估胶囊展示。
            if (OverlayScheduler.canRun(context)) {
                OverlayService.startSafely(context);
            } else {
                OverlayService.cancelSystemLiveNotification(context);
                OverlayService.requestStop(context);
            }
            call.resolve(OverlayScheduler.buildStatus(context));
        } catch (Exception error) {
            // getStatus 是前端每次进设置页都会调用的关键路径：绝不 reject，
            // 用「全关 + 无权限」的安全默认值兜底，让 UI 至少能引导用户去授权。
            call.resolve(safeStatus(context));
        }
    }

    /**
     * 打开系统「显示在其他应用的上层」设置页，返回是否成功打开与当前授权状态。
     *
     * <p>悬浮窗权限不是运行时权限：没有 onRequestPermissionsResult 回调，
     * 用户从设置页返回后由前端重新调用 {@link #getStatus} 判断。因此这里不做结果等待，
     * 只负责把用户送到正确的位置（含 OEM 回退路径）。</p>
     */
    @PluginMethod
    public void requestOverlayPermission(PluginCall call) {
        try {
            call.resolve(OverlayScheduler.openOverlaySettings(getContext()));
        } catch (Exception error) {
            JSObject fallback = new JSObject();
            fallback.put("opened", false);
            fallback.put("overlayAllowed", false);
            fallback.put("reason", "error");
            call.resolve(fallback);
        }
    }

    /**
     * 保存「灵动岛」开关并立即生效。
     *
     * <p>参数：{@code enabled}（boolean，必填）。返回完整状态。
     * 开启时若没有悬浮权限：开关<b>仍然保存</b>（尊重用户意图，用户可能只是先去授权），
     * 但不会启动服务，返回 {@code needsOverlayPermission=true}；
     * 前端应弹「需要先授予悬浮窗权限」并调用 {@link #requestOverlayPermission}。</p>
     */
    @PluginMethod
    public void setIslandEnabled(PluginCall call) {
        Boolean enabled = call.getBoolean("enabled");
        if (enabled == null) {
            call.reject("缺少 enabled 参数", "INVALID_ARGUMENT");
            return;
        }
        applyToggle(call, OverlayScheduler.KEY_ISLAND_ENABLED, enabled);
    }

    /**
     * 保存「悬浮提醒」开关并立即生效。参数与返回同上，key 为 {@code reminderEnabled}。
     *
     * <p>这个开关同时控制两类提醒：原生课前 N 分钟自动弹卡片（设备本地计算），
     * 以及前端通过 {@link #showHudReminder} 显式弹出的自定义时间提醒。</p>
     */
    @PluginMethod
    public void setReminderEnabled(PluginCall call) {
        Boolean enabled = call.getBoolean("enabled");
        if (enabled == null) {
            call.reject("缺少 enabled 参数", "INVALID_ARGUMENT");
            return;
        }
        applyToggle(call, OverlayScheduler.KEY_REMINDER_ENABLED, enabled);
    }

    /**
     * 保存灵动岛呈现方式：{@code system}（默认，系统实时胶囊/Live Updates）或
     * {@code custom}（自定义悬浮胶囊，兼容旧系统）。参数非法时 reject。
     *
     * <p>切换模式本身不改变总开关；切到 custom 时若还没有悬浮窗权限，仍会保存选择并返回
     * {@code needsOverlayPermission=true}，由前端引导授权；切回 system 时不再需要悬浮窗权限。</p>
     */
    @PluginMethod
    public void setIslandMode(PluginCall call) {
        Context context = getContext();
        String mode = call.getString("mode", "");
        if (!OverlayScheduler.MODE_SYSTEM.equals(mode) && !OverlayScheduler.MODE_CUSTOM.equals(mode)) {
            call.reject("mode 必须是 system 或 custom", "INVALID_ARGUMENT");
            return;
        }
        try {
            OverlayScheduler.setIslandMode(context, mode);
            if (OverlayScheduler.canRun(context)) {
                OverlayService.startSafely(context);
            } else {
                OverlayService.cancelSystemLiveNotification(context);
                OverlayService.requestStop(context);
            }
            OverlayScheduler.scheduleNext(context);
            call.resolve(OverlayScheduler.buildStatus(context));
        } catch (Exception error) {
            call.resolve(safeStatus(context));
        }
    }

    /** 打开系统「实时更新 / Live updates」设置页（Android 16+）；旧系统返回 opened=false。 */
    @PluginMethod
    public void openLiveUpdateSettings(PluginCall call) {
        try {
            call.resolve(OverlayScheduler.openLiveUpdateSettings(getContext()));
        } catch (Exception error) {
            JSObject result = new JSObject();
            result.put("opened", false);
            result.put("reason", "error");
            call.resolve(result);
        }
    }

    /**
     * 记录「首次使用询问已经弹过」，使首次询问只出现一次。
     * 只写一个 boolean，不涉及权限与窗口，因此无条件 resolve。
     */
    @PluginMethod
    public void markPrompted(PluginCall call) {
        try {
            OverlayScheduler.markPrompted(getContext());
        } catch (Exception ignored) {
            // 写失败最多导致下次再问一次，不影响功能。
        }
        call.resolve(OverlayScheduler.buildStatus(getContext()));
    }

    /**
     * 同步今日课表（原生渲染所需的最小数据）。
     *
     * <p>参数（二选一，前者优先）：
     * <ul>
     *   <li>{@code date} + {@code courses}：{@code date} 为本地日期 {@code yyyy-MM-dd}，
     *       {@code courses} 为 {@code [{name, room, startMinutes, endMinutes, startTime, endTime}]}；</li>
     *   <li>{@code payload}：已经拼好的 JSON 字符串（与 {@code src/widget.ts} 的 payload 结构兼容，
     *       方便前端复用同一份构建逻辑）。</li>
     * </ul>
     * 可选 {@code leadMinutes}（0–60）：课前提前量，同时控制胶囊出现时间与原生课前提醒。</p>
     *
     * <p>写入后立即重排闹钟；若开关打开且有权限，则顺手拉起服务刷新一次，
     * 保证「刚改了课表，胶囊马上反映」。日期不匹配（跨日）时原生只显示
     * 「课表待更新」，不会展示过期课程。</p>
     */
    @PluginMethod
    public void syncSchedule(PluginCall call) {
        Context context = getContext();
        try {
            long now = System.currentTimeMillis();
            String rawPayload = call.getString("payload");
            String payloadText;
            if (rawPayload != null && rawPayload.trim().startsWith("{")) {
                payloadText = rawPayload.trim();
            } else {
                payloadText = buildPayload(call).toString();
            }
            Integer leadMinutes = call.getInt("leadMinutes");
            if (leadMinutes != null) {
                OverlayScheduler.setLeadMinutes(context, leadMinutes);
            }
            OverlayScheduler.setPayload(context, payloadText, now);
            OverlayScheduler.scheduleNext(context);
            if (OverlayScheduler.canRun(context)) {
                // 服务已在运行时这只是「再来一次 refresh」，幂等。
                OverlayService.startSafely(context);
            }
            call.resolve(OverlayScheduler.buildStatus(context));
        } catch (Exception error) {
            // 同步失败不应打断 App 主流程（课表本身在前端存储里，原生只是展示缓存）。
            call.resolve(safeStatus(context));
        }
    }

    /**
     * 让原生立刻弹一张悬浮提醒卡片（自定义时间提醒到点 / 课前提醒的 JS 侧触发）。
     *
     * <p>参数：{@code title}（必填，卡片标题，通常为课程名或提醒名称）、
     * {@code body}（可选，时间/剩余分钟/教室等副标题）。
     * 返回 {@code {shown, needsOverlayPermission, reason}}：
     * 没有悬浮权限时 {@code shown=false, needsOverlayPermission=true}，前端引导授权即可，
     * 不会 reject，也不会崩。</p>
     *
     * <p>同一时间只显示一条：原生内部有队列，多条提醒会依次播放（每条约 12 秒），
     * 用户也可以点「知道了」提前跳过。</p>
     */
    @PluginMethod
    public void showHudReminder(PluginCall call) {
        Context context = getContext();
        JSObject result = new JSObject();
        String title = call.getString("title", "");
        String body = call.getString("body", "");
        if (title == null || title.trim().isEmpty()) {
            call.reject("缺少 title 参数", "INVALID_ARGUMENT");
            return;
        }
        if (!OverlayScheduler.canDrawOverlays(context)) {
            // 没有权限时不要尝试 addView，也不要启动服务：直接告诉前端需要授权。
            result.put("shown", false);
            result.put("needsOverlayPermission", true);
            result.put("reason", "no_overlay_permission");
            call.resolve(result);
            return;
        }
        boolean shown = OverlayService.showReminder(context, title, body);
        result.put("shown", shown);
        result.put("needsOverlayPermission", false);
        result.put("reason", shown ? "" : "service_start_failed");
        call.resolve(result);
    }

    // ==================================================================
    // 内部工具
    // ==================================================================

    /**
     * 两个开关的公共逻辑：保存 → 决定是否启动/停止服务 → 重排闹钟 → 返回真实状态。
     *
     * <p>顺序刻意固定为「先存偏好，再动服务」：即使启动服务失败（例如 manifest 还没集成
     * {@code FOREGROUND_SERVICE_SPECIAL_USE}），用户的选择也被保存下来，
     * 下一次授权/重启后能自动恢复，不会出现「点了开关又弹回关闭」的观感。</p>
     */
    private void applyToggle(PluginCall call, String key, boolean enabled) {
        Context context = getContext();
        try {
            OverlayScheduler.prefs(context).edit().putBoolean(key, enabled).apply();
            boolean runnable = OverlayScheduler.canRun(context);
            if (runnable) {
                // 有权限：拉服务并立即刷新一次（幂等，重复调用无副作用）。
                OverlayService.startSafely(context);
            } else {
                // 没有任何具备运行条件的能力：清理独立通知并收尾退出，不留常驻空服务。
                OverlayService.cancelSystemLiveNotification(context);
                OverlayService.requestStop(context);
            }
            // 没有权限时 scheduleNext 内部会直接取消闹钟，不会白唤醒进程。
            OverlayScheduler.scheduleNext(context);
            call.resolve(OverlayScheduler.buildStatus(context));
        } catch (Exception error) {
            call.resolve(safeStatus(context));
        }
    }

    /** 把 {@code date} + {@code courses} 拼成原生 payload；不做业务过滤（规则只在前端一份）。 */
    private JSONObject buildPayload(PluginCall call) {
        JSONObject payload = new JSONObject();
        try {
            String date = call.getString("date", "");
            payload.put("date", date == null ? "" : date);
            JSArray courses = call.getArray("courses");
            if (courses == null) {
                payload.put("courses", new JSONArray());
            } else {
                JSONArray normalized = new JSONArray();
                for (int i = 0; i < courses.length(); i++) {
                    JSONObject item = courses.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    normalized.put(item);
                }
                payload.put("courses", normalized);
            }
        } catch (Exception ignored) {
            // 拼装失败时返回一个空 payload：原生会自动按「无数据」处理（不显示），
            // 比 throw 出去让前端 Promise reject 更安全。
        }
        return payload;
    }

    /** 安全默认状态：全关、无权限。仅在系统调用异常时使用。 */
    private JSObject safeStatus(Context context) {
        JSObject result = new JSObject();
        result.put("platform", "android");
        result.put("supported", OverlayScheduler.isSupported());
        result.put("overlayAllowed", false);
        result.put("islandEnabled", false);
        result.put("reminderEnabled", false);
        result.put("islandMode", OverlayScheduler.MODE_SYSTEM);
        result.put("prompted", false);
        result.put("needsOverlayPermission", false);
        result.put("leadMinutes", OverlayScheduler.DEFAULT_LEAD_MINUTES);
        result.put("serviceRunning", false);
        result.put("islandVisible", false);
        result.put("liveUpdateActive", false);
        result.put("nextTriggerAt", 0L);
        result.put("nextTriggerLabel", "无");
        result.put("lastSyncAt", 0L);
        result.put("lastError", "status_unavailable");
        result.put("liveUpdateSupported", false);
        result.put("promotedAllowed", false);
        return result;
    }
}
