package uk.smti.salamon;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** When the control center sets the app to "open the website". */
public class WebActivity extends Activity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_ADMIN = "admin";
    public static final String EXTRA_PHONE = "phone";
    private boolean admin;

    /** The control center inside the app, already signed in with the app's account (managers only). */
    public static void openAdmin(Activity a) {
        openAdmin(a, null);
    }

    public static final String EXTRA_SEED = "seed_token";

    /** The groups (same as on the website), signed in with the app's account. groupId = open that group. */
    public static void openGroups(android.content.Context a, String groupId) {
        String url = "https://smti.uk/salamon/groups/?app=1" + (groupId != null && groupId.matches("\\d+") ? "#g=" + groupId : "");
        Intent i = new Intent(a, WebActivity.class).putExtra(EXTRA_URL, url).putExtra(EXTRA_SEED, true);
        if (!(a instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        a.startActivity(i);
    }

    /** phone = open that customer's conversation in the support inbox. */
    public static void openAdmin(Activity a, String phone) {
        if (!Sync.isAdmin()) {
            android.widget.Toast.makeText(a, "לחשבון הזה אין הרשאות ניהול", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(a, WebActivity.class).putExtra(EXTRA_ADMIN, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (phone != null && !phone.isEmpty()) i.putExtra(EXTRA_PHONE, phone.replaceAll("\\D", ""));
        a.startActivity(i);
    }
    private WebView web;
    private PermissionRequest pendingMic;
    private ValueCallback<Uri[]> fileCb;
    private android.view.View fullView;
    private WebChromeClient.CustomViewCallback fullCb;

    private void hideFull() {
        if (fullView == null) return;
        ((android.view.ViewGroup) getWindow().getDecorView()).removeView(fullView);
        fullView = null;
        if (fullCb != null) fullCb.onCustomViewHidden();
        fullCb = null;
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);
        getWindow().setStatusBarColor(Ui.BG);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(s.getUserAgentString().replace("; wv)", ")") + " " + Api.userAgent());
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        // files from the chat (and anything the site saves): Android's download manager, with the same sign-in cookie
        web.setDownloadListener((url, ua, disposition, mime, length) -> {
            try {
                String name = android.webkit.URLUtil.guessFileName(url, disposition, mime);
                android.app.DownloadManager.Request r = new android.app.DownloadManager.Request(Uri.parse(url));
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null) r.addRequestHeader("Cookie", cookie);
                r.addRequestHeader("User-Agent", ua);
                r.setTitle(name);
                r.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                r.setDestinationInExternalFilesDir(this, android.os.Environment.DIRECTORY_DOWNLOADS, name);
                ((android.app.DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(r);
                android.widget.Toast.makeText(this, "מוריד את הקובץ… תופיע התראה כשיסתיים", android.widget.Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                android.widget.Toast.makeText(this, "לא ניתן להוריד את הקובץ", android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("smti.uk".equalsIgnoreCase(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest req) {
                runOnUiThread(() -> {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        req.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                    } else {
                        pendingMic = req;
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
                    }
                });
            }

            // full-screen video (the video player's full-screen button)
            @Override
            public void onShowCustomView(android.view.View view, CustomViewCallback cb) {
                if (fullView != null) { cb.onCustomViewHidden(); return; }
                fullView = view;
                fullCb = cb;
                ((android.view.ViewGroup) getWindow().getDecorView()).addView(view, new android.widget.FrameLayout.LayoutParams(-1, -1));
            }

            @Override
            public void onHideCustomView() {
                hideFull();
            }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                fileCb = cb;
                // the "camera" button of the chat: open the camera straight away
                if (p.isCaptureEnabled()) {
                    boolean video = false, image = false;
                    for (String t : p.getAcceptTypes()) { if (t != null && t.startsWith("video")) video = true; if (t != null && t.startsWith("image")) image = true; }
                    if (video && image) {
                        new android.app.AlertDialog.Builder(WebActivity.this)
                                .setItems(new String[]{"📷 צילום תמונה", "🎬 צילום סרטון"}, (d, w) -> capture(w == 1))
                                .setOnCancelListener(d -> { if (fileCb != null) { fileCb.onReceiveValue(null); fileCb = null; } })
                                .show();
                    } else capture(video);
                    return true;
                }
                try { startActivityForResult(p.createIntent(), 2); return true; } catch (Exception e) { fileCb = null; return false; }
            }
        });
        admin = getIntent().getBooleanExtra(EXTRA_ADMIN, false);
        if (admin) {
            getWindow().setStatusBarColor(Ui.HEADER);
            // the control center signs in from the site account saved in the browser: hand it the app's account
            String token = org.json.JSONObject.quote(Store.token());
            String boot = "<!doctype html><meta charset=utf-8><body style='font-family:sans-serif;text-align:center;padding-top:40vh;color:#667'>"
                    + "פותח את מרכז השליטה…<script>try{localStorage.setItem('userToken'," + token + ");}catch(e){}"
                    + "location.replace('https://smti.uk/salamon/admin" + adminHash(getIntent()) + "');</script>";
            web.loadDataWithBaseURL("https://smti.uk/salamon/", boot, "text/html", "utf-8", null);
        } else {
            String url = getIntent().getStringExtra(EXTRA_URL);
            if (url == null) url = "https://smti.uk/salamon";
            if (getIntent().getBooleanExtra(EXTRA_SEED, false) && url.startsWith("https://smti.uk/")) {
                getWindow().setStatusBarColor(Ui.HEADER);
                // the site signs in from the account saved in the browser: hand it the app's account first
                String boot = "<!doctype html><meta charset=utf-8><body style='font-family:sans-serif;text-align:center;padding-top:40vh;color:#667'>"
                        + "טוען…<script>try{localStorage.setItem('userToken'," + org.json.JSONObject.quote(Store.token()) + ");}catch(e){}"
                        + "location.replace(" + org.json.JSONObject.quote(url) + ");</script>";
                web.loadDataWithBaseURL("https://smti.uk/salamon/", boot, "text/html", "utf-8", null);
            } else web.loadUrl(url);
        }
        setContentView(web);
    }

    private static String adminHash(Intent i) {
        String p = i.getStringExtra(EXTRA_PHONE);
        return p == null || p.isEmpty() ? "" : "#chat/" + p;
    }

    /** Already open: a new notification moves straight to that conversation. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String hash = adminHash(intent);
        if (admin && !hash.isEmpty() && web != null) web.evaluateJavascript("location.hash='" + hash + "'", null);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == 1 && pendingMic != null) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) pendingMic.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            else pendingMic.deny();
            pendingMic = null;
        }
    }

    private String captureName;

    private void capture(boolean video) {
        captureName = (video ? "video-" : "photo-") + System.currentTimeMillis() + (video ? ".mp4" : ".jpg");
        new java.io.File(CaptureProvider.dir(this), captureName).delete();
        Uri out = CaptureProvider.uriFor(captureName);
        Intent i = new Intent(video ? android.provider.MediaStore.ACTION_VIDEO_CAPTURE : android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(android.provider.MediaStore.EXTRA_OUTPUT, out)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(android.content.ClipData.newRawUri("", out));
        try {
            startActivityForResult(i, 3);
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "לא נמצאה מצלמה בטלפון", android.widget.Toast.LENGTH_SHORT).show();
            if (fileCb != null) { fileCb.onReceiveValue(null); fileCb = null; }
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code == 3 && fileCb != null) {
            java.io.File f = captureName == null ? null : new java.io.File(CaptureProvider.dir(this), captureName);
            Uri[] picked = null;
            if (result == RESULT_OK && f != null && f.length() > 0) picked = new Uri[]{CaptureProvider.uriFor(captureName)};
            else if (result == RESULT_OK && data != null && data.getData() != null) picked = new Uri[]{data.getData()};
            fileCb.onReceiveValue(picked);
            fileCb = null;
            return;
        }
        if (code == 2 && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            fileCb = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (fullView != null) { hideFull(); return; }
        String cur = web.getUrl();
        if (web.canGoBack() && (cur == null || !cur.contains("/salamon/admin"))) web.goBack();
        else if (admin) finish();
        else if (web.canGoBack()) web.goBack();
        else moveTaskToBack(true);
    }
}
