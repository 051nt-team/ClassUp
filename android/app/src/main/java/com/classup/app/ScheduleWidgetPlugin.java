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
 * 接收前端计算好的“今日未上课程摘要”和时间进度，写入 SharedPreferences，
 * 然后通知所有 ClassUp 桌面小组件刷新。
 */
@CapacitorPlugin(name = "ScheduleWidget")
public class ScheduleWidgetPlugin extends Plugin {

    @PluginMethod
    public void updateSchedule(PluginCall call) {
        String payload = call.getString("payload", "{}");
        int progress = call.getInt("progress", 0);
        progress = Math.max(0, Math.min(100, progress));

        SharedPreferences prefs = getContext().getSharedPreferences(
            ScheduleWidgetProvider.PREFS_NAME,
            Context.MODE_PRIVATE
        );
        prefs
            .edit()
            .putString(ScheduleWidgetProvider.KEY_PAYLOAD, payload)
            .putInt(ScheduleWidgetProvider.KEY_PROGRESS, progress)
            .apply();

        ScheduleWidgetProvider.refreshAll(getContext());
        call.resolve();
    }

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
     * 应用内“添加桌面小组件”快捷按钮：
     * Android 8.0+ 且当前桌面支持 requestPinAppWidget 时，弹出系统添加确认框。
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
            result.put("supported", true);
            result.put("requested", false);
            call.resolve(result);
        }
    }
}
