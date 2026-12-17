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
 * 账号密码只在内存中使用，不落盘、不写日志。
 */
@CapacitorPlugin(name = "JwxtImport")
public class JwxtImportPlugin extends Plugin {

    private static final String JW_BASE = "https://zfjw.xupt.edu.cn";
    private static final String AUTH_ORIGIN = "https://auth.xupt.edu.cn";
    private static final String AUTH_BASE = AUTH_ORIGIN + "/esc-sso";
    private static final int TIMEOUT_MS = 20000;

    @PluginMethod
    public void importTimetable(PluginCall call) {
        final String username = call.getString("username");
        final String password = call.getString("password");
        if (username == null || username.trim().isEmpty() || password == null || password.isEmpty()) {
            call.reject("请填写学号和密码");
            return;
        }

        new Thread(() -> {
            try {
                String kb = fetchTimetable(username.trim(), password);
                JSObject ret = new JSObject();
                ret.put("data", kb);
                call.resolve(ret);
            } catch (Exception e) {
                String message = e.getMessage();
                if (e instanceof java.net.UnknownHostException
                        || e instanceof java.net.SocketTimeoutException
                        || e instanceof java.net.ConnectException
                        || e instanceof javax.net.ssl.SSLException) {
                    message = "网络连接失败，请检查网络后重试";
                } else if (e instanceof JSONException) {
                    message = "教务系统返回数据异常，请稍后重试";
                }
                call.reject(message == null || message.isEmpty() ? "导入失败，请稍后重试" : message);
            }
        }).start();
    }

    private String fetchTimetable(String username, String password) throws Exception {
        CookieJar jar = new CookieJar();

        // 1. 打开教务系统 SSO 入口，跟随跳转到统一身份认证登录页
        HttpResult landing = follow(JW_BASE + "/sso/xiyoulogin", jar);
        if (!landing.url.startsWith(AUTH_ORIGIN + "/esc-sso/login")) {
            throw new IOException("统一身份认证页面异常，请稍后重试");
        }
        String loginPageUrl = landing.url;

        // 2. 获取登录加密公钥
        Map<String, String> policyHeaders = new HashMap<>();
        policyHeaders.put("Accept", "application/json");
        policyHeaders.put("Referer", loginPageUrl);
        HttpResult policyRes = request(AUTH_BASE + "/api/v3/auth/policy", "GET", policyHeaders, null, jar);
        if (policyRes.status != 200) {
            throw new IOException("获取登录配置失败");
        }
        JSONObject policy = new JSONObject(policyRes.body);
        JSONObject param = policy.getJSONObject("data").getJSONObject("param");
        String publicKey = param.getString("publicKey");
        String publicKeyId = param.getString("publicKeyId");

        // 3. 用公钥加密密码后提交登录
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
            throw new IOException("登录请求失败");
        }
        JSONObject loginJson = new JSONObject(loginRes.body);
        if (!"0".equals(loginJson.optString("code"))) {
            String serverMsg = loginJson.optString("msg");
            throw new IOException(serverMsg.isEmpty() ? "登录失败，请检查学号和密码" : serverMsg);
        }
        JSONObject loginData = loginJson.optJSONObject("data");
        String redirect = loginData == null ? "" : loginData.optString("redirect");
        if (redirect.isEmpty()) {
            throw new IOException("登录未成功，请稍后重试");
        }

        // 4. 跟随 SSO 回调进入教务系统
        HttpResult afterLogin = follow(new URL(new URL(AUTH_ORIGIN), redirect).toString(), jar);
        if (!afterLogin.url.contains("/jwglxt/") || afterLogin.url.contains("login_slogin")) {
            throw new IOException("登录未成功，请稍后重试");
        }

        // 5. 读取个人课表查询页面中的当前学年、学期默认值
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

        // 6. 查询个人课表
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
        byte[] keyBytes = Base64.decode(publicKeyBase64, Base64.DEFAULT);
        PublicKey publicKey = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(keyBytes));
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, publicKey);
        return Base64.encodeToString(cipher.doFinal(password.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private static String selectedOption(String html, String id) {
        Pattern selectPattern = Pattern.compile(
                "<select[^>]*id=\"" + Pattern.quote(id) + "\"[^>]*>([\\s\\S]*?)</select>",
                Pattern.CASE_INSENSITIVE);
        Matcher selectMatcher = selectPattern.matcher(html);
        if (!selectMatcher.find()) return null;
        Matcher optionMatcher = Pattern.compile(
                "<option[^>]*value=\"([^\"]+)\"[^>]*selected",
                Pattern.CASE_INSENSITIVE).matcher(selectMatcher.group(1));
        return optionMatcher.find() ? optionMatcher.group(1) : null;
    }

    private HttpResult follow(String url, CookieJar jar) throws IOException {
        String current = url;
        for (int i = 0; i < 15; i += 1) {
            HttpResult result = request(current, "GET", null, null, jar);
            if (result.status >= 300 && result.status < 400 && result.location != null) {
                current = new URL(new URL(current), result.location).toString();
                continue;
            }
            result.url = current;
            return result;
        }
        throw new IOException("登录跳转次数过多");
    }

    private HttpResult request(
            String url,
            String method,
            Map<String, String> headers,
            String body,
            CookieJar jar) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setRequestMethod(method);
        conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0 Mobile Safari/537.36 ClassUp/0.1");

        String host = new URL(url).getHost();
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
        conn.disconnect();
        HttpResult result = new HttpResult();
        result.status = status;
        result.location = location;
        result.body = responseBody;
        result.url = url;
        return result;
    }

    private static String readStream(InputStream stream) throws IOException {
        if (stream == null) return "";
        try (InputStream input = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static final class HttpResult {
        int status;
        String location;
        String body;
        String url;
    }

    private static final class CookieJar {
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
