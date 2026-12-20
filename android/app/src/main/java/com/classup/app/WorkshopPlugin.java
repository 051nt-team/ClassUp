package com.classup.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * 创意工坊原生桥：
 * - 桌面图标预设切换（只提供内置主图标/工坊备用图标，不接受用户上传）；
 * - 通过启用/禁用 {@code MainActivityIconDefault} / {@code MainActivityIconWorkshop}
 *   两个 activity-alias 切换桌面图标，兼容 Android 8+ 的 Launcher 图标缓存机制；
 * - 偏好存 {@code classup_workshop}，下次启动/覆盖安装由 {@link #ensureLauncherIcon} 对账。
 *
 * <p>注意：切换 alias 后部分桌面需要几秒刷新，或重新添加桌面快捷方式；不删除用户数据、
 * 不清除通知/提醒。{@code DONT_KILL_APP} 尽量保持当前任务不重启。</p>
 */
@CapacitorPlugin(name = "Workshop")
public class WorkshopPlugin extends Plugin {

    static final String PREFS_NAME = "classup_workshop";
    static final String KEY_LAUNCHER_ICON = "launcher_icon";
    static final String ICON_DEFAULT = "default";
    static final String ICON_WORKSHOP = "workshop";
    private static final String ALIAS_DEFAULT = "com.classup.app.MainActivityIconDefault";
    private static final String ALIAS_WORKSHOP = "com.classup.app.MainActivityIconWorkshop";

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    static String currentIcon(Context context) {
        if (context == null) {
            return ICON_DEFAULT;
        }
        try {
            String value = prefs(context).getString(KEY_LAUNCHER_ICON, ICON_DEFAULT);
            return ICON_WORKSHOP.equals(value) ? ICON_WORKSHOP : ICON_DEFAULT;
        } catch (Throwable ignored) {
            return ICON_DEFAULT;
        }
    }

    /**
     * 启动时按偏好对账 alias：默认图标 = Default 开 / Workshop 关；工坊图标反之。
     * 若状态已正确不做任何调用，避免每次启动触发桌面刷新。
     */
    static void ensureLauncherIcon(Context context) {
        if (context == null) {
            return;
        }
        String icon = currentIcon(context);
        boolean wantWorkshop = ICON_WORKSHOP.equals(icon);
        ComponentName defaultComp = new ComponentName(context, ALIAS_DEFAULT);
        ComponentName workshopComp = new ComponentName(context, ALIAS_WORKSHOP);
        PackageManager pm = context.getPackageManager();
        if (pm == null) {
            return;
        }
        boolean defaultEnabled = isComponentEnabled(pm, defaultComp, true);
        boolean workshopEnabled = isComponentEnabled(pm, workshopComp, false);
        if (wantWorkshop) {
            if (!workshopEnabled) {
                pm.setComponentEnabledSetting(
                    workshopComp,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                );
            }
            if (defaultEnabled) {
                pm.setComponentEnabledSetting(
                    defaultComp,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                );
            }
        } else {
            if (!defaultEnabled) {
                pm.setComponentEnabledSetting(
                    defaultComp,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                );
            }
            if (workshopEnabled) {
                pm.setComponentEnabledSetting(
                    workshopComp,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                );
            }
        }
    }

    private static boolean isComponentEnabled(
        PackageManager pm,
        ComponentName component,
        boolean manifestDefault
    ) {
        try {
            int state = pm.getComponentEnabledSetting(component);
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return true;
            }
            if (state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                return false;
            }
            return manifestDefault;
        } catch (Throwable ignored) {
            return manifestDefault;
        }
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        Context context = getContext();
        JSObject result = new JSObject();
        result.put("icon", currentIcon(context));
        call.resolve(result);
    }

    /**
     * 切换桌面图标预置：{@code default} 或 {@code workshop}。
     * 不改变应用内主题/设置；返回 {@code { icon, changed }}。
     */
    @PluginMethod
    public void setLauncherIcon(PluginCall call) {
        Context context = getContext();
        String icon = call.getString("icon", "");
        if (!ICON_DEFAULT.equals(icon) && !ICON_WORKSHOP.equals(icon)) {
            call.reject("icon 必须是 default 或 workshop", "INVALID_ARGUMENT");
            return;
        }
        String previous = currentIcon(context);
        try {
            prefs(context).edit().putString(KEY_LAUNCHER_ICON, icon).apply();
            ensureLauncherIcon(context);
            JSObject result = new JSObject();
            result.put("icon", icon);
            result.put("changed", !icon.equals(previous));
            call.resolve(result);
        } catch (Exception error) {
            // 回滚偏好，避免下次启动仍尝试失败的状态
            try {
                prefs(context).edit().putString(KEY_LAUNCHER_ICON, previous).apply();
            } catch (Throwable ignored) {
                // 忽略
            }
            call.reject("切换桌面图标失败", "ICON_SWITCH_FAILED");
        }
    }
}
