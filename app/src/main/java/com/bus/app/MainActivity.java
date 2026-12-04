package com.bus.app;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Deux WebView :
 *  - "src"  (caché, en dessous) ouvre le VRAI site source : son JavaScript tourne dans son contexte normal
 *           (vraie origine, cookies, en-têtes), donc les données arrivent exactement comme dans un navigateur.
 *  - "web"  (visible) affiche notre page (assets/index.html) sur https://app.local/.
 * Toutes les 2 secondes, on lit les bus et les horaires dans "src" (assets/extract.js) et on les envoie à "web".
 */
public class MainActivity extends Activity {

    private static final String HOST = "app.local";
    private static final String SITE = "https://tarikgo.somayar.com/";

    /** WebView qui ne se met pas en pause quand l'appli passe en arrière-plan (sinon timers/animations de la page s'arrêtent). */
    private static class KeepWebView extends WebView {
        KeepWebView(android.content.Context c) {
            super(c);
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(View.VISIBLE);
        }
    }

    /** Injecté dans la page source : requestAnimationFrame continue (via timer) même sans écran, et la page se croit toujours visible. */
    private static final String KEEP_JS = "(function(){try{if(window.__keep)return;window.__keep=1;"
            + "var raf=window.requestAnimationFrame.bind(window),caf=window.cancelAnimationFrame.bind(window),m={};"
            + "window.requestAnimationFrame=function(f){var done=false,i1,i2;"
            + "function run(t){if(done)return;done=true;caf(i1);clearTimeout(i2);delete m[i1];f(t||performance.now());}"
            + "i1=raf(run);i2=setTimeout(run,50);m[i1]=function(){done=true;clearTimeout(i2);};return i1;};"
            + "window.cancelAnimationFrame=function(i){caf(i);if(m[i]){m[i]();delete m[i];}};"
            + "try{Object.defineProperty(document,'hidden',{get:function(){return false;},configurable:true});"
            + "Object.defineProperty(document,'visibilityState',{get:function(){return 'visible';},configurable:true});}catch(e){}"
            + "document.addEventListener('visibilitychange',function(e){e.stopImmediatePropagation();},true);"
            + "}catch(e){}})();";

    private WebView web, src;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean mainReady = false;
    private volatile boolean needMap = true;
    private String extractJs = "";
    private final StringBuilder logBuf = new StringBuilder();

    private synchronized void log(String s) {
        logBuf.append(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.FRANCE).format(new java.util.Date()))
                .append("  ").append(s).append('\n');
        if (logBuf.length() > 6000) {
            logBuf.delete(0, logBuf.length() - 4000);
        }
    }

    private synchronized String logText() {
        return logBuf.toString();
    }

    public class Bridge {
        @JavascriptInterface
        public void mapOk() {
            needMap = false;
        }

        @JavascriptInterface
        public String saveMap(String html) {
            return saveFile("map.html", "text/html", html);
        }

        @JavascriptInterface
        public String saveFile(String name, String mime, String content) {   // écrit dans Téléchargements
            try {
                byte[] data = content.getBytes("UTF-8");
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    android.content.ContentValues v = new android.content.ContentValues();
                    v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime);
                    v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS);
                    Uri uri = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (uri == null) return "Erreur : impossible de créer le fichier";
                    java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                    os.write(data);
                    os.close();
                    return "OK : Téléchargements/" + name + " (" + (data.length / 1024) + " Ko)";
                } else {
                    java.io.File f = new java.io.File(getExternalFilesDir(null), name);
                    java.io.FileOutputStream os = new java.io.FileOutputStream(f);
                    os.write(data);
                    os.close();
                    return "OK : " + f.getAbsolutePath();
                }
            } catch (Exception e) {
                return "Erreur : " + e;
            }
        }

        @JavascriptInterface
        public String saveStops(String content) {   // écrit TOUJOURS le même fichier Téléchargements/stops-fix.json (remplacé, pas de doublons)
            final String name = "stops-fix.json";
            try {
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    Uri base = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                    Uri uri = null;
                    android.database.Cursor c = getContentResolver().query(base,
                            new String[]{android.provider.MediaStore.MediaColumns._ID},
                            android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?", new String[]{name}, null);
                    if (c != null) {
                        if (c.moveToFirst()) {
                            uri = android.content.ContentUris.withAppendedId(base, c.getLong(0));
                        }
                        c.close();
                    }
                    if (uri != null) {
                        try {
                            java.io.OutputStream os = getContentResolver().openOutputStream(uri, "wt");
                            os.write(content.getBytes("UTF-8"));
                            os.close();
                            return "Téléchargements/" + name;
                        } catch (Exception ignore) {
                            // fichier créé par une autre installation : on en crée un nouveau ci-dessous
                        }
                    }
                }
                return saveFile(name, "application/json", content);
            } catch (Exception e) {
                return "Erreur : " + e;
            }
        }

        @JavascriptInterface
        public String log() {
            return logText();
        }

        @JavascriptInterface
        public void reload() {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    mainReady = false;
                    needMap = true;
                    src.loadUrl(SITE);
                    web.reload();
                }
            });
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            extractJs = readAsset("extract.js");
        } catch (Exception e) {
            log("extract.js introuvable: " + e);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#F4F6FB"));

        // --- WebView source (caché sous la page) ---
        src = new KeepWebView(this);
        src.setAlpha(0f);                          // la page source ne doit JAMAIS être visible (ni en clignotement)
        src.setBackgroundColor(Color.TRANSPARENT);
        WebSettings ss = src.getSettings();
        ss.setJavaScriptEnabled(true);
        ss.setDomStorageEnabled(true);
        ss.setUseWideViewPort(true);
        ss.setLoadWithOverviewMode(true);
        src.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                v.evaluateJavascript(KEEP_JS, null);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                v.evaluateJavascript(KEEP_JS, null);
                log("source chargée: " + url);
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) {
                    log("source erreur: " + e.getDescription());
                }
            }

            @Override
            public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse resp) {
                log("source HTTP " + resp.getStatusCode() + " " + r.getUrl());
            }
        });
        src.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    log("JS source: " + m.message());
                }
                return true;
            }
        });
        root.addView(src, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- WebView affichée ---
        web = new KeepWebView(this);
        web.setBackgroundColor(Color.parseColor("#F4F6FB"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);   // tuiles de la carte gardées en cache : déjà vues = affichées sans internet
        web.addJavascriptInterface(new Bridge(), "AppNative");
        web.setWebChromeClient(new WebChromeClient() {   // mode GPS : la page demande la position, on demande l'autorisation Android une seule fois
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, android.webkit.GeolocationPermissions.Callback cb) {
                if (Build.VERSION.SDK_INT < 23 || checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == android.content.pm.PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION") == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    cb.invoke(origin, true, false);
                    return;
                }
                geoCb = cb;
                geoOrigin = origin;
                requestPermissions(new String[]{"android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"}, 9);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (!HOST.equals(u.getHost())) {
                    return null; // tuiles OpenStreetMap : chargement normal
                }
                String path = u.getPath() == null ? "/" : u.getPath();
                try {
                    if (path.equals("/") || path.equals("/index.html")) {
                        return asset("index.html", "text/html");
                    }
                    if (path.equals("/map.html")) {
                        return asset("map.html", "text/html");
                    }
                    if (path.equals("/stops.json")) {
                        return asset("stops.json", "application/json");
                    }
                    if (path.equals("/routes.json")) {
                        return asset("routes.json", "application/json");
                    }
                    if (path.equals("/leaflet.js")) {
                        return asset("leaflet.js", "application/javascript");
                    }
                    if (path.equals("/leaflet.css")) {
                        return asset("leaflet.css", "text/css");
                    }
                } catch (Exception e) {
                    log("asset erreur: " + e);
                }
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<String, String>(),
                        new java.io.ByteArrayInputStream(new byte[0]));
            }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                mainReady = false;
                needMap = true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                mainReady = true;
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        src.loadUrl(SITE);
        web.loadUrl("https://" + HOST + "/");
        handler.postDelayed(pump, 3000);
        startTracking();
    }

    private android.webkit.GeolocationPermissions.Callback geoCb;
    private String geoOrigin;

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 9 && geoCb != null) {
            boolean ok = false;
            for (int g : grantResults) {
                if (g == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    ok = true;
                }
            }
            geoCb.invoke(geoOrigin, ok, false);
            geoCb = null;
        }
    }

    /** Suivi en arrière-plan : service au premier plan + autorisations (notification, pas d'économie d'énergie). */
    private void startTracking() {
        try {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
            }
            Intent i = new Intent(this, TrackService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(i);
            } else {
                startService(i);
            }
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        android.content.SharedPreferences sp = getSharedPreferences("bus", MODE_PRIVATE);
                        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                        if (Build.VERSION.SDK_INT >= 23 && !sp.getBoolean("batAsked", false) && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                            sp.edit().putBoolean("batAsked", true).apply();
                            startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
                        }
                    } catch (Exception e) {
                        log("batterie: " + e);
                    }
                }
            }, 6000);
        } catch (Exception e) {
            log("suivi arrière-plan: " + e);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
            web.resumeTimers();
        }
        if (src != null) {
            src.onResume();
            src.resumeTimers();
        }
        handler.removeCallbacks(pump);
        handler.post(pump);   // lecture immédiate des positions au retour dans l'appli
    }

    @Override
    protected void onPause() {
        super.onPause();   // volontairement pas de web.onPause()/src.onPause() : les bus continuent d'avancer en arrière-plan
    }

    private final Runnable pump = new Runnable() {
        @Override
        public void run() {
            if (mainReady && !extractJs.isEmpty()) {
                String js = "window.__needMap=" + (needMap ? 1 : 0) + ";" + extractJs;
                src.evaluateJavascript(js, value -> {
                    if (value == null || value.equals("null")) {
                        log("extraction: pas de résultat");
                        return;
                    }
                    web.evaluateJavascript("window.__feed&&window.__feed(JSON.parse(" + value + "))", null);
                });
            }
            handler.postDelayed(this, 2000);
        }
    };

    private String readAsset(String name) throws Exception {
        InputStream in = getAssets().open(name);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        in.close();
        return out.toString("UTF-8");
    }

    private WebResourceResponse asset(String name, String mime) throws Exception {
        InputStream in = getAssets().open(name);
        WebResourceResponse r = new WebResourceResponse(mime, "utf-8", in);
        Map<String, String> h = new HashMap<>();
        h.put("Cache-Control", "no-store");
        r.setResponseHeaders(h);
        return r;
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (isFinishing()) {
            stopService(new Intent(this, TrackService.class));
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            moveTaskToBack(true);   // Retour = l'appli passe en arrière-plan et continue de suivre les bus
        }
    }
}
