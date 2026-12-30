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
import android.widget.*;

import org.json.JSONArray;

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

        if (state == null || web.restoreState(state) == null) web.loadUrl(HOME);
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

    private void download(String url, String disposition, String mime) {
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
