package com.classup.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.ColorStateList;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Display;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

/**
 * 悬浮提醒卡片 + ClassUp 顶部胶囊的唯一宿主（前台服务）。
 *
 * <p><b>为什么两者共用一个服务：</b>它们都需要 {@code SYSTEM_ALERT_WINDOW}、都需要「按当前时间
 * 每分钟刷新」、都需要在课程边界被唤醒。合成一个前台服务只有一份常驻通知、一个 Handler、
 * 一个 WindowManager 会话，用户只需理解「一个开关」而不是两个后台进程；两个能力仍然可以
 * 独立开关（{@code islandEnabled} / {@code reminderEnabled}），互不依赖。</p>
 *
 * <p><b>窗口类型与手势：</b>使用 {@code TYPE_APPLICATION_OVERLAY}（API 26+ 唯一允许的悬浮窗类型），
 * {@code PixelFormat.TRANSLUCENT} 支持圆角透明阴影，{@code FLAG_NOT_FOCUSABLE} 保证不抢输入焦点、
 * 不遮挡输入法。没有加 {@code FLAG_NOT_TOUCHABLE}：卡片需要点「知道了/打开 App」，胶囊需要点击展开。
 * 因此<b>窗口必须贴合内容尺寸</b>（两个布局都是 wrap_content）：悬浮窗口的触摸区域等于窗口矩形，
 * 透明但属于窗口的像素会吃掉下方 App 的点击。这也是胶囊展开面板用 GONE（不参与测量）而不是
 * INVISIBLE 的原因。</p>
 *
 * <p><b>为什么胶囊以「读数型」窗口而不是系统 Live Updates：</b>系统 Live Updates / 状态栏芯片
 * 只对特定类别（通话、导航、配送、计时）开放，普通学习类 App 无法稳定获得；在 Android 16（API 36）
 * 及以上，本服务会 best-effort 用 {@link Notification.ProgressStyle} 给常驻通知加一条进度，
 * 但那是「通知栏里的补充」而不是主展示。主展示始终是自定义悬浮胶囊——它跨 OEM、跨系统版本可用。</p>
 *
 * <p><b>生命周期（"无常驻空服务"）：</b>
 * <ul>
 *   <li>两个开关都关闭、或没有悬浮权限 → 立刻 {@code stopSelf}，并取消闹钟；</li>
 *   <li>至少一个开关打开且有权 → 保持前台服务；胶囊无内容显示时只隐藏视图、不退出服务，
 *       因为下一次课程边界需要随时可渲染（服务空闲时不做任何轮询，只有闹钟/Handler 定时点）；</li>
 *   <li>两个开关都关但有排队中的卡片 → 继续存活到卡片播完。</li>
 * </ul></p>
 *
 * <p><b>线程模型：</b>Service 的回调都在主线程；所有 WindowManager 操作、Handler tick、
 * 动画/超时都只在主线程执行，因此没有额外加锁。插件侧（桥接线程）只通过
 * {@link #startSafely} / {@link #requestStop} / {@link #showReminder} 发 Intent 或 stopService，
 * 不直接触碰 View；静态状态标志用 {@code volatile} 保证跨线程可见性。</p>
 *
 * <p><b>电量取舍：</b>
 * <ul>
 *   <li>不持有 WakeLock、不做网络、不做 IO（payload 每次 refresh 从 SharedPreferences 读一次，几 KB）；</li>
 *   <li>胶囊可见期间：主线程 Handler 每分钟 tick 一次（对齐整分），用于「剩 N 分钟」文案与通知进度；
 *       此时屏幕基本是亮的，tick 成本可以忽略；</li>
 *   <li>胶囊不可见期间：<b>不</b>用 Handler 长延时等待（Doze 下 uptime 不走，会严重漂移），
 *       完全交给 AlarmManager 的非精确闹钟；</li>
 *   <li>卡片显示期间：只有一个 12 秒超时 Handler，不需要 tick。</li>
 * </ul></p>
 *
 * <p><b>权限被拒/被撤销：</b>所有系统调用（WindowManager.addView、startForeground、
 * Settings.canDrawOverlays、getCurrentWindowMetrics）都在 try-catch 内。缺权限时不会崩溃：
 * 记录 {@link #lastError()}，停掉服务，由前端的 {@code getStatus()} 引导用户去授权。</p>
 */
public class OverlayService extends Service {

    /** 刷新请求（插件同步课表 / 系统广播 / 闹钟 / 开关变化后都可以发）。 */
    static final String ACTION_REFRESH = "com.classup.app.action.HUD_REFRESH";
    /** JS 显式要求弹一张提醒卡片。 */
    static final String ACTION_REMINDER = "com.classup.app.action.HUD_REMINDER";
    /** 请求收尾并退出（两个开关都关掉）。 */
    static final String ACTION_STOP = "com.classup.app.action.HUD_STOP";
    /** 闹钟到点唤醒（与 {@link OverlayScheduler#ACTION_ALARM} 保持一致）。 */
    static final String ACTION_ALARM = OverlayScheduler.ACTION_ALARM;

    static final String EXTRA_TITLE = "title";
    static final String EXTRA_BODY = "body";

    /** 常驻通知 id（固定值：同一个前台服务只应有一条通知）。 */
    private static final int NOTIFICATION_ID = 0x48554431; // "HUD1"
    private static final int NOTIFICATION_ACTION_REQUEST = 0x48554432;
    private static final int PENDING_OPEN_APP_REQUEST = 0x48554433;
    /**
     * 临时提醒胶囊通知 id（独立于 FGS/课程胶囊的 {@link #NOTIFICATION_ID}）：
     * 「测试胶囊」时短暂发布，绝不覆盖课程实时胶囊与前台服务通知。
     */
    static final int TRANSIENT_NOTIFICATION_ID = 0x48554433; // "HUD3"
    private static final int TRANSIENT_OPEN_REQUEST = 0x48554435;
    private static final int TRANSIENT_DISMISS_REQUEST = 0x48554436;

    /** 临时提醒胶囊的默认展示时长（约 15 秒，由 setTimeoutAfter + Handler 双保险自动取消）。 */
    static final long TRANSIENT_CAPSULE_DURATION_MS = 15_000L;
    private static final long TRANSIENT_MIN_DURATION_MS = 1_000L;
    private static final long TRANSIENT_MAX_DURATION_MS = 60_000L;

    /** 临时提醒胶囊被点击：取消通知并打开 App（由 CapsuleTestReceiver 处理）。 */
    static final String ACTION_TRANSIENT_OPEN = "com.classup.app.action.HUD_TRANSIENT_OPEN";
    /** 临时提醒胶囊点「知道了」：仅取消通知（由 CapsuleTestReceiver 处理）。 */
    static final String ACTION_TRANSIENT_DISMISS = "com.classup.app.action.HUD_TRANSIENT_DISMISS";

    /** 临时提醒胶囊的超时清理状态（跨线程调用：插件桥接线程 / 广播主线程 / 服务主线程）。 */
    private static final Object TRANSIENT_LOCK = new Object();
    private static Handler sTransientHandler;
    private static Runnable sTransientTimeout;
    private static long sTransientToken = 0L;

    private static final String CHANNEL_ID = "classup_hud";
	private static final String CHANNEL_NAME = "悬浮提醒与胶囊";
    /**
     * 系统实时胶囊（Android 16+ Live Updates / 厂商流体云等）使用的通知渠道。
     * 与低优先级常驻通知分开：系统 Live Updates 通常要求 IMPORTANCE_DEFAULT 及以上，
     * 且用户可以在系统设置里单独关闭/允许本应用的实时更新。
     */
    private static final String LIVE_CHANNEL_ID = "classup_live";
    private static final String LIVE_CHANNEL_NAME = "课程实时胶囊";

    /** 提醒卡片自动消失时间：约 12 秒（需求要求）。 */
    private static final long CARD_TIMEOUT_MS = 12_000L;
    /** 胶囊展开后自动收起的时间：避免用户忘记收起后长期遮住状态栏下方区域。 */
    private static final long PANEL_TIMEOUT_MS = 10_000L;
    /** 一条卡片消失到显示下一条之间的间隔，避免同帧移除/添加造成闪烁。 */
    private static final long CARD_GAP_MS = 260L;

    /** 服务是否在跑（供插件 getStatus 展示；跨线程读，用 volatile）。 */
    private static volatile boolean sRunning = false;
    /** 胶囊当前是否真正显示（供 getStatus 展示）。 */
    private static volatile boolean sIslandVisible = false;
    /** 系统实时胶囊当前是否处于活跃展示窗口（供 getStatus 展示；与自定义悬浮胶囊区分）。 */
    private static volatile boolean sLiveActive = false;
    /** 最近一次失败原因（空串表示无错误）：no_overlay_permission / foreground_start_failed / add_view_failed / disabled。 */
    private static volatile String sLastError = "";

    private Handler main;
    private Context uiContext;
    private WindowManager windowManager;
    private int touchSlop;
    private boolean foregroundStarted;
    private boolean shuttingDown;

	private View cardView;
	private String lastNotificationSignature = "";
    private static String sLastVibrationSignature = "";
    /**
     * 服务/进程启动后的第一次通知刷新只记录状态，不震动。
     * 否则每次冷启动 App（服务随进程重建）都会把「初始化」误当成课程状态变化而震一下。
     */
    private static boolean sVibrationInitialized = false;
    private WindowManager.LayoutParams cardParams;
    private final ArrayDeque<Reminder> queue = new ArrayDeque<>();

    private View islandView;
    private WindowManager.LayoutParams islandParams;
    private Runnable tickRunnable;

    /** 一条待展示的提醒（标题 + 内容）。卡片同一时间只显示一条，其余排队。 */
    private static final class Reminder {
        final String title;
        final String body;

        Reminder(String title, String body) {
            this.title = title == null ? "" : title;
            this.body = body == null ? "" : body;
        }
    }

    // ==================================================================
    // 对外静态入口（插件 / 系统广播 / 闹钟使用）
    // ==================================================================

    /** 服务是否在运行。 */
    static boolean isRunning() {
        return sRunning;
    }

    static boolean isIslandVisible() {
        return sIslandVisible;
    }

    static boolean isLiveActive() {
        return sLiveActive;
    }

    static String lastError() {
        return sLastError == null ? "" : sLastError;
    }

    /**
     * 安全地拉起服务（startForegroundService）。
     *
     * <p>所有失败都必须吞掉：如果 manifest 里的 {@code FOREGROUND_SERVICE_SPECIAL_USE} 权限或
     * {@code android:foregroundServiceType} 还没集成，Android 14+ 会直接抛异常；
     * 插件不能因此 reject，而是记录原因到 {@link #sLastError} 让 {@code getStatus()} 告诉前端。</p>
     */
    static boolean startSafely(Context context) {
        if (context == null) {
            return false;
        }
        try {
            Intent intent = new Intent(context, OverlayService.class);
            intent.setAction(ACTION_REFRESH);
            context.startForegroundService(intent);
            return true;
        } catch (Exception error) {
            sLastError = "service_start_failed";
            return false;
        }
    }

    /**
     * 后台无悬浮窗权限时，直接通过 NotificationManager 刷新系统实时胶囊（Live Updates）通知，
     * 避免 Android 12–17 在后台触发 ForegroundServiceStartNotAllowedException。
     */
    static void syncSystemLiveNotification(Context context) {
        if (context == null) {
            return;
        }
        if (!OverlayScheduler.canRunSystemIsland(context)) {
            cancelSystemLiveNotification(context);
            return;
        }
        createNotificationChannels(context);
        long now = System.currentTimeMillis();
        OverlayScheduler.Timeline.Snapshot snapshot = OverlayScheduler.Timeline.resolve(
            OverlayScheduler.payload(context),
            now,
            TimeZone.getDefault(),
            OverlayScheduler.leadMinutes(context)
        );
        boolean liveActive = snapshot != null && snapshot.islandVisible && !snapshot.stale;
        sLiveActive = liveActive;
        try {
            NotificationManager manager =
                (NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
		manager.notify(
			NOTIFICATION_ID,
			buildNotification(context, snapshot, false, liveActive, true)
		);
		vibrateForSignature(
			context,
			notificationSignature(snapshot, liveActive, true)
		);
		sLastError = "";
        } catch (Exception ignored) {
            sLastError = "notification_update_failed";
        }
    }

    /** 取消独立发布的系统实时胶囊通知（服务已停且系统胶囊关闭时调用）。 */
    static void cancelSystemLiveNotification(Context context) {
        if (context == null) {
            return;
        }
        sLiveActive = false;
        try {
            NotificationManager manager =
                (NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) {
                manager.cancel(NOTIFICATION_ID);
            }
        } catch (Exception ignored) {
            // 忽略。
        }
    }

    /** 请求把服务收尾（两个开关都关闭时调用）。用 stopService，不触发 FGS 启动约束。 */
    static void requestStop(Context context) {
        if (context == null) {
            return;
        }
        try {
            context.stopService(new Intent(context, OverlayService.class));
        } catch (Exception ignored) {
            // 停止失败无副作用：服务下次 refresh 时也会自行 stopSelf。
        }
    }

    /**
     * 测试胶囊时弹一条自定义悬浮提醒。
     */
    static boolean showReminder(Context context, String title, String body) {
        if (context == null) {
            return false;
        }
        try {
            Intent intent = new Intent(context, OverlayService.class);
            intent.setAction(ACTION_REMINDER);
            intent.putExtra(EXTRA_TITLE, title);
            intent.putExtra(EXTRA_BODY, body);
            context.startForegroundService(intent);
            return true;
        } catch (Exception error) {
            sLastError = "service_start_failed";
            return false;
        }
    }

    /**
     * 发一条「临时提醒胶囊」通知（测试胶囊用）。
     *
     * <p><b>为什么不是前台服务：</b>系统 Live Updates / 悬浮窗都不可用时，本方法仍要能在后台
     * 广播接收器里直接调用，因此走 {@link NotificationManager#notify}（无需启动 Service），
     * 也彻底规避 Android 12–17 后台启动 FGS 的限制。通知使用独立 id
     * {@link #TRANSIENT_NOTIFICATION_ID}，不会覆盖课程胶囊的 {@code NOTIFICATION_ID} 与 FGS 通知。</p>
     *
     * <p><b>渠道与样式：</b>复用现有 {@code classup_live} 渠道（IMPORTANCE_DEFAULT、无声、
     * 可见于锁屏），`setOngoing(true)` + 反射调用 Android 16 的
     * {@code setRequestPromotedOngoing(true)} / {@code setShortCriticalText(...)}，
     * 在支持 Live Updates 的设备/厂商系统上可被提升为状态栏/锁屏胶囊；低版本/被裁剪时优雅退化
     * 为普通常驻通知。</p>
     *
     * <p><b>生命周期：</b>{@code setTimeoutAfter(durationMs)} 负责进程被杀后也能自动消失；
     * 同时主线程 Handler 到点再取消一次（双保险，并防止部分 OEM 忽略 timeout）。点击通知 →
     * 取消并打开 App；点「知道了」→ 取消；超时 → 自动取消。每次展示都会让旧的超时回调失效
     * （token 递增），避免旧通知的定时器误删新通知。</p>
     *
     * @param context    任意 Context（内部转 ApplicationContext 保存，避免泄漏）
     * @param title      标题（空则用「ClassUp 提醒」）
     * @param body       副文（可为空）
     * @param durationMs 展示时长；≤0 用默认 15 秒，夹到 [1s, 60s]
     * @return 是否成功提交给 NotificationManager（通知权限关闭/厂商拦截时可能仍返回 true，
     *         调用方（{@code testCapsule}）需先检查 {@link #areNotificationsEnabled}）
     */
    static boolean showTransientCapsule(
        Context context,
        String title,
        String body,
        long durationMs
    ) {
        if (context == null) {
            return false;
        }
        Context appContext = applicationContext(context);
        try {
            createNotificationChannels(appContext);
            NotificationManager manager =
                (NotificationManager) appContext.getSystemService(NOTIFICATION_SERVICE);
            if (manager == null) {
                return false;
            }
            String safeTitle = title == null ? "" : title.trim();
            String safeBody = body == null ? "" : body.trim();
            if (safeTitle.isEmpty() && safeBody.isEmpty()) {
                safeTitle = "ClassUp 提醒";
            } else if (safeTitle.isEmpty()) {
                safeTitle = "ClassUp 提醒";
            }
            long requested = durationMs <= 0L ? TRANSIENT_CAPSULE_DURATION_MS : durationMs;
            long timeoutMs = Math.max(
                TRANSIENT_MIN_DURATION_MS,
                Math.min(TRANSIENT_MAX_DURATION_MS, requested)
            );

            Notification.Builder builder = new Notification.Builder(appContext, LIVE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_hud_notification)
                .setContentTitle(safeTitle)
                .setContentText(safeBody)
                .setStyle(new Notification.BigTextStyle().bigText(safeBody))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setPriority(Notification.PRIORITY_DEFAULT)
                .setTimeoutAfter(timeoutMs)
                .setContentIntent(transientOpenPendingIntent(appContext))
                .addAction(
                    new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(
                            appContext,
                            R.drawable.ic_hud_notification
                        ),
                        "知道了",
                        transientDismissPendingIntent(appContext)
                    )
                        .build()
                );
            applyTransientLiveUpdate(builder, safeTitle, safeBody);
            Notification notification;
            try {
                notification = builder.build();
            } catch (Exception buildError) {
                // 极少数 ROM 对 Live Updates 反射/样式不兼容：退化为最小常驻通知，保证测试胶囊可见。
                notification = new Notification.Builder(appContext, LIVE_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_hud_notification)
                    .setContentTitle(safeTitle)
                    .setContentText(safeBody)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setAutoCancel(true)
                    .setTimeoutAfter(timeoutMs)
                    .setContentIntent(transientOpenPendingIntent(appContext))
                    .build();
            }
	manager.notify(TRANSIENT_NOTIFICATION_ID, notification);
	armTransientTimeout(appContext, timeoutMs);
	// 全局「通知震动」：临时系统胶囊没有可切换的振动渠道，成功发出后补一次原生震动。
	NotificationVibration.vibrate(appContext);
	return true;
        } catch (Throwable error) {
            // 通知提交失败（权限被撤销、厂商拦截、系统服务异常等）：返回 false，不抛给调用方。
            return false;
        }
    }

    /**
     * 取消临时提醒胶囊通知并让所有待执行的超时回调失效；不触碰课程胶囊/FGS 通知。
     *
     * <p>可被通知的「知道了」/点击广播、超时 Handler、插件或测试清理调用，幂等。</p>
     */
    static void cancelTransientCapsule(Context context) {
        if (context == null) {
            return;
        }
        synchronized (TRANSIENT_LOCK) {
            sTransientToken++;
            if (sTransientTimeout != null && sTransientHandler != null) {
                try {
                    sTransientHandler.removeCallbacks(sTransientTimeout);
                } catch (Exception ignored) {
                    // 忽略：Handler 可能已随 Looper 退出。
                }
            }
            sTransientTimeout = null;
        }
        cancelTransientNotification(context);
    }

    /** 临时提醒胶囊对应的系统通知当前是否允许展示（应用通知总开关 + classup_live 渠道未被禁用）。 */
    static boolean areNotificationsEnabled(Context context) {
        if (context == null) {
            return false;
        }
        try {
            NotificationManager manager =
                (NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
            if (manager == null) {
                return false;
            }
            if (!manager.areNotificationsEnabled()) {
                return false;
            }
            NotificationChannel live = manager.getNotificationChannel(LIVE_CHANNEL_ID);
            if (live != null && live.getImportance() == NotificationManager.IMPORTANCE_NONE) {
                return false;
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 从广播接收器（临时胶囊点击）打开 App。通知 PendingIntent 触发的广播享有后台启动
     * Activity 豁免；仍包 try/catch，失败时回退 launcher Intent，绝不崩溃。
     */
    static void openAppFromReceiver(Context context) {
        if (context == null) {
            return;
        }
        try {
            context.startActivity(mainActivityIntent(context));
        } catch (ActivityNotFoundException missing) {
            try {
                Intent launch = context
                    .getPackageManager()
                    .getLaunchIntentForPackage(context.getPackageName());
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(launch);
                }
            } catch (Exception ignored) {
                // 无路可走：静默失败，不影响通知取消。
            }
        } catch (Exception ignored) {
            // 后台启动 Activity 被系统限制时：忽略，用户仍可手动打开 App。
        }
    }

    private static Context applicationContext(Context context) {
        try {
            Context app = context.getApplicationContext();
            return app != null ? app : context;
        } catch (Exception ignored) {
            return context;
        }
    }

    private static void cancelTransientNotification(Context context) {
        try {
            NotificationManager manager =
                (NotificationManager) applicationContext(context).getSystemService(
                    NOTIFICATION_SERVICE
                );
            if (manager != null) {
                manager.cancel(TRANSIENT_NOTIFICATION_ID);
            }
        } catch (Exception ignored) {
            // 取消失败无副作用：通知自带 timeoutAfter，到点仍会消失。
        }
    }

    /**
     * 主线程 Handler 超时取消：与 {@code setTimeoutAfter} 双保险；token 保证新通知不被旧定时器误删。
     */
    private static void armTransientTimeout(Context context, long timeoutMs) {
        final Context appContext = applicationContext(context);
        synchronized (TRANSIENT_LOCK) {
            final long token = ++sTransientToken;
            if (sTransientHandler == null) {
                try {
                    sTransientHandler = new Handler(Looper.getMainLooper());
                } catch (Exception ignored) {
                    sTransientHandler = null;
                }
            }
            if (sTransientHandler == null) {
                return;
            }
            if (sTransientTimeout != null) {
                try {
                    sTransientHandler.removeCallbacks(sTransientTimeout);
                } catch (Exception ignored) {
                    // 忽略。
                }
            }
            sTransientTimeout = new Runnable() {
                @Override
                public void run() {
                    boolean shouldCancel;
                    synchronized (TRANSIENT_LOCK) {
                        shouldCancel = sTransientToken == token;
                        if (shouldCancel) {
                            sTransientToken++;
                            sTransientTimeout = null;
                        }
                    }
                    if (shouldCancel) {
                        cancelTransientNotification(appContext);
                    }
                }
            };
            try {
                sTransientHandler.postDelayed(sTransientTimeout, timeoutMs);
            } catch (Exception ignored) {
                sTransientTimeout = null;
            }
        }
    }

    private static PendingIntent transientOpenPendingIntent(Context context) {
        try {
            Intent intent = new Intent(context, CapsuleTestReceiver.class);
            intent.setAction(ACTION_TRANSIENT_OPEN);
            return PendingIntent.getBroadcast(
                context,
                TRANSIENT_OPEN_REQUEST,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        } catch (Exception error) {
            return null;
        }
    }

    private static PendingIntent transientDismissPendingIntent(Context context) {
        try {
            Intent intent = new Intent(context, CapsuleTestReceiver.class);
            intent.setAction(ACTION_TRANSIENT_DISMISS);
            return PendingIntent.getBroadcast(
                context,
                TRANSIENT_DISMISS_REQUEST,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        } catch (Exception error) {
            return null;
        }
    }

    /**
     * 反射应用 Android 16（API 36）Live Updates 的两个可选 API：
     * {@code setShortCriticalText}（状态栏短文案）与 {@code setRequestPromotedOngoing(true)}。
     * 低版本或厂商裁剪时直接跳过，不影响普通通知展示。
     */
    private static void applyTransientLiveUpdate(
        Notification.Builder builder,
        String title,
        String body
    ) {
        if (Build.VERSION.SDK_INT < 36) {
            return;
        }
        try {
            String shortText = transientShortCriticalText(title, body);
            if (!shortText.isEmpty()) {
                Notification.Builder.class
                    .getMethod("setShortCriticalText", String.class)
                    .invoke(builder, shortText);
            }
            Notification.Builder.class
                .getMethod("setRequestPromotedOngoing", boolean.class)
                .invoke(builder, true);
        } catch (Throwable ignored) {
            // 系统没有该 API / 被厂商裁剪 / 参数不兼容：退化为普通常驻通知。
        }
    }

    /**
     * 临时胶囊的状态栏短文案（系统对长度有上限，限制在约 7 个字符）：
     * 测试胶囊 → 「胶囊测试」；其余回退标题前缀。
     */
    private static String transientShortCriticalText(String title, String body) {
        String safeTitle = title == null ? "" : title.trim();
        String safeBody = body == null ? "" : body.trim();
        if (safeBody.contains("胶囊示例")) {
            return "胶囊测试";
        }
        if (safeTitle.contains("胶囊测试")) {
            return "胶囊测试";
        }
        if (safeTitle.isEmpty()) {
            return "提醒";
        }
        int codePoints = safeTitle.codePointCount(0, safeTitle.length());
        if (codePoints <= 7) {
            return safeTitle;
        }
        return safeTitle.substring(0, safeTitle.offsetByCodePoints(0, 7));
    }

    // ==================================================================
    // Service 生命周期
    // ==================================================================

    @Override
    public void onCreate() {
        super.onCreate();
        main = new Handler(Looper.getMainLooper());
        uiContext = createOverlayUiContext();
        try {
            windowManager = (WindowManager) uiContext.getSystemService(WINDOW_SERVICE);
        } catch (Exception ignored) {
            windowManager = null;
        }
        try {
            touchSlop = ViewConfiguration.get(uiContext).getScaledTouchSlop();
        } catch (Exception ignored) {
            touchSlop = 8;
        }
        sRunning = true;
        sLastError = "";
        createNotificationChannels(this);
        // 必须尽快进入前台：Android 8+ 对 startForegroundService 有 5 秒限制。
        // 失败时绝不取消闹钟（shutdown(false)），避免后台 FGS 限制把后续闹钟团灭。
        if (!ensureForeground(true)) {
            shutdown(false);
        }
    }

    private Context createOverlayUiContext() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
                Display display = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
                if (display != null) {
                    return createDisplayContext(display).createWindowContext(
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        null
                    );
                }
            } catch (Exception ignored) {
                // 个别 ROM 不支持 windowContext 时退回 Service 自身。
            }
        }
        return this;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 每次 startForegroundService 都必须无条件调用 startForeground（即使上次刚进入 shuttingDown），
        // 否则 Android 会在 5 秒后抛出 ForegroundServiceDidNotStartInTimeException 崩溃。
        if (!ensureForeground(true)) {
            shutdown(false);
            return START_NOT_STICKY;
        }
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            OverlayScheduler.prefs(this)
                .edit()
                .putBoolean(OverlayScheduler.KEY_ISLAND_ENABLED, false)
                .putBoolean(OverlayScheduler.KEY_REMINDER_ENABLED, false)
                .apply();
            shutdown(true);
            return START_NOT_STICKY;
        }
        // 新启动请求在 onDestroy 尚未完成时到达：恢复运行态继续处理，避免假死。
        shuttingDown = false;
        sRunning = true;
        if (ACTION_REMINDER.equals(action) && intent != null) {
            enqueueReminder(
                intent.getStringExtra(EXTRA_TITLE),
                intent.getStringExtra(EXTRA_BODY)
            );
        }
        refresh();
        // START_NOT_STICKY：进程被系统回收后不依赖无豁免的后台 FGS 重建，交由闹钟/广播安全自愈。
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        shuttingDown = true;
        removeCardView();
        hideIsland();
        queue.clear();
        if (main != null) {
            try {
                main.removeCallbacksAndMessages(null);
            } catch (Exception ignored) {
                // 忽略。
            }
        }
        tickRunnable = null;
        foregroundStarted = false;
        sRunning = false;
        sIslandVisible = false;
        sLiveActive = false;
        stopForegroundCompat();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        // 纯 startService 场景，不需要绑定。
        return null;
    }

    // ==================================================================
    // 主刷新流程
    // ==================================================================

    /**
     * 重新计算并渲染全部内容（幂等，可在任意时刻重复调用）。
     *
     * <p>顺序很重要：先检查「该不该活着」，再算显示模型，最后才动窗口。
     * 任何一步失败都不会让服务处于「半渲染」状态。</p>
     */
    private void refresh() {
        if (shuttingDown) {
            return;
        }
        boolean overlayAllowed = OverlayScheduler.canDrawOverlays(this);
        boolean canSystemIsland = OverlayScheduler.canRunSystemIsland(this);
        boolean canCustomIsland = OverlayScheduler.canRunCustomIsland(this);
        boolean canReminder = OverlayScheduler.canRunReminder(this);
        boolean anyRunnable = canSystemIsland || canCustomIsland || canReminder;
        boolean hasPendingCard = cardView != null || !queue.isEmpty();

        if (!anyRunnable && !(hasPendingCard && overlayAllowed)) {
            if (OverlayScheduler.needsOverlayPermission(this) && !overlayAllowed) {
                sLastError = "no_overlay_permission";
            }
            shutdown(!OverlayScheduler.canRun(this));
            return;
        }
        if (!canSystemIsland && (canCustomIsland || canReminder || hasPendingCard) && windowManager == null) {
            sLastError = "add_view_failed";
            shutdown(false);
            return;
        }
        if (OverlayScheduler.needsOverlayPermission(this) && !overlayAllowed) {
            // 系统胶囊仍在运行，但悬浮窗能力缺权限：记录状态提示，但不中断系统胶囊。
            sLastError = "no_overlay_permission";
        } else {
            sLastError = "";
        }

        long now = System.currentTimeMillis();
        OverlayScheduler.Timeline.Snapshot snapshot = OverlayScheduler.Timeline.resolve(
            OverlayScheduler.payload(this),
            now,
            TimeZone.getDefault(),
            OverlayScheduler.leadMinutes(this)
        );

        if (canReminder) {
            maybeEnqueueCourseReminder(snapshot);
        }

        boolean systemMode = canSystemIsland;
        boolean showIsland =
            canCustomIsland &&
            windowManager != null &&
            snapshot != null &&
            snapshot.islandVisible;
        if (showIsland) {
            renderIsland(snapshot);
        } else {
            hideIsland();
        }
        if (overlayAllowed && windowManager != null) {
            showNextCardIfIdle();
        }
        if (!anyRunnable && cardView == null && queue.isEmpty()) {
            // 显式提醒弹窗失败或队列播完且两个开关均关闭：立即收尾，不留孤儿前台服务。
            shutdown(true);
            return;
        }
        boolean liveActive =
            systemMode && snapshot != null && snapshot.islandVisible && !snapshot.stale;
        sLiveActive = liveActive;

        updateNotification(snapshot, showIsland, liveActive, systemMode);
        planNextTick(showIsland || liveActive, snapshot);
        // 每次渲染后都重排下一次闹钟：闹钟链永远不会断（进程被杀也能靠它自愈）。
        OverlayScheduler.scheduleNext(this);
    }

    /**
     * 分钟 tick 规划：
     * - 胶囊可见 → 用 Handler 对齐到 {@code snapshot.nextChangeAt}（最多约 1 分钟，屏幕亮着，几乎零成本）；
     * - 胶囊不可见 → <b>不</b>用 Handler 长延时（Doze 下 uptime 不走会严重漂移），交给 AlarmManager。
     */
    private void planNextTick(boolean showIsland, OverlayScheduler.Timeline.Snapshot snapshot) {
        removeTick();
        if (!showIsland || snapshot == null || snapshot.stale || snapshot.nextChangeAt <= 0L) {
            return;
        }
        long delay = snapshot.nextChangeAt - System.currentTimeMillis();
        if (delay > 120_000L) {
            // 长间隔交给 AlarmManager，不在主线程挂长延迟 Handler。
            return;
        }
        if (delay < 200L) {
            delay = 200L;
        }
        tickRunnable = new Runnable() {
            @Override
            public void run() {
                refresh();
            }
        };
        try {
            main.postDelayed(tickRunnable, delay);
        } catch (Exception ignored) {
            tickRunnable = null;
        }
    }

    private void removeTick() {
        if (tickRunnable != null && main != null) {
            try {
                main.removeCallbacks(tickRunnable);
            } catch (Exception ignored) {
                // 忽略：Handler 已被销毁等情况。
            }
        }
        tickRunnable = null;
    }

    // ==================================================================
    // ClassUp 顶部胶囊
    // ==================================================================

    private void renderIsland(OverlayScheduler.Timeline.Snapshot snapshot) {
        if (islandView == null) {
            if (!inflateIsland()) {
                return;
            }
	}
	try {
		applyIslandStyle();
            TextView title = islandView.findViewById(R.id.hud_island_title);
            TextView trailing = islandView.findViewById(R.id.hud_island_trailing);

            title.setText(snapshot.islandTitle);
            trailing.setText(snapshot.islandTrailing);
        } catch (Exception error) {
            // 视图状态异常不应影响 refresh 主流程。
            sLastError = "island_render_failed";
        }
	sIslandVisible = true;
}

/**
 * 应用创意工坊选择的「顶部胶囊样式」：仅作用于自定义悬浮胶囊（classic / light / accent）。
 * 系统胶囊由系统渲染，样式不可控；本方法用 GradientDrawable 动态绘制，无需新增资源文件。
 */
private void applyIslandStyle() {
	String style = OverlayScheduler.islandStyle(this);
	int accent = parseThemeColor(OverlayScheduler.accent(this), 0xFF4F8CFF);
	int pillStart;
	int pillEnd;
	int panelColor;
	int strokeColor;
	int titleColor;
	int trailingColor;
	int metaColor;
	int statusColor;
	int buttonColor;
	int progressColor;
	int progressTrackColor;
	if (OverlayScheduler.ISLAND_STYLE_LIGHT.equals(style)) {
        // ClassUp 顶部胶囊浅色主题：浅灰药丸、深色文字、全圆角
		pillStart = 0xFFF5F5F7;
		pillEnd = 0xFFF5F5F7;
		panelColor = 0xFFFBFBFD;
		strokeColor = 0x14000000;
		titleColor = 0xFF1C1C1E;
		trailingColor = 0xFF6E6E73;
		metaColor = 0xFF6E6E73;
		statusColor = 0xFF3A3A3C;
		buttonColor = accent;
		progressColor = accent;
		progressTrackColor = 0x1F000000;
	} else if (OverlayScheduler.ISLAND_STYLE_ACCENT.equals(style)) {
		// 主题色长条：跟随 App 主题色，白字、深色按钮
		pillStart = accent;
		pillEnd = accent;
		panelColor = accent;
		strokeColor = 0x33FFFFFF;
		titleColor = 0xFFFFFFFF;
		trailingColor = 0xF2FFFFFF;
		metaColor = 0xE6FFFFFF;
		statusColor = 0xFFFFFFFF;
		buttonColor = 0xFF1C1C1E;
		progressColor = 0xFFFFFFFF;
		progressTrackColor = 0x33FFFFFF;
	} else {
        // ClassUp 顶部胶囊墨色主题：纯黑药丸、全圆角、白字，贴合顶部挖孔区域
		pillStart = 0xFF000000;
		pillEnd = 0xFF000000;
		panelColor = 0xFF0A0A0F;
		strokeColor = 0x24FFFFFF;
		titleColor = 0xFFFFFFFF;
		trailingColor = 0xB8FFFFFF;
		metaColor = 0xB8FFFFFF;
		statusColor = 0xD9FFFFFF;
		buttonColor = accent;
		progressColor = 0xFFFFFFFF;
		progressTrackColor = 0x33FFFFFF;
	}
	View pill = islandView;
	TextView title = islandView.findViewById(R.id.hud_island_title);
	TextView trailing = islandView.findViewById(R.id.hud_island_trailing);

	GradientDrawable pillBg = new GradientDrawable(
		GradientDrawable.Orientation.LEFT_RIGHT,
		new int[] { pillStart, pillEnd }
	);
	// 大圆角（≥ 高度一半）形成 ClassUp 顶部胶囊的药丸长条。
	pillBg.setCornerRadius(dp(22));
	pillBg.setStroke(dp(1), strokeColor);
	pill.setBackground(pillBg);

	title.setTextColor(titleColor);
	trailing.setTextColor(trailingColor);
}

private static int parseThemeColor(String hex, int fallback) {
	try {
		return Color.parseColor(hex);
	} catch (Throwable ignored) {
		return fallback;
	}
}

private boolean inflateIsland() {
        try {
            islandView = LayoutInflater.from(uiContext != null ? uiContext : this)
                .inflate(R.layout.overlay_island, null);
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            );
            params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            // 使用屏幕绝对坐标，让黑色药丸可以包住居中的挖孔/摄像头；
            // 仍留 4dp 顶部呼吸空间，不把内容贴死在屏幕边缘。
            params.y = dp(4);
            applyCutoutMode(params);
            islandParams = params;

		// 先按用户选择的胶囊样式绘制，再挂到 WindowManager，避免首帧闪回旧方形圆角兜底。
		applyIslandStyle();
		islandView.setAlpha(0f);
		islandView.setTranslationY(-dp(6));
		windowManager.addView(islandView, islandParams);
		islandView.animate()
			.alpha(1f)
			.translationY(0f)
			.setDuration(180L)
			.start();
            return true;
        } catch (Exception error) {
            // addView 失败最常见的原因是权限在检查之后被撤销（BadTokenException/SecurityException）。
            islandView = null;
            islandParams = null;
            sLastError = "add_view_failed";
            return false;
        }
    }

    private void hideIsland() {
        if (islandView == null) {
            sIslandVisible = false;
            return;
        }
        final View fadingView = islandView;
        islandView = null;
        islandParams = null;
        sIslandVisible = false;
        fadingView.animate()
            .alpha(0f)
            .translationY(-dp(4))
            .setDuration(140L)
            .withEndAction(() -> {
                try {
                    if (windowManager != null) {
                        windowManager.removeViewImmediate(fadingView);
                    }
                } catch (Exception ignored) {
                    // 已经被系统移除：忽略。
                }
            })
            .start();
    }

    // ==================================================================
    // 悬浮提醒卡片
    // ==================================================================

    private void enqueueReminder(String title, String body) {
        String safeTitle = title == null ? "" : title.trim();
        String safeBody = body == null ? "" : body.trim();
        if (safeTitle.isEmpty() && safeBody.isEmpty()) {
            // 没有任何内容：不弹空卡片。
            return;
        }
        if (safeTitle.isEmpty()) {
            safeTitle = "ClassUp 提醒";
        }
        // 队列上限：极端情况下（JS 连续调用）也不让队列无限增长。
        if (queue.size() >= 8) {
            queue.pollFirst();
        }
        queue.addLast(new Reminder(safeTitle, safeBody));
    }

    /** 同一时间只显示一条：空闲且有排队时才取一条展示。 */
    private void showNextCardIfIdle() {
        if (cardView != null || queue.isEmpty() || shuttingDown) {
            return;
        }
        if (windowManager == null) {
            return;
        }
        Reminder reminder = queue.pollFirst();
	if (reminder == null) {
		return;
	}
	// 课前悬浮提醒是可见提醒，也遵守全局「通知震动」；关闭后不震动。
	NotificationVibration.vibrate(this);
	showCard(reminder);
}

    private void showCard(Reminder reminder) {
        try {
            cardView = LayoutInflater.from(uiContext != null ? uiContext : this)
                .inflate(R.layout.overlay_card, null);
            int cardWidth = Math.min(dp(288), Math.max(dp(200), screenWidthPx() - dp(32)));
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                cardWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            );
            // 用 TOP|LEFT 对齐 rawX 坐标（兼容 RTL 语言，不反向拖动），默认水平居中。
            params.gravity = Gravity.TOP | Gravity.LEFT;
            params.y = dp(24);
            params.x = Math.max(dp(8), (screenWidthPx() - cardWidth) / 2);
            applyCutoutMode(params);
            cardParams = params;

            TextView title = cardView.findViewById(R.id.hud_card_title);
            TextView body = cardView.findViewById(R.id.hud_card_body);
            title.setText(reminder.title);
            if (reminder.body.isEmpty()) {
                body.setVisibility(View.GONE);
            } else {
                body.setText(reminder.body);
            }
            cardView.findViewById(R.id.hud_card_dismiss).setOnClickListener(v -> dismissCard());
            cardView.findViewById(R.id.hud_card_open).setOnClickListener(v -> {
                dismissCard();
                openApp();
            });
            // 卡片整体可拖动（子按钮已消费自己的触摸，不会互相抢事件）。
            cardView.setOnTouchListener(new DragTouchListener(cardView, cardParams));

            windowManager.addView(cardView, cardParams);
            // 布局完成后再按实际宽度居中，避免先左后跳。
            cardView.post(() -> {
                if (cardView == null || cardParams == null) {
                    return;
                }
                int width = cardView.getWidth();
                if (width > 0) {
                    cardParams.x = Math.max(dp(8), (screenWidthPx() - width) / 2);
                    safeUpdateLayout(cardView, cardParams);
                }
            });
            armCardTimeout();
        } catch (Exception error) {
            cardView = null;
            cardParams = null;
            sLastError = "add_view_failed";
            removeCardTimeout();
        }
    }

    private void armCardTimeout() {
        removeCardTimeout();
        try {
            main.postDelayed(cardTimeoutRunnable, CARD_TIMEOUT_MS);
        } catch (Exception ignored) {
            // 忽略：极端情况下 Handler 不可用，卡片会一直显示到用户点「知道了」。
        }
    }

    private final Runnable cardTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            dismissCard();
        }
    };

    private void removeCardTimeout() {
        if (main == null) {
            return;
        }
        try {
            main.removeCallbacks(cardTimeoutRunnable);
        } catch (Exception ignored) {
            // 忽略。
        }
    }

    /** 用户点「知道了」/ 超时：收起当前卡片，稍后显示队列里的下一条。 */
    private void dismissCard() {
        removeCardTimeout();
        removeCardView();
        if (main == null) {
            return;
        }
        try {
            main.postDelayed(cardGapRunnable, CARD_GAP_MS);
        } catch (Exception ignored) {
            // 忽略。
        }
    }

    private final Runnable cardGapRunnable = new Runnable() {
        @Override
        public void run() {
            // 与 refresh() 走同一条路径：既显示下一条卡片，也重新判断服务是否该退出。
            refresh();
        }
    };

    private void removeCardView() {
        if (cardView == null) {
            return;
        }
        try {
            windowManager.removeViewImmediate(cardView);
        } catch (Exception ignored) {
            // 已经被系统移除：忽略。
        }
        cardView = null;
        cardParams = null;
    }

    /**
     * 卡片拖动：按住卡片空白处水平/垂直移动，松手后停留在新位置。
     * 用 {@code getRawX/getRawY}（屏幕坐标）而不是相对坐标，避免窗口自身移动导致抖动。
     */
    private final class DragTouchListener implements View.OnTouchListener {
        private final View target;
        private final WindowManager.LayoutParams params;

        private float downRawX;
        private float downRawY;
        private int startX;
        private int startY;
        private boolean dragging;

        DragTouchListener(View target, WindowManager.LayoutParams params) {
            this.target = target;
            this.params = params;
        }

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    startX = params.x;
                    startY = params.y;
                    dragging = false;
                    // 消费 DOWN，才能持续收到 MOVE/UP；子按钮已先一步消费自己的点击。
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;
                    if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                        dragging = true;
                    }
                    if (dragging) {
                        int width = target.getWidth();
                        int height = target.getHeight();
                        params.x = clampX(startX + (int) dx, width);
                        params.y = clampY(startY + (int) dy, height);
                        safeUpdateLayout(target, params);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    // 没有移动就当作一次普通点击：卡片本身不响应点击（按钮才响应），保持安静。
                    dragging = false;
                    return true;
                default:
                    return false;
            }
        }
    }

    private int clampX(int x, int width) {
        int max = Math.max(0, screenWidthPx() - Math.max(width, 0));
        if (x < 0) {
            return 0;
        }
        return Math.min(x, max);
    }

    private int clampY(int y, int height) {
        int min = 0;
        int max = Math.max(min, screenHeightPx() - topInsetPx() - Math.max(height, 0) - dp(8));
        if (y < min) {
            return min;
        }
        return Math.min(y, max);
    }

    private void safeUpdateLayout(View view, WindowManager.LayoutParams params) {
        if (windowManager == null || view == null) {
            return;
        }
        try {
            windowManager.updateViewLayout(view, params);
        } catch (Exception ignored) {
            // 窗口已被移除（例如用户撤销权限）时会抛异常；忽略，下一次 refresh 会重建或退出。
        }
    }

    // ==================================================================
    // 前台通知
    // ==================================================================

    private static void createNotificationChannels(Context context) {
        try {
            NotificationManager manager =
                (NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            );
			channel.setDescription("胶囊与悬浮提醒运行期间的常驻通知");
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setShowBadge(false);
            channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
            manager.createNotificationChannel(channel);

            NotificationChannel live = new NotificationChannel(
                LIVE_CHANNEL_ID,
                LIVE_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            );
            live.setDescription("上课时在系统状态栏/锁屏显示的课程实时胶囊（Android 16+ / 厂商实时提醒）");
            live.setSound(null, null);
            live.enableVibration(false);
            live.setShowBadge(false);
            live.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            manager.createNotificationChannel(live);
        } catch (Exception ignored) {
            // 渠道创建失败时 startForeground 会失败，由 ensureForeground 统一处理。
        }
    }

    /**
     * 建立/维持前台状态。返回 false 表示前台服务无法启动（缺权限、缺 type、
     * OEM 限制、通知渠道被禁用等），调用方应当立刻收尾而不是留下空服务。
     */
    private boolean ensureForeground(boolean force) {
        if (!force && foregroundStarted) {
            return true;
        }
        try {
            boolean systemMode = OverlayScheduler.canRunSystemIsland(this);
            Notification notification = buildNotification(this, null, false, false, systemMode);
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                );
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            foregroundStarted = true;
            return true;
        } catch (Exception error) {
            sLastError = "foreground_start_failed";
            foregroundStarted = false;
            return false;
        }
    }

    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Exception ignored) {
            // 忽略。
        }
    }

    private static Notification buildNotification(
        Context context,
        OverlayScheduler.Timeline.Snapshot snapshot,
        boolean islandVisible,
        boolean liveActive,
        boolean systemMode
    ) {
        boolean liveChannel = systemMode;
        Notification.Builder builder = new Notification.Builder(
            context,
            liveChannel ? LIVE_CHANNEL_ID : CHANNEL_ID
        )
            .setSmallIcon(R.drawable.ic_hud_notification)
            .setContentTitle(
                liveChannel
                    ? liveNotificationTitle(snapshot, liveActive)
                    : "ClassUp 悬浮提醒"
            )
            .setContentText(
                liveChannel
                    ? liveNotificationText(snapshot, liveActive)
                    : notificationText(snapshot, islandVisible)
            )
		.setOngoing(true)
		.setOnlyAlertOnce(true)
		.setShowWhen(false)
		.setContentIntent(openAppPendingIntent(context));
        if (liveChannel) {
            builder
                .setPriority(Notification.PRIORITY_DEFAULT)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
            if (liveActive) {
                builder.setCategory(Notification.CATEGORY_PROGRESS);
                applyLiveUpdate(builder, snapshot);
            }
        } else {
            builder
                .setPriority(Notification.PRIORITY_MIN)
                .setVisibility(Notification.VISIBILITY_SECRET);
            applyProgressStyle(builder, snapshot);
        }
        try {
            return builder.build();
        } catch (Exception error) {
            // 退化为包含合法渠道与小图标的最小通知，绝不返回裸 new Notification()。
            return new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_hud_notification)
                .setContentTitle("ClassUp")
                .setOngoing(true)
                .build();
        }
    }

    private static String liveNotificationTitle(
        OverlayScheduler.Timeline.Snapshot snapshot,
        boolean liveActive
    ) {
        if (snapshot == null) {
            return "ClassUp 课程实时胶囊";
        }
        if (snapshot.stale) {
            return "课程表待更新";
        }
        if (liveActive && snapshot.ongoing != null) {
            return "正在上课：" + snapshot.islandTitle;
        }
        if (liveActive && snapshot.next != null) {
            return "下一节课：" + snapshot.islandTitle;
        }
        return "ClassUp 课程表";
    }

    private static String liveNotificationText(
        OverlayScheduler.Timeline.Snapshot snapshot,
        boolean liveActive
    ) {
        if (snapshot == null) {
            return "正在等待课表数据";
        }
        if (snapshot.stale) {
            return "打开 App 同步今日课程";
        }
        if (liveActive && snapshot.ongoing != null) {
            String meta = snapshot.panelMeta == null ? "" : snapshot.panelMeta;
            return "剩 " + snapshot.remainingMinutes + " 分钟" + (meta.isEmpty() ? "" : " · " + meta);
        }
        if (liveActive && snapshot.next != null) {
            String meta = snapshot.panelMeta == null ? "" : snapshot.panelMeta;
            return snapshot.islandTrailing + (meta.isEmpty() ? "" : " · " + meta);
        }
        return "暂无课程，课前 " + snapshot.leadMinutes + " 分钟自动出现";
    }

    /**
     * 系统状态栏短文案（Live Updates 的 short critical text）：尽量短，如「剩28分」「15分后」。
     * 系统对长度有上限，超过时可能被截断；这里主动限制在 7 个字符左右。
     */
    private static String shortCriticalText(OverlayScheduler.Timeline.Snapshot snapshot) {
        if (snapshot == null || snapshot.stale) {
            return "";
        }
        if (snapshot.ongoing != null) {
            int minutes = Math.max(1, Math.min(99, snapshot.remainingMinutes));
            return "剩" + minutes + "分";
        }
        if (snapshot.minutesToNext > 0) {
            return Math.min(99, snapshot.minutesToNext) + "分后";
        }
        return "下一节";
    }

    private static String notificationText(
        OverlayScheduler.Timeline.Snapshot snapshot,
        boolean islandVisible
    ) {
        if (snapshot == null) {
            return "正在等待课表数据";
        }
        if (snapshot.stale) {
            return "课表待更新，打开 App 同步今日课程";
        }
        if (!islandVisible) {
            return "暂无课程显示，课前 " + snapshot.leadMinutes + " 分钟自动出现";
        }
        if (snapshot.ongoing != null) {
            return snapshot.islandTitle + " · 剩 " + snapshot.remainingMinutes + " 分钟";
        }
        return "下一节 " + snapshot.islandTitle + " · " + snapshot.islandTrailing;
    }

    private void updateNotification(
        OverlayScheduler.Timeline.Snapshot snapshot,
        boolean islandVisible,
        boolean liveActive,
        boolean systemMode
    ) {
        if (!foregroundStarted) {
            return;
        }
        try {
            NotificationManager manager =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
	manager.notify(
		NOTIFICATION_ID,
		buildNotification(this, snapshot, islandVisible, liveActive, systemMode)
	);
	vibrateForSignature(
		this,
		notificationSignature(snapshot, liveActive, systemMode)
	);
	} catch (Exception ignored) {
            // 通知更新失败不影响悬浮窗本身。
	}
}

/**
 * 课程胶囊/常驻通知的「状态签名」：只包含当前课程身份与可见时段，不含每分钟倒计时，
 * 用于避免每次分钟 tick 都震动；换课/进入下一节/失效状态时才触发一次。
 */
private static String notificationSignature(
	OverlayScheduler.Timeline.Snapshot snapshot,
	boolean liveActive,
	boolean systemMode
) {
	String courseKey = "none";
	if (snapshot != null) {
		if (snapshot.ongoing != null) {
			courseKey = "in:" + snapshot.ongoing.name + "@" + snapshot.ongoing.startMinutes;
		} else if (snapshot.next != null) {
			courseKey = "next:" + snapshot.next.name + "@" + snapshot.next.startMinutes;
		}
	}
	return systemMode + "|" + liveActive + "|"
		+ (snapshot != null && snapshot.stale ? "stale" : "fresh") + "|" + courseKey;
}

/** 全局通知震动：同一状态只震一次；关闭开关时 NotificationVibration 内部静默忽略。 */
private static void vibrateForSignature(Context context, String signature) {
	String value = signature == null ? "" : signature;
	if (!sVibrationInitialized) {
		sVibrationInitialized = true;
		sLastVibrationSignature = value;
		return;
	}
	if (value.equals(sLastVibrationSignature)) {
		return;
	}
	sLastVibrationSignature = value;
	NotificationVibration.vibrate(context);
}

    private static void applyProgressStyle(
        Notification.Builder builder,
        OverlayScheduler.Timeline.Snapshot snapshot
    ) {
        if (Build.VERSION.SDK_INT < 36 || snapshot == null || snapshot.ongoing == null) {
            return;
        }
        try {
            Class<?> styleClass = Class.forName("android.app.Notification$ProgressStyle");
            Object style = styleClass.getConstructor().newInstance();
            invokeSetProgress(styleClass, style, snapshot.progress);
            Notification.Builder.class
                .getMethod("setStyle", Notification.Style.class)
                .invoke(builder, style);
        } catch (Throwable ignored) {
            // 系统没有该 API / 被厂商裁剪 / 参数不兼容：完全忽略。
        }
    }

    private static void applyLiveUpdate(
        Notification.Builder builder,
        OverlayScheduler.Timeline.Snapshot snapshot
    ) {
        if (Build.VERSION.SDK_INT < 36 || snapshot == null || snapshot.stale) {
            return;
        }
        try {
            Class<?> styleClass = Class.forName("android.app.Notification$ProgressStyle");
            Object style = styleClass.getConstructor().newInstance();
            invokeSetProgress(styleClass, style, snapshot.progress);
            try {
                styleClass
                    .getMethod("setStyledByProgress", boolean.class)
                    .invoke(style, true);
            } catch (Throwable ignored) {
                // 可选装饰方法，缺失不影响基本进度展示。
            }
            Notification.Builder.class
                .getMethod("setStyle", Notification.Style.class)
                .invoke(builder, style);
            String shortText = shortCriticalText(snapshot);
            if (!shortText.isEmpty()) {
                Notification.Builder.class
                    .getMethod("setShortCriticalText", String.class)
                    .invoke(builder, shortText);
            }
            Notification.Builder.class
                .getMethod("setRequestPromotedOngoing", boolean.class)
                .invoke(builder, true);
        } catch (Throwable ignored) {
            // 系统没有该 API / 被厂商裁剪 / 参数不兼容：退化为普通常驻通知。
        }
    }

    /** ProgressStyle 在 API 36 的公开签名是 setProgress(int)，部分预览/厂商版本是 (max, progress)，两者都兼容。 */
    private static void invokeSetProgress(Class<?> styleClass, Object style, int progress) {
        try {
            styleClass.getMethod("setProgress", int.class).invoke(style, progress);
            return;
        } catch (Throwable ignored) {
            // 尝试双参数版本。
        }
        try {
            styleClass
                .getMethod("setProgress", int.class, int.class)
                .invoke(style, 100, progress);
        } catch (Throwable ignored) {
            // 两者都不可用：忽略进度样式。
        }
    }

    /**
     * 「点击通知 / 打开 App」的 Activity PendingIntent（与课程胶囊通知共用同一份）。
     * 包内可见：课程胶囊通知与其他提醒共用同一入口，保证点击行为一致。
     */
    static PendingIntent openAppPendingIntent(Context context) {
        Intent intent = mainActivityIntent(context);
        try {
            return PendingIntent.getActivity(
                context,
                PENDING_OPEN_APP_REQUEST,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        } catch (Exception error) {
            return null;
        }
    }

    private static PendingIntent stopPendingIntent(Context context) {
        try {
            Intent intent = new Intent(context, OverlayScheduler.SystemReceiver.class);
            intent.setAction(ACTION_STOP);
            return PendingIntent.getBroadcast(
                context,
                NOTIFICATION_ACTION_REQUEST,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        } catch (Exception error) {
            return null;
        }
    }

    private static Intent mainActivityIntent(Context context) {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.setClassName(context, "com.classup.app.MainActivity");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return intent;
    }

    private void openApp() {
        // 与通知点击共用同一套打开逻辑（含 launcher 回退与异常兜底）。
        openAppFromReceiver(this);
    }

    // ==================================================================
    // 收尾
    // ==================================================================

    /**
     * 停掉服务并清理所有窗口。
     *
     * @param cancelAlarms true = 顺带取消 HUD 闹钟（开关关闭 / 无权限时）；
     *                     false = 保留闹钟，让下一次课程边界仍能唤醒（例如仅仅重建窗口失败）
     */
    private void shutdown(boolean cancelAlarms) {
        shuttingDown = true;
        if (main != null) {
            try {
                main.removeCallbacksAndMessages(null);
            } catch (Exception ignored) {
                // 忽略。
            }
        }
        tickRunnable = null;
        queue.clear();
        removeCardView();
        hideIsland();
        if (cancelAlarms) {
            OverlayScheduler.cancel(this);
        }
        foregroundStarted = false;
        sRunning = false;
        sIslandVisible = false;
        sLiveActive = false;
        stopForegroundCompat();
        try {
            stopSelf();
        } catch (Exception ignored) {
            // 忽略。
        }
    }

    // ==================================================================
    // 原生课前提醒（reminderEnabled 打开时）
    // ==================================================================

    private void maybeEnqueueCourseReminder(OverlayScheduler.Timeline.Snapshot snapshot) {
        if (snapshot == null || snapshot.stale) {
            return;
        }
        OverlayScheduler.Timeline.Course target = null;
        int minutesLeft = -1;
        if (
            snapshot.next != null &&
            snapshot.minutesToNext >= 0 &&
            snapshot.minutesToNext <= snapshot.leadMinutes
        ) {
            target = snapshot.next;
            minutesLeft = snapshot.minutesToNext;
        } else if (
            snapshot.leadMinutes == 0 &&
            snapshot.ongoing != null &&
            snapshot.ongoing.durationMinutes() > 0 &&
            snapshot.remainingMinutes >= snapshot.ongoing.durationMinutes()
        ) {
            // 提前量为 0 分钟时，在刚开课第一分钟内提醒正在开始的课程。
            target = snapshot.ongoing;
            minutesLeft = 0;
        }
        if (target == null) {
            return;
        }
        String key = (snapshot.payloadDate == null ? "" : snapshot.payloadDate)
            + "|" + target.startMinutes + "|" + target.name;
        if (key.isEmpty()) {
            return;
        }
        List<String> reminded = remindedKeys();
        if (reminded.contains(key)) {
            return;
        }
        rememberedKeysAdd(key, reminded);
        String courseName = target.name.trim().isEmpty()
            ? OverlayScheduler.Timeline.TEXT_NAME_FALLBACK
            : target.name.trim();
        String room = target.room.trim().isEmpty()
            ? OverlayScheduler.Timeline.TEXT_ROOM_FALLBACK
            : target.room.trim();
        String meta = target.timeRange() + " · " + room;
        String when = minutesLeft <= 0
            ? "现在开始上课"
            : "还有 " + minutesLeft + " 分钟开始";
        enqueueReminder(courseName + " 即将开始", meta + " · " + when);
    }

    private List<String> remindedKeys() {
        List<String> result = new ArrayList<>();
        try {
            String raw = OverlayScheduler.prefs(this)
                .getString(OverlayScheduler.KEY_REMINDED_KEYS, "");
            if (raw == null || raw.isEmpty()) {
                return result;
            }
            String today = todayIsoDate();
            for (String part : raw.split("\n")) {
                String key = part.trim();
                if (key.isEmpty()) {
                    continue;
                }
                // 只保留今天的 key：跨日后旧的去重记录失去意义，自动丢弃。
                if (key.startsWith(today)) {
                    result.add(key);
                }
            }
        } catch (Exception ignored) {
            // 读失败按「没提醒过」处理；最坏情况是多弹一次。
        }
        return result;
    }

    private void rememberedKeysAdd(String key, List<String> existing) {
        try {
            StringBuilder builder = new StringBuilder();
            builder.append(key);
            for (String item : existing) {
                if (item.equals(key)) {
                    continue;
                }
                builder.append('\n').append(item);
            }
            OverlayScheduler.prefs(this)
                .edit()
                .putString(OverlayScheduler.KEY_REMINDED_KEYS, builder.toString())
                .apply();
        } catch (Exception ignored) {
            // 写失败最多导致重复提醒一次。
        }
    }

    private String todayIsoDate() {
        try {
            Calendar cal = Calendar.getInstance(TimeZone.getDefault());
            return OverlayScheduler.Timeline.formatIsoDate(cal);
        } catch (Exception ignored) {
            return "";
        }
    }

    // ==================================================================
    // 窗口度量工具
    // ==================================================================

    /** 状态栏/挖孔安全区高度（像素），用于把胶囊与卡片放在内容区顶部而不是压住状态栏。 */
    private int topInsetPx() {
        int inset = 0;
        try {
            if (Build.VERSION.SDK_INT >= 30 && windowManager != null) {
                WindowMetrics metrics = windowManager.getCurrentWindowMetrics();
                WindowInsets insets = metrics.getWindowInsets();
                inset = insets
                    .getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    )
                    .top;
            }
        } catch (Exception ignored) {
            inset = 0;
        }
        if (inset <= 0) {
            // API 26–29 或取不到 insets 时，退回资源里的状态栏高度。
            try {
                int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
                if (resId > 0) {
                    inset = getResources().getDimensionPixelSize(resId);
                }
            } catch (Exception ignored) {
                inset = 0;
            }
        }
        if (inset <= 0) {
            inset = dp(24);
        }
        return inset;
    }

    private int screenWidthPx() {
        try {
            if (Build.VERSION.SDK_INT >= 30 && windowManager != null) {
                Rect bounds = windowManager.getCurrentWindowMetrics().getBounds();
                if (bounds.width() > 0) {
                    return bounds.width();
                }
            }
        } catch (Exception ignored) {
            // 落回 DisplayMetrics。
        }
        try {
            return getResources().getDisplayMetrics().widthPixels;
        } catch (Exception ignored) {
            return dp(360);
        }
    }

    private int screenHeightPx() {
        try {
            if (Build.VERSION.SDK_INT >= 30 && windowManager != null) {
                Rect bounds = windowManager.getCurrentWindowMetrics().getBounds();
                if (bounds.height() > 0) {
                    return bounds.height();
                }
            }
        } catch (Exception ignored) {
            // 落回 DisplayMetrics。
        }
        try {
            return getResources().getDisplayMetrics().heightPixels;
        } catch (Exception ignored) {
            return dp(640);
        }
    }

    private int dp(int value) {
        float density = 1f;
        try {
            density = getResources().getDisplayMetrics().density;
        } catch (Exception ignored) {
            density = 1f;
        }
        if (density <= 0f) {
            density = 1f;
        }
        return Math.round(value * density);
    }

    /**
     * 避开挖孔/刘海：{@code layoutInDisplayCutoutMode} 是 API 28 加入的字段，
     * 在 API 26/27 上直接赋值会 NoSuchFieldError，所以按版本判断后再设置。
     * 取 NEVER 表示窗口不进入挖孔区域——胶囊已经在状态栏下方，没必要挤进缺口。
     */
    private void applyCutoutMode(WindowManager.LayoutParams params) {
        if (params == null || Build.VERSION.SDK_INT < 28) {
            return;
        }
        try {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;
        } catch (Throwable ignored) {
            // 个别 ROM 对悬浮窗的 cutout 模式有限制：忽略，退回默认行为。
        }
    }
}
