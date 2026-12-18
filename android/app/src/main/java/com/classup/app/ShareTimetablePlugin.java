package com.classup.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;
import androidx.core.content.FileProvider;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * 调起 Android 系统分享面板：发送“课表分享码”纯文本，或分享课表二维码 PNG 图片。
 *
 * <p><b>文本分享（{@link #shareText}）：</b>使用 {@link Intent#ACTION_SEND} +
 * {@link Intent#createChooser}，分享目标由用户手机上的应用决定（微信、QQ、备忘录、邮件等），
 * 应用不需要逐个集成 SDK，也不需要申请存储权限或声明包可见性。分享码内容由前端
 * {@code src/share-code.ts} 生成并校验，原生侧不解析业务数据。</p>
 *
 * <p><b>图片分享（{@link #shareImage}）：</b>前端用 {@code qrcode} 生成 PNG data URL，
 * 原生侧只负责把 PNG 字节写入 App 私有 cache 目录 {@code cache/share-images/}，
 * 再通过已配置的 {@link FileProvider}（authority 为 {@code ${applicationId}.fileprovider}，
 * 见 {@code res/xml/file_paths.xml} 的 {@code cache-path}）生成 {@code content://} URI，
 * 用 {@link Intent#ACTION_SEND} + {@code image/png} + {@link Intent#EXTRA_STREAM} +
 * {@link Intent#FLAG_GRANT_READ_URI_PERMISSION} 交给系统分享面板。接收方只拿到临时读取授权，
 * 不暴露真实文件路径，也不需要存储权限。</p>
 *
 * <p><b>为什么不用外部存储 / 不申请存储权限：</b>Android 10+ 分区存储下写公共目录需要
 * MediaStore 或 MANAGE_EXTERNAL_STORAGE，权限成本高且容易失效；分享是瞬时动作，写入
 * cache 并由 FileProvider 授权是最小权限做法。缓存目录每次分享前会清理旧文件，只保留
 * 本次分享的图片（写入时先写 {@code .tmp} 再替换，避免读到半个文件），不会无限增长。</p>
 *
 * <p><b>启动 chooser 后立即 resolve 的原因：</b>系统分享面板启动后，App 无法可靠得知用户
 * 最终选择了哪个应用、是否发送成功或是否取消；如果等待结果，插件 Promise 会长时间挂起。
 * 因此以“系统已接收分享请求”为完成条件，前端只需要知道分享面板是否成功打开。若需要
 * “已分享/已取消”的精确反馈，需要改用结果回调，但那并不能保证目标 App 真的发送成功。</p>
 *
 * <p><b>“系统分享无效”的可能原因与本次加固：</b>
 * <ul>
 *   <li><b>Activity 已销毁/正在结束：</b>旧实现只判断 {@code getActivity() == null}；
 *       现在额外检查 {@code isFinishing()/isDestroyed()}，并在主线程启动前再次确认，
 *       失败时 reject {@code NO_ACTIVITY} 而不是静默无反应。</li>
 *   <li><b>没有分享处理器 / OEM 限制：</b>{@code ActivityNotFoundException} 映射为
 *       {@code NO_SHARE_TARGET}，{@code SecurityException} 映射为 {@code SHARE_NOT_ALLOWED}，
 *       其他运行时异常映射为 {@code SHARE_FAILED}，全部带中文 message，JS 可直接展示。</li>
 *   <li><b>旧实现把 {@code call.resolve()} 放在 try 内：</b>如果 resolve 本身抛异常会落入
 *       catch 再次 reject，产生重复回调；现在启动成功后只 resolve 一次。</li>
 *   <li><b>分享面板没有预览/部分目标只读 ClipData：</b>文本分享补充
 *       {@link Intent#EXTRA_TITLE} 与 {@link ClipData}（内容与 {@code EXTRA_TEXT} 相同），
 *       改善 Android 10+ Chooser 预览与个别目标的读取兼容性；不改变原有
 *       {@code EXTRA_TEXT}/{@code EXTRA_SUBJECT}。</li>
 *   <li><b>不必要的启动标志：</b>从当前前台 Activity 启动 Chooser 不添加
 *       {@code FLAG_ACTIVITY_NEW_TASK}，避免 OEM 把 Chooser 放进错误任务栈；
 *       也不使用需要 {@code <queries>} 的 {@code resolveActivity()} 预检（Android 11+
 *       包可见性会让它在未声明 queries 时误报“无可用应用”）。</li>
 * </ul>
 * 注意：完全不依赖 {@code <queries>} 时，无法在启动前可靠枚举“是否有应用能接收 SEND”；
 * 系统 Chooser 自身会处理零目标情况（显示无可用应用），若 Chooser 本身无法启动则由上述
 * 异常分支兜底。设备无任何分享目标时用户仍可能看到系统空面板，这是 Android 的预期行为。</p>
 *
 * <p><b>安全与日志：</b>不把分享文本、图片内容或生成的文件名写入日志；失败时只记录阶段名与
 * 异常类名（如 {@code ActivityNotFoundException}），不含用户数据。图片仅接受 PNG，
 * Base64 解码后校验 PNG 文件头、尺寸和大小上限，防止把任意文件伪装成图片分享。</p>
 *
 * <p><b>JS 调用签名（Capacitor 插件名 {@code ShareTimetable}）：</b>
 * <pre>
 * ShareTimetable.shareText({ text: string, title?: string }): Promise&lt;void&gt;
 * ShareTimetable.shareImage({
 *   imageDataUrl?: string,  // data:image/png;base64,...（优先）
 *   base64?: string,        // PNG Base64；也兼容 PNG data URL
 *   fileName?: string,      // 默认 classup-timetable.png
 *   title?: string          // 默认“分享课表二维码”
 * }): Promise&lt;{ fileName: string }&gt;
 * </pre>
 * 失败 reject 的 error code：{@code INVALID_ARGUMENT}、{@code NO_ACTIVITY}、
 * {@code IMAGE_WRITE_FAILED}、{@code SHARE_URI_FAILED}、{@code NO_SHARE_TARGET}、
 * {@code SHARE_NOT_ALLOWED}、{@code SHARE_FAILED}。</p>
 *
 * <p><b>线程模型：</b>Capacitor 的 {@code @PluginMethod} 运行在桥接工作线程。{@code shareText}
 * 只构造 Intent；{@code shareImage} 的 Base64 解码、文件写入都在该后台线程完成；真正调用
 * {@code startActivity} 时统一切到主线程。{@code call.resolve()/reject()} 本身线程安全。</p>
 */
@CapacitorPlugin(name = "ShareTimetable")
public class ShareTimetablePlugin extends Plugin {

    private static final String TAG = "ShareTimetable";

    private static final String DEFAULT_TEXT_TITLE = "分享课表";
    private static final String DEFAULT_IMAGE_TITLE = "分享课表二维码";
    private static final String DEFAULT_IMAGE_FILE_NAME = "classup-timetable.png";
    private static final String SHARE_IMAGE_DIR = "share-images";
    private static final String MIME_TEXT = "text/plain";
    private static final String MIME_PNG = "image/png";

    /** Intent 的 Binder 事务上限约 1MB；纯文本分享码远小于此值，这里留出充足余量防止 TransactionTooLargeException。 */
    private static final int MAX_TEXT_LENGTH = 100_000;
    /** 二维码 PNG 通常只有几 KB～几十 KB；5MB 足够容纳高清图，同时避免异常输入占用过多内存。 */
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    /** Base64 字符数上限（约 6MB 解码后），在解码前拦截超大输入，避免 OOM。 */
    private static final int MAX_BASE64_CHARS = 8 * 1024 * 1024;
    /** 防止解压炸弹/超大数据 URL：二维码图片尺寸不应超过该值。 */
    private static final int MAX_IMAGE_DIMENSION = 8192;
    private static final int MAX_FILE_NAME_LENGTH = 80;
    private static final int MAX_TITLE_LENGTH = 80;

    /**
     * 分享纯文本课表分享码。
     *
     * @param call 参数：{@code text}（必填，非空字符串）、{@code title}（可选，默认“分享课表”）
     *             成功时 resolve；失败时 reject，error code 见类注释。
     */
    @PluginMethod
    public void shareText(PluginCall call) {
        String text = call.getString("text", "");
        String title = normalizeTitle(call.getString("title", DEFAULT_TEXT_TITLE), DEFAULT_TEXT_TITLE);
        if (text == null || text.trim().isEmpty()) {
            call.reject("分享内容为空", "INVALID_ARGUMENT");
            return;
        }
        if (text.length() > MAX_TEXT_LENGTH) {
            call.reject("分享内容过长，请减少课程后重试", "INVALID_ARGUMENT");
            return;
        }

        Activity activity = getActivity();
        if (!isActivityUsable(activity)) {
            call.reject("当前页面已关闭，无法打开系统分享", "NO_ACTIVITY");
            return;
        }

        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(MIME_TEXT);
        send.putExtra(Intent.EXTRA_TEXT, text);
        send.putExtra(Intent.EXTRA_SUBJECT, title);
        // Android 10+ Chooser 预览会优先读取 EXTRA_TITLE / ClipData；接收方仍主要读取 EXTRA_TEXT。
        send.putExtra(Intent.EXTRA_TITLE, title);
        send.setClipData(ClipData.newPlainText(title, text));

        launchChooser(activity, send, title, call, "shareText", null);
    }

    /**
     * 把二维码 PNG 图片写入 cache 并通过系统分享面板分享。
     *
     * @param call 参数：
     *             <ul>
     *               <li>{@code imageDataUrl}（可选，优先）：{@code data:image/png;base64,...}</li>
     *               <li>{@code base64}（可选）：PNG 的 Base64 原始字符串，或同样格式的 PNG data URL</li>
     *               <li>{@code fileName}（可选）：展示给接收方的文件名，默认 {@code classup-timetable.png}；
     *                   安全字符之外的路径分隔符/控制字符会被替换，自动补 {@code .png}</li>
     *               <li>{@code title}（可选）：分享面板标题/邮件主题，默认“分享课表二维码”</li>
     *             </ul>
     *             成功时 resolve {@code { fileName: string }}；失败时 reject。
     */
    @PluginMethod
    public void shareImage(PluginCall call) {
        String title = normalizeTitle(call.getString("title", DEFAULT_IMAGE_TITLE), DEFAULT_IMAGE_TITLE);
        String fileName = sanitizeFileName(call.getString("fileName", null));

        String rawImageDataUrl = call.getString("imageDataUrl", null);
        String rawBase64Input = call.getString("base64", null);
        if (
            (rawImageDataUrl != null && rawImageDataUrl.length() > MAX_BASE64_CHARS + 64) ||
            (rawBase64Input != null && rawBase64Input.length() > MAX_BASE64_CHARS + 64)
        ) {
            call.reject("图片数据过大，无法分享", "INVALID_ARGUMENT");
            return;
        }
        String imageDataUrl = trimToNull(rawImageDataUrl);
        String rawBase64 = trimToNull(rawBase64Input);

        String payload;
        try {
            payload = resolveImagePayload(imageDataUrl, rawBase64);
        } catch (IllegalArgumentException error) {
            call.reject(error.getMessage() == null ? "图片数据格式无效" : error.getMessage(), "INVALID_ARGUMENT");
            return;
        }
        if (payload.length() > MAX_BASE64_CHARS) {
            call.reject("图片数据过大，无法分享", "INVALID_ARGUMENT");
            return;
        }

        byte[] pngBytes;
        try {
            pngBytes = Base64.decode(payload, Base64.DEFAULT);
        } catch (IllegalArgumentException error) {
            call.reject("图片数据不是有效的 PNG", "INVALID_ARGUMENT");
            return;
        }
        String validationError = validatePng(pngBytes);
        if (validationError != null) {
            call.reject(validationError, "INVALID_ARGUMENT");
            return;
        }

        Activity activity = getActivity();
        if (!isActivityUsable(activity)) {
            call.reject("当前页面已关闭，无法打开系统分享", "NO_ACTIVITY");
            return;
        }

        File cacheDir = activity.getCacheDir();
        if (cacheDir == null) {
            call.reject("保存分享图片失败，请重试", "IMAGE_WRITE_FAILED");
            return;
        }

        File imageDir = new File(cacheDir, SHARE_IMAGE_DIR);
        File target = new File(imageDir, fileName);
        Uri contentUri;
        try {
            synchronized (SHARE_IO_LOCK) {
                ensureShareDirectory(imageDir);
                ensureInsideDirectory(imageDir, target);
                writePngFile(imageDir, target, pngBytes);
                cleanupShareDirectory(imageDir, target);
            }
        } catch (IOException error) {
            Log.w(TAG, "shareImage: write failed (" + error.getClass().getSimpleName() + ")");
            call.reject("保存分享图片失败，请重试", "IMAGE_WRITE_FAILED");
            return;
        } catch (SecurityException error) {
            Log.w(TAG, "shareImage: write denied (" + error.getClass().getSimpleName() + ")");
            call.reject("保存分享图片失败，请重试", "IMAGE_WRITE_FAILED");
            return;
        }

        try {
            contentUri = FileProvider.getUriForFile(
                activity,
                activity.getPackageName() + ".fileprovider",
                target
            );
        } catch (IllegalArgumentException | SecurityException error) {
            // 典型原因：AndroidManifest 缺少 FileProvider、authority 不一致、file_paths 未覆盖 cache 目录。
            Log.w(TAG, "shareImage: uri failed (" + error.getClass().getSimpleName() + ")");
            call.reject("无法生成图片分享链接，请重试", "SHARE_URI_FAILED");
            return;
        }

        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(MIME_PNG);
        send.putExtra(Intent.EXTRA_STREAM, contentUri);
        send.putExtra(Intent.EXTRA_SUBJECT, title);
        send.putExtra(Intent.EXTRA_TITLE, title);
        // ClipData 让 Chooser 预览与部分接收方也能拿到 URI；配合 FLAG_GRANT_READ_URI_PERMISSION
        // 授予临时读取权限，接收方无需存储权限即可读取 cache 文件。
        send.setClipData(ClipData.newUri(activity.getContentResolver(), title, contentUri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        JSObject result = new JSObject();
        result.put("fileName", target.getName());
        launchChooser(activity, send, title, call, "shareImage", result);
    }

    /**
     * 在主线程启动系统 Chooser，并把结果回调到 PluginCall。
     *
     * <p>Chooser 是系统界面，必须在主线程启动；先检查一次 Activity 状态，因为从桥接线程
     * 切到主线程的间隙页面可能已被关闭。不添加 {@code FLAG_ACTIVITY_NEW_TASK}：从当前
     * Activity 启动即可，额外标志反而可能影响任务栈/返回行为。</p>
     */
    private void launchChooser(
        final Activity activity,
        final Intent target,
        final String title,
        final PluginCall call,
        final String stage,
        final JSObject successResult
    ) {
        activity.runOnUiThread(() -> {
            if (!isActivityUsable(activity)) {
                call.reject("当前页面已关闭，无法打开系统分享", "NO_ACTIVITY");
                return;
            }
            try {
                Intent chooser = Intent.createChooser(target, title);
                activity.startActivity(chooser);
            } catch (ActivityNotFoundException error) {
                // 没有可处理该 Intent 的 Activity（Chooser 本身缺失或被 ROM 裁剪）。
                Log.w(TAG, stage + ": ActivityNotFoundException");
                call.reject("未找到可用的分享应用，请手动复制分享内容", "NO_SHARE_TARGET");
                return;
            } catch (SecurityException error) {
                // OEM/企业策略限制跨应用启动。
                Log.w(TAG, stage + ": SecurityException");
                call.reject("系统限制了分享操作，请手动复制分享内容", "SHARE_NOT_ALLOWED");
                return;
            } catch (RuntimeException error) {
                // 包括 AndroidRuntimeException、包装后的 TransactionTooLargeException 等。
                Log.w(TAG, stage + ": " + error.getClass().getSimpleName());
                call.reject("无法打开系统分享，请手动复制分享内容", "SHARE_FAILED");
                return;
            }
            // 启动成功即完成；用户是否选中应用、是否发送成功无法从 Chooser 可靠获知。
            if (successResult != null) {
                call.resolve(successResult);
            } else {
                call.resolve();
            }
        });
    }

    private static boolean isActivityUsable(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    private static String normalizeTitle(String raw, String fallback) {
        String title = trimToNull(raw);
        if (title == null) {
            return fallback;
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            title = title.substring(0, MAX_TITLE_LENGTH).trim();
        }
        return title.isEmpty() ? fallback : title;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 解析图片输入：优先 imageDataUrl；否则 base64。返回待解码的 Base64 字符串。
     * 输入不合法时抛 IllegalArgumentException，其 message 可直接展示给用户。
     */
    private static String resolveImagePayload(String imageDataUrl, String rawBase64) {
        if (imageDataUrl != null) {
            return extractPngBase64FromDataUrl(imageDataUrl.trim());
        }
        if (rawBase64 == null) {
            throw new IllegalArgumentException("缺少图片数据");
        }
        String base64 = rawBase64.trim();
        if (base64.isEmpty()) {
            throw new IllegalArgumentException("缺少图片数据");
        }
        if (base64.regionMatches(true, 0, "data:", 0, 5)) {
            return extractPngBase64FromDataUrl(base64);
        }
        return base64;
    }

    /**
     * 从 {@code data:image/png;base64,...} 提取 Base64 负载。
     * 只接受 PNG：前端二维码统一输出 PNG，限制格式可让后续校验与 MIME 类型一一对应。
     */
    private static String extractPngBase64FromDataUrl(String dataUrl) {
        int comma = dataUrl.indexOf(',');
        if (comma < 0 || !dataUrl.regionMatches(true, 0, "data:", 0, 5)) {
            throw new IllegalArgumentException("图片数据格式无效");
        }
        String meta = dataUrl.substring(5, comma);
        String payload = dataUrl.substring(comma + 1).trim();
        String[] parts = meta.split(";");
        if (parts.length == 0 || !MIME_PNG.equalsIgnoreCase(parts[0].trim())) {
            throw new IllegalArgumentException("仅支持 PNG 图片");
        }
        boolean isBase64 = false;
        for (int i = 1; i < parts.length; i++) {
            if ("base64".equalsIgnoreCase(parts[i].trim())) {
                isBase64 = true;
                break;
            }
        }
        if (!isBase64) {
            throw new IllegalArgumentException("图片数据格式无效");
        }
        if (payload.isEmpty()) {
            throw new IllegalArgumentException("图片数据为空");
        }
        return payload;
    }

    /**
     * 校验 PNG 字节：大小、文件头、可解析尺寸。返回 null 表示通过，否则返回中文错误。
     * 只读取边界信息（{@code inJustDecodeBounds}），不分配像素内存。
     */
    private static String validatePng(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "图片数据为空";
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            return "图片数据过大，无法分享";
        }
        if (!hasPngSignature(bytes)) {
            return "图片数据不是有效的 PNG";
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        } catch (RuntimeException error) {
            return "图片数据不是有效的 PNG";
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            return "图片数据不是有效的 PNG";
        }
        if (options.outWidth > MAX_IMAGE_DIMENSION || options.outHeight > MAX_IMAGE_DIMENSION) {
            return "图片尺寸过大，无法分享";
        }
        return null;
    }

    private static boolean hasPngSignature(byte[] bytes) {
        return (
            bytes.length >= 8 &&
            (bytes[0] & 0xFF) == 0x89 &&
            bytes[1] == 0x50 &&
            bytes[2] == 0x4E &&
            bytes[3] == 0x47 &&
            bytes[4] == 0x0D &&
            bytes[5] == 0x0A &&
            bytes[6] == 0x1A &&
            bytes[7] == 0x0A
        );
    }

    /**
     * 清理文件名：去掉路径部分、替换不安全的字符、限制长度并保证 {@code .png} 后缀。
     * 这样既避免目录穿越，也避免接收方看到奇怪的文件名。
     */
    private static String sanitizeFileName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            return DEFAULT_IMAGE_FILE_NAME;
        }
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        StringBuilder cleaned = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch < 0x20 || ch == 0x7F || "\\/:*?\"<>|".indexOf(ch) >= 0) {
                cleaned.append('_');
            } else {
                cleaned.append(ch);
            }
        }
        name = cleaned.toString().trim();
        while (name.startsWith(".")) {
            name = name.substring(1);
        }
        name = name.trim();
        if (name.length() > MAX_FILE_NAME_LENGTH) {
            name = name.substring(0, MAX_FILE_NAME_LENGTH).trim();
        }
        if (name.isEmpty()) {
            return DEFAULT_IMAGE_FILE_NAME;
        }
        if (!name.toLowerCase(Locale.ROOT).endsWith(".png")) {
            name = name + ".png";
        }
        return name;
    }

    private static void ensureShareDirectory(File dir) throws IOException {
        if (dir.exists() && !dir.isDirectory()) {
            if (!dir.delete()) {
                throw new IOException("cannot replace share directory");
            }
        }
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("cannot create share directory");
        }
        if (!dir.isDirectory()) {
            throw new IOException("share path is not a directory");
        }
    }

    /** 防御性检查：目标文件必须位于 ShareTimetable 专用 cache 子目录内。 */
    private static void ensureInsideDirectory(File dir, File target) throws IOException {
        String dirPath = dir.getCanonicalPath() + File.separator;
        if (!target.getCanonicalPath().startsWith(dirPath)) {
            throw new IOException("share image path escapes directory");
        }
    }

    private static final Object SHARE_IO_LOCK = new Object();
    private static final long STALE_SHARE_FILE_AGE_MS = 15L * 60L * 1000L;

    private static void writePngFile(File dir, File target, byte[] bytes) throws IOException {
        File temp = File.createTempFile("classup-qr-", ".tmp", dir);
        FileOutputStream output = null;
        try {
            output = new FileOutputStream(temp, false);
            output.write(bytes);
            output.flush();
            output.close();
            output = null;
            if (temp.renameTo(target)) {
                return;
            }
            if (target.exists() && !target.delete()) {
                throw new IOException("cannot replace existing share image");
            }
            if (!temp.renameTo(target)) {
                throw new IOException("cannot move share image into place");
            }
        } finally {
            if (output != null) {
                try {
                    output.close();
                } catch (IOException ignored) {
                    // 忽略。
                }
            }
            if (temp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        }
    }

    /** 清理超过 15 分钟的遗留分享缓存，避免删除其他应用仍在异步读取的近期分享图。 */
    private static void cleanupShareDirectory(File dir, File keep) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        long cutoff = System.currentTimeMillis() - STALE_SHARE_FILE_AGE_MS;
        for (File file : files) {
            if (file.equals(keep)) {
                continue;
            }
            if (file.isFile() && file.getName().endsWith(".tmp")) {
                deleteRecursively(file);
                continue;
            }
            if (file.lastModified() < cutoff) {
                deleteRecursively(file);
            }
        }
    }

    private static void deleteRecursively(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
