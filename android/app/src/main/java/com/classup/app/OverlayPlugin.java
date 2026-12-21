package com.classup.app;

import android.content.Context;
import android.os.Build;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 前端（Vue）与「悬浮提醒 / ClassUp 顶部胶囊」之间的控制桥。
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

    /** 「测试胶囊」固定文案（system/custom 两种模式仅副文时长不同）。 */
    private static final String CAPSULE_TEST_TITLE = "ClassUp 胶囊测试";
    private static final String CAPSULE_TEST_BODY_SYSTEM = "胶囊示例 · 约 15 秒后消失";
    private static final String CAPSULE_TEST_BODY_CUSTOM = "胶囊示例 · 约 12 秒后消失";

    /**
     * 读取 HUD 状态（唯一可信来源）。
     *
     * <p>字段与 {@code src/hud.ts} 的 {@code HudStatus} 一一对应：
     * {@code supported}、{@code overlayAllowed}、{@code islandEnabled}、{@code reminderEnabled}、
     * {@code prompted}、{@code needsOverlayPermission}、{@code leadMinutes}、
     * {@code serviceRunning}、{@code islandVisible}、{@code nextTriggerAt}、
     * {@code nextTriggerLabel}、{@code lastSyncAt}、{@code lastError}、{@code liveUpdateSupported}、
     * {@code oem}、{@code suggestCustomCapsule}。</p>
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
     * 保存顶部胶囊开关并立即生效。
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
     * </p>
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
     * 保存「开机自启动」开关：开机后自动启动后台胶囊/课前提醒服务（不打开 App 界面）。
     * 关闭后只保留闹钟定时触发，开机时不主动拉起服务。参数 enabled 必填。
     */
    @PluginMethod
    public void setAutoStartEnabled(PluginCall call) {
        Boolean enabled = call.getBoolean("enabled");
        if (enabled == null) {
            call.reject("缺少 enabled 参数", "INVALID_ARGUMENT");
            return;
        }
        Context context = getContext();
        try {
            OverlayScheduler.setAutoStartEnabled(context, enabled);
            call.resolve(OverlayScheduler.buildStatus(context));
        } catch (Exception error) {
            call.resolve(safeStatus(context));
        }
    }

	/**
	 * 保存全局「通知震动」开关（默认开启）：更新摘要、课程胶囊/悬浮提醒
	 * 均受此开关控制；关闭后全部不震动。参数 {@code enabled} 必填，缺失时 reject。
	 */
	@PluginMethod
	public void setNotificationVibrationEnabled(PluginCall call) {
		Boolean enabled = call.getBoolean("enabled");
		if (enabled == null) {
			call.reject("缺少 enabled 参数", "INVALID_ARGUMENT");
			return;
		}
		Context context = getContext();
		try {
			NotificationVibration.setEnabled(context, enabled);
			call.resolve(OverlayScheduler.buildStatus(context));
		} catch (Exception error) {
			call.resolve(safeStatus(context));
		}
	}

    /**
     * 保存顶部胶囊呈现方式：{@code system}（默认，系统实时胶囊/Live Updates）或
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

	/**
	 * 保存自定义悬浮胶囊的视觉风格（创意工坊）：classic（墨色）/ light（浅色）/ accent（主题色）。
	 * 系统胶囊由系统渲染，不受此设置影响；参数缺失/非法时 reject。
	 */
	@PluginMethod
	public void setIslandStyle(PluginCall call) {
		Context context = getContext();
		String style = call.getString("style", "");
		if (
			!OverlayScheduler.ISLAND_STYLE_CLASSIC.equals(style) &&
			!OverlayScheduler.ISLAND_STYLE_LIGHT.equals(style) &&
			!OverlayScheduler.ISLAND_STYLE_ACCENT.equals(style)
		) {
			call.reject("style 必须是 classic / light / accent", "INVALID_ARGUMENT");
			return;
		}
		try {
			OverlayScheduler.setIslandStyle(context, style);
			if (OverlayScheduler.canRun(context)) {
				OverlayService.startSafely(context);
			}
			call.resolve(OverlayScheduler.buildStatus(context));
		} catch (Exception error) {
			call.resolve(safeStatus(context));
		}
	}

	/** 同步 App 主题色（#RRGGBB），供「主题色灵动岛」使用；不改变 App 设置。 */
	@PluginMethod
	public void setAccent(PluginCall call) {
		Context context = getContext();
		String color = call.getString("color", "");
		if (color == null || !color.matches("#[0-9a-fA-F]{6}")) {
			call.reject("color 必须是 #RRGGBB", "INVALID_ARGUMENT");
			return;
		}
		try {
			OverlayScheduler.setAccent(context, color);
			if (OverlayScheduler.canRun(context)) {
				OverlayService.startSafely(context);
			}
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
     * 「测试胶囊」：在「设置 → 实时胶囊与悬浮提醒」里让用户即时验证当前模式能否展示胶囊。
     *
     * <p>参数：{@code mode}（可选，{@code 'system'} 或 {@code 'custom'}；缺省/非法时取当前
     * {@code islandMode}）。返回
     * {@code {shown, mode, needsOverlayPermission, reason, promotedAllowed, liveUpdateSupported, notificationsEnabled}}：</p>
     * <ul>
     *   <li><b>system</b>：API 36+ 且通知可用（应用通知开启 + {@code classup_live} 渠道未被禁用）时，
     *       发一条约 15 秒的临时 Live Update 通知（标题「ClassUp 胶囊测试」、副文
     *       「胶囊示例 · 约 15 秒后消失」）；<b>不要求</b>灵动岛开关或系统实时更新开关已打开。
     *       API &lt; 36 → {@code reason="unsupported"}；通知关闭 → {@code reason="notifications_disabled"}；
     *       提交失败 → {@code reason="notification_post_failed"}。</li>
     *   <li><b>custom</b>：无悬浮窗权限 → {@code shown=false, needsOverlayPermission=true,
     *       reason="no_overlay_permission"}；有权限 → 走 {@link OverlayService#showReminder}
     *       弹一张约 12 秒的悬浮卡片（同一文案），{@code shown} 为服务启动是否成功；
     *       失败时 {@code reason="service_start_failed"}。</li>
     *   <li>成功时 {@code reason=""}。{@code promotedAllowed} 表示系统是否允许本应用发布推广型
     *       常驻通知（Android 16+ 才可能为 true），前端可据此提示用户去系统允许实时更新；
     *       {@code notificationsEnabled} 为应用通知/实时渠道可用性；{@code liveUpdateSupported}
     *       为 API &gt;= 36。</li>
     * </ul>
     *
     * <p>本方法不 reject：任何异常都 resolve 结构化结果。</p>
     */
    @PluginMethod
    public void testCapsule(PluginCall call) {
        Context context = getContext();
        JSObject result = new JSObject();
        boolean liveUpdateSupported = Build.VERSION.SDK_INT >= 36;
        boolean notificationsEnabled = OverlayService.areNotificationsEnabled(context);
        boolean promotedAllowed = OverlayScheduler.canPostPromotedNotifications(context);
        boolean overlayAllowed = OverlayScheduler.canDrawOverlays(context);
        try {
            String requested = call.getString("mode", "");
            requested = requested == null ? "" : requested.trim().toLowerCase(java.util.Locale.ROOT);
            String mode;
            if (OverlayScheduler.MODE_CUSTOM.equals(requested)) {
                mode = OverlayScheduler.MODE_CUSTOM;
            } else if (OverlayScheduler.MODE_SYSTEM.equals(requested)) {
                mode = OverlayScheduler.MODE_SYSTEM;
            } else {
                // 未指定/非法：按当前顶部胶囊模式测试（与前端「当前模式」按钮语义一致）。
                mode = OverlayScheduler.islandMode(context);
            }
            boolean shown = false;
            boolean needsOverlayPermission = false;
            String reason = "";
            if (OverlayScheduler.MODE_CUSTOM.equals(mode)) {
                if (!overlayAllowed) {
                    needsOverlayPermission = true;
                    reason = "no_overlay_permission";
                } else {
                    shown = OverlayService.showReminder(
                        context,
                        CAPSULE_TEST_TITLE,
                        CAPSULE_TEST_BODY_CUSTOM
                    );
                    if (!shown) {
                        reason = "service_start_failed";
                    }
                }
            } else {
                if (!liveUpdateSupported) {
                    reason = "unsupported";
                } else if (!notificationsEnabled) {
                    reason = "notifications_disabled";
                } else {
                    shown = OverlayService.showTransientCapsule(
                        context,
                        CAPSULE_TEST_TITLE,
                        CAPSULE_TEST_BODY_SYSTEM,
                        OverlayService.TRANSIENT_CAPSULE_DURATION_MS
                    );
                    if (!shown) {
                        reason = "notification_post_failed";
                    }
                }
            }
            result.put("shown", shown);
            result.put("mode", mode);
            result.put("needsOverlayPermission", needsOverlayPermission);
            result.put("reason", reason);
            result.put("promotedAllowed", promotedAllowed);
            result.put("liveUpdateSupported", liveUpdateSupported);
            result.put("notificationsEnabled", notificationsEnabled);
        } catch (Exception error) {
            result.put("shown", false);
            result.put("mode", OverlayScheduler.MODE_SYSTEM);
            result.put("needsOverlayPermission", false);
            result.put("reason", "error");
            result.put("promotedAllowed", promotedAllowed);
            result.put("liveUpdateSupported", liveUpdateSupported);
            result.put("notificationsEnabled", notificationsEnabled);
        }
        call.resolve(result);
    }

    /**
     * 胶囊诊断：返回设备/系统/OEM、通知与权限状态、胶囊开关与运行状态，
     * 供「胶囊诊断」页定位「为什么没弹/为什么延迟」。
     *
     * <p>字段与 task-15 / {@code src/hud.ts} 的 {@code CapsuleDiagnostics} 对应：
     * {@code sdkInt, androidVersion, manufacturer, brand, model, oem, notificationsEnabled,
     * liveUpdateSupported, promotedAllowed, overlayAllowed, exactAlarmAllowed,
     * batteryOptimizationIgnored, islandEnabled, islandMode, reminderEnabled,
     * serviceRunning, liveUpdateActive, islandVisible, suggestCustomCapsule}。只读取系统与偏好信息，
     * 不包含账号/课表数据。本方法不 reject，查询异常时各字段退化为安全默认值。</p>
     */
    @PluginMethod
    public void getCapsuleDiagnostics(PluginCall call) {
        Context context = getContext();
        call.resolve(buildCapsuleDiagnostics(context));
    }

    /**
     * 打开系统「电池优化」设置页（失败回退应用详情页），返回 {@code {opened, reason?}}。
     * 不申请 {@code REQUEST_IGNORE_BATTERY_OPTIMIZATIONS} 权限，由用户自行把本应用设为不优化。
     */
    @PluginMethod
    public void openBatteryOptimizationSettings(PluginCall call) {
        Context context = getContext();
        try {
            call.resolve(OverlayScheduler.openBatteryOptimizationSettings(context));
        } catch (Exception error) {
            JSObject result = new JSObject();
            result.put("opened", false);
            result.put("reason", "error");
            call.resolve(result);
        }
    }

    /**
     * 打开系统「闹钟和提醒」（精确闹钟）授权页（失败回退应用详情页）。
     * 返回 {@code {opened, exactAlarmAllowed, reason?}}；Android 11 及以下无需授权
     * （{@code opened=false, reason="not_required", exactAlarmAllowed=true}）。
     */
    @PluginMethod
    public void openExactAlarmSettings(PluginCall call) {
        Context context = getContext();
        try {
            call.resolve(OverlayScheduler.openExactAlarmSettings(context));
        } catch (Exception error) {
            JSObject result = new JSObject();
            result.put("opened", false);
            result.put("exactAlarmAllowed", WidgetRefreshScheduler.canScheduleExactAlarms(context));
            result.put("reason", "error");
            call.resolve(result);
        }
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
	result.put("autoStartEnabled", true);
	result.put("notificationVibrationEnabled", true);
	result.put("islandMode", OverlayScheduler.MODE_SYSTEM);
	result.put("islandStyle", OverlayScheduler.ISLAND_STYLE_CLASSIC);
	result.put("accent", OverlayScheduler.DEFAULT_ACCENT);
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
        result.put("oem", OverlayScheduler.oem());
        result.put("suggestCustomCapsule", false);
        return result;
    }

    /**
     * 组装胶囊诊断对象：先填安全默认值，再逐项覆盖真实值；任何系统查询异常都不会让
     * 返回结构缺字段（前端诊断页按固定字段渲染）。
     */
    private JSObject buildCapsuleDiagnostics(Context context) {
        JSObject result = new JSObject();
        result.put("sdkInt", 0);
        result.put("androidVersion", "");
        result.put("manufacturer", "");
        result.put("brand", "");
        result.put("model", "");
        result.put("oem", "other");
        result.put("notificationsEnabled", false);
        result.put("liveUpdateSupported", false);
        result.put("promotedAllowed", false);
        result.put("overlayAllowed", false);
        result.put("exactAlarmAllowed", false);
        result.put("batteryOptimizationIgnored", false);
        result.put("islandEnabled", false);
        result.put("islandMode", OverlayScheduler.MODE_SYSTEM);
        result.put("reminderEnabled", false);
        result.put("serviceRunning", false);
        result.put("liveUpdateActive", false);
        result.put("islandVisible", false);
        result.put("suggestCustomCapsule", false);
        try {
            boolean overlayAllowed = OverlayScheduler.canDrawOverlays(context);
            boolean liveUpdateSupported = Build.VERSION.SDK_INT >= 36;
            boolean promotedAllowed = OverlayScheduler.canPostPromotedNotifications(context);
            result.put("sdkInt", Build.VERSION.SDK_INT);
            result.put("androidVersion", Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE);
            result.put("manufacturer", Build.MANUFACTURER == null ? "" : Build.MANUFACTURER);
            result.put("brand", Build.BRAND == null ? "" : Build.BRAND);
            result.put("model", Build.MODEL == null ? "" : Build.MODEL);
            result.put("oem", OverlayScheduler.oem());
            result.put("notificationsEnabled", OverlayService.areNotificationsEnabled(context));
            result.put("liveUpdateSupported", liveUpdateSupported);
            result.put("promotedAllowed", promotedAllowed);
            result.put("overlayAllowed", overlayAllowed);
            result.put("exactAlarmAllowed", WidgetRefreshScheduler.canScheduleExactAlarms(context));
            result.put(
                "batteryOptimizationIgnored",
                OverlayScheduler.isIgnoringBatteryOptimizations(context)
            );
            result.put("islandEnabled", OverlayScheduler.isIslandEnabled(context));
            result.put("islandMode", OverlayScheduler.islandMode(context));
            result.put("reminderEnabled", OverlayScheduler.isReminderEnabled(context));
            result.put("autoStartEnabled", OverlayScheduler.isAutoStartEnabled(context));
            result.put("serviceRunning", OverlayService.isRunning());
            result.put("liveUpdateActive", OverlayService.isLiveActive());
            result.put("islandVisible", OverlayService.isIslandVisible());
            result.put("suggestCustomCapsule", OverlayScheduler.suggestCustomCapsule(context));
        } catch (Throwable ignored) {
            // 保留安全默认值：结构完整、不 reject。
        }
        return result;
    }
}
