package app.energybrowser;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.webkit.*;
import android.webkit.CookieManager;
import android.widget.*;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.provider.MediaStore;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;

import java.io.*;
import java.net.*;
import java.util.*;

public class MainActivity extends Activity {
    private static final String HOME = "https://www.energys.ir/";

    private WebView web;
    private EditText address;
    private ProgressBar progress;
    private FrameLayout root;
    private LinearLayout page;
    private View fullView;
    private WebChromeClient.CustomViewCallback fullCallback;
    private final Set<String> videos = Collections.synchronizedSet(new LinkedHashSet<>());

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        root = new FrameLayout(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        address = new EditText(this);
        address.setSingleLine(true);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setTextDirection(View.TEXT_DIRECTION_LTR);
        bar.addView(address, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(button("⌂", v -> web.loadUrl(HOME)));
        bar.addView(button("↻", v -> web.reload()));
        bar.addView(button("⬇", v -> findVideos()));
        bar.addView(button("⚙", v -> proxySettings()));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        web = new WebView(this);

        page.addView(bar);
        page.addView(progress, new LinearLayout.LayoutParams(-1, 8));
        page.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(page);
        setContentView(root);

        setupWeb();
        address.setOnEditorActionListener((v, action, event) -> {
            open(address.getText().toString().trim());
            return true;
        });

        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }

        boolean restored = state != null && web.restoreState(state) != null;
        applyProxy(restored ? null : () -> web.loadUrl(HOME));
    }

    private Button button(String text, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(click);
        int width = (int) (48 * getResources().getDisplayMetrics().density);
        b.setLayoutParams(new LinearLayout.LayoutParams(width, -2));
        return b;
    }

    private void open(String text) {
        if (text.isEmpty()) return;
        if (!text.startsWith("http://") && !text.startsWith("https://")) {
            text = text.contains(".") && !text.contains(" ")
                    ? "https://" + text
                    : "https://duckduckgo.com/?q=" + Uri.encode(text);
        }
        web.loadUrl(text);
        web.requestFocus();
    }

    private void setupWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap icon) {
                videos.clear();
                address.setText(url);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String url = req.getUrl().toString();
                Map<String, String> headers = req.getRequestHeaders();
                boolean ranged = headers.containsKey("Range") || headers.containsKey("range");
                if (url.startsWith("http") && (isVideoFile(url) || ranged)) videos.add(url);
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                // Stay inside the browser; ignore app-specific links.
                return !req.getUrl().toString().startsWith("http");
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int value) {
                progress.setProgress(value);
                progress.setVisibility(value < 100 ? View.VISIBLE : View.INVISIBLE);
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                fullView = view;
                fullCallback = callback;
                page.setVisibility(View.GONE);
                root.addView(view, new ViewGroup.LayoutParams(-1, -1));
            }

            @Override
            public void onHideCustomView() {
                if (fullView == null) return;
                root.removeView(fullView);
                fullView = null;
                page.setVisibility(View.VISIBLE);
                fullCallback.onCustomViewHidden();
            }
        });

        web.setDownloadListener((url, agent, disposition, mime, length) -> {
            if (url.startsWith("http")) download(url, disposition, mime);
            else toast("این نوع فایل قابل دانلود نیست");
        });
    }

    private static boolean isVideoFile(String url) {
        String path = Uri.parse(url).getPath();
        return path != null && path.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|webm|m4v|mov|mkv|3gp)$");
    }

    private void findVideos() {
        String js = "(function(){var a=[];document.querySelectorAll('video,video source')"
                + ".forEach(function(v){var u=v.currentSrc||v.src;if(u)a.push(u)});return a})()";
        web.evaluateJavascript(js, result -> {
            Set<String> found = new LinkedHashSet<>();
            try {
                JSONArray array = new JSONArray(result);
                for (int i = 0; i < array.length(); i++) {
                    String url = array.getString(i);
                    if (url.startsWith("http")) found.add(url);
                }
            } catch (Exception ignored) {
            }
            synchronized (videos) {
                found.addAll(videos);
            }
            found.removeIf(u -> {
                String lower = u.toLowerCase(Locale.ROOT);
                return lower.contains(".m3u8") || lower.contains(".mpd");
            });
            if (found.isEmpty()) {
                toast("ویدیوی قابل دانلودی پیدا نشد. اول ویدیو را پخش کنید.");
                return;
            }
            String[] urls = found.toArray(new String[0]);
            String[] labels = new String[urls.length];
            for (int i = 0; i < urls.length; i++) {
                labels[i] = (i + 1) + ". " + URLUtil.guessFileName(urls[i], null, "video/mp4");
            }
            new AlertDialog.Builder(this)
                    .setTitle("دانلود ویدیو")
                    .setItems(labels, (d, which) -> download(urls[which], null, "video/mp4"))
                    .show();
        });
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("proxy", MODE_PRIVATE);
    }

    private void applyProxy(Runnable then) {
        Runnable done = then != null ? then : () -> { };
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            if (!prefs().getString("host", "").isEmpty()) {
                toast("WebView گوشی قدیمی است؛ Android System WebView را به‌روز کنید");
            }
            done.run();
            return;
        }
        String host = prefs().getString("host", "");
        if (host.isEmpty()) {
            ProxyController.getInstance().clearProxyOverride(getMainExecutor24(), done);
            return;
        }
        String scheme = prefs().getBoolean("socks", false) ? "socks://" : "http://";
        try {
            ProxyConfig config = new ProxyConfig.Builder()
                    .addProxyRule(scheme + host + ":" + prefs().getInt("port", 0))
                    .build();
            ProxyController.getInstance().setProxyOverride(config, getMainExecutor24(), done);
        } catch (IllegalArgumentException e) {
            toast("آدرس پروکسی درست نیست");
        }
    }

    private java.util.concurrent.Executor getMainExecutor24() {
        return this::runOnUiThread;
    }

    private void proxySettings() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText host = new EditText(this);
        host.setHint("آدرس پروکسی یا لینک SOCKS تلگرام");
        host.setSingleLine(true);
        host.setText(prefs().getString("host", ""));
        EditText port = new EditText(this);
        port.setHint("پورت");
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        int saved = prefs().getInt("port", 0);
        if (saved > 0) port.setText(String.valueOf(saved));
        CheckBox socks = new CheckBox(this);
        socks.setText("SOCKS (خاموش = HTTP)");
        socks.setChecked(prefs().getBoolean("socks", false));
        form.addView(host);
        form.addView(port);
        form.addView(socks);

        new AlertDialog.Builder(this)
                .setTitle("تنظیم پروکسی")
                .setView(form)
                .setPositiveButton("ذخیره", (d, w) -> {
                    String h = host.getText().toString().trim();
                    String portText = port.getText().toString().trim();
                    boolean useSocks = socks.isChecked();
                    // Accept pasted Telegram links: tg://socks?... or https://t.me/socks?...
                    if (h.contains("://") || h.startsWith("t.me/")) {
                        Uri link = Uri.parse(h.startsWith("t.me/") ? "https://" + h : h);
                        boolean isSocks = "socks".equals(link.getHost()) || "/socks".equals(link.getPath());
                        if (!isSocks || !link.isHierarchical()) {
                            toast("فقط لینک SOCKS کار می‌کند؛ MTProto مخصوص خود تلگرام است");
                            return;
                        }
                        if (link.getQueryParameter("user") != null || link.getQueryParameter("pass") != null) {
                            toast("پروکسی دارای رمز پشتیبانی نمی‌شود");
                            return;
                        }
                        h = String.valueOf(link.getQueryParameter("server")).trim();
                        portText = String.valueOf(link.getQueryParameter("port")).trim();
                        useSocks = true;
                    }
                    int number = 0;
                    try {
                        number = Integer.parseInt(portText);
                    } catch (NumberFormatException ignored) {
                    }
                    if (h.isEmpty() || h.equals("null") || h.matches(".*[\\s/].*") || number < 1 || number > 65535) {
                        toast("آدرس یا پورت درست نیست");
                        return;
                    }
                    prefs().edit().putString("host", h).putInt("port", number)
                            .putBoolean("socks", useSocks).apply();
                    applyProxy(() -> web.reload());
                })
                .setNeutralButton("خاموش کردن", (d, w) -> {
                    prefs().edit().clear().apply();
                    applyProxy(() -> web.reload());
                })
                .setNegativeButton("لغو", null)
                .show();
    }

    private void download(String url, String disposition, String mime) {
        if (!prefs().getString("host", "").isEmpty()) {
            downloadThroughProxy(url, disposition, mime);
            return;
        }
        try {
            String name = URLUtil.guessFileName(url, disposition, mime);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) r.addRequestHeader("Cookie", cookie);
            r.addRequestHeader("User-Agent", web.getSettings().getUserAgentString());
            if (web.getUrl() != null) r.addRequestHeader("Referer", web.getUrl());
            r.setTitle(name);
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(r);
            toast("دانلود شروع شد: " + name);
        } catch (Exception e) {
            toast("دانلود ناموفق بود: " + e.getMessage());
        }
    }

    // Android's DownloadManager ignores the app's proxy, so fetch the file ourselves.
    private void downloadThroughProxy(String url, String disposition, String mime) {
        String name = URLUtil.guessFileName(url, disposition, mime);
        String agent = web.getSettings().getUserAgentString();
        String referer = web.getUrl();
        Proxy.Type type = prefs().getBoolean("socks", false) ? Proxy.Type.SOCKS : Proxy.Type.HTTP;
        String proxyHost = prefs().getString("host", "");
        int proxyPort = prefs().getInt("port", 0);
        toast("دانلود شروع شد؛ برنامه را نبندید: " + name);

        new Thread(() -> {
            Uri item = null;
            File file = null;
            String message;
            HttpURLConnection c = null;
            try {
                Proxy proxy = new Proxy(type, new InetSocketAddress(proxyHost, proxyPort));
                String next = url;
                for (int hop = 0; ; hop++) {
                    c = (HttpURLConnection) new URL(next).openConnection(proxy);
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(30000);
                    c.setReadTimeout(30000);
                    c.setRequestProperty("User-Agent", agent);
                    c.setRequestProperty("Accept-Encoding", "identity");
                    if (referer != null) c.setRequestProperty("Referer", referer);
                    String cookie = CookieManager.getInstance().getCookie(next);
                    if (cookie != null) c.setRequestProperty("Cookie", cookie);
                    int code = c.getResponseCode();
                    String location = c.getHeaderField("Location");
                    if (code >= 300 && code < 400 && location != null && hop < 5) {
                        next = new URL(new URL(next), location).toString();
                        c.disconnect();
                        continue;
                    }
                    if (code != 200) throw new IOException("HTTP " + code);
                    break;
                }

                OutputStream out;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    item = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (item == null) throw new IOException("cannot create file");
                    out = getContentResolver().openOutputStream(item);
                } else {
                    File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    dir.mkdirs();
                    File target = new File(dir, name);
                    for (int n = 1; target.exists(); n++) target = new File(dir, n + "-" + name);
                    file = target;
                    out = new FileOutputStream(file);
                }

                long expected = c.getContentLengthLong();
                long total = 0;
                try (InputStream in = c.getInputStream(); OutputStream o = out) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = in.read(buffer)) != -1; ) {
                        o.write(buffer, 0, n);
                        total += n;
                    }
                }
                if (expected >= 0 && total != expected) throw new IOException("incomplete");

                if (item != null) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    getContentResolver().update(item, values, null, null);
                }
                message = "دانلود تمام شد: " + name;
            } catch (Exception e) {
                if (item != null) getContentResolver().delete(item, null, null);
                if (file != null) file.delete();
                message = "دانلود ناموفق بود: " + e.getMessage();
            } finally {
                if (c != null) c.disconnect();
            }
            String text = message;
            runOnUiThread(() -> toast(text));
        }).start();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    @Override
    public void onBackPressed() {
        if (fullView != null) web.getWebChromeClient().onHideCustomView();
        else if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }
}
