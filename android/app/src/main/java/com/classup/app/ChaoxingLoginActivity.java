package com.classup.app;

import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * 学习通内置登录页：在系统 WebView 中打开官方登录页，由用户手动完成
 * 账号密码 / 验证码 / 扫码 / 学校 SSO 登录。
 *
 * <p><b>设计要点：</b>
 * <ul>
 *   <li>不创建任何账号/密码输入框，不注入 JS 填表，不读取 WebView 里的表单内容；
 *       插件只关心登录成功后 CookieManager 中是否出现 {@code _uid}/{@code _d}。</li>
 *   <li>自动检测：前台每 1.2 秒检查一次 CookieManager，检测到登录态后延迟约 0.45 秒
 *       保存并返回；用户也可随时点“完成登录”按钮立即检测。</li>
 *   <li>登录态确认后调用 {@link ChaoxingSession#saveFromWebView} 加密保存（Keystore
 *       AES-GCM），并返回 {@code RESULT_OK}；用户取消返回 {@code RESULT_CANCELED}。</li>
 *   <li>只允许 http/https 页面在 WebView 内导航；自定义 scheme（intent://、xxt:// 等）
 *       一律拦截，避免跳转到外部 App。SSL 错误默认取消，不忽略证书。</li>
 *   <li>不记录 URL / Cookie / 任何输入内容到日志。</li>
 * </ul>
 *
 * <p><b>未验证风险：</b>学习通登录页可能要求调用系统相机扫码（网页 getUserMedia），
 * 或通过第三方 App 完成 SSO。本 Activity 未申请 CAMERA 权限，也未处理外部 App 回调；
 * 若线上登录必须走这些路径，需要 lead 决定是否补充权限/Intent 处理（当前按“账号密码/
 * 验证码/网页内 SSO”可用设计）。</p>
 */
public class ChaoxingLoginActivity extends AppCompatActivity {

    /** 插件调用时传入的来源标识（仅用于埋点/文案，不参与认证）。 */
    public static final String EXTRA_FROM = "from";

    private static final long POLL_INTERVAL_MS = 1200L;
    private static final long AUTO_FINISH_DELAY_MS = 450L;

    private WebView webView;
    private TextView statusView;
    private Button finishButton;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean completing = false;

    private final Runnable poller = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (completing) return;
            if (ChaoxingSession.isLoggedIn(ChaoxingLoginActivity.this)) {
                startCompletion();
                return;
            }
            handler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 目标 SDK 37 强制 edge-to-edge；显式关闭 decor fit 并自行处理系统栏/输入法 inset。
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_chaoxing_login);

        View root = findViewById(R.id.chaoxing_login_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout()
                            | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(root);

        webView = findViewById(R.id.web_login);
        statusView = findViewById(R.id.tv_login_status);
        finishButton = findViewById(R.id.btn_finish_login);
        View closeButton = findViewById(R.id.btn_login_close);

        configureWebView();

        closeButton.setOnClickListener(v -> closeWithCurrentState());
        finishButton.setOnClickListener(v -> {
            if (ChaoxingSession.isLoggedIn(this)) {
                startCompletion();
            } else {
                statusView.setText("尚未检测到登录成功，请先在上方页面完成登录（账号密码 / 验证码 / 扫码 / SSO）。");
                schedulePoll();
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    closeWithCurrentState();
                }
            }
        });

        webView.loadUrl(ChaoxingSession.LOGIN_URL);
    }

    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        // 登录页不需要文件/内容访问；关闭可减少攻击面。
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setSupportMultipleWindows(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        try {
            settings.setSafeBrowsingEnabled(true);
        } catch (Exception ignored) {
            // 个别 ROM 不支持，忽略
        }

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return true;
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                // 只允许 http/https 在 WebView 内打开；SSO 可能跳到学校域名，所以不限制主机。
                return !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (!completing) {
                    statusView.setText("登录页加载中…");
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (completing || isFinishing()) return;
                if (ChaoxingSession.isLoggedIn(ChaoxingLoginActivity.this)) {
                    startCompletion();
                    return;
                }
                statusView.setText("请在上方页面完成登录；检测到登录状态后会自动完成，也可以点击下方按钮。");
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame() && !completing) {
                    statusView.setText("登录页加载失败，请检查网络后重试（可点击“完成登录”重新检测）。");
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                // 不忽略证书错误，避免中间人攻击；让用户重试/切换网络。
                handler.cancel();
                if (!completing) {
                    statusView.setText("安全连接校验失败，已取消加载。请检查网络环境后重试。");
                }
            }
        });
    }

    private void schedulePoll() {
        handler.removeCallbacks(poller);
        handler.postDelayed(poller, POLL_INTERVAL_MS);
    }

    /** 检测到登录态后进入保存流程；短暂延迟让用户看到提示。 */
    private void startCompletion() {
        if (completing || isFinishing()) return;
        completing = true;
        handler.removeCallbacks(poller);
        statusView.setText("已检测到登录状态，正在保存会话…");
        finishButton.setEnabled(false);
        handler.postDelayed(this::finishWithSuccess, AUTO_FINISH_DELAY_MS);
    }

    private void finishWithSuccess() {
        if (isFinishing() || isDestroyed()) return;
        boolean ok = ChaoxingSession.saveFromWebView(this);
        if (!ok) {
            completing = false;
            finishButton.setEnabled(true);
            statusView.setText("尚未检测到有效登录态，请先在上方完成登录后重试。");
            schedulePoll();
            return;
        }
        Intent data = new Intent();
        data.putExtra("loggedIn", true);
        data.putExtra("cancelled", false);
        setResult(RESULT_OK, data);
        finish();
    }

    /** 关闭/取消：如果其实已登录成功，按成功处理，避免用户误点导致重复登录。 */
    private void closeWithCurrentState() {
        if (isFinishing()) return;
        handler.removeCallbacksAndMessages(null);
        boolean ok = ChaoxingSession.isLoggedIn(this) && ChaoxingSession.saveFromWebView(this);
        Intent data = new Intent();
        data.putExtra("loggedIn", ok);
        data.putExtra("cancelled", !ok);
        setResult(ok ? RESULT_OK : RESULT_CANCELED, data);
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        if (!completing) schedulePoll();
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        handler.removeCallbacks(poller);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try {
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {
            // 忽略
        }
        if (webView != null) {
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            if (webView.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) webView.getParent()).removeView(webView);
            }
            webView.removeAllViews();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
