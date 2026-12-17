package com.adeccokorea.badgetag;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.net.Uri;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 사원증 태그 키오스크.
 * 화면(디자인·기능)은 깃허브 페이지의 웹 화면을 띄워서 고치면 바로 반영되고,
 * 앱은 NFC로 사원증을 읽어 웹 화면에 넘겨주는 일 + 화면 켜두기 + 앱 업데이트만 맡아요.
 */
public class MainActivity extends Activity implements NfcAdapter.ReaderCallback {

    static final String UI_URL = "https://adcseojun-oss.github.io/pad/tag/";
    static final String REL = "https://github.com/adcseojun-oss/adcseojun-oss.github.io/releases/download/badge-tag/";

    // 한국 교통카드(KS X 6924) 앱 ID — 이즐(구 캐시비), 티머니, 레일플러스 순서로 시도
    static final String[] AIDS = {"D4100000140001", "D4100000030001", "D4100000300001", "D4100000700001"};

    WebView web;
    NfcAdapter nfc;
    final Handler ui = new Handler(Looper.getMainLooper());
    String lastUid = "";
    long lastAt = 0, loadedAt = 0;
    volatile String lastRaw = "{}";
    volatile boolean updating = false;
    volatile String goodAid = null;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }

        web = new WebView(this);
        web.setBackgroundColor(0xFF0F1115);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        WebView.setWebContentsDebuggingEnabled(true);
        web.addJavascriptInterface(new Bridge(), "BadgeApp");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) {
                    v.loadUrl("file:///android_asset/offline.html");
                    ui.postDelayed(MainActivity.this::loadUi, 15000);   // 15초 뒤 다시 시도
                }
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String h = r.getUrl().getHost();
                return h == null || !(h.endsWith("github.io") || h.equals("ntfy.sh"));
            }
        });
        setContentView(web);
        loadUi();
        warm();

        nfc = NfcAdapter.getDefaultAdapter(this);
        ui.postDelayed(this::checkUpdateQuiet, 20000);
    }

    // ntfy 연결을 미리 맺어 두고 4분마다 살려 둬서, 태그 때 바로 보내지게
    void warm() {
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL("https://ntfy.sh/v1/health").openConnection();
                c.setConnectTimeout(6000); c.setReadTimeout(6000);
                c.getResponseCode(); drain(c);
            } catch (Exception e) { if (c != null) c.disconnect(); }
        }).start();
        ui.removeCallbacks(warmer);
        ui.postDelayed(warmer, 4 * 60_000L);
    }
    final Runnable warmer = this::warm;
    static void drain(HttpURLConnection c) {
        try (InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream()) {
            if (in == null) return;
            byte[] b = new byte[1024]; while (in.read(b) != -1) { }
        } catch (Exception ignored) {}
    }

    void loadUi() {
        loadedAt = System.currentTimeMillis();
        web.loadUrl(UI_URL + "?app=" + BuildConfig.VERSION_CODE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideBars();
        if (nfc != null) {
            Bundle opt = new Bundle();
            opt.putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250);
            nfc.enableReaderMode(this, this,
                    NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B | NfcAdapter.FLAG_READER_NFC_F
                            | NfcAdapter.FLAG_READER_NFC_V | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
                            | NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS, opt);
        }
        // 6시간마다 화면을 새로 받아 디자인·기능 수정이 반영되게
        if (System.currentTimeMillis() - loadedAt > 6 * 3600_000L) loadUi();
        warm();
        js("window.onApp&&window.onApp('resume')");
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (nfc != null) nfc.disableReaderMode(this);
    }

    @Override public void onBackPressed() { /* 키오스크: 뒤로가기 막기 */ }

    @Override
    public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) hideBars(); }

    void hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    void js(String code) { ui.post(() -> { if (web != null) web.evaluateJavascript(code, null); }); }

    // ── NFC ─────────────────────────────────────────────
    @Override
    public void onTagDiscovered(Tag tag) {
        String uid = hex(tag.getId());
        long now = System.currentTimeMillis();
        if (uid.equals(lastUid) && now - lastAt < 2500) { lastAt = now; return; }   // 대고 있는 동안 중복 무시
        lastUid = uid; lastAt = now;
        buzz(40);
        js("window.onBadgeStart&&window.onBadgeStart()");

        String card = "";
        StringBuilder raw = new StringBuilder();
        IsoDep iso = IsoDep.get(tag);
        if (iso != null) {
            try {
                iso.connect();
                iso.setTimeout(1500);
                java.util.List<String> order = new java.util.ArrayList<>(java.util.Arrays.asList(AIDS));
                if (goodAid != null && order.remove(goodAid)) order.add(0, goodAid);   // 지난번에 읽힌 카드 종류부터
                for (String aid : order) {
                    byte[] r = iso.transceive(select(aid));
                    raw.append(aid).append(':').append(hex(r)).append(';');
                    if (r.length >= 2 && (r[r.length - 2] & 0xff) == 0x90 && r[r.length - 1] == 0) {
                        card = parseCard(r);
                        if (!card.isEmpty()) { goodAid = aid; break; }
                    }
                }
            } catch (Exception e) {
                raw.append("err:").append(e.getClass().getSimpleName()).append(';');
            } finally {
                try { iso.close(); } catch (Exception ignored) {}
            }
        }
        try {
            JSONObject o = new JSONObject();
            o.put("uid", uid);
            o.put("card", card);
            o.put("techs", new JSONArray(java.util.Arrays.asList(tag.getTechList())));
            o.put("raw", raw.toString());
            o.put("t", now);
            lastRaw = o.toString();
            js("window.onBadge&&window.onBadge(" + lastRaw + ")");
        } catch (Exception ignored) {}
    }

    static byte[] select(String aid) {
        byte[] a = unhex(aid);
        byte[] c = new byte[6 + a.length];
        c[0] = 0x00; c[1] = (byte) 0xA4; c[2] = 0x04; c[3] = 0x00; c[4] = (byte) a.length;
        System.arraycopy(a, 0, c, 5, a.length);
        c[c.length - 1] = 0x00;
        return c;
    }

    /** SELECT 응답(FCI)에서 B0(지갑 정보)을 찾아 카드번호 16자리를 꺼냄 — 4~11번째 바이트가 카드번호(BCD) */
    static String parseCard(byte[] r) {
        byte[] b0 = findTag(r, 0, r.length - 2, 0xB0);
        if (b0 == null || b0.length < 12) return "";
        String n = hex(java.util.Arrays.copyOfRange(b0, 4, 12));
        return n.matches("\\d{16}") ? n : "";
    }

    static byte[] findTag(byte[] d, int from, int to, int want) {
        int i = from;
        while (i < to) {
            int t = d[i] & 0xff; boolean cons = (t & 0x20) != 0; i++;
            if ((t & 0x1f) == 0x1f) { t = (t << 8) | (d[i] & 0xff); i++; }   // 두 바이트 태그
            if (i >= to) break;
            int len = d[i] & 0xff; i++;
            if (len == 0x81) { len = d[i] & 0xff; i++; }
            else if (len == 0x82) { len = ((d[i] & 0xff) << 8) | (d[i + 1] & 0xff); i += 2; }
            if (i + len > to) len = to - i;
            if (t == want) return java.util.Arrays.copyOfRange(d, i, i + len);
            if (cons) { byte[] x = findTag(d, i, i + len, want); if (x != null) return x; }
            i += len;
        }
        return null;
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02X", x));
        return s.toString();
    }

    static byte[] unhex(String h) {
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    void buzz(int ms) {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {}
    }

    // ── 앱 업데이트 ─────────────────────────────────────
    void checkUpdateQuiet() {
        checkUpdate(false);
        ui.postDelayed(this::checkUpdateQuiet, 3 * 3600_000L);   // 3시간마다
    }

    void checkUpdate(boolean manual) {
        if (updating) return;
        updating = true;
        new Thread(() -> {
            try {
                String v = new String(get(REL + "version.txt"), "UTF-8").trim();
                int code = Integer.parseInt(v.split("\\s+")[0]);
                if (code <= BuildConfig.VERSION_CODE) {
                    if (manual) js("window.onUpdate&&window.onUpdate('latest')");
                    return;
                }
                js("window.onUpdate&&window.onUpdate('downloading')");
                File dir = new File(getCacheDir(), "update");
                dir.mkdirs();
                File f = new File(dir, "BadgeTag.apk");
                try (FileOutputStream o = new FileOutputStream(f)) { o.write(get(REL + "BadgeTag.apk")); }
                ui.post(() -> install(f));
            } catch (Exception e) {
                if (manual) js("window.onUpdate&&window.onUpdate('error')");
            } finally {
                updating = false;
            }
        }).start();
    }

    void install(File f) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            js("window.onUpdate&&window.onUpdate('permission')");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        Uri u = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(u, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    static byte[] get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url + (url.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis()).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        int hops = 0;
        while ((c.getResponseCode() / 100 == 3) && hops++ < 5) {   // 깃허브 → 다운로드 서버로 넘어가는 주소 따라가기
            String loc = c.getHeaderField("Location");
            c.disconnect();
            c = (HttpURLConnection) new URL(loc).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
        }
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    // ── 웹 화면에서 부르는 기능 ─────────────────────────
    class Bridge {
        // 실시간 채널로 보내기 (웹뷰 fetch는 ntfy가 막아서 앱이 직접 보냄) → window.onPub(id, ok)
        @JavascriptInterface public void publish(final String id, final String url, final String body) {
            new Thread(() -> {
                boolean ok = false;
                HttpURLConnection c = null;
                try {
                    URL u = new URL(url);
                    if (!"ntfy.sh".equals(u.getHost()) || !"https".equals(u.getProtocol())) throw new Exception("host");
                    c = (HttpURLConnection) u.openConnection();
                    c.setConnectTimeout(6000); c.setReadTimeout(6000);
                    c.setRequestMethod("POST"); c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
                    byte[] b = body.getBytes("UTF-8");
                    c.getOutputStream().write(b); c.getOutputStream().close();
                    int code = c.getResponseCode();
                    ok = code >= 200 && code < 300;
                    drain(c);   // 응답을 끝까지 읽어야 연결이 재사용돼요 (disconnect 하지 않음)
                } catch (Exception e) { ok = false; if (c != null) c.disconnect(); }
                js("window.onPub&&window.onPub(" + JSONObject.quote(id) + "," + ok + ")");
            }).start();
        }
        @JavascriptInterface public String version() { return BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")"; }
        @JavascriptInterface public int versionCode() { return BuildConfig.VERSION_CODE; }
        @JavascriptInterface public boolean nfcOn() { return nfc != null && nfc.isEnabled(); }
        @JavascriptInterface public String lastRead() { return lastRaw; }
        @JavascriptInterface public void vibrate(int ms) { buzz(Math.max(10, Math.min(ms, 800))); }
        @JavascriptInterface public void checkUpdate() { MainActivity.this.checkUpdate(true); }
        @JavascriptInterface public void reload() { ui.post(MainActivity.this::loadUi); }
        @JavascriptInterface public void openNfcSettings() { ui.post(() -> startActivity(new Intent(Settings.ACTION_NFC_SETTINGS))); }
        @JavascriptInterface public void openHomeSettings() { ui.post(() -> startActivity(new Intent(Settings.ACTION_HOME_SETTINGS))); }
        @JavascriptInterface public void openSettings() { ui.post(() -> startActivity(new Intent(Settings.ACTION_SETTINGS))); }
        /** 엎어두기 모드: 이 화면만 밝기 최소(0.01) / 해제하면 시스템 밝기 따름 */
        @JavascriptInterface public void setDim(boolean on) {
            ui.post(() -> {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = on ? 0.01f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
                getWindow().setAttributes(lp);
            });
        }
        /** 배터리 상태: {"lvl":84,"tmp":31.2,"chg":true,"plug":"usb"} */
        @JavascriptInterface public String battery() {
            try {
                Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (b == null) return "{}";
                int lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1), pl = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                JSONObject o = new JSONObject();
                o.put("lvl", sc > 0 ? Math.round(lvl * 100f / sc) : lvl);
                o.put("tmp", b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0);
                o.put("chg", st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL);
                o.put("plug", pl == BatteryManager.BATTERY_PLUGGED_AC ? "ac" : pl == BatteryManager.BATTERY_PLUGGED_USB ? "usb" : pl == 0 ? "" : "etc");
                return o.toString();
            } catch (Exception e) { return "{}"; }
        }
        @JavascriptInterface public void openBatterySettings() {
            ui.post(() -> { try { startActivity(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY)); } catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); } });
        }
    }
}
