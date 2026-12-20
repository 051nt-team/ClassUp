package com.classup.app;

import android.content.Context;

import com.getcapacitor.Bridge;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginHandle;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * 「新版本摘要推送」的 JS ↔ 原生桥：前端通过它保存当前版本与开关、读取后台检查状态、
 * 手动触发一次检查（设置 → 应用与更新「检查更新」的兜底），以及打开系统通知设置页。
 *
 * <p><b>业务分工：</b>版本比较、GitHub 接口访问、摘要提取、通知发送、闹钟排程全部在原生侧
 * （{@link UpdateNotifyScheduler}），前端只负责展示。原因是后台检查发生在 App 未运行的广播里，
 * 那时 WebView 与 JS 根本不存在，逻辑只能落在原生；插件方法只是同一套原生能力的「手控入口」，
 * 两边共用一份实现，避免出现「前台检查和后台检查结果不一致」。</p>
 *
 * <p><b>线程模型：</b>Capacitor 的 {@code @PluginMethod} 在桥接线程执行。配置、状态读取、
 * 设置页跳转都是轻量平台调用（SharedPreferences / AlarmManager / startActivity 带
 * NEW_TASK，不需要 Activity 上下文），因此直接同步完成；只有 {@link #checkNow(PluginCall)}
 * 涉及网络，必须新建工作线程，绝不在桥接线程做 IO。{@code PluginCall.resolve} 本身线程安全，
 * 可以在工作线程回调。</p>
 *
 * <p><b>错误边界：</b>后台检查失败（无网络、GitHub 不可达、限流、解析异常）不 reject，
 * 而是通过 {@code checkNow} 返回值里的 {@code error} 字段交给前端展示；只有「开发者传错参数」
 * （例如 configure 缺少 currentVersion、setEnabled 缺少 enabled）才 reject 并带错误码，
 * 便于开发期尽快发现调用错误。对应 JS 封装见 {@code src/update-notify.ts}，它在非原生平台
 * 和异常情况下都返回安全默认值，不会让 UI 卡在异常态。</p>
 *
 * <p><b>是否需要改 MainActivity：</b>需要——本项目没有开启 Capacitor 的自动插件注册，
 * 所有自定义插件都在 {@code MainActivity.onCreate()} 里手动 {@code registerPlugin(...)}
 * （见该文件注释）。缺少这一行时 JS 调用会报插件未实现，但后台闹钟/广播（Receiver 那条链路）
 * 不受影响。</p>
 */
@CapacitorPlugin(name = "UpdateNotify")
public class UpdateNotifyPlugin extends Plugin {

    /**
     * 保存当前版本、开关与检查周期，并立即重排下一次后台检查，返回保存后的完整状态。
     *
     * <p>参数：{@code currentVersion}（必填，例如 "1.4.0"，用于版本比较与 User-Agent）；
     * {@code enabled}（可选，缺省保持当前值，默认 true）；{@code intervalHours}（可选，
     * 6/12/24，其他数值会被归一到最近的档位，缺省保持当前值，默认 12）。</p>
     *
     * <p>为什么不在每次 configure 时都把下一次检查重置为「现在 + 周期」：用户每天多次打开 App
     * 会让后台检查永远排不到时间。这里只在「从关闭切到开启」或「周期档位变化」时重置，
     * 其余情况只是把同一个时间点重新交给 AlarmManager（顺带修复重启后被清空的闹钟）。</p>
     */
    @PluginMethod
    public void configure(PluginCall call) {
        String currentVersion = call.getString("currentVersion");
        if (currentVersion == null || currentVersion.trim().isEmpty()) {
            call.reject("缺少 currentVersion 参数", "INVALID_ARGUMENT");
            return;
        }
        Boolean enabled = call.getBoolean("enabled");
        Integer intervalHours = call.getInt("intervalHours");
        String ignoredVersion = call.getString("ignoredVersion");
        call.resolve(
            UpdateNotifyScheduler.configure(
                getContext(),
                currentVersion,
                enabled,
                intervalHours,
                ignoredVersion
            )
        );
    }

    /**
     * 读取后台检查状态：开关、周期、下一次检查时间（epoch 毫秒 + 本地可读文案）、最近检查时间、
     * 最近一次查到的版本、最近一次错误、通知权限状态。
     * <p>读取前先做一次轻量自愈（{@link UpdateNotifyScheduler#reconcile(Context)}）：排程过期
     * （设备关机/被强停后闹钟丢失）会重新排上，保证前端看到的时间与真实闹钟一致。</p>
     */
    @PluginMethod
    public void getStatus(PluginCall call) {
        UpdateNotifyScheduler.reconcile(getContext());
        call.resolve(UpdateNotifyScheduler.buildStatus(getContext()));
    }

    /**
     * 打开/关闭后台检查，立即生效并返回最新状态。
     * <p>参数：{@code enabled}（必填 boolean）。关闭会取消已排的闹钟并把 nextCheckAt 清零；
     * 重新打开会立刻排下一次检查（不会因为「上次关了很久」而在后台疯狂补检）。</p>
     */
    @PluginMethod
    public void setEnabled(PluginCall call) {
        Boolean enabled = call.getBoolean("enabled");
        if (enabled == null) {
            call.reject("缺少 enabled 参数", "INVALID_ARGUMENT");
            return;
        }
        call.resolve(UpdateNotifyScheduler.setEnabled(getContext(), enabled.booleanValue()));
    }

    /**
     * 立刻在后台线程检查一次，返回 {@code { hasUpdate, version?, summary?, error? }}。
     * 用于「设置 → 应用与更新 → 检查更新」的兜底路径：JS 侧自有检查失败（超时/被限流）时可以走原生这条通道，
     * 两者行为完全一致（同一个解析、同一套去重与通知逻辑），因此发现新版本时同样会发通知，
     * 且同一版本仍只通知一次。
     * <p>网络与解析异常不 reject，而是放在 {@code error} 字段里返回；只有进程级意外才走兜底
     * 对象，保证前端 Promise 永远能结束。</p>
     */
    @PluginMethod
    public void checkNow(PluginCall call) {
        final Context context = getContext();
        // 网络 IO 不能占用 Capacitor 桥接线程；检查是低频的手动操作，新建线程即可。
        new Thread(
            () -> {
                try {
                    call.resolve(UpdateNotifyScheduler.runCheck(context));
                } catch (Exception error) {
                    JSObject fallback = new JSObject();
                    fallback.put("hasUpdate", false);
                    fallback.put("error", "检查更新失败");
                    call.resolve(fallback);
                }
            },
            "classup-update-check-now"
        )
            .start();
    }

    /**
     * 打开系统的「应用通知」设置页，返回 {@code { opened, reason? }}。
     * 个别 ROM 没有该页面时会回退到应用详情页；两者都失败时 {@code opened=false}，
     * 由前端提示用户手动进入系统设置开启通知。
     */
    @PluginMethod
    public void openNotificationSettings(PluginCall call) {
        call.resolve(UpdateNotifyScheduler.openNotificationSettings(getContext()));
    }

    /** App 已在前台时点击更新通知（singleTask onNewIntent）：立即向前端派发事件触发更新弹窗。 */
    static void dispatchNotificationTap(Bridge bridge) {
        if (bridge == null) {
            return;
        }
        PluginHandle handle = bridge.getPlugin("UpdateNotify");
        Plugin instance = handle == null ? null : handle.getInstance();
        if (instance instanceof UpdateNotifyPlugin) {
            ((UpdateNotifyPlugin) instance).emitNotificationTap();
        }
    }

    private void emitNotificationTap() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        notifyListeners("updateNotificationTapped", UpdateNotifyScheduler.buildStatus(context));
    }
}
