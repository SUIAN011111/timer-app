package com.suian.timer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private WebView wv;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_CHOOSER_REQ = 1001;
    private static final String START_URL = "https://suian011111.github.io/timer-app/";
    private static final String VERSION_URL = "https://suian011111.github.io/timer-app/version.json";
    private static final int MY_VERSION = 7;
    private static final int BAR_COLOR = 0xFFF7F5F0;

    private long pendingDownloadId = -1;
    private BroadcastReceiver dlReceiver;

    @Override
    protected void onCreate(Bundle b) {
        installCrashHandler();
        try {
            super.onCreate(b);
        } catch (Throwable t) {
            showFatal(t);
            return;
        }
        try {
            init();
        } catch (Throwable t) {
            showFatal(t);
        }
    }

    private void installCrashHandler() {
        final Thread.UncaughtExceptionHandler def = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                File dir = getExternalFilesDir(null);
                if (dir != null) {
                    FileWriter fw = new FileWriter(new File(dir, "crash.log"), true);
                    fw.write("==== " + new java.util.Date() + " ====\n");
                    fw.write(android.util.Log.getStackTraceString(e));
                    fw.write("\n\n");
                    fw.close();
                }
            } catch (Throwable ignored) { }
            if (def != null) def.uncaughtException(t, e);
        });
    }

    private void init() {
        // 状态栏（失败不影响启动）
        try { setupBars(); } catch (Throwable ignored) { }

        wv = new WebView(this);
        try {
            WebSettings s = wv.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setAllowFileAccess(true);
            s.setCacheMode(WebSettings.LOAD_DEFAULT);
            s.setMediaPlaybackRequiresUserGesture(false);
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(true);
        } catch (Throwable ignored) { }

        try { wv.setBackgroundColor(BAR_COLOR); } catch (Throwable ignored) { }
        try { wv.setWebViewClient(new WebViewClient()); } catch (Throwable ignored) { }

        try {
            wv.setWebChromeClient(new WebChromeClient() {
                @Override
                public boolean onJsAlert(WebView v, String url, String msg, final JsResult r) {
                    try {
                        new AlertDialog.Builder(MainActivity.this).setMessage(msg)
                                .setPositiveButton("确定", (d, w) -> r.confirm())
                                .setOnCancelListener(d -> r.cancel()).show();
                    } catch (Throwable t) { r.confirm(); }
                    return true;
                }
                @Override
                public boolean onJsConfirm(WebView v, String url, String msg, final JsResult r) {
                    try {
                        new AlertDialog.Builder(MainActivity.this).setMessage(msg)
                                .setPositiveButton("确定", (d, w) -> r.confirm())
                                .setNegativeButton("取消", (d, w) -> r.cancel())
                                .setOnCancelListener(d -> r.cancel()).show();
                    } catch (Throwable t) { r.confirm(); }
                    return true;
                }
                @Override
                public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                    if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                    filePathCallback = cb;
                    try { startActivityForResult(p.createIntent(), FILE_CHOOSER_REQ); }
                    catch (Throwable e) { filePathCallback = null; return false; }
                    return true;
                }
            });
        } catch (Throwable ignored) { }

        try { wv.addJavascriptInterface(new Bridge(), "AndroidBridge"); } catch (Throwable ignored) { }

        setContentView(wv);
        // 缓存绕过：超过 30 分钟未加载则带时间戳强制取最新页面
        String startUrl = START_URL;
        try {
            android.content.SharedPreferences sp = getSharedPreferences("timer_pref", MODE_PRIVATE);
            long last = sp.getLong("lastLoad", 0L);
            long now = System.currentTimeMillis();
            if (now - last > 1800000L) {
                startUrl = START_URL + "?t=" + now;
                sp.edit().putLong("lastLoad", now).apply();
            }
        } catch (Throwable ignored) { }
        wv.loadUrl(startUrl);

        try { registerDownloadReceiver(); } catch (Throwable ignored) { }
        try { wv.postDelayed(() -> { try { checkUpdate(); } catch (Throwable ignored) { } }, 2500); }
        catch (Throwable ignored) { }
    }

    private void showFatal(Throwable t) {
        try {
            TextView tv = new TextView(this);
            tv.setText("启动失败\n\n" + android.util.Log.getStackTraceString(t));
            tv.setTextSize(11);
            tv.setPadding(24, 80, 24, 24);
            setContentView(tv);
        } catch (Throwable ignored) { }
    }

    private void setupBars() {
        Window w = getWindow();
        w.setStatusBarColor(BAR_COLOR);
        w.setNavigationBarColor(BAR_COLOR);
        int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(flags);
    }

    /* ---------------- 更新 ---------------- */
    private void checkUpdate() {
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(VERSION_URL).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setRequestProperty("Cache-Control", "no-cache");
                InputStream is = c.getInputStream();
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                is.close();
                JSONObject o = new JSONObject(bo.toString("UTF-8"));
                int vc = o.optInt("versionCode", 0);
                String url = o.optString("apkUrl", "");
                String name = o.optString("versionName", "");
                String notes = o.optString("notes", "");
                if (vc > MY_VERSION && !url.isEmpty()) {
                    runOnUiThread(() -> { try { showUpdateDialog(vc, name, notes, url); } catch (Throwable ignored) { } });
                }
            } catch (Throwable ignored) { }
        }).start();
    }

    private void showUpdateDialog(int vc, String name, String notes, String url) {
        new AlertDialog.Builder(this)
                .setTitle("发现新版本 " + name)
                .setMessage(notes.isEmpty() ? "是否现在更新？" : notes)
                .setPositiveButton("立即更新", (d, w) -> startDownload(url))
                .setNegativeButton("以后再说", null)
                .show();
    }

    private void startDownload(String url) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle("时间累积 更新包");
            req.setMimeType("application/vnd.android.package-archive");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "timer-update.apk");
            pendingDownloadId = dm.enqueue(req);
            Toast.makeText(this, "开始下载更新…", Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(this, "下载失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void registerDownloadReceiver() {
        dlReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                try {
                    long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                    if (id != pendingDownloadId || pendingDownloadId < 0) return;
                    pendingDownloadId = -1;
                    DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                    Cursor cur = dm.query(new DownloadManager.Query().setFilterById(id));
                    if (cur != null && cur.moveToFirst()) {
                        int st = cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                        cur.close();
                        if (st == DownloadManager.STATUS_SUCCESSFUL) installApk(id, dm);
                        else Toast.makeText(ctx, "下载失败，请稍后重试", Toast.LENGTH_LONG).show();
                        return;
                    }
                    installApk(id, dm);
                } catch (Throwable ignored) { }
            }
        };
        IntentFilter f = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(dlReceiver, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(dlReceiver, f);
    }

    private void installApk(long id, DownloadManager dm) {
        try {
            Uri uri = dm.getUriForDownloadedFile(id);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable e) {
            Toast.makeText(this, "请手动打开「下载」里的 timer-update.apk 安装", Toast.LENGTH_LONG).show();
        }
    }

    /* ---------------- 桥 ---------------- */
    public class Bridge {
        @JavascriptInterface
        public void saveFile(final String name, final String content) {
            runOnUiThread(() -> {
                try {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    cv.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                    Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri == null) { Toast.makeText(MainActivity.this, "保存失败", Toast.LENGTH_LONG).show(); return; }
                    OutputStream os = getContentResolver().openOutputStream(uri);
                    os.write(content.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    os.close();
                    Toast.makeText(MainActivity.this, "已保存到「下载」：" + name, Toast.LENGTH_LONG).show();
                } catch (Throwable e) {
                    Toast.makeText(MainActivity.this, "保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface
        public void copyText(final String text) {
            runOnUiThread(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("时间累积", text));
                    Toast.makeText(MainActivity.this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
                } catch (Throwable e) {
                    Toast.makeText(MainActivity.this, "复制失败", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void checkUpdate() {
            runOnUiThread(() -> {
                try {
                    Toast.makeText(MainActivity.this, "正在检查更新…", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        try {
                            HttpURLConnection c = (HttpURLConnection) new URL(VERSION_URL).openConnection();
                            c.setConnectTimeout(8000); c.setReadTimeout(8000);
                            c.setRequestProperty("Cache-Control", "no-cache");
                            InputStream is = c.getInputStream();
                            ByteArrayOutputStream bo = new ByteArrayOutputStream();
                            byte[] buf = new byte[4096]; int n;
                            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                            is.close();
                            JSONObject o = new JSONObject(bo.toString("UTF-8"));
                            int vc = o.optInt("versionCode", 0);
                            String url = o.optString("apkUrl", "");
                            String name = o.optString("versionName", "");
                            String notes = o.optString("notes", "");
                            runOnUiThread(() -> {
                                try {
                                    if (vc > MY_VERSION && !url.isEmpty()) showUpdateDialog(vc, name, notes, url);
                                    else Toast.makeText(MainActivity.this, "已是最新版本 v1.6", Toast.LENGTH_SHORT).show();
                                } catch (Throwable ignored) { }
                            });
                        } catch (Throwable e) {
                            runOnUiThread(() -> Toast.makeText(MainActivity.this, "检查失败，请检查网络", Toast.LENGTH_SHORT).show());
                        }
                    }).start();
                } catch (Throwable ignored) { }
            });
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == FILE_CHOOSER_REQ) {
            if (filePathCallback != null) {
                Uri[] uris = null;
                if (res == RESULT_OK && data != null && data.getData() != null) uris = new Uri[]{ data.getData() };
                filePathCallback.onReceiveValue(uris);
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override
    protected void onDestroy() {
        try { if (dlReceiver != null) unregisterReceiver(dlReceiver); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        try {
            if (keyCode == KeyEvent.KEYCODE_BACK && wv != null && wv.canGoBack()) { wv.goBack(); return true; }
        } catch (Throwable ignored) { }
        return super.onKeyDown(keyCode, event);
    }
}
