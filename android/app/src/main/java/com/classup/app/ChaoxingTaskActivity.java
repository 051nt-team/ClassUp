package com.classup.app;

import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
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
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * 学习通任务“原页面”只读查看页：在内置 WebView 中带着登录 Cookie 打开作业/考试页面。
 *
 * <p><b>只读边界：</b>本 Activity 不注入任何 JS、不自动点击/填写/提交，也不主动进入
 * 考试作答；仅提供网页浏览与前进/后退。用户若在页面内手动点击“作答/提交”，属于用户
 * 自己在学习通官方页面上的操作，本 App 不代为执行、不拦截、也不做任何自动化。</p>
 *
 * <p><b>安全：</b>只加载 http/https 且主机属于学习通域名（chaoxing.com / xuexitong.com）
 * 的页面，其他链接与自定义 scheme（intent://、xxt:// 等）一律拦截；不忽略 SSL 错误；
 * 不启用文件访问；不打印 URL/ Cookie 日志。启动前会把加密保存的会话 Cookie 恢复到
 * CookieManager（仅学习通域名），保证冷启动后仍能直接查看。</p>
 *
 * <p><b>未验证风险：</b>部分作业/考试详情页可能跳转到非 chaoxing.com 的学校域名或使用
 * 外部 App 打开附件/考试客户端；这些路径会被本页拦截，需用户到学习通官方 App 查看。
 * 这是为了“只读 + 不泄露 Cookie”的有意取舍。</p>
 */
public class ChaoxingTaskActivity extends AppCompatActivity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_TITLE = "title";

    private WebView webView;
    private ProgressBar progressBar;
    private TextView titleView;
    private String initialTitle = "学习通";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String url = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_URL);
        if (!ChaoxingSession.isChaoxingUrl(url)) {
            Toast.makeText(this, "只能打开学习通页面", Toast.LENGTH_SHORT).show();
            setResult(RESULT_CANCELED);
            finish();
            return;
        }
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title != null && !title.trim().isEmpty()) {
            initialTitle = title.trim();
            if (initialTitle.length() > 28) initialTitle = initialTitle.substring(0, 28) + "…";
        }

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_chaoxing_task);

        View root = findViewById(R.id.chaoxing_task_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout()
                            | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(root);

        titleView = findViewById(R.id.tv_task_title);
        titleView.setText(initialTitle);
        progressBar = findViewById(R.id.progress_task);
        webView = findViewById(R.id.web_task);
        View toolbarClose = findViewById(R.id.btn_task_close);
        Button bottomClose = findViewById(R.id.btn_task_close_bottom);
        Button backButton = findViewById(R.id.btn_web_back);

        configureWebView();

        toolbarClose.setOnClickListener(v -> finish());
        bottomClose.setOnClickListener(v -> finish());
        backButton.setOnClickListener(v -> {
            if (webView != null && webView.canGoBack()) {
                webView.goBack();
            } else {
                Toast.makeText(this, "已经是第一页", Toast.LENGTH_SHORT).show();
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    finish();
                }
            }
        });

        String safeUrl = url.regionMatches(true, 0, "http://", 0, 7)
                ? "https://" + url.substring(7)
                : url;
        // 冷启动后 CookieManager 可能为空：把加密保存的会话恢复进去（仅学习通域名）。
        ChaoxingSession.ensureCookiesInWebView(this, safeUrl);
        webView.loadUrl(safeUrl);
    }

    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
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

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (progressBar == null) return;
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                }
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (titleView == null || title == null) return;
                String t = title.trim();
                if (t.isEmpty() || t.startsWith("http")) return;
                if (t.length() > 28) t = t.substring(0, 28) + "…";
                titleView.setText(t);
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return true;
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                    return true;
                }
                // 只读查看仅限学习通域名，避免把会话带到第三方页面或跳出只读边界。
                if (!ChaoxingSession.isChaoxingUrl(uri.toString())) {
                    if (request.isForMainFrame()) {
                        Toast.makeText(ChaoxingTaskActivity.this, "只读查看仅支持学习通页面，其他链接已拦截", Toast.LENGTH_SHORT).show();
                    }
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (progressBar != null) progressBar.setVisibility(View.VISIBLE);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (progressBar != null) progressBar.setVisibility(View.GONE);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    if (progressBar != null) progressBar.setVisibility(View.GONE);
                    Toast.makeText(ChaoxingTaskActivity.this, "页面加载失败，请检查网络后重试", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.cancel();
                Toast.makeText(ChaoxingTaskActivity.this, "安全连接校验失败，已取消加载", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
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
