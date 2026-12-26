package com.nasari.navegador;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern IMAGE = Pattern.compile(
            "\\.(jpg|jpeg|png|webp|gif|avif)(\\?|#|$)", Pattern.CASE_INSENSITIVE);

    private static final Pattern MEDIA = Pattern.compile(
            "\\.(mp4|m4v|webm|mkv|mov|flv|3gp|avi|m3u8|mpd)(\\?|#|$)", Pattern.CASE_INSENSITIVE);

    private static final String SCAN_JS =
            "(function(){if(window.__vb)return;window.__vb=1;"
            + "function rep(u,p){try{if(u&&typeof u==='string'&&u.indexOf('data:')!==0)VidBridge.found(String(u),String(location.href),p?1:0);}catch(e){}}"
            + "function chk(u){try{if(u&&/\\.(m3u8|mp4|webm|mpd|m4v|mov)(\\?|#|$)/i.test(String(u)))rep(new URL(String(u),location.href).href,false);}catch(e){}}"
            + "function scan(){try{document.querySelectorAll('video,source,audio').forEach(function(v){var p=v.tagName==='VIDEO'&&!v.paused;rep(v.currentSrc,p);rep(v.src,p);});}catch(e){}}"
            + "['play','playing'].forEach(function(ev){document.addEventListener(ev,function(e){var t=e.target;if(t&&t.tagName){rep(t.currentSrc,true);rep(t.src,true);}},true);});"
            + "['loadedmetadata','loadstart'].forEach(function(ev){document.addEventListener(ev,function(e){var t=e.target;if(t&&t.tagName){rep(t.currentSrc,false);rep(t.src,false);}},true);});"
            + "window.__vbScan=scan;setInterval(scan,2000);"
            + "try{var of=window.fetch;if(of){window.fetch=function(i){try{chk(typeof i==='string'?i:(i&&i.url));}catch(e){}return of.apply(this,arguments);};}}catch(e){}"
            + "try{var oo=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){chk(u);return oo.apply(this,arguments);};}catch(e){}"
            + "})();";

    /** Una pestaña del navegador. */
    private class Tab {
        WebView web;
        volatile String pageUrl = "";
        String title = "";
        volatile boolean sawBlob = false;
        volatile int blocked = 0;
        boolean desktop;
        final Map<String, String> videos = Collections.synchronizedMap(new LinkedHashMap<>());
        final Map<String, Preview.Info> infos = Collections.synchronizedMap(new LinkedHashMap<>());
        final Map<String, Preview.ImageInfo> images = Collections.synchronizedMap(new LinkedHashMap<>());
    }

    private Ui ui;
    private final List<Tab> tabs = new ArrayList<>();
    private Tab current;

    private FrameLayout webBox;
    private EditText urlBar;
    private Button tabsBtn, videosBtn, starBtn;
    private ProgressBar progress;
    private TextView strip;
    private LinearLayout mainLayout;
    private FrameLayout fullscreen;
    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;
    private String mobileUa;

    private volatile int adLevel;
    private volatile boolean blockPopups, blockRedirects, hideBoxes;
    private volatile Set<String> allowSites;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = Ui.get(this);
        loadSettings();
        AdBlocker.init(this);
        buildUi();

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }

        String start = urlFromIntent(getIntent());
        restoreTabs();
        if (tabs.isEmpty()) newTab(null, true);
        if (start != null) newTab(start, true);
        DownloadService.kick(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Ui fresh = Ui.get(this);
        if (fresh.bg != ui.bg) {
            saveTabs();
            recreate();
            return;
        }
        loadSettings();
        updateChrome();
    }

    @Override
    protected void onStop() {
        super.onStop();
        saveTabs();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveTabs();
        CookieManager.getInstance().flush();
    }

    private void loadSettings() {
        adLevel = Prefs.adLevel(this);
        blockPopups = Prefs.bool(this, Prefs.BLOCK_POPUPS, true);
        blockRedirects = Prefs.bool(this, Prefs.BLOCK_REDIRECTS, false);
        hideBoxes = Prefs.bool(this, Prefs.HIDE_BOXES, false);
        allowSites = Prefs.allowSites(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String u = urlFromIntent(intent);
        if (u != null) newTab(u, true);
    }

    private String urlFromIntent(Intent intent) {
        if (intent == null) return null;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null)
            return intent.getData().toString();
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            String t = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null) {
                Matcher m = Pattern.compile("https?://\\S+").matcher(t);
                if (m.find()) return m.group();
            }
        }
        return null;
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    // ---------- Interfaz ----------

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(ui.bg);

        mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(ui.bar);
        bar.setPadding(dp(4), dp(6), dp(4), dp(6));

        Button back = ui.flatButton(this, "‹", ui.text);
        back.setTextSize(24);
        back.setContentDescription("Atrás");
        back.setOnClickListener(v -> { if (current != null && current.web.canGoBack()) current.web.goBack(); });

        urlBar = new EditText(this);
        urlBar.setSingleLine(true);
        urlBar.setHint("Busca o escribe una dirección");
        urlBar.setHintTextColor(ui.muted);
        urlBar.setTextColor(ui.text);
        urlBar.setTextSize(14);
        urlBar.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        urlBar.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlBar.setSelectAllOnFocus(true);
        urlBar.setBackground(Ui.round(ui.field, dp(20)));
        urlBar.setPadding(dp(14), dp(9), dp(14), dp(9));
        urlBar.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                go(urlBar.getText().toString());
                return true;
            }
            return false;
        });

        starBtn = ui.flatButton(this, "☆", ui.text);
        starBtn.setTextSize(22);
        starBtn.setContentDescription("Agregar a favoritos");
        starBtn.setOnClickListener(v -> toggleFavorite());

        tabsBtn = ui.flatButton(this, "1", ui.text);
        tabsBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        tabsBtn.setContentDescription("Pestañas");
        tabsBtn.setOnClickListener(v -> showTabs());

        Button menu = ui.flatButton(this, "⋮", ui.text);
        menu.setTextSize(22);
        menu.setContentDescription("Menú");
        menu.setOnClickListener(this::showMenu);

        bar.addView(back, new LinearLayout.LayoutParams(dp(44), dp(48)));
        bar.addView(urlBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(starBtn, new LinearLayout.LayoutParams(dp(42), dp(48)));
        bar.addView(tabsBtn, new LinearLayout.LayoutParams(dp(44), dp(48)));
        bar.addView(menu, new LinearLayout.LayoutParams(dp(40), dp(48)));

        strip = ui.label(this, "", 12, ui.muted);
        strip.setBackgroundColor(ui.bar);
        strip.setPadding(dp(16), 0, dp(16), dp(6));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(ui.accent));
        progress.setVisibility(View.INVISIBLE);

        webBox = new FrameLayout(this);

        LinearLayout nav = new LinearLayout(this);
        nav.setBackgroundColor(ui.bar);
        nav.setPadding(dp(6), dp(4), dp(6), dp(4));
        videosBtn = ui.accentButton(this, "Medios (0)");
        videosBtn.setOnClickListener(v -> showVideos());
        Button downloads = ui.flatButton(this, "Descargas", ui.text);
        downloads.setOnClickListener(v -> startActivity(new Intent(this, DownloadsActivity.class)));
        Button saved = ui.flatButton(this, "Favoritos", ui.text);
        saved.setOnClickListener(v -> startActivity(new Intent(this, SavedActivity.class)));
        Button settings = ui.flatButton(this, "Ajustes", ui.text);
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0, dp(44), 1.3f);
        vlp.setMargins(dp(2), 0, dp(6), 0);
        nav.addView(videosBtn, vlp);
        nav.addView(downloads, new LinearLayout.LayoutParams(0, dp(44), 1f));
        nav.addView(saved, new LinearLayout.LayoutParams(0, dp(44), 1f));
        nav.addView(settings, new LinearLayout.LayoutParams(0, dp(44), 1f));

        mainLayout.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mainLayout.addView(strip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mainLayout.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
        mainLayout.addView(webBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        mainLayout.addView(nav, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        fullscreen = new FrameLayout(this);
        fullscreen.setBackgroundColor(Color.BLACK);
        fullscreen.setVisibility(View.GONE);

        root.addView(mainLayout, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(fullscreen, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setFitsSystemWindows(true);
        setContentView(root);
        ui.applyWindow(this);
    }

    private String homeHtml() {
        String bg = String.format("#%06X", ui.bg & 0xFFFFFF);
        String tx = String.format("#%06X", ui.text & 0xFFFFFF);
        String ac = String.format("#%06X", ui.accentText & 0xFFFFFF);
        String mu = String.format("#%06X", ui.muted & 0xFFFFFF);
        String cd = String.format("#%06X", ui.card & 0xFFFFFF);
        StringBuilder favs = new StringBuilder();
        for (Db.Page p : Db.get(this).favorites()) {
            String host = AdBlocker.host(p.url);
            String letter = host == null || host.isEmpty() ? "?" : host.replace("www.", "").substring(0, 1).toUpperCase(Locale.ROOT);
            favs.append("<a href='").append(p.url.replace("'", "%27")).append("' style='display:flex;flex-direction:column;align-items:center;gap:6px;text-decoration:none;color:")
                    .append(mu).append(";font-size:12px;width:72px'><span style='width:52px;height:52px;border-radius:16px;background:")
                    .append(ac).append(";color:#fff;display:flex;align-items:center;justify-content:center;font-size:22px;font-weight:700'>")
                    .append(letter).append("</span>").append(escape(host == null ? "" : host.replace("www.", ""))).append("</a>");
        }
        return "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>"
                + "<body style='font-family:sans-serif;background:" + bg + ";color:" + tx + ";padding:20px;margin:0'>"
                + "<h2 style='color:" + ac + "'>NavNas</h2>"
                + "<h3 style='margin:12px 0 8px'>Favoritos</h3>"
                + (favs.length() > 0 ? "<div style='display:flex;flex-wrap:wrap;gap:12px;margin:8px 0 20px'>" + favs + "</div>"
                : "<p style='color:" + mu + ";margin:0 0 20px'>Toca la estrella ☆ junto a la dirección para guardar aquí tus páginas.</p>")
                + "<div style='background:" + cd + ";border-radius:14px;padding:4px 16px'>"
                + "<p>1. Escribe arriba la dirección de la página o compártele el enlace a esta app.</p>"
                + "<p>2. Reproduce el video unos segundos.</p>"
                + "<p>3. Toca <b>Videos</b> abajo, elige el video, la calidad y toca <b>Descargar</b>.</p>"
                + "<p style='color:" + mu + "'>Las descargas siguen aunque cierres la app y se reanudan solas si se corta el internet.</p>"
                + "</div></body></html>";
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void toggleFavorite() {
        if (current == null || !current.pageUrl.startsWith("http")) {
            toast("Abre una página para guardarla en favoritos");
            return;
        }
        boolean fav = Db.get(this).isFavorite(current.pageUrl);
        Db.get(this).setFavorite(current.pageUrl, current.title, !fav);
        toast(fav ? "Quitado de favoritos" : "Guardado en favoritos");
        updateChrome();
    }

    private void updateChrome() {
        if (current == null) return;
        boolean fav = current.pageUrl.startsWith("http") && Db.get(this).isFavorite(current.pageUrl);
        starBtn.setText(fav ? "★" : "☆");
        starBtn.setTextColor(fav ? ui.accentText : ui.text);
        starBtn.setContentDescription(fav ? "Quitar de favoritos" : "Agregar a favoritos");
        tabsBtn.setText(String.valueOf(tabs.size()));
        videosBtn.setText("Medios (" + current.videos.size() + ")");
        if (!urlBar.hasFocus()) urlBar.setText(current.pageUrl.startsWith("http") ? current.pageUrl : "");
        String host = AdBlocker.host(current.pageUrl);
        if (adLevel == 0) strip.setText("Bloqueo de anuncios apagado");
        else if (host != null && allowSites.contains(host)) strip.setText("Bloqueo desactivado en este sitio");
        else strip.setText((adLevel == 2 ? "Modo agresivo" : "Bloqueo estándar") + " · " + current.blocked + " anuncios bloqueados");
    }

    // ---------- Pestañas ----------

    private Tab newTab(String url, boolean select) {
        return newTab(url, select, null);
    }

    private Tab newTab(String url, boolean select, Bundle state) {
        Tab t = new Tab();
        t.desktop = Prefs.bool(this, Prefs.DESKTOP, false);
        t.web = new WebView(this);
        setupWebView(t);
        tabs.add(t);
        boolean restored = false;
        if (state != null) {
            try {
                restored = t.web.restoreState(state) != null;
                if (restored && url != null) t.pageUrl = url;
            } catch (Exception ignored) {
            }
        }
        if (restored) {
            // historial recuperado
        } else if (url != null) t.web.loadUrl(url);
        else t.web.loadDataWithBaseURL(null, homeHtml(), "text/html", "utf-8", null);
        if (select) select(t);
        else updateChrome();
        return t;
    }

    private void select(Tab t) {
        current = t;
        webBox.removeAllViews();
        ViewGroup parent = (ViewGroup) t.web.getParent();
        if (parent != null) parent.removeView(t.web);
        webBox.addView(t.web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        for (Tab o : tabs) {
            if (o == t) o.web.onResume();
            else o.web.onPause();
        }
        updateChrome();
    }

    private void closeTab(Tab t) {
        int idx = tabs.indexOf(t);
        tabs.remove(t);
        webBox.removeView(t.web);
        t.web.destroy();
        if (tabs.isEmpty()) newTab(null, true);
        else if (t == current) select(tabs.get(Math.max(0, idx - 1)));
        else updateChrome();
    }

    private java.io.File tabsDir() {
        java.io.File d = new java.io.File(getFilesDir(), "pestanas");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** Guarda las pestañas abiertas con su historial de atrás/adelante. */
    private void saveTabs() {
        JSONArray a = new JSONArray();
        java.io.File dir = tabsDir();
        java.io.File[] old = dir.listFiles();
        if (old != null) for (java.io.File f : old) f.delete();
        int n = 0;
        for (Tab t : tabs) {
            if (!t.pageUrl.startsWith("http")) continue;
            a.put(t.pageUrl);
            try {
                Bundle b = new Bundle();
                t.web.saveState(b);
                android.os.Parcel p = android.os.Parcel.obtain();
                b.writeToParcel(p, 0);
                byte[] bytes = p.marshall();
                p.recycle();
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(dir, n + ".bin"))) {
                    out.write(bytes);
                }
            } catch (Exception ignored) {
            }
            n++;
        }
        Prefs.get(this).edit().putString("pestanas", a.toString())
                .putInt("pestana_actual", Math.max(0, tabs.indexOf(current))).apply();
    }

    private Bundle readState(int i) {
        java.io.File f = new java.io.File(tabsDir(), i + ".bin");
        if (!f.exists()) return null;
        try {
            byte[] bytes = java.nio.file.Files.readAllBytes(f.toPath());
            android.os.Parcel p = android.os.Parcel.obtain();
            p.unmarshall(bytes, 0, bytes.length);
            p.setDataPosition(0);
            Bundle b = p.readBundle(getClassLoader());
            p.recycle();
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    private void restoreTabs() {
        try {
            JSONArray a = new JSONArray(Prefs.get(this).getString("pestanas", "[]"));
            for (int i = 0; i < a.length(); i++) newTab(a.getString(i), false, readState(i));
            if (!tabs.isEmpty()) {
                int cur = Prefs.get(this).getInt("pestana_actual", 0);
                select(tabs.get(Math.min(cur, tabs.size() - 1)));
            }
        } catch (Exception ignored) {
        }
    }

    private void showTabs() {
        Context dc = ui.dialogContext(this);
        ScrollView scroll = new ScrollView(dc);
        LinearLayout list = new LinearLayout(dc);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), dp(8), dp(12), dp(8));
        scroll.addView(list);
        final AlertDialog[] holder = new AlertDialog[1];
        for (final Tab t : tabs) {
            LinearLayout row = new LinearLayout(dc);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(8), dp(4), dp(8));
            row.setBackground(Ui.round(t == current ? ui.field : Color.TRANSPARENT, dp(12)));
            LinearLayout col = new LinearLayout(dc);
            col.setOrientation(LinearLayout.VERTICAL);
            String host = AdBlocker.host(t.pageUrl);
            TextView title = new TextView(dc);
            title.setText(t.title.isEmpty() ? (host != null ? host : "Inicio") : t.title);
            title.setTextSize(15);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView sub = new TextView(dc);
            sub.setText((host != null ? host : "Página de inicio") + (t.videos.isEmpty() ? "" : " · " + t.videos.size() + " video(s)"));
            sub.setTextSize(12);
            sub.setAlpha(0.7f);
            col.addView(title);
            col.addView(sub);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView close = new TextView(dc);
            close.setText("✕");
            close.setTextSize(18);
            close.setGravity(Gravity.CENTER);
            close.setContentDescription("Cerrar pestaña");
            close.setOnClickListener(v -> {
                closeTab(t);
                holder[0].dismiss();
                if (tabs.size() > 1) showTabs();
            });
            row.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
            row.setOnClickListener(v -> {
                select(t);
                holder[0].dismiss();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(4);
            list.addView(row, lp);
        }
        holder[0] = ui.dialog(this).setTitle(tabs.size() + " pestaña(s)").setView(scroll)
                .setPositiveButton("Nueva pestaña", (d, w) -> newTab(null, true))
                .setNeutralButton("Cerrar todas", (d, w) -> {
                    for (Tab t : new ArrayList<>(tabs)) {
                        tabs.remove(t);
                        t.web.destroy();
                    }
                    webBox.removeAllViews();
                    newTab(null, true);
                })
                .setNegativeButton("Volver", null)
                .show();
    }

    // ---------- WebView ----------

    private boolean siteAllowed(Tab t) {
        String h = AdBlocker.host(t.pageUrl);
        return h != null && allowSites.contains(h);
    }

    private void setupWebView(final Tab t) {
        WebView web = t.web;
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        if (mobileUa == null) mobileUa = s.getUserAgentString();
        if (t.desktop) s.setUserAgentString(DESKTOP_UA);

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.addJavascriptInterface(new Bridge(t), "VidBridge");
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(web, SCAN_JS, Collections.singleton("*"));
            } catch (Exception ignored) {
            }
        }

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String u = request.getUrl().toString();
                String scheme = request.getUrl().getScheme();
                if (scheme == null || !(scheme.equals("http") || scheme.equals("https"))) return true;
                boolean allowed = siteAllowed(t);
                if (!allowed && AdBlocker.isAd(u, adLevel)) {
                    t.blocked++;
                    toast("Anuncio bloqueado");
                    updateIfCurrent(t);
                    return true;
                }
                if (!allowed && blockRedirects && adLevel > 0 && request.isForMainFrame() && !request.hasGesture()
                        && !request.isRedirect() && t.pageUrl.startsWith("http")) {
                    String from = AdBlocker.baseDomain(AdBlocker.host(t.pageUrl));
                    String to = AdBlocker.baseDomain(AdBlocker.host(u));
                    if (!from.equals(to)) {
                        t.blocked++;
                        toast("Redirección a " + to + " bloqueada");
                        updateIfCurrent(t);
                        return true;
                    }
                }
                return false;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String u = request.getUrl().toString();
                if (adLevel > 0 && !siteAllowed(t) && AdBlocker.isAd(u, adLevel)) {
                    t.blocked++;
                    updateIfCurrent(t);
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                String path = request.getUrl().getPath();
                if (MEDIA.matcher(path == null ? "" : path).find() || MEDIA.matcher(u).find()) addVideo(t, u, false);
                else if (IMAGE.matcher(path == null ? "" : path).find()) addImage(t, u, 0, 0);
                return null;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (url != null && !url.startsWith("data:") && !url.equals(t.pageUrl)) {
                    t.pageUrl = url;
                    t.videos.clear();
                    t.infos.clear();
                    t.images.clear();
                    t.sawBlob = false;
                    t.blocked = 0;
                }
                if (t == current) {
                    progress.setVisibility(View.VISIBLE);
                    updateChrome();
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url != null && url.startsWith("http")) {
                    t.pageUrl = url;
                    String title = view.getTitle();
                    if (title != null) t.title = title;
                    Db.get(MainActivity.this).addHistory(url, t.title);
                    CookieManager.getInstance().flush(); // guarda la sesión de la página en el teléfono
                }
                view.evaluateJavascript(SCAN_JS, null);
                if (hideBoxes && adLevel > 0 && !siteAllowed(t)) {
                    view.evaluateJavascript("(function(){var s=document.createElement('style');s.textContent="
                            + JSONObject.quote(AdBlocker.HIDE_CSS) + ";(document.head||document.documentElement).appendChild(s);})();", null);
                }
                updateIfCurrent(t);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (t != current) return;
                progress.setProgress(newProgress);
                progress.setVisibility(newProgress < 100 ? View.VISIBLE : View.INVISIBLE);
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                t.title = title == null ? "" : title;
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
                if (blockPopups || !isUserGesture) {
                    if (t == current) toast("Ventana emergente bloqueada");
                    return false;
                }
                Tab nt = newTab(null, true);
                WebView.WebViewTransport tr = (WebView.WebViewTransport) resultMsg.obj;
                tr.setWebView(nt.web);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customCallback = callback;
                fullscreen.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                fullscreen.setVisibility(View.VISIBLE);
                mainLayout.setVisibility(View.GONE);
                WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.hide(WindowInsets.Type.systemBars());
                    c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            }

            @Override
            public void onHideCustomView() {
                exitFullscreen();
            }
        });

        web.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            String name = URLUtil.guessFileName(url, contentDisposition, mimetype);
            downloadSheet(t, url, name);
        });

        web.setOnLongClickListener(v -> {
            WebView.HitTestResult r = web.getHitTestResult();
            int type = r.getType();
            final String extra = r.getExtra();
            if (type == WebView.HitTestResult.IMAGE_TYPE) {
                if (extra == null || !extra.startsWith("http")) return false;
                linkMenu(t, null, extra);
                return true;
            }
            if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                android.os.Message msg = new android.os.Handler(android.os.Looper.getMainLooper(), m -> {
                    String img = m.getData().getString("url");
                    linkMenu(t, extra, img != null && img.startsWith("http") ? img : null);
                    return true;
                }).obtainMessage();
                web.requestImageRef(msg);
                return true;
            }
            if (type != WebView.HitTestResult.SRC_ANCHOR_TYPE) return false;
            if (extra == null || !extra.startsWith("http")) return false;
            linkMenu(t, extra, null);
            return true;
        });
    }

    /** Menú al mantener presionado un enlace y/o una imagen. */
    private void linkMenu(final Tab t, final String link, final String img) {
        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        if (img != null) {
            opts.add("Descargar imagen");
            acts.add(() -> {
                enqueueImage(t, img, suggestedName(t) + " imagen");
                toast("Descargando imagen. Mírala en Descargas.");
            });
            opts.add("Abrir imagen en pestaña nueva");
            acts.add(() -> newTab(img, true));
        }
        if (link != null) {
            opts.add("Abrir enlace en pestaña nueva");
            acts.add(() -> newTab(link, true));
            opts.add("Abrir enlace en segundo plano");
            acts.add(() -> {
                newTab(link, false);
                toast("Abierta en segundo plano");
            });
            opts.add("Copiar enlace");
            acts.add(() -> copy(link));
            if (MEDIA.matcher(link).find()) {
                opts.add("Descargar este video");
                acts.add(() -> downloadSheet(t, link, null));
            }
        }
        if (img != null && link == null) {
            opts.add("Copiar enlace de la imagen");
            acts.add(() -> copy(img));
        }
        ui.dialog(this).setTitle(link != null ? link : img)
                .setItems(opts.toArray(new String[0]), (d, w) -> acts.get(w).run()).show();
    }

    private void addImage(Tab t, String url, int w, int h) {
        if (url == null || !url.startsWith("http")) return;
        Preview.ImageInfo i = t.images.get(url);
        if (i == null) {
            if (t.images.size() >= 400) return;
            i = new Preview.ImageInfo(url, t.pageUrl);
            t.images.put(url, i);
        }
        if (w > 0 && h > 0 && i.width <= 0) {
            i.width = w;
            i.height = h;
        }
    }

    private void enqueueImage(Tab t, String url, String name) {
        Db.get(this).add(url, t.pageUrl, t.web.getSettings().getUserAgentString(), name, Db.KIND_FILE, false, false);
        DownloadService.kick(this);
    }

    private void updateIfCurrent(Tab t) {
        if (t == current) runOnUiThread(this::updateChrome);
    }

    private void exitFullscreen() {
        if (customView == null) return;
        fullscreen.removeView(customView);
        fullscreen.setVisibility(View.GONE);
        mainLayout.setVisibility(View.VISIBLE);
        customView = null;
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) c.show(WindowInsets.Type.systemBars());
        if (customCallback != null) customCallback.onCustomViewHidden();
        customCallback = null;
    }

    private class Bridge {
        private final Tab tab;

        Bridge(Tab tab) {
            this.tab = tab;
        }

        @JavascriptInterface
        public void found(String url, String page, int playing) {
            if (url == null) return;
            if (url.startsWith("blob:")) {
                tab.sawBlob = true;
                return;
            }
            if (!url.startsWith("http")) return;
            if (AdBlocker.isAd(url, adLevel)) return;
            addVideo(tab, url, playing == 1);
        }
    }

    private void addVideo(Tab t, String url, boolean playing) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.matches(".*\\.(ts|m4s|aac|vtt|srt|jpg|jpeg|png|gif|webp)(\\?.*)?$")) return;
        Preview.Info existing = t.infos.get(url);
        if (existing != null) {
            if (playing && !existing.playing) {
                existing.playing = true;
                if (videosRefresh != null) runOnUiThread(videosRefresh);
            }
            return;
        }
        t.videos.put(url, t.pageUrl);
        Preview.Info info = new Preview.Info(url, t.pageUrl);
        info.playing = playing;
        t.infos.put(url, info);
        updateIfCurrent(t);
        if (videosRefresh != null) runOnUiThread(videosRefresh);
    }

    private void go(String input) {
        String text = input.trim();
        if (text.isEmpty() || current == null) return;
        String url;
        if (text.matches("(?i)^https?://.*")) url = text;
        else if (!text.contains(" ") && text.contains(".")) url = "https://" + text;
        else url = "https://duckduckgo.com/?q=" + Uri.encode(text);
        urlBar.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(urlBar.getWindowToken(), 0);
        current.web.requestFocus();
        current.web.loadUrl(url);
    }

    // ---------- Videos encontrados y descargas ----------

    private static String label(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        String type = lower.contains(".m3u8") ? "[HLS] " : lower.contains(".mpd") ? "[DASH] " : "[Archivo] ";
        Uri u = Uri.parse(url);
        String last = u.getLastPathSegment();
        String host = u.getHost() == null ? "" : u.getHost();
        return type + (last == null ? "" : last) + "\n" + host;
    }

    private String suggestedName(Tab t) {
        String title = t.title == null ? "" : t.title.trim();
        if (title.isEmpty() || title.startsWith("http")) {
            return "video_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        }
        return Storage.safeName(title);
    }

    private Runnable videosRefresh;

    private static String kindLabel(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains(".m3u8")) return "Transmisión HLS";
        if (lower.contains(".mpd")) return "DASH (no se puede bajar)";
        for (String e : new String[]{"mp4", "webm", "mkv", "mov", "m4v", "3gp", "flv", "avi"})
            if (lower.contains("." + e)) return e.toUpperCase(Locale.ROOT);
        return "Video";
    }

    /** Videos a mostrar: sin las calidades sueltas de un mismo video y, si se pide, sin clips cortos. */
    private List<Preview.Info> visibleVideos(Tab t, boolean showShort, int[] hiddenShort) {
        List<Preview.Info> all;
        synchronized (t.infos) {
            all = new ArrayList<>(t.infos.values());
        }
        java.util.Set<String> variants = new java.util.HashSet<>();
        for (Preview.Info i : all) variants.addAll(i.variantUrls);
        List<Preview.Info> out = new ArrayList<>();
        int shorts = 0;
        for (Preview.Info i : all) {
            if (variants.contains(i.url)) continue;
            int minKb = Prefs.get(this).getInt("min_kb_video", 50);
            boolean tiny = minKb > 0 && i.done && i.sizeBytes > 0 && i.sizeBytes < minKb * 1024L;
            boolean noImage = i.done && i.thumb == null;
            if (tiny || noImage) {
                shorts++;
                if (!showShort) continue;
            }
            out.add(i);
        }
        hiddenShort[0] = shorts;
        out.sort((x, y) -> {
            if (x.playing != y.playing) return x.playing ? -1 : 1;
            boolean xt = x.thumb != null, yt = y.thumb != null;
            if (xt != yt) return xt ? -1 : 1;
            if (x.done != y.done) return x.done ? -1 : 1;
            if (x.durationMs != y.durationMs) return Long.compare(y.durationMs, x.durationMs);
            return Long.compare(y.foundAt, x.foundAt);
        });
        return out;
    }

    /** Cuadro de miniatura con botón de reproducir y duración. */
    private FrameLayout thumbBox(Context dc, Preview.Info info, int wDp, int hDp) {
        FrameLayout f = new FrameLayout(dc);
        f.setBackground(Ui.round(0xFF111418, dp(8)));
        f.setClipToOutline(true);
        android.widget.ImageView img = new android.widget.ImageView(dc);
        img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        if (info.thumb != null) img.setImageBitmap(info.thumb);
        f.addView(img, new FrameLayout.LayoutParams(dp(wDp), dp(hDp)));
        TextView play = new TextView(dc);
        play.setText(info.done ? "▶" : "…");
        play.setTextColor(Color.WHITE);
        play.setTextSize(18);
        play.setGravity(Gravity.CENTER);
        play.setBackground(Ui.round(0x66000000, dp(18)));
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(dp(36), dp(36));
        plp.gravity = Gravity.CENTER;
        f.addView(play, plp);
        if (info.durationMs > 0) {
            TextView d = new TextView(dc);
            d.setText(Preview.duration(info.durationMs));
            d.setTextColor(Color.WHITE);
            d.setTextSize(11);
            d.setPadding(dp(4), dp(1), dp(4), dp(1));
            d.setBackground(Ui.round(0xB3000000, dp(4)));
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.gravity = Gravity.BOTTOM | Gravity.END;
            dlp.setMargins(0, 0, dp(4), dp(4));
            f.addView(d, dlp);
        }
        f.setContentDescription("Ver vista previa");
        return f;
    }

    private void showVideos() {
        if (current == null) return;
        final Tab t = current;
        if (t.infos.isEmpty()) {
            String msg = "Todavía no encontré videos en esta página.\n\nDale play al video unos segundos y vuelve a tocar este botón.";
            if (t.sawBlob) msg += "\n\nEsta página reproduce el video por partes. Si no aparece nada, prueba \"Modo escritorio\" en el menú ⋮.";
            ui.dialog(this).setTitle("Videos").setMessage(msg).setPositiveButton("OK", null)
                    .setNeutralButton("Ver imágenes", (d, w) -> showImages(t)).show();
            return;
        }
        final Context dc = ui.dialogContext(this);
        final String ua = t.web.getSettings().getUserAgentString();
        final boolean[] showShort = {false};
        final int[] hidden = {0};
        final List<Preview.Info> rows = new ArrayList<>();

        LinearLayout outer = new LinearLayout(dc);
        outer.setOrientation(LinearLayout.VERTICAL);
        final AlertDialog[] holder = new AlertDialog[1];
        outer.addView(mediaTabs(dc, true, () -> {
            holder[0].dismiss();
            showImages(t);
        }));
        final Runnable[] refreshRef = new Runnable[1];
        outer.addView(filterRow(dc, new String[]{"min_kb_video"}, new int[]{50}, new String[]{"KB"},
                () -> { if (refreshRef[0] != null) refreshRef[0].run(); }));
        ScrollView scroll = new ScrollView(dc);
        final LinearLayout list = new LinearLayout(dc);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), dp(4), dp(12), dp(4));
        scroll.addView(list);
        outer.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView shortToggle = new TextView(dc);
        shortToggle.setTextColor(ui.accentText);
        shortToggle.setTextSize(14);
        shortToggle.setGravity(Gravity.CENTER_VERTICAL);
        shortToggle.setPadding(dp(24), 0, dp(24), 0);
        shortToggle.setMinHeight(dp(44));
        outer.addView(shortToggle);

        final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                if (holder[0] == null || !holder[0].isShowing()) return;
                rows.clear();
                rows.addAll(visibleVideos(t, showShort[0], hidden));
                list.removeAllViews();
                for (final Preview.Info info : rows) {
                    Preview.probe(MainActivity.this, info, ua, this);
                    LinearLayout row = new LinearLayout(dc);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(6), dp(8), dp(6), dp(8));
                    FrameLayout thumb = thumbBox(dc, info, 120, 68);
                    thumb.setOnClickListener(v -> previewDialog(t, info));
                    row.addView(thumb);
                    LinearLayout col = new LinearLayout(dc);
                    col.setOrientation(LinearLayout.VERTICAL);
                    col.setPadding(dp(12), 0, 0, 0);
                    if (info.playing) {
                        TextView chip = new TextView(dc);
                        chip.setText("Reproduciendo ahora");
                        chip.setTextSize(11);
                        chip.setTextColor(ui.onAccent);
                        chip.setPadding(dp(6), dp(1), dp(6), dp(1));
                        chip.setBackground(Ui.round(ui.accent, dp(4)));
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        clp.bottomMargin = dp(3);
                        col.addView(chip, clp);
                    }
                    TextView main = new TextView(dc);
                    main.setText(info.summary());
                    main.setTextSize(15);
                    main.setTypeface(null, android.graphics.Typeface.BOLD);
                    col.addView(main);
                    TextView sub = new TextView(dc);
                    String host = AdBlocker.host(info.url);
                    sub.setText(kindLabel(info.url) + (host != null ? " · " + host : ""));
                    sub.setTextSize(12);
                    sub.setAlpha(0.7f);
                    sub.setSingleLine(true);
                    sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    col.addView(sub);
                    row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    row.setOnClickListener(v -> {
                        holder[0].dismiss();
                        downloadSheet(t, info.url, null);
                    });
                    list.addView(row);
                }
                if (rows.isEmpty()) {
                    TextView msg = new TextView(dc);
                    msg.setText("Buscando videos en esta página…\n\nSi el video que buscas no aparece, dale play otra vez unos segundos.");
                    msg.setPadding(dp(12), dp(16), dp(12), dp(16));
                    list.addView(msg);
                }
                holder[0].setTitle(rows.size() == 1 ? "1 video en esta página" : rows.size() + " videos en esta página");
                if (hidden[0] > 0 || showShort[0]) {
                    shortToggle.setVisibility(View.VISIBLE);
                    shortToggle.setText(showShort[0] ? "Volver a ocultar"
                            : "Mostrar " + hidden[0] + " oculto(s): sin imagen o bajo el mínimo");
                } else {
                    shortToggle.setVisibility(View.GONE);
                }
                android.widget.Button all = holder[0].getButton(AlertDialog.BUTTON_POSITIVE);
                if (all != null) all.setVisibility(rows.size() > 1 ? View.VISIBLE : View.GONE);
            }
        };
        shortToggle.setOnClickListener(v -> {
            showShort[0] = !showShort[0];
            refresh.run();
        });
        holder[0] = ui.dialog(this).setTitle("Videos en esta página").setView(outer)
                .setPositiveButton("Descargar todos", (d, w) -> {
                    List<String> urls = new ArrayList<>();
                    for (Preview.Info i : rows) urls.add(i.url);
                    downloadAll(t, urls);
                })
                .setNegativeButton("Cerrar", null)
                .setNeutralButton("Reiniciar", null)
                .create();
        holder[0].setOnDismissListener(d -> videosRefresh = null);
        refreshRef[0] = refresh;
        holder[0].show();
        holder[0].getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            resetVideos(t);
            showShort[0] = false;
            refresh.run();
            toast("Lista reiniciada, buscando de nuevo…");
        });
        videosRefresh = refresh;
        refresh.run();
    }

    /** Pestañas Videos | Imágenes arriba del panel de medios. */
    private LinearLayout mediaTabs(Context dc, boolean videosActive, Runnable switchOther) {
        LinearLayout bar = new LinearLayout(dc);
        bar.setPadding(dp(16), dp(4), dp(16), dp(4));
        String[] names = {"Videos", "Imágenes"};
        for (int i = 0; i < 2; i++) {
            boolean active = (i == 0) == videosActive;
            Button b = ui.flatButton(dc, names[i], active ? ui.onAccent : ui.text);
            b.setBackground(Ui.round(active ? ui.accent : ui.field, dp(10)));
            if (!active) b.setOnClickListener(v -> switchOther.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            bar.addView(b, lp);
        }
        return bar;
    }

    /** Fila "Ocultar menores de [ ] KB o [ ] px" con valores libres que se recuerdan. */
    private LinearLayout filterRow(Context dc, String[] keys, int[] defs, String[] units, Runnable onChange) {
        LinearLayout row = new LinearLayout(dc);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(20), dp(2), dp(20), dp(2));
        TextView lead = new TextView(dc);
        lead.setText("Ocultar menores de");
        lead.setTextSize(13);
        row.addView(lead);
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            if (i > 0) {
                TextView or = new TextView(dc);
                or.setText(" o");
                or.setTextSize(13);
                row.addView(or);
            }
            EditText f = new EditText(dc);
            f.setInputType(InputType.TYPE_CLASS_NUMBER);
            f.setSingleLine(true);
            f.setTextSize(14);
            f.setGravity(Gravity.CENTER);
            f.setText(String.valueOf(Prefs.get(this).getInt(key, defs[i])));
            f.setSelectAllOnFocus(true);
            f.setContentDescription("Mínimo en " + units[i]);
            f.addTextChangedListener(new android.text.TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence c, int a, int b, int d) {
                }

                @Override
                public void onTextChanged(CharSequence c, int a, int b, int d) {
                }

                @Override
                public void afterTextChanged(android.text.Editable e) {
                    int v = 0;
                    try {
                        v = Integer.parseInt(e.toString().trim());
                    } catch (Exception ignored) {
                    }
                    Prefs.get(MainActivity.this).edit().putInt(key, Math.max(0, v)).apply();
                    onChange.run();
                }
            });
            row.addView(f, new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView u = new TextView(dc);
            u.setText(units[i]);
            u.setTextSize(13);
            row.addView(u);
        }
        return row;
    }

    private static final String IMAGES_JS =
            "(function(){var a=[];try{document.querySelectorAll('img').forEach(function(i){var u=i.currentSrc||i.src;"
            + "if(u&&u.indexOf('http')===0)a.push([u,i.naturalWidth||0,i.naturalHeight||0]);});}catch(e){}"
            + "return JSON.stringify(a.slice(0,400));})()";

    /** Cuadrícula con las imágenes de la página para elegir cuáles bajar. */
    private void showImages(final Tab t) {
        final Context dc = ui.dialogContext(this);
        final String ua = t.web.getSettings().getUserAgentString();
        final boolean[] showHidden = {false};
        final List<Preview.ImageInfo> visible = new ArrayList<>();

        LinearLayout outer = new LinearLayout(dc);
        outer.setOrientation(LinearLayout.VERTICAL);
        final AlertDialog[] holder = new AlertDialog[1];
        outer.addView(mediaTabs(dc, false, () -> {
            holder[0].dismiss();
            showVideos();
        }));
        final Runnable[] refreshRef = new Runnable[1];
        outer.addView(filterRow(dc, new String[]{"min_kb_img", "min_px_img"}, new int[]{10, 100}, new String[]{"KB", "px"},
                () -> { if (refreshRef[0] != null) refreshRef[0].run(); }));
        ScrollView scroll = new ScrollView(dc);
        final LinearLayout grid = new LinearLayout(dc);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(12), dp(4), dp(12), dp(4));
        scroll.addView(grid);
        outer.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView toggle = new TextView(dc);
        toggle.setTextColor(ui.accentText);
        toggle.setMinHeight(dp(44));
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setPadding(dp(24), 0, dp(24), 0);
        outer.addView(toggle);

        final int cell = dp(92);
        final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                if (holder[0] == null || !holder[0].isShowing()) return;
                List<Preview.ImageInfo> all;
                synchronized (t.images) {
                    all = new ArrayList<>(t.images.values());
                }
                visible.clear();
                int minKbImg = Prefs.get(MainActivity.this).getInt("min_kb_img", 10);
                int minPxImg = Prefs.get(MainActivity.this).getInt("min_px_img", 100);
                int hidden = 0, selected = 0, loading = 0;
                for (Preview.ImageInfo i : all) {
                    Preview.probeImage(i, ua, this);
                    if (!i.done) loading++;
                    if (i.hidden(minKbImg, minPxImg)) {
                        hidden++;
                        i.selected = false;
                        if (!showHidden[0]) continue;
                    }
                    if (!i.done) continue;
                    visible.add(i);
                    if (i.selected) selected++;
                }
                grid.removeAllViews();
                LinearLayout row = null;
                for (int k = 0; k < visible.size(); k++) {
                    if (k % 3 == 0) {
                        row = new LinearLayout(dc);
                        grid.addView(row);
                    }
                    final Preview.ImageInfo info = visible.get(k);
                    FrameLayout f = new FrameLayout(dc);
                    f.setBackground(Ui.round(0xFF111418, dp(8)));
                    f.setClipToOutline(true);
                    android.widget.ImageView img = new android.widget.ImageView(dc);
                    img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                    if (info.thumb != null) img.setImageBitmap(info.thumb);
                    f.addView(img, new FrameLayout.LayoutParams(cell, cell));
                    TextView size = new TextView(dc);
                    size.setText(info.bytes > 0 ? Ui.size(info.bytes) : (info.width > 0 ? info.width + "×" + info.height : ""));
                    size.setTextColor(Color.WHITE);
                    size.setTextSize(10);
                    size.setPadding(dp(4), dp(1), dp(4), dp(1));
                    size.setBackground(Ui.round(0xB3000000, dp(4)));
                    FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    slp.gravity = Gravity.BOTTOM | Gravity.START;
                    slp.setMargins(dp(4), 0, 0, dp(4));
                    f.addView(size, slp);
                    TextView check = new TextView(dc);
                    check.setText(info.selected ? "✓" : "");
                    check.setGravity(Gravity.CENTER);
                    check.setTextColor(ui.onAccent);
                    check.setTextSize(14);
                    android.graphics.drawable.GradientDrawable ring = Ui.round(info.selected ? ui.accent : 0x55000000, dp(12));
                    ring.setStroke(dp(2), Color.WHITE);
                    check.setBackground(ring);
                    FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(24), dp(24));
                    clp.gravity = Gravity.TOP | Gravity.END;
                    clp.setMargins(0, dp(4), dp(4), 0);
                    f.addView(check, clp);
                    f.setContentDescription(info.selected ? "Imagen seleccionada" : "Imagen");
                    final Runnable self = this;
                    f.setOnClickListener(v -> {
                        info.selected = !info.selected;
                        self.run();
                    });
                    f.setOnLongClickListener(v -> {
                        imagePreview(t, info);
                        return true;
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cell, cell);
                    lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                    row.addView(f, lp);
                }
                if (visible.isEmpty()) {
                    TextView msg = new TextView(dc);
                    msg.setText(loading > 0 ? "Buscando imágenes…" : "No encontré imágenes grandes en esta página.");
                    msg.setPadding(dp(8), dp(16), dp(8), dp(16));
                    grid.addView(msg);
                }
                holder[0].setTitle(visible.size() + " imagen(es)" + (loading > 0 ? " · analizando " + loading : ""));
                toggle.setVisibility(hidden > 0 || showHidden[0] ? View.VISIBLE : View.GONE);
                toggle.setText(showHidden[0] ? "Volver a ocultar" : "Mostrar " + hidden + " oculta(s): no cargaron o bajo el mínimo");
                Button dl = holder[0].getButton(AlertDialog.BUTTON_POSITIVE);
                if (dl != null) {
                    dl.setText(selected > 0 ? "Descargar (" + selected + ")" : "Descargar");
                    dl.setEnabled(selected > 0);
                }
                Button all2 = holder[0].getButton(AlertDialog.BUTTON_NEUTRAL);
                if (all2 != null) all2.setText(selected == visible.size() && selected > 0 ? "Ninguna" : "Todas");
            }
        };
        toggle.setOnClickListener(v -> {
            showHidden[0] = !showHidden[0];
            refresh.run();
        });
        holder[0] = ui.dialog(this).setTitle("Imágenes").setView(outer)
                .setPositiveButton("Descargar", null)
                .setNeutralButton("Todas", null)
                .setNegativeButton("Cerrar", null)
                .create();
        holder[0].setOnDismissListener(d -> imagesRefresh = null);
        refreshRef[0] = refresh;
        holder[0].show();
        holder[0].getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            boolean allSel = true;
            for (Preview.ImageInfo i : visible) if (!i.selected) allSel = false;
            for (Preview.ImageInfo i : visible) i.selected = !allSel;
            refresh.run();
        });
        holder[0].getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String base = suggestedName(t);
            int n = 0;
            for (Preview.ImageInfo i : visible) {
                if (!i.selected) continue;
                n++;
                enqueueImage(t, i.url, base + " imagen " + n);
                i.selected = false;
            }
            toast(n + " imagen(es) en camino. Míralas en Descargas.");
            holder[0].dismiss();
        });
        imagesRefresh = refresh;
        refresh.run();
        t.web.evaluateJavascript(IMAGES_JS, value -> {
            try {
                Object o = new org.json.JSONTokener(value).nextValue();
                JSONArray a = new JSONArray(o instanceof String ? (String) o : "[]");
                for (int i = 0; i < a.length(); i++) {
                    JSONArray e = a.getJSONArray(i);
                    addImage(t, e.getString(0), e.optInt(1), e.optInt(2));
                }
            } catch (Exception ignored) {
            }
            refresh.run();
        });
    }

    private Runnable imagesRefresh;

    /** Ver una imagen en grande antes de bajarla. */
    private void imagePreview(final Tab t, final Preview.ImageInfo info) {
        Context dc = ui.dialogContext(this);
        android.widget.ImageView img = new android.widget.ImageView(dc);
        img.setAdjustViewBounds(true);
        img.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        img.setBackgroundColor(Color.BLACK);
        img.setMaxHeight((int) (getResources().getDisplayMetrics().heightPixels * 0.6f));
        if (info.thumb != null) img.setImageBitmap(info.thumb);
        Preview.loadFull(info, t.web.getSettings().getUserAgentString(), img);
        String meta = (info.width > 0 ? info.width + " × " + info.height : "") + (info.bytes > 0 ? " · " + Ui.size(info.bytes) : "");
        ui.dialog(this).setTitle(meta.isEmpty() ? "Imagen" : meta).setView(img)
                .setPositiveButton("Descargar", (d, w) -> {
                    enqueueImage(t, info.url, suggestedName(t) + " imagen");
                    toast("Descargando imagen. Mírala en Descargas.");
                })
                .setNegativeButton("Cerrar", null).show();
    }

    /** Borra lo acumulado (menos lo que se está reproduciendo) y vuelve a buscar en la página actual. */
    private void resetVideos(Tab t) {
        synchronized (t.infos) {
            java.util.Iterator<Map.Entry<String, Preview.Info>> it = t.infos.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Preview.Info> e = it.next();
                if (!e.getValue().playing) {
                    it.remove();
                    t.videos.remove(e.getKey());
                }
            }
        }
        t.images.clear();
        t.web.evaluateJavascript("window.__vbScan&&window.__vbScan()", null);
        updateChrome();
    }

    /** Ventana con la vista previa del video antes de bajarlo. */
    private void previewDialog(final Tab t, final Preview.Info info) {
        final Context dc = ui.dialogContext(this);
        final String ua = t.web.getSettings().getUserAgentString();
        LinearLayout box = new LinearLayout(dc);
        box.setOrientation(LinearLayout.VERTICAL);
        final FrameLayout frame = new FrameLayout(dc);
        frame.setBackgroundColor(Color.BLACK);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int fw = (int) (screenW * 0.85f);
        int fh = info.width > 0 && info.height > 0 ? fw * info.height / info.width : fw * 9 / 16;
        fh = Math.min(fh, (int) (screenH * 0.55f));
        final android.widget.VideoView vv = new android.widget.VideoView(dc);
        FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        vlp.gravity = Gravity.CENTER;
        frame.addView(vv, vlp);
        final TextView loading = new TextView(dc);
        loading.setText("Cargando vista previa…");
        loading.setTextColor(Color.WHITE);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.gravity = Gravity.CENTER;
        frame.addView(loading, llp);
        box.addView(frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, fh));
        TextView meta = new TextView(dc);
        meta.setText(info.summary() + " · " + kindLabel(info.url));
        meta.setPadding(dp(20), dp(10), dp(20), 0);
        box.addView(meta);

        android.widget.MediaController mc = new android.widget.MediaController(dc);
        mc.setAnchorView(frame);
        vv.setMediaController(mc);
        vv.setOnPreparedListener(mp -> {
            loading.setVisibility(View.GONE);
            int w = mp.getVideoWidth(), h = mp.getVideoHeight();
            int bw = frame.getWidth(), bh = frame.getHeight();
            if (w > 0 && h > 0 && bw > 0 && bh > 0) {
                int vw2 = bw, vh2 = bh;
                if ((long) bw * h > (long) bh * w) vw2 = (int) ((long) bh * w / h);
                else vh2 = (int) ((long) bw * h / w);
                FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(vw2, vh2);
                p.gravity = Gravity.CENTER;
                vv.setLayoutParams(p);
            }
            vv.start();
        });
        vv.setOnErrorListener((mp, what, extra) -> {
            loading.setText("No se puede previsualizar aquí,\npero puedes intentar descargarlo.");
            loading.setGravity(Gravity.CENTER);
            return true;
        });
        vv.setVideoURI(Uri.parse(info.url), Preview.headers(info.url, info.referer, ua));

        AlertDialog dlg = ui.dialog(this).setView(box)
                .setPositiveButton("Descargar", (d, w) -> downloadSheet(t, info.url, null))
                .setNegativeButton("Cerrar", null)
                .create();
        dlg.setOnDismissListener(d -> vv.stopPlayback());
        dlg.show();
    }

    private void downloadAll(final Tab t, final List<String> list) {
        final boolean[] checked = new boolean[list.size()];
        String[] items = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            checked[i] = !list.get(i).toLowerCase(Locale.ROOT).contains(".mpd");
            Preview.Info info = t.infos.get(list.get(i));
            items[i] = (info != null ? info.summary() : "Video") + "\n" + kindLabel(list.get(i));
        }
        ui.dialog(this).setTitle("Elige cuáles descargar")
                .setMultiChoiceItems(items, checked, (d, w, on) -> checked[w] = on)
                .setPositiveButton("Descargar", (d, w) -> {
                    String base = suggestedName(t);
                    boolean convert = Prefs.bool(this, Prefs.CONVERT_MP4, true);
                    int n = 0;
                    for (int i = 0; i < list.size(); i++) {
                        if (!checked[i]) continue;
                        String u = list.get(i);
                        if (u.toLowerCase(Locale.ROOT).contains(".mpd")) continue;
                        n++;
                        enqueue(t, u, base + " " + n, convert, false);
                    }
                    toast(n + " descarga(s) en camino. Míralas en Descargas.");
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void enqueue(Tab t, String url, String name, boolean convert, boolean audio) {
        enqueue(t, url, name, convert, audio, null);
    }

    private void enqueue(Tab t, String url, String name, boolean convert, boolean audio, String audioUrl) {
        String referer = t.videos.containsKey(url) ? t.videos.get(url) : t.pageUrl;
        boolean hls = url.toLowerCase(Locale.ROOT).contains(".m3u8");
        Db.get(this).add(url, referer, t.web.getSettings().getUserAgentString(), name,
                hls ? Db.KIND_HLS : Db.KIND_FILE, convert, audio, audioUrl);
        DownloadService.kick(this);
    }

    /** Hoja para elegir calidad, solo audio, convertir a MP4 y nombre. */
    private void downloadSheet(final Tab t, final String url, String name) {
        final String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains(".mpd")) {
            ui.dialog(this).setTitle("Formato DASH")
                    .setMessage("Este formato no se puede descargar desde aquí. Busca en la lista otro enlace del mismo video (MP4 o HLS), o usa la grabación de pantalla.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        final boolean hls = lower.contains(".m3u8");
        Context dc = ui.dialogContext(this);
        LinearLayout box = new LinearLayout(dc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);

        final Preview.Info pinfo = t.infos.get(url);
        if (pinfo != null) {
            LinearLayout head = new LinearLayout(dc);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(0, 0, 0, dp(10));
            FrameLayout th = thumbBox(dc, pinfo, 128, 72);
            th.setOnClickListener(v -> previewDialog(t, pinfo));
            head.addView(th);
            LinearLayout hc = new LinearLayout(dc);
            hc.setOrientation(LinearLayout.VERTICAL);
            hc.setPadding(dp(12), 0, 0, 0);
            TextView hs = new TextView(dc);
            hs.setText(pinfo.summary());
            hs.setTypeface(null, android.graphics.Typeface.BOLD);
            hc.addView(hs);
            TextView hp = new TextView(dc);
            hp.setText("Toca la imagen para ver la vista previa");
            hp.setTextSize(12);
            hp.setAlpha(0.7f);
            hc.addView(hp);
            head.addView(hc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            box.addView(head);
        }

        TextView qTitle = new TextView(dc);
        qTitle.setText("Calidad");
        qTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        box.addView(qTitle);

        final RadioGroup group = new RadioGroup(dc);
        final RadioButton best = new RadioButton(dc);
        best.setId(View.generateViewId());
        best.setText(hls ? "La mejor disponible (buscando calidades…)" : "Video original");
        best.setTag(url);
        best.setMinHeight(dp(44));
        group.addView(best);
        final RadioButton audioOnly = new RadioButton(dc);
        audioOnly.setId(View.generateViewId());
        audioOnly.setText("Solo audio (M4A, se abre como música)");
        audioOnly.setTag("AUDIO");
        audioOnly.setMinHeight(dp(44));
        group.addView(audioOnly);
        group.check(best.getId());
        box.addView(group);

        final CheckBox convert = new CheckBox(dc);
        convert.setText("Convertir a MP4 (recomendado)");
        convert.setChecked(Prefs.bool(this, Prefs.CONVERT_MP4, true));
        convert.setMinHeight(dp(44));
        if (hls) box.addView(convert);

        // Idioma del audio: solo aparece si el audio viene aparte y hay más de una opción.
        final TextView langTitle = new TextView(dc);
        langTitle.setText("Idioma del audio");
        langTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        langTitle.setPadding(0, dp(10), 0, 0);
        langTitle.setVisibility(View.GONE);
        box.addView(langTitle);
        final RadioGroup langGroup = new RadioGroup(dc);
        langGroup.setVisibility(View.GONE);
        box.addView(langGroup);
        final List<Hls.AudioTrack> tracks = new ArrayList<>();
        final Map<String, String> variantGroup = new java.util.HashMap<>();
        final String[] bestGroup = {null};

        TextView nTitle = new TextView(dc);
        nTitle.setText("Nombre del archivo");
        nTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        nTitle.setPadding(0, dp(10), 0, 0);
        box.addView(nTitle);
        final EditText nameField = new EditText(dc);
        nameField.setSingleLine(true);
        nameField.setText(name != null ? name : suggestedName(t));
        box.addView(nameField);

        TextView info = new TextView(dc);
        info.setText("Se guarda en " + Storage.folderLabel(this)
                + (Prefs.bool(this, Prefs.WIFI_ONLY, false) ? ". Solo se descarga con Wi‑Fi." : "."));
        info.setTextSize(12);
        info.setAlpha(0.75f);
        info.setPadding(0, dp(6), 0, dp(4));
        box.addView(info);

        ScrollView scroll = new ScrollView(dc);
        scroll.addView(box);

        AlertDialog dlg = ui.dialog(this).setTitle("Descargar video").setView(scroll)
                .setPositiveButton("Descargar", (d, w) -> {
                    View sel = group.findViewById(group.getCheckedRadioButtonId());
                    Object tag = sel != null ? sel.getTag() : url;
                    boolean audio = "AUDIO".equals(tag);
                    String chosen = audio || tag == null ? url : tag.toString();
                    String n = nameField.getText().toString().trim();
                    if (n.isEmpty()) n = suggestedName(t);
                    if (t.videos.containsKey(url) && !chosen.equals(url)) t.videos.put(chosen, t.videos.get(url));
                    String audioUrl = null;
                    if (!tracks.isEmpty()) {
                        String agroup = variantGroup.containsKey(chosen) ? variantGroup.get(chosen) : bestGroup[0];
                        View ls = langGroup.findViewById(langGroup.getCheckedRadioButtonId());
                        String wanted = ls != null && ls.getTag() != null ? ls.getTag().toString() : null;
                        if (wanted != null) {
                            for (Hls.AudioTrack tr : tracks) {
                                if (agroup != null && !agroup.equals(tr.group)) continue;
                                if (wanted.equals(tr.label())) { audioUrl = tr.url; break; }
                            }
                        }
                        if (audioUrl == null) audioUrl = Hls.audioFor(tracks, agroup);
                    }
                    enqueue(t, chosen, n, hls && convert.isChecked(), audio, audioUrl);
                    toast("Descargando. Puedes seguir navegando o cerrar la app.");
                })
                .setNeutralButton("Copiar enlace", (d, w) -> copy(url))
                .setNegativeButton("Cancelar", null)
                .show();

        if (hls) {
            final String referer = t.videos.containsKey(url) ? t.videos.get(url) : t.pageUrl;
            final String ua = t.web.getSettings().getUserAgentString();
            new Thread(() -> {
                List<Hls.Variant> vs = new ArrayList<>();
                List<Hls.AudioTrack> ats = new ArrayList<>();
                double secs = 0;
                try {
                    String body = Hls.text(url, referer, ua);
                    vs = Hls.variants(url, body);
                    ats = Hls.audioTracks(url, body);
                    if (vs.isEmpty()) secs = Hls.media(url, body).seconds;
                    else secs = Hls.media(vs.get(0).url, Hls.text(vs.get(0).url, referer, ua)).seconds;
                } catch (Exception ignored) {
                }
                final List<Hls.Variant> fvs = vs;
                final List<Hls.AudioTrack> fats = ats;
                final double fsecs = secs;
                runOnUiThread(() -> {
                    if (!dlg.isShowing()) return;
                    tracks.addAll(fats);
                    for (Hls.Variant v : fvs) variantGroup.put(v.url, v.audioGroup);
                    if (!fvs.isEmpty()) bestGroup[0] = fvs.get(0).audioGroup;
                    java.util.LinkedHashSet<String> langs = new java.util.LinkedHashSet<>();
                    String def = null;
                    for (Hls.AudioTrack tr : fats) {
                        if (bestGroup[0] != null && !bestGroup[0].equals(tr.group)) continue;
                        langs.add(tr.label());
                        if (tr.isDefault && def == null) def = tr.label();
                    }
                    if (langs.size() > 1) {
                        langTitle.setVisibility(View.VISIBLE);
                        langGroup.setVisibility(View.VISIBLE);
                        for (String lab : langs) {
                            RadioButton rb = new RadioButton(langGroup.getContext());
                            rb.setId(View.generateViewId());
                            rb.setText(lab);
                            rb.setTag(lab);
                            rb.setMinHeight(dp(44));
                            langGroup.addView(rb);
                            if (lab.equals(def) || (def == null && langGroup.getChildCount() == 1)) langGroup.check(rb.getId());
                        }
                    }
                    String dur = fsecs > 0 ? String.format(Locale.US, " · %d:%02d", (int) fsecs / 60, (int) fsecs % 60) : "";
                    best.setText("La mejor disponible" + dur);
                    if (fvs.size() > 1) {
                        int at = 1;
                        for (Hls.Variant v : fvs) {
                            RadioButton rb = new RadioButton(group.getContext());
                            rb.setId(View.generateViewId());
                            String est = fsecs > 0 && v.bandwidth > 0 ? " · ≈ " + Ui.size((long) (v.bandwidth / 8.0 * fsecs)) : "";
                            rb.setText(v.label() + est);
                            rb.setTag(v.url);
                            rb.setMinHeight(dp(44));
                            group.addView(rb, at++);
                        }
                    }
                });
            }).start();
        }
    }

    private void copy(String s) {
        ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("enlace", s));
        toast("Enlace copiado");
    }

    // ---------- Menú ----------

    private void showMenu(View anchor) {
        if (current == null) return;
        final Tab t = current;
        final String host = AdBlocker.host(t.pageUrl);
        final boolean onPage = t.pageUrl.startsWith("http");
        final boolean fav = onPage && Db.get(this).isFavorite(t.pageUrl);
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, "Recargar");
        pm.getMenu().add(0, 2, 1, "Adelante");
        pm.getMenu().add(0, 3, 2, "Nueva pestaña");
        if (onPage) pm.getMenu().add(0, 4, 3, fav ? "Quitar de favoritos" : "Agregar a favoritos");
        if (onPage && host != null)
            pm.getMenu().add(0, 5, 4, allowSites.contains(host) ? "Activar bloqueo en este sitio" : "Desactivar bloqueo en este sitio");
        pm.getMenu().add(0, 6, 5, t.desktop ? "Modo escritorio: ACTIVADO" : "Modo escritorio: APAGADO");
        if (onPage) pm.getMenu().add(0, 7, 6, "Compartir página");
        pm.getMenu().add(0, 8, 7, "Mis videos");
        pm.getMenu().add(0, 9, 8, "Historial");
        pm.getMenu().add(0, 10, 9, "Inicio");
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    t.web.reload();
                    break;
                case 2:
                    if (t.web.canGoForward()) t.web.goForward();
                    break;
                case 3:
                    newTab(null, true);
                    break;
                case 4:
                    Db.get(this).setFavorite(t.pageUrl, t.title, !fav);
                    toast(fav ? "Quitado de favoritos" : "Agregado a favoritos");
                    break;
                case 5: {
                    Set<String> s = Prefs.allowSites(this);
                    if (s.contains(host)) s.remove(host);
                    else s.add(host);
                    Prefs.setAllowSites(this, s);
                    loadSettings();
                    t.web.reload();
                    break;
                }
                case 6:
                    t.desktop = !t.desktop;
                    t.web.getSettings().setUserAgentString(t.desktop ? DESKTOP_UA : mobileUa);
                    t.web.reload();
                    break;
                case 7:
                    startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, t.pageUrl), "Compartir"));
                    break;
                case 8:
                    startActivity(new Intent(this, PlayerActivity.class));
                    break;
                case 9:
                    startActivity(new Intent(this, SavedActivity.class).putExtra("historial", true));
                    break;
                case 10:
                    t.pageUrl = "";
                    t.title = "";
                    t.videos.clear();
                    t.infos.clear();
                    t.images.clear();
                    t.web.loadDataWithBaseURL(null, homeHtml(), "text/html", "utf-8", null);
                    updateChrome();
                    break;
            }
            return true;
        });
        pm.show();
    }

    private void toast(final String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show());
    }

    @Override
    public void onBackPressed() {
        if (customView != null) exitFullscreen();
        else if (current != null && current.web.canGoBack()) current.web.goBack();
        else super.onBackPressed();
    }
}
