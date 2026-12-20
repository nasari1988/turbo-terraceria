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

    private static final Pattern MEDIA = Pattern.compile(
            "\\.(mp4|m4v|webm|mkv|mov|flv|3gp|avi|m3u8|mpd)(\\?|#|$)", Pattern.CASE_INSENSITIVE);

    private static final String SCAN_JS =
            "(function(){if(window.__vb)return;window.__vb=1;"
            + "function rep(u){try{if(u&&typeof u==='string'&&u.indexOf('data:')!==0)VidBridge.found(String(u),String(location.href));}catch(e){}}"
            + "function chk(u){try{if(u&&/\\.(m3u8|mp4|webm|mpd|m4v|mov)(\\?|#|$)/i.test(String(u)))rep(new URL(String(u),location.href).href);}catch(e){}}"
            + "function scan(){try{document.querySelectorAll('video,source,audio').forEach(function(v){rep(v.currentSrc);rep(v.src);});}catch(e){}}"
            + "['play','loadedmetadata','loadstart'].forEach(function(ev){document.addEventListener(ev,function(e){var t=e.target;if(t&&t.tagName){rep(t.currentSrc);rep(t.src);}},true);});"
            + "setInterval(scan,2000);"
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
    }

    private Ui ui;
    private final List<Tab> tabs = new ArrayList<>();
    private Tab current;

    private FrameLayout webBox;
    private EditText urlBar;
    private Button tabsBtn, videosBtn;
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
        bar.addView(tabsBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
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
        videosBtn = ui.accentButton(this, "Videos (0)");
        videosBtn.setOnClickListener(v -> showVideos());
        Button downloads = ui.flatButton(this, "Descargas", ui.text);
        downloads.setOnClickListener(v -> startActivity(new Intent(this, DownloadsActivity.class)));
        Button saved = ui.flatButton(this, "Guardados", ui.text);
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
                + "<h2 style='color:" + ac + "'>Navegador Videos</h2>"
                + (favs.length() > 0 ? "<div style='display:flex;flex-wrap:wrap;gap:12px;margin:8px 0 20px'>" + favs + "</div>" : "")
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

    private void updateChrome() {
        if (current == null) return;
        tabsBtn.setText(String.valueOf(tabs.size()));
        videosBtn.setText("Videos (" + current.videos.size() + ")");
        if (!urlBar.hasFocus()) urlBar.setText(current.pageUrl.startsWith("http") ? current.pageUrl : "");
        String host = AdBlocker.host(current.pageUrl);
        if (adLevel == 0) strip.setText("Bloqueo de anuncios apagado");
        else if (host != null && allowSites.contains(host)) strip.setText("Bloqueo desactivado en este sitio");
        else strip.setText((adLevel == 2 ? "Modo agresivo" : "Bloqueo estándar") + " · " + current.blocked + " anuncios bloqueados");
    }

    // ---------- Pestañas ----------

    private Tab newTab(String url, boolean select) {
        Tab t = new Tab();
        t.desktop = Prefs.bool(this, Prefs.DESKTOP, false);
        t.web = new WebView(this);
        setupWebView(t);
        tabs.add(t);
        if (url != null) t.web.loadUrl(url);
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

    private void saveTabs() {
        JSONArray a = new JSONArray();
        for (Tab t : tabs) if (t.pageUrl.startsWith("http")) a.put(t.pageUrl);
        Prefs.get(this).edit().putString("pestanas", a.toString())
                .putInt("pestana_actual", Math.max(0, tabs.indexOf(current))).apply();
    }

    private void restoreTabs() {
        try {
            JSONArray a = new JSONArray(Prefs.get(this).getString("pestanas", "[]"));
            for (int i = 0; i < a.length(); i++) newTab(a.getString(i), false);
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
                if (MEDIA.matcher(path == null ? "" : path).find() || MEDIA.matcher(u).find()) addVideo(t, u);
                return null;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (url != null && !url.startsWith("data:") && !url.equals(t.pageUrl)) {
                    t.pageUrl = url;
                    t.videos.clear();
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
            if (type != WebView.HitTestResult.SRC_ANCHOR_TYPE && type != WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) return false;
            final String link = r.getExtra();
            if (link == null || !link.startsWith("http")) return false;
            List<String> opts = new ArrayList<>();
            opts.add("Abrir en pestaña nueva");
            opts.add("Abrir en segundo plano");
            opts.add("Copiar enlace");
            if (MEDIA.matcher(link).find()) opts.add("Descargar este video");
            ui.dialog(this).setTitle(link).setItems(opts.toArray(new String[0]), (d, w) -> {
                if (w == 0) newTab(link, true);
                else if (w == 1) {
                    newTab(link, false);
                    toast("Abierta en segundo plano");
                } else if (w == 2) copy(link);
                else downloadSheet(t, link, null);
            }).show();
            return true;
        });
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
        public void found(String url, String page) {
            if (url == null) return;
            if (url.startsWith("blob:")) {
                tab.sawBlob = true;
                return;
            }
            if (!url.startsWith("http")) return;
            if (AdBlocker.isAd(url, adLevel)) return;
            addVideo(tab, url);
        }
    }

    private void addVideo(Tab t, String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.matches(".*\\.(ts|m4s|aac|vtt|srt|jpg|jpeg|png|gif|webp)(\\?.*)?$")) return;
        if (t.videos.containsKey(url)) return;
        t.videos.put(url, t.pageUrl);
        updateIfCurrent(t);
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

    private void showVideos() {
        if (current == null) return;
        final Tab t = current;
        final List<String> list;
        synchronized (t.videos) {
            list = new ArrayList<>(t.videos.keySet());
        }
        if (list.isEmpty()) {
            String msg = "Todavía no encontré videos en esta página.\n\nDale play al video unos segundos y vuelve a tocar este botón.";
            if (t.sawBlob) msg += "\n\nEsta página reproduce el video por partes. Si no aparece nada, prueba \"Modo escritorio\" en el menú ⋮.";
            ui.dialog(this).setTitle("Videos").setMessage(msg).setPositiveButton("OK", null).show();
            return;
        }
        Collections.reverse(list);
        String[] items = new String[list.size()];
        for (int i = 0; i < list.size(); i++) items[i] = label(list.get(i));
        AlertDialog.Builder b = ui.dialog(this)
                .setTitle("Videos encontrados (" + list.size() + ")")
                .setItems(items, (d, which) -> downloadSheet(t, list.get(which), null))
                .setNegativeButton("Cerrar", null);
        if (list.size() > 1) b.setPositiveButton("Descargar todos", (d, w) -> downloadAll(t, list));
        b.show();
    }

    private void downloadAll(final Tab t, final List<String> list) {
        final boolean[] checked = new boolean[list.size()];
        String[] items = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            checked[i] = !list.get(i).toLowerCase(Locale.ROOT).contains(".mpd");
            items[i] = label(list.get(i));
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
        String referer = t.videos.containsKey(url) ? t.videos.get(url) : t.pageUrl;
        boolean hls = url.toLowerCase(Locale.ROOT).contains(".m3u8");
        Db.get(this).add(url, referer, t.web.getSettings().getUserAgentString(), name,
                hls ? Db.KIND_HLS : Db.KIND_FILE, convert, audio);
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
                    enqueue(t, chosen, n, hls && convert.isChecked(), audio);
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
                double secs = 0;
                try {
                    String body = Hls.text(url, referer, ua);
                    vs = Hls.variants(url, body);
                    if (vs.isEmpty()) secs = Hls.media(url, body).seconds;
                    else secs = Hls.media(vs.get(0).url, Hls.text(vs.get(0).url, referer, ua)).seconds;
                } catch (Exception ignored) {
                }
                final List<Hls.Variant> fvs = vs;
                final double fsecs = secs;
                runOnUiThread(() -> {
                    if (!dlg.isShowing()) return;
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
