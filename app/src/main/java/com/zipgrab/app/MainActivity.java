package com.zipgrab.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final int REQ_PERMISSIONS = 2001;
    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+");

    private FrameLayout rootLayout;
    private LinearLayout loadingLayout;
    private TextView loadingText;
    private WebView webView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<String> pendingSharedUrls = new ArrayList<>();
    private boolean pageLoaded = false;
    private boolean serverLoaded = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.parseColor("#17233F"));
        rootLayout.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets sys = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime()
                );
                v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            } else {
                v.setPadding(
                        insets.getSystemWindowInsetLeft(),
                        insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(),
                        insets.getSystemWindowInsetBottom()
                );
            }
            return insets;
        });

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#17233F"));
        webView.setVisibility(View.INVISIBLE);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);

        webView.addJavascriptInterface(new WebAppBridge(), "AndroidZipGrab");

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                if (isFinishing() || isDestroyed()) {
                    result.cancel();
                    return true;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(R.string.app_name)
                        .setMessage(message)
                        .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                if (isFinishing() || isDestroyed()) {
                    result.cancel();
                    return true;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(R.string.app_name)
                        .setMessage(message)
                        .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm())
                        .setNegativeButton(android.R.string.cancel, (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message,
                                      String defaultValue, JsPromptResult result) {
                if (isFinishing() || isDestroyed()) {
                    result.cancel();
                    return true;
                }
                EditText input = new EditText(MainActivity.this);
                input.setText(defaultValue);
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(R.string.app_name)
                        .setMessage(message)
                        .setView(input)
                        .setPositiveButton(android.R.string.ok,
                                (d, w) -> result.confirm(input.getText().toString()))
                        .setNegativeButton(android.R.string.cancel, (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String host = uri.getHost();
                if ("127.0.0.1".equals(host) || "localhost".equals(host)) {
                    return false;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                loadingLayout.setVisibility(View.GONE);
                webView.setVisibility(View.VISIBLE);
                flushSharedUrls();
            }
        });

        loadingLayout = new LinearLayout(this);
        loadingLayout.setOrientation(LinearLayout.VERTICAL);
        loadingLayout.setGravity(Gravity.CENTER);
        loadingLayout.setBackgroundColor(Color.parseColor("#17233F"));

        ProgressBar spinner = new ProgressBar(this);
        spinner.setIndeterminate(true);
        loadingLayout.addView(spinner);

        loadingText = new TextView(this);
        loadingText.setText(R.string.loading_message);
        loadingText.setTextColor(Color.parseColor("#F2F5FF"));
        loadingText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        loadingText.setPadding(32, 32, 32, 0);
        loadingText.setGravity(Gravity.CENTER);
        loadingLayout.addView(loadingText);

        rootLayout.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));
        rootLayout.addView(loadingLayout, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        setContentView(rootLayout);

        handleShareIntent(getIntent());
        requestRuntimePermissionsIfNeeded();
        ServerManager.startAsync(this);
        waitForServerAndLoad();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
        flushSharedUrls();
    }

    private void handleShareIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return;
        }
        String shared = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (shared == null || shared.isEmpty()) {
            return;
        }
        Matcher m = URL_PATTERN.matcher(shared);
        boolean found = false;
        while (m.find()) {
            pendingSharedUrls.add(m.group());
            found = true;
        }
        if (!found && (shared.startsWith("http://") || shared.startsWith("https://"))) {
            pendingSharedUrls.add(shared.trim());
        }
    }

    private void flushSharedUrls() {
        if (!pageLoaded || pendingSharedUrls.isEmpty()) {
            return;
        }
        StringBuilder joined = new StringBuilder();
        for (String u : pendingSharedUrls) {
            if (joined.length() > 0) {
                joined.append("\n");
            }
            joined.append(u);
        }
        pendingSharedUrls.clear();
        String jsArg = JSONObject.quote(joined.toString());
        String script = "if (window.u) { u.value = u.value ? (u.value.trimEnd() + '\\n' + " + jsArg + ") : " + jsArg + "; }";
        webView.evaluateJavascript(script, null);
    }

    private void requestRuntimePermissionsIfNeeded() {
        List<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            }
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
        }
    }

    private void waitForServerAndLoad() {
        if (serverLoaded) {
            return;
        }
        new Thread(() -> {
            long deadline = System.currentTimeMillis() + 30000L;
            while (System.currentTimeMillis() < deadline) {
                String err = ServerManager.getStartupError();
                if (err != null) {
                    mainHandler.post(() -> loadingText.setText("Startup error:\n" + err));
                    return;
                }
                int port = ServerManager.getPort();
                if (port > 0 && isServerResponding(port)) {
                    final String targetUrl = "http://127.0.0.1:" + port + "/";
                    mainHandler.post(() -> {
                        if (!isFinishing() && !isDestroyed() && !serverLoaded) {
                            serverLoaded = true;
                            webView.loadUrl(targetUrl);
                        }
                    });
                    return;
                }
                try {
                    Thread.sleep(60);
                } catch (InterruptedException ignored) {
                    return;
                }
            }
            mainHandler.post(() -> loadingText.setText("Timed out starting local server."));
        }, "ZipGrab-WaitReady").start();
    }

    private boolean isServerResponding(int port) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://127.0.0.1:" + port + "/status");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(300);
            conn.setReadTimeout(300);
            conn.setRequestMethod("GET");
            return conn.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }

    private class WebAppBridge {
        @JavascriptInterface
        public void shareLastZip() {
            AndroidBridge bridge = ServerManager.getBridge();
            if (bridge == null) {
                return;
            }
            Uri uri = bridge.getLastSavedUri();
            String path = bridge.getLastSavedPath();
            if (uri == null) {
                mainHandler.post(() -> new AlertDialog.Builder(MainActivity.this)
                        .setTitle(R.string.app_name)
                        .setMessage(path != null ? "Saved to: " + path : "No zip file created yet.")
                        .setPositiveButton(android.R.string.ok, null)
                        .show());
                return;
            }
            mainHandler.post(() -> {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("application/zip");
                share.putExtra(Intent.EXTRA_STREAM, uri);
                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(share, "Share ZipGrab archive"));
            });
        }
    }
}
