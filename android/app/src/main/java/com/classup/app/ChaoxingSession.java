package com.classup.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.webkit.CookieManager;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 学习通会话存储：读取 WebView 的 CookieManager 中 .chaoxing.com 的 Cookie，
 * 以 Android Keystore AES-256-GCM 加密后保存到应用私有 SharedPreferences。
 *
 * <p><b>安全约束（实现时严格遵守）：</b>
 * <ul>
 *   <li>不接触、不收集、不保存账号密码；登录完全由用户在系统 WebView 里手动完成。</li>
 *   <li>不把 Cookie 值写入 logcat / 异常信息 / 任何日志；本类不调用任何日志 API。</li>
 *   <li>加密密钥由 AndroidKeyStore 生成并持有，不可导出；SharedPreferences 位于
 *       app-private 目录（MODE_PRIVATE），其他应用无法读取。</li>
 *   <li>密文格式：{@code [1 字节版本][12 字节 IV][GCM 密文+16 字节 tag]} 的 Base64。
 *       若 Keystore 加密失败，则<b>不落盘</b>（不降级为明文），仅依赖 WebView 自身的
 *       Cookie 持久化；下次同步仍从 CookieManager 读取。</li>
 *   <li>退出登录会清空 CookieManager 全部 Cookie（本 App 仅 Chaoxing WebView 使用
 *       Cookie）并删除加密会话。</li>
 * </ul>
 *
 * <p><b>未验证风险：</b>Keystore 行为在模拟器/不同厂商 ROM 上可能不同；若密钥因系统
 * 原因失效（如锁屏凭证变更/备份恢复到新机），解密会失败并按“未登录”处理，要求重新
 * 登录（不会崩溃）。WebView Cookie 的持久化由系统管理，清理应用数据后会失效。</p>
 */
public final class ChaoxingSession {

    /** 网页登录入口：用户手动账号密码/验证码/扫码/SSO，插件不代填任何凭据。 */
    public static final String LOGIN_URL = ChaoxingParser.LOGIN_URL;

    /** 抓取时使用的桌面浏览器 UA；学习通网页接口按浏览器 UA 返回完整 HTML。 */
    public static final String HTTP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    private static final String PREFS = "classup_chaoxing";
    private static final String KEY_CIPHERTEXT = "session_cookie_v1";
    private static final String KEY_SAVED_AT = "saved_at";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "classup.chaoxing.session.v1";
    private static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final byte PAYLOAD_VERSION = 1;
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_IV_BYTES = 12;

    /** 会话 Cookie 所在的固定学习通子域；查询任意一个即可拿到 Domain=.chaoxing.com 的 Cookie。 */
    private static final String[] COOKIE_URLS = {
            "https://i.chaoxing.com",
            "https://mooc1.chaoxing.com",
            "https://mooc1-1.chaoxing.com",
            "https://mooc2-ans.chaoxing.com",
            "https://mooc1-api.chaoxing.com",
            "https://passport2.chaoxing.com",
            "https://mooc.chaoxing.com"
    };

    private ChaoxingSession() {}

    // ------------------------------------------------------------------ 登录态判断

    /** 是否存在有效登录（CookieManager 或已保存加密会话中同时有 _uid 与 _d）。 */
    public static boolean isLoggedIn(Context context) {
        if (hasAuth(readLiveCookies())) return true;
        try {
            String saved = loadSavedCookie(context);
            return saved != null && hasAuth(parseCookieHeader(saved));
        } catch (Exception e) {
            return false;
        }
    }

    /** 登录成功时间（毫秒），未保存过返回 0。 */
    public static long getSavedAt(Context context) {
        if (context == null) return 0;
        try {
            return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getLong(KEY_SAVED_AT, 0L);
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 取用于发往学习通的 Cookie 请求头（{@code name=value; ...}）。
     * 优先使用 WebView CookieManager 的实时值（含刚登录后的会话），其次使用加密保存值。
     * 未登录返回空串；绝不输出到日志。
     */
    public static String getCookieHeader(Context context) {
        try {
            Map<String, String> live = readLiveCookies();
            if (hasAuth(live)) return cookieHeader(live);
            String saved = loadSavedCookie(context);
            if (saved != null) {
                Map<String, String> jar = parseCookieHeader(saved);
                if (hasAuth(jar)) return cookieHeader(jar);
            }
        } catch (Exception ignored) {
            // 任何异常都按未登录处理
        }
        return "";
    }

    // ------------------------------------------------------------------ 保存/恢复/清除

    /**
     * 从 WebView CookieManager 抓取登录态并加密保存；返回是否检测到有效登录。
     * 加密失败时不落盘（仅保留 WebView 自身 Cookie），但仍返回 true 以便本次同步可用。
     */
    public static boolean saveFromWebView(Context context) {
        Map<String, String> live = readLiveCookies();
        if (!hasAuth(live)) return false;
        try {
            persistCookie(context, cookieHeader(live));
        } catch (Exception ignored) {
            // 不打印异常/Cookie；失败时依赖 WebView 持久 Cookie
        }
        flushCookies();
        return true;
    }

    /** 清除 CookieManager 与加密会话（退出登录，支持异步完成回调避免竞态）。 */
    public static void logout(Context context) {
        logoutAsync(context, null);
    }

    public static void logoutAsync(Context context, Runnable onComplete) {
        clearSaved(context);
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(removed -> {
                try {
                    cm.flush();
                } catch (Exception ignored) {
                    // 忽略
                }
                if (onComplete != null) {
                    onComplete.run();
                }
            });
            return;
        } catch (Exception ignored) {
            // 即使 WebView 尚未初始化也不影响清理本地加密会话
        }
        if (onComplete != null) {
            onComplete.run();
        }
    }

    /**
     * 打开任务原页/登录页之前调用：保证 WebView 里带有已保存的会话 Cookie。
     * 仅对学习通域名写入 Cookie，避免把会话泄露给第三方站点；已有实时 Cookie 时不做任何事。
     */
    public static void ensureCookiesInWebView(Context context, String targetUrl) {
        try {
            if (hasAuth(readLiveCookies())) return;
            String saved = loadSavedCookie(context);
            if (saved == null) return;
            Map<String, String> jar = parseCookieHeader(saved);
            if (!hasAuth(jar)) return;
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            List<String> targets = new ArrayList<>();
            for (String u : COOKIE_URLS) targets.add(u);
            if (targetUrl != null) {
                String host = hostOf(targetUrl);
                if (!host.isEmpty() && ChaoxingParser.isChaoxingHost(host)) {
                    targets.add("https://" + host + "/");
                }
            }
            for (String target : targets) {
                for (Map.Entry<String, String> entry : jar.entrySet()) {
                    try {
                        cm.setCookie(target, entry.getKey() + "=" + entry.getValue());
                    } catch (Exception ignored) {
                        // 单个 Cookie 写入失败不影响其余
                    }
                }
            }
            cm.flush();
        } catch (Exception ignored) {
            // 恢复失败时页面会要求重新登录，不崩溃
        }
    }

    /** 是否允许在内置 WebView 打开：仅 http/https、无反斜杠/用户信息，且主机为学习通域名。 */
    public static boolean isChaoxingUrl(String url) {
        if (url == null) return false;
        String trimmed = url.trim();
        if (trimmed.isEmpty() || trimmed.indexOf('\\') >= 0) return false;
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch <= 0x20 || ch == 0x7f) return false;
        }
        try {
            Uri uri = Uri.parse(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) return false;
            if (uri.getUserInfo() != null && !uri.getUserInfo().isEmpty()) return false;
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) return false;
            return ChaoxingParser.isChaoxingHost(host);
        } catch (Exception e) {
            return false;
        }
    }

    /** 返回 URL 的纯主机名（小写）；解析失败返回空串。 */
    public static String hostOf(String url) {
        if (url == null) return "";
        try {
            Uri uri = Uri.parse(url.trim());
            String host = uri.getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ CookieManager 读取

    private static Map<String, String> readLiveCookies() {
        Map<String, String> jar = new LinkedHashMap<>();
        try {
            CookieManager cm = CookieManager.getInstance();
            for (String url : COOKIE_URLS) {
                String header = cm.getCookie(url);
                if (header != null && !header.isEmpty()) mergeCookieHeader(jar, header);
            }
        } catch (Exception ignored) {
            // CookieManager 不可用按无 Cookie 处理
        }
        return jar;
    }

    private static void mergeCookieHeader(Map<String, String> jar, String header) {
        if (header == null) return;
        for (String part : header.split(";")) {
            String pair = part.trim();
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String name = pair.substring(0, eq).trim();
            String value = pair.substring(eq + 1).trim();
            if (!name.isEmpty()) jar.put(name, value);
        }
    }

    private static Map<String, String> parseCookieHeader(String header) {
        Map<String, String> jar = new LinkedHashMap<>();
        mergeCookieHeader(jar, header);
        return jar;
    }

    private static boolean hasAuth(Map<String, String> jar) {
        if (jar == null || jar.isEmpty()) return false;
        String uid = jar.get("_uid");
        String d = jar.get("_d");
        return uid != null && !uid.trim().isEmpty() && d != null && !d.trim().isEmpty();
    }

    private static String cookieHeader(Map<String, String> jar) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : jar.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isEmpty()) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(entry.getKey()).append('=').append(entry.getValue() == null ? "" : entry.getValue());
        }
        return sb.toString();
    }

    private static void flushCookies() {
        try {
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {
            // 忽略
        }
    }

    // ------------------------------------------------------------------ 加密持久化

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void persistCookie(Context context, String cookie) {
        if (cookie == null || cookie.isEmpty()) return;
        String encrypted = encryptCookie(cookie);
        if (encrypted == null || encrypted.isEmpty()) {
            // 加密失败：不写明文，不写 saved_at，仅依赖 WebViewCookie
            return;
        }
        prefs(context).edit()
                .putString(KEY_CIPHERTEXT, encrypted)
                .putLong(KEY_SAVED_AT, System.currentTimeMillis())
                .apply();
    }

    private static String loadSavedCookie(Context context) {
        if (context == null) return null;
        try {
            SharedPreferences sp = prefs(context);
            String encoded = sp.getString(KEY_CIPHERTEXT, null);
            if (encoded == null || encoded.isEmpty()) return null;
            String plain = decryptCookie(encoded);
            if (plain == null || plain.isEmpty()) {
                // 密钥失效/数据损坏：清掉旧值，按未登录处理
                clearSaved(context);
                return null;
            }
            return plain;
        } catch (Exception e) {
            clearSaved(context);
            return null;
        }
    }

    private static void clearSaved(Context context) {
        if (context == null) return;
        try {
            prefs(context).edit().remove(KEY_CIPHERTEXT).remove(KEY_SAVED_AT).apply();
        } catch (Exception ignored) {
            // 忽略
        }
    }

    private static String encryptCookie(String plain) {
        String encoded = encryptCookieOnce(plain, false);
        if (encoded != null) return encoded;
        // 若旧 Keystore 密钥已失效（ROM 升级等），删除并重建密钥后重试一次。
        deleteKeyQuietly();
        return encryptCookieOnce(plain, true);
    }

    private static String encryptCookieOnce(String plain, boolean forceCreate) {
        try {
            SecretKey key = forceCreate ? createKey() : getOrCreateKey();
            if (key == null) return null;
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            if (iv == null || iv.length != GCM_IV_BYTES) return null;
            byte[] cipherText = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[1 + iv.length + cipherText.length];
            payload[0] = PAYLOAD_VERSION;
            System.arraycopy(iv, 0, payload, 1, iv.length);
            System.arraycopy(cipherText, 0, payload, 1 + iv.length, cipherText.length);
            return Base64.encodeToString(payload, Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }

    private static void deleteKeyQuietly() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) {
                ks.deleteEntry(KEY_ALIAS);
            }
        } catch (Exception ignored) {
            // 忽略
        }
    }

    private static String decryptCookie(String encoded) {
        try {
            byte[] payload = Base64.decode(encoded, Base64.DEFAULT);
            if (payload.length < 1 + GCM_IV_BYTES + 16) return null;
            if (payload[0] != PAYLOAD_VERSION) return null;
            SecretKey key = getExistingKey();
            if (key == null) return null;
            byte[] iv = Arrays.copyOfRange(payload, 1, 1 + GCM_IV_BYTES);
            byte[] cipherText = Arrays.copyOfRange(payload, 1 + GCM_IV_BYTES, payload.length);
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(cipherText);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private static SecretKey getExistingKey() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE);
            ks.load(null);
            Key key = ks.getKey(KEY_ALIAS, null);
            return key instanceof SecretKey ? (SecretKey) key : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static SecretKey getOrCreateKey() {
        try {
            SecretKey existing = getExistingKey();
            if (existing != null) return existing;
            return createKey();
        } catch (Exception e) {
            return null;
        }
    }

    private static SecretKey createKey() {
        try {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(false)
                    .build();
            generator.init(spec);
            return generator.generateKey();
        } catch (Exception e) {
            return null;
        }
    }
}
