package de.schroeter.sigitas;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.provider.Settings;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.speech.tts.TextToSpeech;
import java.util.Locale;

/** Sigitas: die Spiele liegen in der App. Internet nur für die Update-Prüfung. */
public class MainActivity extends Activity {

    private WebView web;
    private static final String FERTIG = "de.schroeter.sigitas.UPDATE_FERTIG";
    private static final String QUELLE = "https://api.github.com/repos/schroeterdino-jpg/Sigitas/releases/latest";
    private String apkUrl = null;
    private volatile boolean laedt = false;
    private TextToSpeech tts; private volatile boolean ttsOk = false; private volatile String aktSprache = "";

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        setContentView(web, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WebSettings st = web.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setMediaPlaybackRequiresUserGesture(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface public void beenden() { runOnUiThread(() -> finish()); }
            @JavascriptInterface public int version() { return eigeneVersion(); }
            @JavascriptInterface public void pruefen() { new Thread(MainActivity.this::updatePruefen).start(); }
            @JavascriptInterface public boolean sprechen(String t, float hoehe) { return sprechenL(t, hoehe, "ru"); }
            @JavascriptInterface public boolean sprechenL(String t, float hoehe, String sprache) {
                if (!ttsOk) return false;
                if (!sprache.equals(aktSprache)) {
                    int r = tts.setLanguage(new Locale(sprache, sprache.equals("de") ? "DE" : sprache.equals("tr") ? "TR" : "RU"));
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) return false;
                    aktSprache = sprache;
                }
                tts.setPitch(hoehe); tts.setSpeechRate(1.05f);
                tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "h"); return true; }
            @JavascriptInterface public void installieren() { runOnUiThread(MainActivity.this::updateStarten); }
        }, "PJ");
        IntentFilter f = new IntentFilter(FERTIG);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(fertig, f, Context.RECEIVER_NOT_EXPORTED); else registerReceiver(fertig, f);
        tts = new TextToSpeech(this, st2 -> {
            if (st2 != TextToSpeech.SUCCESS) return;
            int r = tts.setLanguage(new Locale("ru", "RU"));
            ttsOk = true; aktSprache = (r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED) ? "ru" : "";
        });
        web.loadUrl("file:///android_asset/web/index.html");
        vollbild();
    }

    // ---------- Update
    @SuppressWarnings("deprecation")
    private int eigeneVersion() {
        try {
            if (Build.VERSION.SDK_INT >= 28) return (int) getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception e) { return 0; }
    }

    private void js(String code) { runOnUiThread(() -> { if (web != null) web.evaluateJavascript(code, null); }); }

    private void updatePruefen() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(QUELLE).openConnection();
            c.setConnectTimeout(8000); c.setReadTimeout(8000);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", "Sigitas");
            if (c.getResponseCode() != 200) return;
            InputStream in = c.getInputStream(); ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) b.write(buf, 0, n); in.close();
            JSONObject j = new JSONObject(b.toString("UTF-8"));
            int neu = Integer.parseInt(j.getString("tag_name").replaceAll("\\D", ""));
            JSONArray a = j.getJSONArray("assets");
            for (int i = 0; i < a.length(); i++) {
                String u = a.getJSONObject(i).getString("browser_download_url");
                if (u.endsWith(".apk")) { apkUrl = u; break; }
            }
            if (apkUrl != null && neu > eigeneVersion()) js("window.pjUpdate&&pjUpdate('neu'," + neu + ")");
        } catch (Exception e) { /* kein Internet: einfach nichts anzeigen */ }
    }

    private void updateStarten() {
        if (apkUrl == null || laedt) return;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            js("window.pjUpdate&&pjUpdate('erlauben',0)");
            try { startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))); } catch (Exception e) { }
            return;
        }
        laedt = true;
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(apkUrl).openConnection();
                c.setInstanceFollowRedirects(true); c.setConnectTimeout(15000); c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", "Sigitas");
                int groesse = c.getContentLength();
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int id = pi.createSession(p);
                PackageInstaller.Session se = pi.openSession(id);
                InputStream in = c.getInputStream(); OutputStream out = se.openWrite("update.apk", 0, groesse > 0 ? groesse : -1);
                byte[] buf = new byte[65536]; int n; long fertigB = 0; int zuletzt = -1;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n); fertigB += n;
                    int pct = groesse > 0 ? (int) (fertigB * 100 / groesse) : 0;
                    if (pct != zuletzt) { zuletzt = pct; js("window.pjUpdate&&pjUpdate('laedt'," + pct + ")"); }
                }
                se.fsync(out); out.close(); in.close();
                Intent i = new Intent(FERTIG).setPackage(getPackageName());
                int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent pend = PendingIntent.getBroadcast(this, id, i, fl);
                se.commit(pend.getIntentSender()); se.close();
                js("window.pjUpdate&&pjUpdate('installiert',100)");
            } catch (Exception e) {
                js("window.pjUpdate&&pjUpdate('fehler',0)");
            } finally { laedt = false; }
        }).start();
    }

    private final BroadcastReceiver fertig = new BroadcastReceiver() {
        @Override
        @SuppressWarnings("deprecation")
        public void onReceive(Context ctx, Intent it) {
            int st = it.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent bestaetigen = it.getParcelableExtra(Intent.EXTRA_INTENT);
                if (bestaetigen != null) { bestaetigen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); try { startActivity(bestaetigen); } catch (Exception e) { } }
            } else if (st != PackageInstaller.STATUS_SUCCESS) {
                js("window.pjUpdate&&pjUpdate('fehler',0)");
            }
        }
    };

    @Override
    protected void onDestroy() { try { unregisterReceiver(fertig); } catch (Exception e) { } try { tts.shutdown(); } catch (Exception e) { } super.onDestroy(); }

    private void vollbild() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) vollbild(); }

    @Override
    protected void onPause() { super.onPause(); web.evaluateJavascript("window.pjPause&&pjPause()", null); web.onPause(); }

    @Override
    protected void onResume() { super.onResume(); web.onResume(); }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        web.evaluateJavascript("window.pjBack?pjBack():false", v -> { if (!"true".equals(v)) finish(); });
    }
}
