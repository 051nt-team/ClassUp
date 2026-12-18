package com.classup.app;

import android.util.Base64;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;

/**
 * 通过学校统一身份认证登录教务系统，读取本学期个人课表。
 *
 * <p><b>为什么用 HttpURLConnection + 手写 CookieJar/HTML 提取，而不是 OkHttp/Jsoup/WebView：</b>
 * 这里只需要完成一次固定流程的 HTTP 请求（GET 登录页 → 取 RSA 公钥 → POST 登录 → 跟随回调 →
 * GET 课表页 → POST 课表数据），引入 OkHttp、Jsoup 或 WebView 会显著增加 APK 体积、依赖数量和
 * 隐私面。手写方案约 300 行，便于审计；代价是 HTML 解析较脆弱（只匹配固定的 id/selected
 * option），学校系统改版时需要更新正则，且 cookie 仅按 host 存取（对当前两个固定域名够用，
 * 不具备通用浏览器的 Domain/Path 语义）。这是针对“单校、固定接口”场景的务实取舍，不是通用
 * HTTP 客户端的最优实现。</p>
 *
 * <p><b>线程与凭证：</b>网络请求放在独立后台线程，避免阻塞 Capacitor 桥接线程/UI。账号密码
 * 只作为本次调用的参数存在于内存，不写入文件、不发送到学校以外的地址；前端与原生桥的日志
 * 已在 {@code capacitor.config.ts} 中关闭（{@code loggingBehavior: 'none'}），避免参数进入
 * logcat。线程在请求结束后自然结束，不做全局复用；教务导入是低频一次性操作，新建线程比维护
 * 线程池更简单。若未来支持取消/超时中断，可改用 Bridge 的 Executor 并保存 Future。</p>
 *
 * <p><b>安全与限制：</b>使用系统默认 TLS 校验，未做证书固定（certificate pinning）；这能避免
 * 额外信任库维护，但无法防御被用户设备信任的中间人证书。学校系统使用 HTTPS，且登录密码在
 * 应用层用 RSA 公钥加密后再提交。登录失败会尽量转成用户可理解的中文错误，不返回堆栈细节。
 * 不同学校的认证流程/页面结构不同，换学校需要改本插件或新增适配器。</p>
 */
@CapacitorPlugin(name = "JwxtImport")
public class JwxtImportPlugin extends Plugin {

    private static final String JW_BASE = "https://zfjw.xupt.edu.cn";
    private static final String AUTH_ORIGIN = "https://auth.xupt.edu.cn";
    private static final String AUTH_BASE = AUTH_ORIGIN + "/esc-sso";
    private static final int TIMEOUT_MS = 20000;
    private static final int MAX_BODY_BYTES = 5 * 1024 * 1024;
    private final java.util.concurrent.atomic.AtomicBoolean importing =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private static final class ImportException extends IOException {
        private static final long serialVersionUID = 1L;
        ImportException(String message) {
            super(message);
        }
    }

    @PluginMethod
    public void importTimetable(PluginCall call) {
        final String username = call.getString("username");
        final String password = call.getString("password");
        if (username == null || username.trim().isEmpty() || password == null || password.isEmpty()) {
            call.reject("请填写学号和密码");
            return;
        }
        if (!importing.compareAndSet(false, true)) {
            call.reject("正在导入课表，请稍候");
            return;
        }

        // 网络 I/O 不应占用 Capacitor 桥接线程；新建线程只为这一次导入服务。
        // 密码/学号通过闭包传入后台线程，仅在本次调用内存中存在；请求结束线程即退出。
        new Thread(() -> {
            try {
                String kb = fetchTimetable(username.trim(), password);
                JSObject ret = new JSObject();
                ret.put("data", kb);
                call.resolve(ret);
            } catch (Exception e) {
                String message;
                if (e instanceof ImportException) {
                    message = e.getMessage();
                } else if (e instanceof java.net.UnknownHostException
                        || e instanceof java.net.SocketTimeoutException
                        || e instanceof java.net.ConnectException
                        || e instanceof javax.net.ssl.SSLException) {
                    message = "网络连接失败，请检查网络后重试";
                } else if (e instanceof JSONException) {
                    message = "教务系统返回数据异常，请稍后重试";
                } else {
                    message = "导入失败，请稍后重试";
                }
                call.reject(message == null || message.isEmpty() ? "导入失败，请稍后重试" : message);
            } finally {
                importing.set(false);
            }
        }, "classup-jwxt-import").start();
    }

    private String fetchTimetable(String username, String password) throws Exception {
        // 仅保存在本次请求内存中的 cookie；不落盘。登录页、SSO、教务系统两个域名各自保存 cookie。
        CookieJar jar = new CookieJar();

        // 1. 打开教务系统 SSO 入口，跟随跳转到统一身份认证登录页
        // 手动跟随重定向而不是让 HttpURLConnection 自动跟随，是为了在每一跳都收集 Set-Cookie，
        // 并记录最终登录页 URL 作为后续请求的 Referer。
        HttpResult landing = follow(JW_BASE + "/sso/xiyoulogin", jar);
        if (!landing.url.startsWith(AUTH_ORIGIN + "/esc-sso/login")) {
            throw new ImportException("统一身份认证页面异常，请稍后重试");
        }
        String loginPageUrl = landing.url;

        // 2. 获取登录加密公钥：SSO 接口返回 publicKey/publicKeyId，供下一步加密密码。
        Map<String, String> policyHeaders = new HashMap<>();
        policyHeaders.put("Accept", "application/json");
        policyHeaders.put("Referer", loginPageUrl);
        HttpResult policyRes = request(AUTH_BASE + "/api/v3/auth/policy", "GET", policyHeaders, null, jar);
        if (policyRes.status != 200) {
            throw new ImportException("获取登录配置失败");
        }
        JSONObject policy = new JSONObject(policyRes.body);
        JSONObject param = policy.getJSONObject("data").getJSONObject("param");
        String publicKey = param.getString("publicKey");
        String publicKeyId = param.getString("publicKeyId");

        // 3. 用公钥加密密码后提交登录。
        // RSA/ECB/PKCS1Padding 与学校认证页当前前端行为保持一致；公钥格式为 X.509 DER Base64。
        String encrypted = encryptPassword(password, publicKey);
        JSONObject dataField = new JSONObject();
        dataField.put("username", username);
        dataField.put("password", encrypted);
        dataField.put("publicKeyId", publicKeyId);
        JSONObject payload = new JSONObject();
        payload.put("authType", "webLocalAuth");
        payload.put("dataField", dataField);

        Map<String, String> loginHeaders = new HashMap<>();
        loginHeaders.put("Accept", "application/json, text/plain, */*");
        loginHeaders.put("Content-Type", "application/json;charset=UTF-8");
        loginHeaders.put("Origin", AUTH_ORIGIN);
        loginHeaders.put("Referer", loginPageUrl);
        HttpResult loginRes = request(AUTH_BASE + "/api/v3/auth/doLogin", "POST", loginHeaders, payload.toString(), jar);
        if (loginRes.status != 200) {
            throw new ImportException("登录请求失败");
        }
        JSONObject loginJson = new JSONObject(loginRes.body);
        if (!"0".equals(optStringSafe(loginJson, "code"))) {
            String serverMsg = optStringSafe(loginJson, "msg");
            throw new ImportException(serverMsg.isEmpty() ? "登录失败，请检查学号和密码" : serverMsg);
        }
        JSONObject loginData = loginJson.optJSONObject("data");
        String redirect = optStringSafe(loginData, "redirect");
        if (redirect.isEmpty()) {
            throw new ImportException("登录未成功，请稍后重试");
        }

        // 4. 跟随 SSO 回调进入教务系统；最终落在教务域名的 /jwglxt/ 且不是登录跳转页才视为成功。
        HttpResult afterLogin = follow(new URL(new URL(AUTH_ORIGIN), redirect).toString(), jar);
        if (!afterLogin.url.startsWith(JW_BASE + "/jwglxt/") || afterLogin.url.contains("login_slogin")) {
            throw new ImportException("登录未成功，请稍后重试");
        }

        // 5. 读取个人课表查询页面中的当前学年、学期默认值。
        // 如果页面结构变化导致解析不到 xnm/xqm，则按当前月份做保守兜底（8 月后为当年第 3 学期，
        // 1 月为上年第 3 学期，其余为上年第 12 学期）；这只是提高可用性，不保证与学校完全一致。
        String indexUrl = JW_BASE + "/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151";
        Map<String, String> pageHeaders = new HashMap<>();
        pageHeaders.put("Referer", afterLogin.url);
        HttpResult pageRes = request(indexUrl, "GET", pageHeaders, null, jar);
        String xnm = null;
        String xqm = null;
        if (pageRes.status == 200) {
            xnm = selectedOption(pageRes.body, "xnm");
            xqm = selectedOption(pageRes.body, "xqm");
        }
        if (xnm == null || xqm == null) {
            Calendar now = Calendar.getInstance();
            int year = now.get(Calendar.YEAR);
            int month = now.get(Calendar.MONTH) + 1;
            if (month >= 8) {
                xnm = String.valueOf(year);
                xqm = "3";
            } else if (month == 1) {
                xnm = String.valueOf(year - 1);
                xqm = "3";
            } else {
                xnm = String.valueOf(year - 1);
                xqm = "12";
            }
        }

        // 6. 查询个人课表：需要 X-Requested-With + form-urlencoded，否则教务系统可能返回登录页/
        // 非 JSON；请求体里的空字段保持与原页面一致。返回值原样交给前端 timetable.ts 映射。
        String kbUrl = JW_BASE + "/jwglxt/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151";
        Map<String, String> kbHeaders = new HashMap<>();
        kbHeaders.put("Accept", "application/json, text/javascript, */*; q=0.01");
        kbHeaders.put("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        kbHeaders.put("X-Requested-With", "XMLHttpRequest");
        kbHeaders.put("Origin", JW_BASE);
        kbHeaders.put("Referer", indexUrl);
        String kbBody = "xnm=" + URLEncoder.encode(xnm, "UTF-8")
                + "&xqm=" + URLEncoder.encode(xqm, "UTF-8")
                + "&kzlx=ck&xsdm=&kclbdm=&kclxdm=";
        HttpResult kbRes = request(kbUrl, "POST", kbHeaders, kbBody, jar);
        String kbText = kbRes.body == null ? "" : kbRes.body.trim();
        if (kbRes.status != 200 || kbText.isEmpty() || "null".equals(kbText) || !kbText.startsWith("{")) {
            throw new IOException("未获取到课表数据，请稍后重试");
        }
        return kbText;
    }

    private static String encryptPassword(String password, String publicKeyBase64) throws Exception {
        // 公钥由学校接口在运行时提供；这里不硬编码、不缓存，避免学校轮换密钥后失效。
        // 使用 UTF-8 编码密码，输出 Base64（NO_WRAP）与网页端提交格式一致。
        byte[] keyBytes = Base64.decode(publicKeyBase64, Base64.DEFAULT);
        PublicKey publicKey = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(keyBytes));
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, publicKey);
        return Base64.encodeToString(cipher.doFinal(password.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private static String optStringSafe(JSONObject obj, String key) {
        if (obj == null || obj.isNull(key)) {
            return "";
        }
        String value = obj.optString(key, "");
        return value == null ? "" : value.trim();
    }

    private static String validateAllowedUrl(String rawUrl) throws IOException {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            throw new ImportException("教务跳转地址异常");
        }
        String trimmed = rawUrl.trim();
        URL parsed = new URL(trimmed);
        String scheme = parsed.getProtocol() == null ? "" : parsed.getProtocol().toLowerCase(java.util.Locale.ROOT);
        String host = parsed.getHost() == null ? "" : parsed.getHost().toLowerCase(java.util.Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            throw new ImportException("教务跳转协议异常");
        }
        if (!"auth.xupt.edu.cn".equals(host) && !"zfjw.xupt.edu.cn".equals(host)) {
            throw new ImportException("已拦截非学校教务/认证站点跳转");
        }
        if ("http".equals(scheme)) {
            return "https://" + trimmed.substring("http://".length());
        }
        return trimmed;
    }

    private static String selectedOption(String html, String id) {
        Pattern selectPattern = Pattern.compile(
                "<select[^>]*id\\s*=\\s*[\"']" + Pattern.quote(id) + "[\"'][^>]*>([\\s\\S]*?)</select>",
                Pattern.CASE_INSENSITIVE);
        Matcher selectMatcher = selectPattern.matcher(html);
        if (!selectMatcher.find()) return null;
        String inner = selectMatcher.group(1);
        Matcher optionTag = Pattern.compile("<option\\b([^>]*)>", Pattern.CASE_INSENSITIVE).matcher(inner);
        while (optionTag.find()) {
            String attrs = optionTag.group(1);
            if (!Pattern.compile("\\bselected\\b", Pattern.CASE_INSENSITIVE).matcher(attrs).find()) {
                continue;
            }
            Matcher valueMatcher = Pattern.compile(
                    "\\bvalue\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))",
                    Pattern.CASE_INSENSITIVE).matcher(attrs);
            if (valueMatcher.find()) {
                String v = valueMatcher.group(1) != null
                        ? valueMatcher.group(1)
                        : (valueMatcher.group(2) != null ? valueMatcher.group(2) : valueMatcher.group(3));
                if (v != null && !v.isEmpty()) return v;
            }
        }
        return null;
    }

    private HttpResult follow(String url, CookieJar jar) throws IOException {
        String current = validateAllowedUrl(url);
        for (int i = 0; i < 15; i += 1) {
            HttpResult result = request(current, "GET", null, null, jar);
            if (result.status >= 300 && result.status < 400
                    && result.location != null && !result.location.trim().isEmpty()) {
                current = validateAllowedUrl(new URL(new URL(current), result.location.trim()).toString());
                continue;
            }
            result.url = current;
            return result;
        }
        throw new ImportException("登录跳转次数过多");
    }

    private HttpResult request(
            String url,
            String method,
            Map<String, String> headers,
            String body,
            CookieJar jar) throws IOException {
        String safeUrl = validateAllowedUrl(url);
        URL parsedUrl = new URL(safeUrl);
        HttpURLConnection conn = (HttpURLConnection) parsedUrl.openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestMethod(method);
            conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0 Mobile Safari/537.36 ClassUp/0.1");

            String host = parsedUrl.getHost().toLowerCase(java.util.Locale.ROOT);
            String cookie = jar.header(host);
            if (!cookie.isEmpty()) {
                conn.setRequestProperty("Cookie", cookie);
            }
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getValue() != null) {
                        conn.setRequestProperty(entry.getKey(), entry.getValue());
                    }
                }
            }
            if (body != null) {
                conn.setDoOutput(true);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(bytes);
                }
            }

            int status = conn.getResponseCode();
            jar.store(host, conn);
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String responseBody = readStream(stream);
            String location = conn.getHeaderField("Location");
            HttpResult result = new HttpResult();
            result.status = status;
            result.location = location;
            result.body = responseBody;
            result.url = safeUrl;
            return result;
        } finally {
            conn.disconnect();
        }
    }

    private static String readStream(InputStream stream) throws IOException {
        if (stream == null) return "";
        try (InputStream input = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_BODY_BYTES) {
                    throw new ImportException("教务系统响应内容过大，请稍后重试");
                }
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static final class HttpResult {
        // 轻量响应载体：status/location/body 用于手动跟随重定向和错误判断，
        // url 记录最终 URL（follow 返回时写回），便于校验登录后是否真的进入教务系统。
        int status;
        String location;
        String body;
        String url;
    }

    private static final class CookieJar {
        // 极简 host-only cookie jar，只支持 name=value，忽略 Path/Domain/Expires/Secure。
        // 对当前“登录页 → SSO → 教务系统”两个固定域名、单次请求链够用；不是通用浏览器实现。
        // 不持久化，避免账号会话 cookie 落盘；每次导入重新获取。
        private final Map<String, Map<String, String>> store = new HashMap<>();

        String header(String host) {
            Map<String, String> cookies = store.get(host);
            if (cookies == null || cookies.isEmpty()) return "";
            StringBuilder builder = new StringBuilder();
            for (Map.Entry<String, String> entry : cookies.entrySet()) {
                if (builder.length() > 0) builder.append("; ");
                builder.append(entry.getKey()).append('=').append(entry.getValue());
            }
            return builder.toString();
        }

        void store(String host, HttpURLConnection conn) {
            // Set-Cookie 可能有多行/多条，取分号前第一段 name=value；同名 cookie 覆盖旧值。
            // 这一简化对学校系统的会话 cookie 足够；若未来需要严格遵循 RFC 6265，
            // 应换用 OkHttp 的 CookieJar 或实现 Domain/Path 匹配。
            Map<String, List<String>> fields = conn.getHeaderFields();
            if (fields == null) return;
            for (Map.Entry<String, List<String>> field : fields.entrySet()) {
                if (field.getKey() == null || !"set-cookie".equalsIgnoreCase(field.getKey())) continue;
                Map<String, String> cookies = store.get(host);
                if (cookies == null) {
                    cookies = new HashMap<>();
                    store.put(host, cookies);
                }
                for (String raw : field.getValue()) {
                    if (raw == null) continue;
                    String pair = raw.split(";", 2)[0].trim();
                    int eq = pair.indexOf('=');
                    if (eq > 0) {
                        cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                    }
                }
            }
        }
    }
}
