package com.gazza.productmaker;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.View;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

// Nova webview template v2: safe-area insets + NovaNative bridge (save files, share, clipboard) + DownloadListener.
public class MainActivity extends Activity {
    private WebView webView;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#070B14"));
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new NativeBridge(), "NovaNative");
        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimeType, long contentLength) {
                try {
                    if (url != null && url.startsWith("data:")) {
                        String name = URLUtil.guessFileName(url, contentDisposition, mimeType);
                        String saved = saveData(name, url, mimeType);
                        toast(saved.startsWith("ok:") ? "Saved to Downloads: " + saved.substring(3) : "Save failed: " + saved);
                    } else if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                        startActivity(i);
                    } else {
                        toast("This download type is not supported; use NovaNative.saveBase64");
                    }
                } catch (Exception e) {
                    toast("Download failed: " + e.getMessage());
                }
            }
        });
        applySafeArea();
        webView.loadUrl("file:///android_asset/web/index.html");
    }

    private void applySafeArea() {
        getWindow().setStatusBarColor(0xFF070B14);
        getWindow().setNavigationBarColor(0xFF070B14);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF070B14);
        root.setClipToPadding(true);
        root.addView(webView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int left, top, right, bottom;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(android.view.WindowInsets.Type.ime());
                left = safe.left;
                top = safe.top;
                right = safe.right;
                bottom = Math.max(safe.bottom, ime.bottom);
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    android.view.DisplayCutout cutout = insets.getDisplayCutout();
                    if (cutout != null) {
                        left = Math.max(left, cutout.getSafeInsetLeft());
                        top = Math.max(top, cutout.getSafeInsetTop());
                        right = Math.max(right, cutout.getSafeInsetRight());
                        bottom = Math.max(bottom, cutout.getSafeInsetBottom());
                    }
                }
            }
            v.setPadding(left, top, right, bottom);
            if (android.os.Build.VERSION.SDK_INT >= 30) return android.view.WindowInsets.CONSUMED;
            android.view.WindowInsets consumed = insets.consumeSystemWindowInsets().consumeStableInsets();
            if (android.os.Build.VERSION.SDK_INT >= 28) consumed = consumed.consumeDisplayCutout();
            return consumed;
        });
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            android.view.WindowManager.LayoutParams attrs = getWindow().getAttributes();
            attrs.layoutInDisplayCutoutMode = android.os.Build.VERSION.SDK_INT >= 30
                    ? android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attrs);
        }
        setContentView(root);
        root.requestApplyInsets();
    }

    private static String safeName(String name) {
        String n = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return n.isEmpty() ? "download.bin" : n;
    }

    private static String guessMime(String name, String mime) {
        if (mime != null && !mime.isEmpty() && !mime.equals("application/octet-stream")) return mime;
        String l = name.toLowerCase();
        if (l.endsWith(".pdf")) return "application/pdf";
        if (l.endsWith(".png")) return "image/png";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg")) return "image/jpeg";
        if (l.endsWith(".zip")) return "application/zip";
        if (l.endsWith(".txt") || l.endsWith(".md")) return "text/plain";
        if (l.endsWith(".json")) return "application/json";
        return "application/octet-stream";
    }

    private static byte[] decodeBase64(String data) {
        String b64 = data == null ? "" : data;
        int comma = b64.indexOf(',');
        if (b64.startsWith("data:") && comma >= 0) b64 = b64.substring(comma + 1);
        return Base64.decode(b64, Base64.DEFAULT);
    }

    private Uri writeDownloads(String name, String mime, byte[] bytes) throws Exception {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, mime);
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            v.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new Exception("MediaStore insert failed");
            OutputStream os = getContentResolver().openOutputStream(uri);
            os.write(bytes);
            os.close();
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            getContentResolver().update(uri, done, null, null);
            return uri;
        }
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (!dir.exists()) dir.mkdirs();
        File f = new File(dir, name);
        FileOutputStream fos = new FileOutputStream(f);
        fos.write(bytes);
        fos.close();
        return Uri.fromFile(f);
    }

    private String saveData(String filename, String base64, String mime) {
        try {
            String name = safeName(filename);
            writeDownloads(name, guessMime(name, mime), decodeBase64(base64));
            return "ok:" + name;
        } catch (Exception e) {
            return "error:" + e.getMessage();
        }
    }

    private void toast(final String msg) {
        runOnUiThread(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show());
    }

    public class NativeBridge {
        /** Save a base64 string (or data: URI) as a file in Downloads. Returns "ok:<name>" or "error:<reason>". */
        @JavascriptInterface
        public String saveBase64(String filename, String base64, String mime) {
            String r = saveData(filename, base64, mime);
            toast(r.startsWith("ok:") ? "Saved to Downloads: " + r.substring(3) : "Save failed: " + r);
            return r;
        }

        /** Save to Downloads, then open the Android share sheet for the file. */
        @JavascriptInterface
        public String shareBase64(final String filename, String base64, String mime) {
            try {
                final String name = safeName(filename);
                final String type = guessMime(name, mime);
                final Uri uri = writeDownloads(name, type, decodeBase64(base64));
                runOnUiThread(() -> {
                    try {
                        Intent send = new Intent(Intent.ACTION_SEND);
                        send.setType(type);
                        send.putExtra(Intent.EXTRA_STREAM, uri);
                        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(send, "Share " + name));
                    } catch (Exception e) {
                        toast("Share failed: " + e.getMessage());
                    }
                });
                return "ok:" + name;
            } catch (Exception e) {
                return "error:" + e.getMessage();
            }
        }

        @JavascriptInterface
        public String copyText(String text) {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("Nova", text == null ? "" : text));
                toast("Copied");
                return "ok";
            } catch (Exception e) {
                return "error:" + e.getMessage();
            }
        }

        @JavascriptInterface
        public void showToast(String msg) {
            toast(msg == null ? "" : msg);
        }

        @JavascriptInterface
        public boolean isBridgeAvailable() {
            return true;
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
