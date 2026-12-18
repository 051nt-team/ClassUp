package com.classup.app;

import android.app.Activity;
import android.content.Intent;
import android.util.Log;
import androidx.activity.result.ActivityResult;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.journeyapps.barcodescanner.ScanIntentResult;
import com.journeyapps.barcodescanner.ScanOptions;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 原生二维码扫描插件：用 zxing-android-embedded 打开相机扫码，返回二维码文本。
 *
 * <p><b>为什么用 zxing-android-embedded 的 {@code CaptureActivity}：</b>
 * 它已经封装好相机预览、对焦、权限请求、取景框和结果回传；库的 AndroidManifest 已声明
 * {@code com.journeyapps.barcodescanner.CaptureActivity} 并合并 {@code CAMERA} 权限，
 * 因此本插件不需要自定义 Activity/布局，也不需要在 App 的 Manifest 重复声明扫描页。
 * 扫描页使用库自带的 Holo 全屏主题，与 App 的 WebView 主题互不影响。</p>
 *
 * <p><b>如何与 Capacitor 9 配合：</b>{@code @PluginMethod} 运行在 Capacitor 的桥接工作线程，
 * 而启动 Activity 与 {@code startActivityForResult} 对线程和生命周期敏感，所以这里切到主线程
 * 调用 {@link Plugin#startActivityForResult(PluginCall, Intent, String)}。Capacitor 会把
 * {@link PluginCall} 保存起来，等 {@code CaptureActivity} 结束时，通过
 * {@link ActivityCallback} 注解的方法把结果送回本插件（回调在主线程执行）。回调方法名
 * 必须与 {@code startActivityForResult} 第三个参数完全一致（这里都是
 * {@code "handleScanResult"}）；Capacitor 的 consumer ProGuard 规则会保留
 * {@code @ActivityCallback} 方法，所以 release 混淆后仍能反射找到。</p>
 *
 * <p><b>只扫二维码：</b>通过 {@link ScanOptions#setDesiredBarcodeFormats(String...)} 传入
 * {@link ScanOptions#QR_CODE}，zxing 只把二维码格式交给解码器，条形码不会触发识别。
 * 提示文案默认中文，也允许 JS 通过 {@code prompt} 覆盖；zxing 的中文资源（如取消/权限相关
 * 默认文案）已随库的 {@code values-zh-rCN} 提供。</p>
 *
 * <p><b>返回与错误语义：</b>
 * <ul>
 *   <li>识别成功：resolve {@code { text: "二维码内容" }}。</li>
 *   <li>用户按返回键/取消：resolve {@code { cancelled: true }}。取消是正常操作，不当作
 *       Promise 错误，前端可静默返回而不显示红色报错。</li>
 *   <li>相机权限被拒：reject {@code CAMERA_PERMISSION_DENIED}。zxing 的
 *       {@code CaptureManager} 在权限被拒时会以 {@code RESULT_CANCELED} 结束并带上
 *       {@code MISSING_CAMERA_PERMISSION=true}；默认还会弹出“Android 相机出现问题”的
 *       误导性弹窗，因此这里通过 {@code SHOW_MISSING_CAMERA_PERMISSION_DIALOG=false}
 *       关闭库弹窗，由 JS 展示准确的中文提示。</li>
 *   <li>其他失败：{@code SCAN_IN_PROGRESS}（防连点）、{@code NO_ACTIVITY}（页面已关闭）、
 *       {@code SCAN_START_FAILED}（启动扫描页失败）、{@code SCAN_TIMEOUT}（预留，当前未设置
 *       超时）、{@code EMPTY_RESULT}（扫到空内容）、{@code SCAN_FAILED}（结果数据异常）。</li>
 * </ul>
 * </p>
 *
 * <p><b>并发保护：</b>连续点击可能在前一个扫描页启动前再次调用 {@code scan()}，导致两个
 * Activity 竞争同一个 Capacitor 回调。这里用 {@link AtomicBoolean} 保证同一时间只有一个
 * 扫描请求在途；回调、启动异常、插件销毁时都会复位。</p>
 *
 * <p><b>JS 调用签名（Capacitor 插件名 {@code QrScan}）：</b>
 * <pre>
 * QrScan.scan({ prompt?: string }): Promise&lt;{ text: string } | { cancelled: true }&gt;
 * </pre>
 * 取消是 resolve 而不是 reject；相机权限被拒、启动失败等才 reject。</p>
 *
 * <p><b>集成要求（由 MainActivity/Manifest 负责，见交付说明）：</b>
 * MainActivity 在 {@code super.onCreate()} 前 {@code registerPlugin(QrScanPlugin.class)}；
 * Gradle 依赖 {@code com.journeyapps:zxing-android-embedded:4.3.0} 已添加；Manifest 可不改
 * （库自动合并 {@code CAMERA} 权限与 {@code CaptureActivity}），也可显式补 CAMERA 权限便于
 * 审计；无需 {@code <queries>}，无需额外 ProGuard keep。已知限制：库的 CaptureActivity
 * 默认 {@code sensorLandscape} 横屏，若产品要求竖屏扫码需自定义 CaptureActivity 并在
 * Manifest 声明；当前版本优先最小改动、避免额外 Manifest 集成点。</p>
 */
@CapacitorPlugin(name = "QrScan")
public class QrScanPlugin extends Plugin {

    private static final String TAG = "QrScan";

    private static final String DEFAULT_PROMPT = "将课表二维码放入取景框内，即可自动扫描";
    private static final int MAX_PROMPT_LENGTH = 100;
    private static final String CALLBACK_NAME = "handleScanResult";

    // 以下 extra key 与 zxing-android-embedded 4.3.0 的 CaptureManager 实现一致（已通过 AAR 字节码核对）。
    private static final String EXTRA_SHOW_MISSING_CAMERA_PERMISSION_DIALOG = "SHOW_MISSING_CAMERA_PERMISSION_DIALOG";
    private static final String EXTRA_MISSING_CAMERA_PERMISSION = "MISSING_CAMERA_PERMISSION";
    private static final String EXTRA_TIMEOUT = "TIMEOUT";

    private final AtomicBoolean scanInFlight = new AtomicBoolean(false);

    /**
     * 打开二维码扫描页。
     *
     * @param call 参数：{@code prompt}（可选，扫描页取景框下方提示文案，默认中文提示）。
     *             成功 resolve {@code { text: string }}；取消 resolve {@code { cancelled: true }}；
     *             失败 reject（中文 message + error code）。
     */
    @PluginMethod
    public void scan(PluginCall call) {
        if (!scanInFlight.compareAndSet(false, true)) {
            call.reject("正在扫描中，请先完成当前扫码", "SCAN_IN_PROGRESS");
            return;
        }

        String prompt = normalizePrompt(call.getString("prompt", DEFAULT_PROMPT));
        Activity activity = getActivity();
        if (!isActivityUsable(activity)) {
            scanInFlight.set(false);
            call.reject("当前页面已关闭，无法打开扫码", "NO_ACTIVITY");
            return;
        }

        Intent scanIntent;
        try {
            ScanOptions options = new ScanOptions();
            options.setDesiredBarcodeFormats(ScanOptions.QR_CODE);
            options.setPrompt(prompt);
            options.setBeepEnabled(false);
            options.setBarcodeImageEnabled(false);
            // 权限被拒时关闭 zxing 默认弹窗（其默认文案是“相机出现问题”，容易误导用户）；
            // 结果仍会带上 MISSING_CAMERA_PERMISSION，由 handleScanResult 转成明确的中文错误。
            options.addExtra(EXTRA_SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false);
            scanIntent = options.createScanIntent(activity);
        } catch (RuntimeException error) {
            scanInFlight.set(false);
            Log.w(TAG, "scan: create intent failed (" + error.getClass().getSimpleName() + ")");
            call.reject("无法打开扫码页面，请重试", "SCAN_START_FAILED", error);
            return;
        }

        activity.runOnUiThread(() -> {
            if (!isActivityUsable(activity)) {
                scanInFlight.set(false);
                call.reject("当前页面已关闭，无法打开扫码", "NO_ACTIVITY");
                return;
            }
            try {
                startActivityForResult(call, scanIntent, CALLBACK_NAME);
                // Capacitor 在找不到 launcher 时会同步 reject call 而不抛异常；此时立刻复位锁。
                if (getBridge() == null || getBridge().getSavedCall(call.getCallbackId()) == null) {
                    scanInFlight.set(false);
                }
            } catch (RuntimeException error) {
                // 例如 CaptureActivity 未合并进 Manifest、Activity 生命周期状态异常、
                // 或 OEM 限制启动相机页面；复位后交给 JS 提示重试。
                scanInFlight.set(false);
                Log.w(TAG, "scan: start failed (" + error.getClass().getSimpleName() + ")");
                call.reject("无法打开扫码页面，请重试", "SCAN_START_FAILED");
            }
        });
    }

    /**
     * 扫描页返回结果回调（由 Capacitor 在 {@code CaptureActivity} 结束后调用）。
     * 必须与 {@code startActivityForResult(..., CALLBACK_NAME)} 的方法名一致。
     */
    @ActivityCallback
    private void handleScanResult(PluginCall call, ActivityResult result) {
        scanInFlight.set(false);
        if (call == null) {
            Log.w(TAG, "handleScanResult: PluginCall was released before result");
            return;
        }
        if (result == null) {
            call.reject("扫码结果无效，请重试", "SCAN_FAILED");
            return;
        }

        int resultCode = result.getResultCode();
        Intent data = result.getData();

        if (data != null) {
            if (data.getBooleanExtra(EXTRA_MISSING_CAMERA_PERMISSION, false)) {
                Log.w(TAG, "handleScanResult: camera permission denied");
                call.reject(
                    "未授予相机权限，无法扫描二维码，请在系统设置中允许 ClassUp 使用相机",
                    "CAMERA_PERMISSION_DENIED"
                );
                return;
            }
            if (data.getBooleanExtra(EXTRA_TIMEOUT, false)) {
                call.reject("扫码超时，请重试", "SCAN_TIMEOUT");
                return;
            }
        }

        if (resultCode != Activity.RESULT_OK) {
            // 用户按返回键/取消属于正常流程，不抛错误，前端可静默处理。
            JSObject cancelled = new JSObject();
            cancelled.put("cancelled", true);
            call.resolve(cancelled);
            return;
        }
        if (data == null) {
            call.reject("扫码结果无效，请重试", "SCAN_FAILED");
            return;
        }

        ScanIntentResult scanResult = ScanIntentResult.parseActivityResult(resultCode, data);
        String text = scanResult == null ? null : scanResult.getContents();
        if (text == null || text.trim().isEmpty()) {
            call.reject("未识别到二维码内容，请对准二维码后重试", "EMPTY_RESULT");
            return;
        }

        JSObject payload = new JSObject();
        payload.put("text", text);
        call.resolve(payload);
    }

    @Override
    protected void handleOnDestroy() {
        // 页面销毁时复位，避免极端情况下在途标记永久残留。
        scanInFlight.set(false);
        super.handleOnDestroy();
    }

    private static boolean isActivityUsable(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    private static String normalizePrompt(String raw) {
        if (raw == null) {
            return DEFAULT_PROMPT;
        }
        String prompt = raw.trim();
        if (prompt.isEmpty()) {
            return DEFAULT_PROMPT;
        }
        if (prompt.length() > MAX_PROMPT_LENGTH) {
            prompt = prompt.substring(0, MAX_PROMPT_LENGTH).trim();
        }
        return prompt.isEmpty() ? DEFAULT_PROMPT : prompt;
    }
}
