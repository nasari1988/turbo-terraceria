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
            + "function subs(){try{document.querySelectorAll('track[src]').forEach(function(t){VidBridge.sub(String(new URL(t.getAttribute('src'),location.href).href),String(t.label||t.srclang||'Subtítulos'));});}catch(e){}}"
            + "window.__vbScan=function(){scan();subs();};setInterval(function(){scan();subs();},2000);"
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
        final Map<String, String> subs = Collections.synchronizedMap(new LinkedHashMap<>()); // url -> nombre
        boolean incognito, pillHidden, autoMedia;
        Bitmap icon;
    }

    private Ui ui;
    private final List<Tab> tabs = new ArrayList<>();
    private Tab current;

    private FrameLayout webBox;
    private EditText urlBar;
    private android.widget.ImageView starBtn;
    private TextView tabsCount, mediaBadge, mediaPillText, findCount, clipText;
    private LinearLayout mediaPill, findBar, clipBar, urlPill;
    private EditText findField;
    private String clipUrl;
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
        if (Prefs.bool(this, "buscar_actualizaciones", true)) UpdateChecker.check(this, false);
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
        crawlHandler.removeCallbacks(crawlWatch);
        crawlHandler.postDelayed(crawlWatch, 3000);
    }

    @Override
    protected void onStop() {
        super.onStop();
        crawlHandler.removeCallbacks(crawlWatch);
        if (crawling) crawlCancel = true;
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

    private android.widget.ImageView icon(Context c, int res, int color, int padDp) {
        android.widget.ImageView v = new android.widget.ImageView(c);
        v.setImageResource(res);
        v.setImageTintList(android.content.res.ColorStateList.valueOf(color));
        v.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        v.setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp));
        return v;
    }

    private LinearLayout navItem(View top, String label, int color, View.OnClickListener click) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.addView(top);
        TextView l = ui.label(this, label, 11, color);
        l.setGravity(Gravity.CENTER);
        item.addView(l);
        item.setOnClickListener(click);
        item.setContentDescription(label);
        item.setBackground(Ui.round(Color.TRANSPARENT, dp(16)));
        return item;
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(ui.bg);

        mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);

        // Barra de dirección redondeada
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(10), dp(12), dp(4));
        urlPill = new LinearLayout(this);
        urlPill.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable pillBg = Ui.round(ui.card, dp(23));
        pillBg.setStroke(dp(1), ui.divider);
        urlPill.setBackground(pillBg);
        urlPill.setPadding(dp(12), 0, dp(4), 0);
        urlPill.addView(icon(this, R.drawable.ic_lock, ui.muted, 0), new LinearLayout.LayoutParams(dp(16), dp(16)));
        urlBar = new EditText(this);
        urlBar.setSingleLine(true);
        urlBar.setHint("Buscar o escribir dirección");
        urlBar.setHintTextColor(ui.muted);
        urlBar.setTextColor(ui.text);
        urlBar.setTextSize(15);
        urlBar.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        urlBar.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlBar.setSelectAllOnFocus(true);
        urlBar.setBackgroundColor(Color.TRANSPARENT);
        urlBar.setPadding(dp(8), dp(10), dp(4), dp(10));
        urlBar.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                go(urlBar.getText().toString());
                return true;
            }
            return false;
        });
        urlPill.addView(urlBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        starBtn = icon(this, R.drawable.ic_star, ui.muted, 10);
        starBtn.setContentDescription("Agregar a favoritos");
        starBtn.setOnClickListener(v -> toggleFavorite());
        urlPill.addView(starBtn, new LinearLayout.LayoutParams(dp(42), dp(42)));
        top.addView(urlPill, new LinearLayout.LayoutParams(0, dp(46), 1f));
        android.widget.ImageView reload = icon(this, R.drawable.ic_reload, ui.text, 12);
        reload.setBackground(Ui.round(ui.card, dp(23)));
        reload.setContentDescription("Recargar");
        reload.setOnClickListener(v -> { if (current != null) current.web.reload(); });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(46), dp(46));
        rlp.leftMargin = dp(8);
        top.addView(reload, rlp);

        strip = ui.label(this, "", 12, ui.muted);
        android.graphics.drawable.Drawable sh = getDrawable(R.drawable.ic_shield);
        if (sh != null) {
            sh = sh.mutate();
            sh.setTint(ui.muted);
            sh.setBounds(0, 0, dp(13), dp(13));
            strip.setCompoundDrawablesRelative(sh, null, null, null);
            strip.setCompoundDrawablePadding(dp(6));
        }
        strip.setPadding(dp(22), dp(2), dp(16), dp(6));

        // Buscar en la página
        findBar = new LinearLayout(this);
        findBar.setGravity(Gravity.CENTER_VERTICAL);
        findBar.setPadding(dp(12), 0, dp(8), dp(6));
        findField = new EditText(this);
        findField.setSingleLine(true);
        findField.setHint("Buscar en la página");
        findField.setTextColor(ui.text);
        findField.setHintTextColor(ui.muted);
        findField.setTextSize(14);
        findField.setBackground(Ui.round(ui.field, dp(18)));
        findField.setPadding(dp(14), dp(8), dp(14), dp(8));
        findField.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b2, int d) { }
            public void onTextChanged(CharSequence c, int a, int b2, int d) { }
            public void afterTextChanged(android.text.Editable e) {
                if (current != null) current.web.findAllAsync(e.toString());
            }
        });
        findBar.addView(findField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        findCount = ui.label(this, "", 12, ui.muted);
        findCount.setPadding(dp(8), 0, dp(4), 0);
        findBar.addView(findCount);
        android.widget.ImageView up = icon(this, R.drawable.ic_up, ui.text, 10);
        up.setContentDescription("Anterior");
        up.setOnClickListener(v -> { if (current != null) current.web.findNext(false); });
        android.widget.ImageView down = icon(this, R.drawable.ic_down, ui.text, 10);
        down.setContentDescription("Siguiente");
        down.setOnClickListener(v -> { if (current != null) current.web.findNext(true); });
        android.widget.ImageView closeFind = icon(this, R.drawable.ic_close, ui.text, 11);
        closeFind.setContentDescription("Cerrar búsqueda");
        closeFind.setOnClickListener(v -> closeFind());
        findBar.addView(up, new LinearLayout.LayoutParams(dp(44), dp(44)));
        findBar.addView(down, new LinearLayout.LayoutParams(dp(44), dp(44)));
        findBar.addView(closeFind, new LinearLayout.LayoutParams(dp(44), dp(44)));
        findBar.setVisibility(View.GONE);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(ui.accent));
        progress.setVisibility(View.INVISIBLE);

        webBox = new FrameLayout(this);

        // Barra de abajo flotante
        LinearLayout navWrap = new LinearLayout(this);
        navWrap.setPadding(dp(12), dp(6), dp(12), dp(10));
        LinearLayout nav = new LinearLayout(this);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable navBg = Ui.round(ui.card, dp(22));
        navBg.setStroke(dp(1), ui.divider);
        nav.setBackground(navBg);
        nav.setElevation(dp(4));
        nav.setPadding(dp(4), 0, dp(4), 0);
        nav.addView(navItem(icon(this, R.drawable.ic_back, ui.text, 0), "Atrás", ui.text,
                v -> { if (current != null && current.web.canGoBack()) current.web.goBack(); }), navLp());
        tabsCount = ui.label(this, "1", 11, ui.muted);
        tabsCount.setGravity(Gravity.CENTER);
        tabsCount.setTypeface(null, android.graphics.Typeface.BOLD);
        android.graphics.drawable.GradientDrawable tb = Ui.round(Color.TRANSPARENT, dp(6));
        tb.setStroke(dp(2), ui.muted);
        tabsCount.setBackground(tb);
        LinearLayout tabsIcon = new LinearLayout(this);
        tabsIcon.setGravity(Gravity.CENTER);
        tabsIcon.addView(tabsCount, new LinearLayout.LayoutParams(dp(21), dp(21)));
        nav.addView(navItem(tabsIcon, "Pestañas", ui.muted, v -> showTabs()), navLp());
        FrameLayout mediaIcon = new FrameLayout(this);
        mediaIcon.addView(icon(this, R.drawable.ic_media, ui.accentText, 0), new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        mediaBadge = ui.label(this, "", 10, ui.onAccent);
        mediaBadge.setGravity(Gravity.CENTER);
        mediaBadge.setTypeface(null, android.graphics.Typeface.BOLD);
        mediaBadge.setBackground(Ui.round(ui.accent, dp(9)));
        mediaBadge.setPadding(dp(4), 0, dp(4), 0);
        mediaIcon.addView(mediaBadge, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(18), Gravity.TOP | Gravity.END));
        LinearLayout mediaItem = navItem(mediaIcon, "Medios", ui.accentText, v -> showVideos());
        mediaItem.setBackground(Ui.round(ui.field, dp(16)));
        nav.addView(mediaItem, navLp());
        nav.addView(navItem(icon(this, R.drawable.ic_download, ui.muted, 0), "Descargas", ui.muted,
                v -> startActivity(new Intent(this, DownloadsActivity.class))), navLp());
        nav.addView(navItem(icon(this, R.drawable.ic_more, ui.muted, 0), "Más", ui.muted, v -> showMore()), navLp());
        navWrap.addView(nav, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));

        mainLayout.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mainLayout.addView(strip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mainLayout.addView(findBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mainLayout.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
        mainLayout.addView(webBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        mainLayout.addView(navWrap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Aviso flotante de videos encontrados
        mediaPill = new LinearLayout(this);
        mediaPill.setGravity(Gravity.CENTER_VERTICAL);
        mediaPill.setBackground(Ui.round(ui.accent, dp(25)));
        mediaPill.setElevation(dp(8));
        mediaPill.setPadding(dp(16), 0, dp(6), 0);
        mediaPill.addView(icon(this, R.drawable.ic_media, ui.onAccent, 0), new LinearLayout.LayoutParams(dp(20), dp(20)));
        mediaPillText = ui.label(this, "", 14, ui.onAccent);
        mediaPillText.setTypeface(null, android.graphics.Typeface.BOLD);
        mediaPillText.setPadding(dp(10), 0, dp(8), 0);
        mediaPillText.setSingleLine(true);
        mediaPill.addView(mediaPillText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView ver = ui.label(this, "Ver", 13, ui.onAccent);
        ver.setTypeface(null, android.graphics.Typeface.BOLD);
        ver.setGravity(Gravity.CENTER);
        ver.setBackground(Ui.round(0x33FFFFFF, dp(18)));
        ver.setPadding(dp(16), 0, dp(16), 0);
        mediaPill.addView(ver, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        TextView hide = ui.label(this, "✕", 14, ui.onAccent);
        hide.setGravity(Gravity.CENTER);
        hide.setContentDescription("Ocultar aviso");
        hide.setOnClickListener(v -> { if (current != null) current.pillHidden = true; mediaPill.setVisibility(View.GONE); });
        mediaPill.addView(hide, new LinearLayout.LayoutParams(dp(36), dp(44)));
        mediaPill.setOnClickListener(v -> showVideos());
        mediaPill.setVisibility(View.GONE);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50), Gravity.BOTTOM);
        plp.setMargins(dp(16), 0, dp(16), dp(92));

        // Aviso de enlace copiado
        clipBar = new LinearLayout(this);
        clipBar.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable cb = Ui.round(ui.card, dp(18));
        cb.setStroke(dp(1), ui.divider);
        clipBar.setBackground(cb);
        clipBar.setElevation(dp(8));
        clipBar.setPadding(dp(14), dp(6), dp(6), dp(6));
        clipBar.addView(icon(this, R.drawable.ic_link, ui.accentText, 0), new LinearLayout.LayoutParams(dp(20), dp(20)));
        clipText = ui.label(this, "", 13, ui.text);
        clipText.setPadding(dp(10), 0, dp(6), 0);
        clipText.setMaxLines(2);
        clipBar.addView(clipText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button openClip = ui.flatButton(this, "Abrir", ui.accentText);
        openClip.setOnClickListener(v -> { clipBar.setVisibility(View.GONE); newTab(clipUrl, true); });
        Button dlClip = ui.accentButton(this, "Descargar");
        dlClip.setOnClickListener(v -> { clipBar.setVisibility(View.GONE); downloadFromClip(clipUrl); });
        TextView xClip = ui.label(this, "✕", 14, ui.muted);
        xClip.setGravity(Gravity.CENTER);
        xClip.setContentDescription("Descartar");
        xClip.setOnClickListener(v -> clipBar.setVisibility(View.GONE));
        clipBar.addView(openClip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        LinearLayout.LayoutParams dcl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        dcl.leftMargin = dp(4);
        clipBar.addView(dlClip, dcl);
        clipBar.addView(xClip, new LinearLayout.LayoutParams(dp(36), dp(44)));
        clipBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        clp.setMargins(dp(12), 0, dp(12), dp(150));

        fullscreen = new FrameLayout(this);
        fullscreen.setBackgroundColor(Color.BLACK);
        fullscreen.setVisibility(View.GONE);

        root.addView(mainLayout, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(mediaPill, plp);
        root.addView(clipBar, clp);
        root.addView(fullscreen, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setFitsSystemWindows(true);
        setContentView(root);
        ui.applyWindow(this);
        getWindow().getDecorView().setBackgroundColor(ui.bg);
    }

    private LinearLayout.LayoutParams navLp() {
        return new LinearLayout.LayoutParams(0, dp(54), 1f);
    }

    private void closeFind() {
        findBar.setVisibility(View.GONE);
        if (current != null) current.web.clearMatches();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(findField.getWindowToken(), 0);
    }

    private void openFind() {
        findBar.setVisibility(View.VISIBLE);
        findField.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(findField, 0);
    }

    private String hex(int c) {
        return String.format("#%06X", c & 0xFFFFFF);
    }

    private String homeHtml() {
        String bg = hex(ui.bg), tx = hex(ui.text), ac = hex(ui.accentText), mu = hex(ui.muted), cd = hex(ui.card),
                fd = hex(ui.field), bd = hex(ui.divider);
        StringBuilder favs = new StringBuilder();
        int nf = 0;
        for (Db.Page p : Db.get(this).favorites()) {
            if (nf++ >= 8) break;
            String host = AdBlocker.host(p.url);
            String shortHost = host == null ? "" : host.replace("www.", "");
            String letter = shortHost.isEmpty() ? "?" : shortHost.substring(0, 1).toUpperCase(Locale.ROOT);
            favs.append("<a href='").append(p.url.replace("'", "%27")).append("' class='fav'><span style='background:").append(fd)
                    .append(";color:").append(ac).append("'>").append(letter).append("</span>")
                    .append(escape(shortHost.length() > 11 ? shortHost.substring(0, 10) + "…" : shortHost)).append("</a>");
        }
        StringBuilder recent = new StringBuilder();
        int nr = 0;
        for (Db.Item it : Db.get(this).items()) {
            if (nr++ >= 3) break;
            String st = it.status == Db.DONE ? Ui.size(it.total) + " · listo"
                    : it.segTotal > 0 ? (Math.min(it.segTotal, it.segDone + it.asegDone) * 100 / it.segTotal) + "%"
                    : it.total > 0 ? (it.done * 100 / it.total) + "%" : "en cola";
            recent.append("<div class='row' onclick='NavHome.downloads()'><span class='th'></span><span class='tx'><b>")
                    .append(escape(it.name)).append("</b><small>").append(st).append("</small></span></div>");
        }
        String lastTitle = Prefs.get(this).getString("ultimo_titulo", null);
        long lastPos = Prefs.get(this).getLong("ultimo_pos", 0);
        String cont = lastTitle == null ? "" :
                "<h3>Continuar viendo</h3><div class='card' onclick='NavHome.last()'><div class='big'><i>▶</i></div><div class='pad'><b>"
                        + escape(lastTitle) + "</b><small>Quedaste en " + Preview.duration(lastPos) + "</small></div></div>";
        return "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'><style>"
                + "body{font-family:sans-serif;background:" + bg + ";color:" + tx + ";margin:0;padding:18px 18px 40px}"
                + "h1{font-size:22px;margin:4px 0 16px;display:flex;align-items:center;gap:10px}"
                + "h1 span{width:30px;height:30px;border-radius:8px;background:#B4531A;color:#FFFBF5;display:inline-flex;align-items:center;justify-content:center;font-size:18px}"
                + "form{margin:0 0 18px}input{width:100%;box-sizing:border-box;height:52px;border-radius:26px;border:1px solid " + bd + ";background:" + cd + ";color:" + tx + ";padding:0 20px;font-size:16px;outline:none}"
                + "h3{font-size:16px;margin:18px 0 10px}"
                + ".favs{display:flex;flex-wrap:wrap;gap:10px}.fav{width:72px;display:flex;flex-direction:column;align-items:center;gap:6px;text-decoration:none;color:" + mu + ";font-size:12px}"
                + ".fav span{width:56px;height:56px;border-radius:18px;display:flex;align-items:center;justify-content:center;font-size:20px;font-weight:700}"
                + ".card{border-radius:20px;overflow:hidden;background:" + cd + ";border:1px solid " + bd + "}"
                + ".big{height:150px;background:#1C2537;display:flex;align-items:center;justify-content:center}.big i{font-style:normal;color:#fff;width:52px;height:52px;border-radius:26px;background:rgba(255,255,255,.18);display:flex;align-items:center;justify-content:center}"
                + ".pad{padding:12px 14px}b{display:block;font-size:15px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}small{color:" + mu + ";font-size:12px}"
                + ".row{display:flex;align-items:center;gap:12px;margin-bottom:12px}.th{width:72px;height:44px;border-radius:10px;background:#1C2537;flex-shrink:0}.tx{min-width:0;flex:1}"
                + ".empty{color:" + mu + ";font-size:14px;margin:0}"
                + "</style></head><body>"
                + "<h1><span>N</span>NavNas</h1>"
                + "<form onsubmit=\"var v=document.getElementById('q').value.trim();if(!v)return false;"
                + "location.href=(/^https?:\\/\\//i.test(v)?v:(v.indexOf(' ')<0&&v.indexOf('.')>0?'https://'+v:'https://duckduckgo.com/?q='+encodeURIComponent(v)));return false;\">"
                + "<input id='q' type='search' placeholder='Buscar o escribir dirección' autocomplete='off'></form>"
                + "<h3>Favoritos</h3>"
                + (favs.length() > 0 ? "<div class='favs'>" + favs + "</div>"
                : "<p class='empty'>Toca la estrella junto a la dirección para guardar aquí tus páginas.</p>")
                + cont
                + (recent.length() > 0 ? "<h3>Descargas recientes</h3>" + recent : "")
                + "</body></html>";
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
        starBtn.setImageResource(fav ? R.drawable.ic_star_full : R.drawable.ic_star);
        starBtn.setImageTintList(android.content.res.ColorStateList.valueOf(fav ? ui.accentText : ui.muted));
        starBtn.setContentDescription(fav ? "Quitar de favoritos" : "Agregar a favoritos");
        tabsCount.setText(String.valueOf(tabs.size()));
        int n = current.infos.size();
        mediaBadge.setText(String.valueOf(n));
        mediaBadge.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        boolean showPill = n > 0 && !current.pillHidden && customView == null;
        mediaPill.setVisibility(showPill ? View.VISIBLE : View.GONE);
        if (showPill) mediaPillText.setText(n == 1 ? "1 video en esta página" : n + " videos en esta página");
        if (!urlBar.hasFocus()) urlBar.setText(current.pageUrl.startsWith("http") ? current.pageUrl : "");
        urlBar.setHint(current.incognito ? "Pestaña privada · buscar o escribir" : "Buscar o escribir dirección");
        android.graphics.drawable.GradientDrawable pillBg = Ui.round(current.incognito ? ui.field : ui.card, dp(23));
        pillBg.setStroke(dp(1), current.incognito ? ui.accent : ui.divider);
        urlPill.setBackground(pillBg);
        String host = AdBlocker.host(current.pageUrl);
        String pre = current.incognito ? "Privada · " : "";
        if (adLevel == 0) strip.setText(pre + "Bloqueo de anuncios apagado");
        else if (host != null && allowSites.contains(host)) strip.setText(pre + "Bloqueo desactivado en este sitio");
        else strip.setText(pre + current.blocked + " anuncios bloqueados" + (adLevel == 2 ? " · modo agresivo" : ""));
    }

    // ---------- Pestañas ----------

    private Tab newTab(String url, boolean select) {
        return newTab(url, select, null);
    }

    private Tab newTab(String url, boolean select, Bundle state) {
        return newTab(url, select, state, false);
    }

    private static final String PRIVATE_PROFILE = "privado";
    private boolean warnedPrivate;

    private Tab newTab(String url, boolean select, Bundle state, boolean incognito) {
        Tab t = new Tab();
        t.desktop = Prefs.bool(this, Prefs.DESKTOP, false);
        t.incognito = incognito;
        t.web = new WebView(this);
        if (incognito) {
            boolean isolated = false;
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                try {
                    androidx.webkit.ProfileStore.getInstance().getOrCreateProfile(PRIVATE_PROFILE);
                    WebViewCompat.setProfile(t.web, PRIVATE_PROFILE);
                    isolated = true;
                } catch (Exception ignored) {
                }
            }
            if (!isolated && !warnedPrivate) {
                warnedPrivate = true;
                ui.dialog(this).setTitle("Pestaña privada")
                        .setMessage("No se guardará en el historial ni al cerrar la app. Tu versión de \"Android System WebView\" no permite separar la sesión, así que los inicios de sesión sí se comparten con las pestañas normales. Actualízala en Play Store para una pestaña privada completa.")
                        .setPositiveButton("Entendido", null).show();
            }
        }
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
        } else if (url != null && url.isEmpty()) {
            // la carga la ventana que la abrió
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
        if (t.incognito) cleanPrivateIfDone();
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
    /** Al cerrar la última pestaña privada se borra todo lo que guardó (cookies, caché, datos). */
    private void cleanPrivateIfDone() {
        for (Tab o : tabs) if (o.incognito) return;
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            try {
                androidx.webkit.ProfileStore.getInstance().deleteProfile(PRIVATE_PROFILE);
            } catch (Exception ignored) {
            }
        }, 500);
    }

    private void saveTabs() {
        JSONArray a = new JSONArray();
        java.io.File dir = tabsDir();
        java.io.File[] old = dir.listFiles();
        if (old != null) for (java.io.File f : old) f.delete();
        int n = 0;
        for (Tab t : tabs) {
            if (!t.pageUrl.startsWith("http") || t.incognito) continue;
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
            sub.setText((t.incognito ? "Privada · " : "") + (host != null ? host : "Página de inicio") + (t.videos.isEmpty() ? "" : " · " + t.videos.size() + " video(s)"));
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
                    cleanPrivateIfDone();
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
        web.addJavascriptInterface(new HomeBridge(), "NavHome");
        web.setFindListener((active, count, done) -> {
            if (t == current) findCount.setText(count > 0 ? (active + 1) + "/" + count : (findField.length() > 0 ? "0" : ""));
        });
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
                    t.pillHidden = false;
                    t.videos.clear();
                    t.infos.clear();
                    t.images.clear();
                    t.subs.clear();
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
                    if (!t.incognito) Db.get(MainActivity.this).addHistory(url, t.title);
                    if (t.autoMedia) {
                        t.autoMedia = false;
                        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                            if (t == current) showVideos();
                        }, 4000);
                    }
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
            public void onReceivedIcon(WebView view, Bitmap icon) {
                t.icon = icon;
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
                Tab nt = newTab("", true, null, t.incognito);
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
            acts.add(() -> askFolder(() -> {
                enqueueImage(t, img, suggestedName(t) + " imagen");
                toast("Descargando imagen. Mírala en Descargas.");
            }));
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
        long id = Db.get(this).add(url, t.pageUrl, t.web.getSettings().getUserAgentString(), name, Db.KIND_FILE, false, false);
        if (folderForNext != null) Db.get(this).setFolder(id, folderForNext);
        DownloadService.kick(this);
    }

    // ---------- Elegir carpeta al descargar ----------

    private String folderForNext;
    private java.util.function.Consumer<String> treeCallback;
    private boolean treeAlways;
    private static final int REQ_TREE = 41;

    /** Pregunta en qué carpeta guardar y luego ejecuta la descarga con esa carpeta. */
    private void askFolder(Runnable action) {
        if (!Prefs.bool(this, "preguntar_carpeta", true)) {
            folderForNext = null;
            action.run();
            return;
        }
        final List<String[]> recents = Storage.recentFolders(this);
        String currentTree = Prefs.get(this).getString(Prefs.FOLDER_TREE, null);
        List<String> labels = new ArrayList<>();
        labels.add("Descargas › " + Storage.DEFAULT_SUBFOLDER + (currentTree == null ? "  (actual)" : ""));
        for (String[] r : recents) labels.add(r[1] + (r[0].equals(currentTree) ? "  (actual)" : ""));
        labels.add("Elegir otra carpeta…");
        Context dc = ui.dialogContext(this);
        final CheckBox always = new CheckBox(dc);
        always.setText("Usar siempre la que elija y no volver a preguntar");
        LinearLayout box = new LinearLayout(dc);
        box.setPadding(dp(20), dp(4), dp(20), 0);
        box.addView(always);
        final java.util.function.Consumer<String> run = folder -> {
            if (always.isChecked()) {
                Prefs.get(this).edit().putBoolean("preguntar_carpeta", false).apply();
                if (Storage.MEDIASTORE.equals(folder)) {
                    Prefs.get(this).edit().remove(Prefs.FOLDER_TREE).remove(Prefs.FOLDER_NAME).apply();
                } else if (folder != null) {
                    Prefs.get(this).edit().putString(Prefs.FOLDER_TREE, folder)
                            .putString(Prefs.FOLDER_NAME, Storage.treeName(Uri.parse(folder))).apply();
                }
                toast("Listo. Puedes cambiarlo en Ajustes › Descargas.");
            }
            folderForNext = folder;
            try {
                action.run();
            } finally {
                folderForNext = null;
            }
        };
        ui.dialog(this).setTitle("¿Dónde guardar?")
                .setItems(labels.toArray(new String[0]), (d, w) -> {
                    if (w == 0) run.accept(Storage.MEDIASTORE);
                    else if (w <= recents.size()) run.accept(recents.get(w - 1)[0]);
                    else {
                        treeCallback = run;
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                        try {
                            startActivityForResult(i, REQ_TREE);
                        } catch (Exception e) {
                            toast("Tu teléfono no permite elegir carpeta");
                            treeCallback = null;
                        }
                    }
                })
                .setView(box)
                .setNegativeButton("Cancelar", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_TREE) return;
        java.util.function.Consumer<String> cb = treeCallback;
        treeCallback = null;
        if (cb == null || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception e) {
            toast("No se pudo usar esa carpeta");
            return;
        }
        Storage.addRecent(this, tree.toString(), Storage.treeName(tree));
        cb.accept(tree.toString());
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
        public void sub(String url, String label) {
            if (url != null && url.startsWith("http") && !tab.subs.containsKey(url)) tab.subs.put(url, label);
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
                    .setNeutralButton("Ver imágenes", (d, w) -> showImages(t))
                    .setNegativeButton("Páginas de video", (d, w) -> showPages(t)).show();
            return;
        }
        final Context dc = ui.dialogContext(this);
        final String ua = t.web.getSettings().getUserAgentString();
        final boolean[] showShort = {false};
        final int[] hidden = {0};
        final List<Preview.Info> rows = new ArrayList<>();

        LinearLayout outer = new LinearLayout(dc);
        outer.setOrientation(LinearLayout.VERTICAL);
        final SheetDialog[] holder = new SheetDialog[1];
        outer.addView(mediaTabs(dc, 0, t, () -> holder[0].dismiss()));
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
        holder[0] = new SheetDialog(this, ui, "Videos en esta página", outer,
                "Descargar todos", v -> {
                    List<String> urls = new ArrayList<>();
                    for (Preview.Info i : rows) urls.add(i.url);
                    downloadAll(t, urls);
                },
                "Reiniciar", null, "Cerrar");
        holder[0].setOnDismissListener(d -> videosRefresh = null);
        refreshRef[0] = refresh;
        holder[0].show(this, 0.85f);
        holder[0].getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            resetVideos(t);
            showShort[0] = false;
            refresh.run();
            toast("Lista reiniciada, buscando de nuevo…");
        });
        videosRefresh = refresh;
        refresh.run();
    }

    /** Pestañas Videos | Imágenes | Páginas arriba del panel de medios. */
    private LinearLayout mediaTabs(Context dc, int active, Tab t, Runnable dismiss) {
        LinearLayout bar = new LinearLayout(dc);
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));
        bar.setBackground(Ui.round(ui.field, dp(14)));
        String[] names = {"Videos", "Imágenes", "Páginas"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            boolean on = i == active;
            Button b = ui.flatButton(dc, names[i], on ? ui.text : ui.muted);
            if (on) {
                b.setBackground(Ui.round(ui.card, dp(10)));
                b.setTypeface(null, android.graphics.Typeface.BOLD);
            }
            if (!on) b.setOnClickListener(v -> {
                dismiss.run();
                if (idx == 0) showVideos();
                else if (idx == 1) showImages(t);
                else showPages(t);
            });
            bar.addView(b, new LinearLayout.LayoutParams(0, dp(40), 1f));
        }
        LinearLayout wrap = new LinearLayout(dc);
        wrap.setPadding(0, 0, 0, dp(8));
        wrap.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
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
        final SheetDialog[] holder = new SheetDialog[1];
        outer.addView(mediaTabs(dc, 1, t, () -> holder[0].dismiss()));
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
        holder[0] = new SheetDialog(this, ui, "Imágenes", outer, "Descargar", null, "Todas", null, "Cerrar");
        holder[0].setOnDismissListener(d -> imagesRefresh = null);
        refreshRef[0] = refresh;
        holder[0].show(this, 0.85f);
        holder[0].getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            boolean allSel = true;
            for (Preview.ImageInfo i : visible) if (!i.selected) allSel = false;
            for (Preview.ImageInfo i : visible) i.selected = !allSel;
            refresh.run();
        });
        holder[0].getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            final List<Preview.ImageInfo> sel = new ArrayList<>();
            for (Preview.ImageInfo i : visible) if (i.selected) sel.add(i);
            holder[0].dismiss();
            askFolder(() -> {
                String base = suggestedName(t);
                int n = 0;
                for (Preview.ImageInfo i : sel) {
                    n++;
                    enqueueImage(t, i.url, base + " imagen " + n);
                    i.selected = false;
                }
                toast(n + " imagen(es) en camino. Míralas en Descargas.");
            });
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
                .setPositiveButton("Descargar", (d, w) -> askFolder(() -> {
                    enqueueImage(t, info.url, suggestedName(t) + " imagen");
                    toast("Descargando imagen. Mírala en Descargas.");
                }))
                .setNegativeButton("Cerrar", null).show();
    }

    // ---------- Descarga masiva desde una página de mosaicos ----------

    private static final String TILES_JS =
            "(function(){var out=[],seen={};var here=location.href.split('#')[0];"
            + "document.querySelectorAll('a[href]').forEach(function(a){try{"
            + "var h=a.href;if(!h||h.indexOf('http')!==0||seen[h])return;if(h.split('#')[0]===here)return;"
            + "var img=a.querySelector('img,video[poster]');var th='';"
            + "if(img){th=img.currentSrc||img.src||img.getAttribute('poster')||img.getAttribute('data-src')||'';}"
            + "else{var el=a.querySelector('[style*=background]')||a;var bg=getComputedStyle(el).backgroundImage;"
            + "var m=bg&&bg.match(/url\\([\"']?(.*?)[\"']?\\)/);if(m)th=m[1];}"
            + "if(!th||th.indexOf('data:')===0)return;"
            + "var r=a.getBoundingClientRect();if(r.width<70||r.height<40)return;"
            + "var ti=(a.getAttribute('title')||(img&&img.getAttribute('alt'))||a.innerText||'').trim().replace(/\\s+/g,' ').slice(0,120);"
            + "seen[h]=1;out.push([h,new URL(th,location.href).href,ti]);}catch(e){}});"
            + "return JSON.stringify(out);})()";

    private static class PageTile {
        String url, title;
        Preview.ImageInfo thumb;
        boolean selected = true;
    }

    /** Lista de mosaicos de la página (enlaces con miniatura) para descargarlos todos. */
    private void showPages(final Tab t) {
        final Context dc = ui.dialogContext(this);
        final String ua = t.web.getSettings().getUserAgentString();
        final List<PageTile> tiles = new ArrayList<>();
        LinearLayout outer = new LinearLayout(dc);
        outer.setOrientation(LinearLayout.VERTICAL);
        final SheetDialog[] holder = new SheetDialog[1];
        outer.addView(mediaTabs(dc, 2, t, () -> holder[0].dismiss()));

        TextView qTitle = ui.label(dc, "Calidad para todos", 13, ui.muted);
        qTitle.setPadding(dp(4), 0, 0, dp(4));
        outer.addView(qTitle);
        final RadioGroup quality = new RadioGroup(dc);
        quality.setOrientation(RadioGroup.HORIZONTAL);
        String[] qn = {"La mejor", "720p", "480p"};
        final int[] qh = {0, 720, 480};
        int savedQ = Prefs.get(this).getInt("masiva_calidad", 0);
        for (int i = 0; i < qn.length; i++) {
            RadioButton rb = new RadioButton(dc);
            rb.setId(View.generateViewId());
            rb.setText(qn[i]);
            rb.setTag(qh[i]);
            rb.setMinHeight(dp(44));
            quality.addView(rb);
            if (qh[i] == savedQ) quality.check(rb.getId());
        }
        if (quality.getCheckedRadioButtonId() == -1) quality.check(quality.getChildAt(0).getId());
        outer.addView(quality);

        Button more = ui.flatButton(dc, "↓ Deslizar la página para cargar más mosaicos", ui.accentText);
        more.setOnClickListener(v -> {
            holder[0].dismiss();
            autoScrollTiles(t);
        });
        outer.addView(more, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        ScrollView scroll = new ScrollView(dc);
        final LinearLayout list = new LinearLayout(dc);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        outer.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                if (holder[0] == null || !holder[0].isShowing()) return;
                list.removeAllViews();
                int sel = 0;
                for (final PageTile pt : tiles) {
                    if (pt.selected) sel++;
                    Preview.probeImage(pt.thumb, ua, this);
                    LinearLayout row = new LinearLayout(dc);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(10), dp(8), dp(10), dp(8));
                    row.setBackground(Ui.round(ui.card, dp(16)));
                    FrameLayout f = new FrameLayout(dc);
                    f.setBackground(Ui.round(0xFF1C2537, dp(10)));
                    f.setClipToOutline(true);
                    android.widget.ImageView img = new android.widget.ImageView(dc);
                    img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                    if (pt.thumb.thumb != null) img.setImageBitmap(pt.thumb.thumb);
                    f.addView(img, new FrameLayout.LayoutParams(dp(112), dp(64)));
                    row.addView(f);
                    TextView name = ui.label(dc, pt.title.isEmpty() ? AdBlocker.host(pt.url) : pt.title, 14, ui.text);
                    name.setMaxLines(2);
                    name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    name.setPadding(dp(12), 0, dp(8), 0);
                    row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    TextView check = new TextView(dc);
                    check.setText(pt.selected ? "✓" : "");
                    check.setGravity(Gravity.CENTER);
                    check.setTextColor(ui.onAccent);
                    android.graphics.drawable.GradientDrawable ring = Ui.round(pt.selected ? ui.accent : 0x00000000, dp(12));
                    ring.setStroke(dp(2), pt.selected ? ui.accent : ui.muted);
                    check.setBackground(ring);
                    row.addView(check, new LinearLayout.LayoutParams(dp(24), dp(24)));
                    final Runnable self = this;
                    row.setOnClickListener(v -> {
                        pt.selected = !pt.selected;
                        self.run();
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.bottomMargin = dp(8);
                    list.addView(row, lp);
                }
                if (tiles.isEmpty()) {
                    TextView msg = ui.label(dc, "No encontré mosaicos de video en esta página.\n\nAbre la página donde aparecen todos los videos en cuadritos y vuelve a intentarlo.", 14, ui.muted);
                    msg.setPadding(dp(8), dp(16), dp(8), dp(16));
                    list.addView(msg);
                }
                holder[0].setTitle(tiles.size() + " páginas de video");
                Button dl = holder[0].getButton(AlertDialog.BUTTON_POSITIVE);
                dl.setText(sel > 0 ? "Descargar " + sel : "Descargar");
                dl.setEnabled(sel > 0);
                holder[0].getButton(AlertDialog.BUTTON_NEUTRAL).setText(sel == tiles.size() && sel > 0 ? "Ninguno" : "Todos");
            }
        };
        holder[0] = new SheetDialog(this, ui, "Páginas de video", outer, "Descargar", null, "Todos", null, "Cerrar");
        holder[0].show(this, 0.88f);
        holder[0].getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            boolean all = true;
            for (PageTile pt : tiles) if (!pt.selected) all = false;
            for (PageTile pt : tiles) pt.selected = !all;
            refresh.run();
        });
        holder[0].getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            View qs = quality.findViewById(quality.getCheckedRadioButtonId());
            int maxH = qs != null && qs.getTag() instanceof Integer ? (Integer) qs.getTag() : 0;
            Prefs.get(this).edit().putInt("masiva_calidad", maxH).apply();
            List<PageTile> chosen = new ArrayList<>();
            for (PageTile pt : tiles) if (pt.selected) chosen.add(pt);
            holder[0].dismiss();
            final int fmax = maxH;
            ui.dialog(this).setTitle("¿Cómo descargar " + chosen.size() + "?")
                    .setItems(new String[]{
                            "Uno por uno en pantalla (como a mano): abre cada video, lo baja, espera a que termine y pasa al siguiente",
                            "Todos en segundo plano (más rápido)"}, (d, w) -> {
                        if (w == 0) askFolder(() -> startAutopilot(t, chosen, fmax));
                        else askFolder(() -> enqueuePages(t, chosen, fmax));
                    })
                    .setNegativeButton("Cancelar", null).show();
        });
        t.web.evaluateJavascript(TILES_JS, value -> {
            try {
                Object o = new org.json.JSONTokener(value).nextValue();
                JSONArray a = new JSONArray(o instanceof String ? (String) o : "[]");
                for (int i = 0; i < a.length(); i++) {
                    JSONArray e = a.getJSONArray(i);
                    PageTile pt = new PageTile();
                    pt.url = e.getString(0);
                    pt.thumb = new Preview.ImageInfo(e.getString(1), t.pageUrl);
                    pt.title = e.optString(2, "");
                    tiles.add(pt);
                }
            } catch (Exception ignored) {
            }
            refresh.run();
        });
    }

    // El que revisa las páginas una por una en una vista oculta.
    private WebView crawlWeb;
    private LinearLayout crawlBar;
    private TextView crawlText;
    private boolean crawlCancel;

    private static final String CRAWL_MUTE_JS =
            "(function(){try{var p=HTMLMediaElement.prototype.play;HTMLMediaElement.prototype.play=function(){this.muted=true;return p.apply(this,arguments);};}catch(e){}})();";
    private static final String CRAWL_PLAY_JS =
            "(function(){try{document.querySelectorAll('video').forEach(function(v){v.muted=true;var r=v.play();if(r&&r.catch)r.catch(function(){});});"
            + "var b=document.querySelector('.vjs-big-play-button,.jw-icon-display,.plyr__control--overlaid,.ytp-large-play-button,[aria-label*=\"Play\"],[aria-label*=\"Reproducir\"],button[class*=play],div[class*=play-button]');"
            + "if(b)b.click();}catch(e){}})();";

    /** Desliza la página hacia abajo solo, hasta que ya no carguen más mosaicos, y abre la lista. */
    private void autoScrollTiles(final Tab t) {
        if (autoRunning) {
            toast("Espera a que termine la descarga uno por uno");
            return;
        }
        autoRunning = true;
        autoStop = false;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        showAutoBar();
        final int[] still = {0}, rounds = {0};
        final long[] lastH = {-1}, lastN = {-1};
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (autoStop || still[0] >= 4 || rounds[0] >= 400) {
                autoRunning = false;
                autoBar.setVisibility(View.GONE);
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                showPages(t);
                return;
            }
            rounds[0]++;
            t.web.evaluateJavascript("(function(){var e=document.scrollingElement||document.documentElement;"
                    + "window.scrollTo(0,e.scrollHeight);window.dispatchEvent(new Event('scroll'));"
                    + "var n=0;document.querySelectorAll('a[href]').forEach(function(a){if(a.querySelector('img,video[poster]'))n++;});"
                    + "return e.scrollHeight+','+n;})()", v -> {
                long h = -1, n = -1;
                try {
                    String[] p = v.replace("\"", "").split(",");
                    h = Long.parseLong(p[0].trim());
                    n = Long.parseLong(p[1].trim());
                } catch (Exception ignored) {
                }
                if (h == lastH[0] && n == lastN[0]) still[0]++;
                else still[0] = 0;
                lastH[0] = h;
                lastN[0] = n;
                autoText.setText("Deslizando para cargar más… " + (n >= 0 ? n + " mosaicos" : "")
                        + (still[0] > 0 ? " · revisando si hay más" : ""));
                autoH.postDelayed(tick[0], 1800);
            });
        };
        toast("Deslizando la página. Toca Detener cuando quieras ver la lista.");
        tick[0].run();
    }

    // ---------- Piloto automático: hace lo mismo que la descarga a mano, un video a la vez ----------
    private boolean autoRunning, autoStop;
    private LinearLayout autoBar;
    private TextView autoText;
    private final android.os.Handler autoH = new android.os.Handler(android.os.Looper.getMainLooper());

    private void showAutoBar() {
        if (autoBar == null) {
            autoBar = new LinearLayout(this);
            autoBar.setGravity(Gravity.CENTER_VERTICAL);
            autoBar.setPadding(dp(16), dp(6), dp(8), dp(6));
            autoBar.setBackground(Ui.round(ui.text, dp(24)));
            autoBar.setElevation(dp(6));
            autoText = ui.label(this, "", 13, ui.bg);
            autoBar.addView(autoText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button stop = ui.flatButton(this, "Detener", ui.bg);
            stop.setOnClickListener(v -> {
                autoStop = true;
                autoText.setText("Deteniendo…");
            });
            autoBar.addView(stop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.BOTTOM;
            lp.setMargins(dp(16), 0, dp(16), dp(160));
            ((FrameLayout) mainLayout.getParent()).addView(autoBar, lp);
        }
        autoBar.setVisibility(View.VISIBLE);
        autoBar.bringToFront();
    }

    private void startAutopilot(final Tab t, final List<PageTile> pages, final int maxH) {
        if (pages.isEmpty()) return;
        if (autoRunning) {
            toast("Ya hay una descarga uno por uno en curso");
            return;
        }
        autoRunning = true;
        autoStop = false;
        final String listUrl = t.pageUrl;
        final String folder = folderForNext;
        final boolean convert = Prefs.bool(this, Prefs.CONVERT_MP4, true);
        final int[] idx = {0}, ok = {0};
        final List<String> missing = new ArrayList<>();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        showAutoBar();
        final Runnable[] step = new Runnable[1];

        final Runnable end = () -> {
            autoRunning = false;
            if (autoBar != null) autoBar.setVisibility(View.GONE);
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (listUrl != null && listUrl.startsWith("http")) t.web.loadUrl(listUrl);
            String msg = ok[0] + " de " + pages.size() + " videos descargados uno por uno.";
            if (!missing.isEmpty()) msg += "\n\nNo se pudieron:\n• " + android.text.TextUtils.join("\n• ", missing);
            if (autoStop) msg = "Detenido.\n\n" + msg;
            ui.dialog(this).setTitle("Descarga uno por uno").setMessage(msg)
                    .setPositiveButton("Ver descargas", (d, w) -> startActivity(new Intent(this, DownloadsActivity.class)))
                    .setNegativeButton("Cerrar", null).show();
        };

        step[0] = () -> {
            if (autoStop || idx[0] >= pages.size()) { end.run(); return; }
            final int my = idx[0];
            final PageTile pt = pages.get(my);
            final String label = pt.title != null && !pt.title.isEmpty() ? pt.title : "video " + (my + 1);
            autoText.setText((my + 1) + " de " + pages.size() + " · abriendo el video…");
            if (current != t) select(t);
            t.videos.clear();
            t.infos.clear();
            t.web.loadUrl(pt.url);
            final long start = System.currentTimeMillis();
            final long[] firstHit = {0};
            final Runnable[] look = new Runnable[1];
            look[0] = () -> {
                if (autoStop) { end.run(); return; }
                long now = System.currentTimeMillis();
                String pick = null;
                boolean anyPlaying = false;
                synchronized (t.infos) {
                    for (Preview.Info in : t.infos.values()) if (in.playing) anyPlaying = true;
                    for (Preview.Info in : t.infos.values()) {
                        if (anyPlaying && !in.playing) continue;
                        String l = in.url.toLowerCase(Locale.ROOT);
                        if (l.contains(".mpd")) continue;
                        if (l.contains(".m3u8") && l.contains("master")) { pick = in.url; break; }
                    }
                    if (pick == null) for (Preview.Info in : t.infos.values()) {
                        if (anyPlaying && !in.playing) continue;
                        if (in.url.toLowerCase(Locale.ROOT).contains(".m3u8")) { pick = in.url; break; }
                    }
                    if (pick == null) for (Preview.Info in : t.infos.values()) {
                        if (anyPlaying && !in.playing) continue;
                        if (!in.url.toLowerCase(Locale.ROOT).contains(".mpd")) { pick = in.url; break; }
                    }
                }
                if (pick != null && firstHit[0] == 0) firstHit[0] = now;
                // Esperar un poco después de ver el primer video, por si el bueno aparece después (anuncios, avances).
                boolean settled = pick != null && (anyPlaying ? now - firstHit[0] > 2500 : now - firstHit[0] > 5000);
                if (settled) {
                    String referer = t.videos.containsKey(pick) ? t.videos.get(pick) : pt.url;
                    boolean hls = pick.toLowerCase(Locale.ROOT).contains(".m3u8");
                    final long id = Db.get(this).add(pick, referer, t.web.getSettings().getUserAgentString(),
                            Storage.safeName(label), hls ? Db.KIND_HLS : Db.KIND_FILE, convert, false, null, null, maxH);
                    if (folder != null) Db.get(this).setFolder(id, folder);
                    DownloadService.kick(this);
                    t.web.evaluateJavascript("document.querySelectorAll('video').forEach(function(v){try{v.pause()}catch(e){}})", null);
                    final Runnable[] wait = new Runnable[1];
                    wait[0] = () -> {
                        Db.Item it = Db.get(this).item(id);
                        if (it == null) { missing.add(label + " (se quitó de Descargas)"); idx[0]++; step[0].run(); return; }
                        if (it.status == Db.DONE) { ok[0]++; idx[0]++; autoH.postDelayed(step[0], 1200); return; }
                        if (it.status == Db.FAILED) { missing.add(label + ": " + (it.error != null ? it.error : "falló")); idx[0]++; autoH.postDelayed(step[0], 1200); return; }
                        String pr = it.total > 0 ? (int) (100 * it.done / Math.max(1, it.total)) + "%"
                                : (it.segTotal > 0 ? (int) (100L * it.segDone / it.segTotal) + "%" : Ui.size(it.done));
                        autoText.setText((my + 1) + " de " + pages.size() + " · descargando " + pr + (autoStop ? " · se detiene al terminar este" : ""));
                        autoH.postDelayed(wait[0], 1500);
                    };
                    autoH.postDelayed(wait[0], 1500);
                    return;
                }
                if (now - start > 30000) {
                    missing.add(label + ": no encontré el video");
                    idx[0]++;
                    step[0].run();
                    return;
                }
                long secs = (now - start) / 1000;
                autoText.setText((my + 1) + " de " + pages.size() + " · buscando el video (" + secs + " s)…");
                if (secs % 4 == 2) t.web.evaluateJavascript(CRAWL_PLAY_JS, null);
                autoH.postDelayed(look[0], 1000);
            };
            autoH.postDelayed(look[0], 2500);
        };
        step[0].run();
    }

    /** Manda cada página a Descargas; el servicio busca el video aunque la pantalla esté apagada. */
    private void enqueuePages(Tab t, List<PageTile> pages, int maxH) {
        String ua = t.web.getSettings().getUserAgentString();
        boolean convert = Prefs.bool(this, Prefs.CONVERT_MP4, true);
        int n = 0;
        for (PageTile pt : pages) {
            n++;
            String name = Storage.safeName(pt.title != null && !pt.title.isEmpty() ? pt.title : "video " + n);
            long id = Db.get(this).add(pt.url, pt.url, ua, name, Db.KIND_PAGE, convert, false, null, null, maxH);
            if (folderForNext != null) Db.get(this).setFolder(id, folderForNext);
        }
        DownloadService.kick(this);
        ui.dialog(this).setTitle("Descarga masiva")
                .setMessage(n + " páginas enviadas a Descargas.\n\nNavNas busca el video de cada una y lo descarga, aunque apagues la pantalla. "
                        + "Si alguna página esconde el video, se revisará con la app abierta.")
                .setPositiveButton("Ver descargas", (d, w) -> startActivity(new Intent(this, DownloadsActivity.class)))
                .setNegativeButton("Seguir navegando", null).show();
    }

    private boolean crawling, crawlStoppedByUser;
    private final android.os.Handler crawlHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable crawlWatch = new Runnable() {
        @Override
        public void run() {
            if (!crawling && !crawlStoppedByUser) {
                List<Db.Item> pend = Db.get(MainActivity.this).needsBrowser();
                if (!pend.isEmpty()) browserCheck(pend);
            }
            crawlHandler.postDelayed(this, 15000);
        }
    };

    /** Revisa con un navegador oculto las páginas donde el video solo aparece al reproducir. */
    private void browserCheck(final List<Db.Item> pages) {
        if (pages.isEmpty() || crawling) return;
        crawling = true;
        crawlCancel = false;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (crawlWeb == null) {
            crawlWeb = new WebView(this);
            WebSettings s = crawlWeb.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setMediaPlaybackRequiresUserGesture(false);
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
            CookieManager.getInstance().setAcceptThirdPartyCookies(crawlWeb, true);
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                try {
                    WebViewCompat.addDocumentStartJavaScript(crawlWeb, CRAWL_MUTE_JS, Collections.singleton("*"));
                } catch (Exception ignored) {
                }
            }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(4), dp(4));
            crawlWeb.setAlpha(0.01f);
            ((FrameLayout) mainLayout.getParent()).addView(crawlWeb, 0, lp);
        }
        if (pages.get(0).ua != null) crawlWeb.getSettings().setUserAgentString(pages.get(0).ua);
        showCrawlBar();
        final int[] idx = {0};
        final int[] ok = {0};
        final List<String> found = Collections.synchronizedList(new ArrayList<>());
        final android.os.Handler h = crawlHandler;
        final Runnable[] next = new Runnable[1];
        final Runnable[] finishOne = new Runnable[1];
        final long[] firstHit = {0};

        crawlWeb.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                return scheme == null || !(scheme.equals("http") || scheme.equals("https"));
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String u = request.getUrl().toString();
                if (AdBlocker.isAd(u, Math.max(1, adLevel))) {
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                String path = request.getUrl().getPath();
                if ((MEDIA.matcher(path == null ? "" : path).find() || MEDIA.matcher(u).find())
                        && !u.toLowerCase(Locale.ROOT).contains(".mpd") && !found.contains(u)) {
                    found.add(u);
                    if (firstHit[0] == 0) firstHit[0] = System.currentTimeMillis();
                }
                return null;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(CRAWL_PLAY_JS, null);
            }
        });

        finishOne[0] = () -> {
            if (idx[0] >= pages.size()) return;
            Db.Item it = pages.get(idx[0]);
            String pick = null;
            synchronized (found) {
                for (String u : found) if (u.toLowerCase(Locale.ROOT).contains("master") && u.toLowerCase(Locale.ROOT).contains(".m3u8")) { pick = u; break; }
                if (pick == null) for (String u : found) if (u.toLowerCase(Locale.ROOT).contains(".m3u8")) { pick = u; break; }
                if (pick == null) for (String u : found) { pick = u; break; }
            }
            if (pick != null) {
                Db.get(this).resolved(it.id, pick, pick.toLowerCase(Locale.ROOT).contains(".m3u8") ? Db.KIND_HLS : Db.KIND_FILE);
                DownloadService.kick(this);
                ok[0]++;
            } else if (!crawlCancel) {
                Db.get(this).setStatus(it.id, Db.FAILED, "No encontré el video en esta página. Ábrela y descárgalo desde Medios.");
            }
            idx[0]++;
            h.post(next[0]);
        };

        next[0] = () -> {
            if (crawlCancel || idx[0] >= pages.size()) {
                crawlWeb.stopLoading();
                crawlWeb.loadUrl("about:blank");
                hideCrawlBar();
                crawling = false;
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (!crawlCancel) toast("Revisión lista: " + ok[0] + " de " + pages.size() + " videos encontrados");
                return;
            }
            found.clear();
            firstHit[0] = 0;
            final int myIdx = idx[0];
            crawlText.setText("Revisando con la página abierta " + (myIdx + 1) + " de " + pages.size()
                    + " · no apagues la pantalla");
            crawlWeb.loadUrl(pages.get(myIdx).url);
            final long start = System.currentTimeMillis();
            final Runnable[] poll = new Runnable[1];
            poll[0] = () -> {
                if (idx[0] != myIdx) return;
                long now = System.currentTimeMillis();
                if (crawlCancel) { finishOne[0].run(); return; }
                boolean hasHls;
                synchronized (found) {
                    hasHls = false;
                    for (String u : found) if (u.toLowerCase(Locale.ROOT).contains(".m3u8")) hasHls = true;
                }
                if (firstHit[0] > 0 && now - firstHit[0] > (hasHls ? 2500 : 4000)) { finishOne[0].run(); return; }
                if (now - start > 20000) { finishOne[0].run(); return; }
                if ((now - start) / 1000 % 4 == 3) crawlWeb.evaluateJavascript(CRAWL_PLAY_JS, null);
                h.postDelayed(poll[0], 1000);
            };
            h.postDelayed(poll[0], 1500);
        };
        h.post(next[0]);
    }

    private void showCrawlBar() {
        if (crawlBar == null) {
            crawlBar = new LinearLayout(this);
            crawlBar.setGravity(Gravity.CENTER_VERTICAL);
            crawlBar.setPadding(dp(16), dp(6), dp(8), dp(6));
            crawlBar.setBackground(Ui.round(ui.text, dp(24)));
            crawlBar.setElevation(dp(6));
            crawlText = ui.label(this, "", 13, ui.bg);
            crawlBar.addView(crawlText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button cancel = ui.flatButton(this, "Cancelar", ui.bg);
            cancel.setOnClickListener(v -> {
                crawlCancel = true;
                crawlStoppedByUser = true;
                toast("Revisión detenida. Las páginas pendientes quedan en Descargas.");
            });
            crawlBar.addView(cancel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.BOTTOM;
            lp.setMargins(dp(16), 0, dp(16), dp(160));
            ((FrameLayout) mainLayout.getParent()).addView(crawlBar, lp);
        }
        crawlBar.setVisibility(View.VISIBLE);
    }

    private void hideCrawlBar() {
        if (crawlBar != null) crawlBar.setVisibility(View.GONE);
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
                    t.subs.clear();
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
                .setPositiveButton("Descargar", (d, w) -> askFolder(() -> {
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
                }))
                .setNegativeButton("Cancelar", null).show();
    }

    private void enqueue(Tab t, String url, String name, boolean convert, boolean audio) {
        enqueue(t, url, name, convert, audio, null);
    }

    private void enqueue(Tab t, String url, String name, boolean convert, boolean audio, String audioUrl) {
        enqueue(t, url, name, convert, audio, audioUrl, null);
    }

    private void enqueue(Tab t, String url, String name, boolean convert, boolean audio, String audioUrl, String subUrl) {
        String referer = t.videos.containsKey(url) ? t.videos.get(url) : t.pageUrl;
        boolean hls = url.toLowerCase(Locale.ROOT).contains(".m3u8");
        long id = Db.get(this).add(url, referer, t.web.getSettings().getUserAgentString(), name,
                hls ? Db.KIND_HLS : Db.KIND_FILE, convert, audio, audioUrl, subUrl, 0);
        if (folderForNext != null) Db.get(this).setFolder(id, folderForNext);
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
        final CheckBox subCheck = new CheckBox(dc);
        subCheck.setText("Descargar subtítulos");
        subCheck.setMinHeight(dp(44));
        subCheck.setVisibility(View.GONE);
        box.addView(subCheck);
        final RadioGroup subGroup = new RadioGroup(dc);
        subGroup.setVisibility(View.GONE);
        box.addView(subGroup);
        final java.util.function.BiConsumer<String, String> addSub = (sUrl, sLabel) -> {
            for (int i = 0; i < subGroup.getChildCount(); i++)
                if (sUrl.equals(subGroup.getChildAt(i).getTag())) return;
            RadioButton rb = new RadioButton(subGroup.getContext());
            rb.setId(View.generateViewId());
            rb.setText(sLabel);
            rb.setTag(sUrl);
            rb.setMinHeight(dp(44));
            subGroup.addView(rb);
            if (subGroup.getChildCount() == 1) subGroup.check(rb.getId());
            subCheck.setVisibility(View.VISIBLE);
            subGroup.setVisibility(subGroup.getChildCount() > 1 && subCheck.isChecked() ? View.VISIBLE : View.GONE);
        };
        subCheck.setOnCheckedChangeListener((b, on) -> subGroup.setVisibility(on && subGroup.getChildCount() > 1 ? View.VISIBLE : View.GONE));
        synchronized (t.subs) {
            for (Map.Entry<String, String> e : t.subs.entrySet()) addSub.accept(e.getKey(), e.getValue());
        }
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
                    String subUrl = null;
                    if (subCheck.isChecked()) {
                        View ss = subGroup.findViewById(subGroup.getCheckedRadioButtonId());
                        if (ss != null && ss.getTag() != null) subUrl = ss.getTag().toString();
                    }
                    final String fChosen = chosen, fName = n, fAudioUrl = audioUrl, fSubUrl = subUrl;
                    final boolean fAudio = audio, fConvert = hls && convert.isChecked();
                    askFolder(() -> {
                        enqueue(t, fChosen, fName, fConvert, fAudio, fAudioUrl, fSubUrl);
                        toast("Descargando. Puedes seguir navegando o cerrar la app.");
                    });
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
                List<Hls.AudioTrack> sts = new ArrayList<>();
                double secs = 0;
                try {
                    String body = Hls.text(url, referer, ua);
                    vs = Hls.variants(url, body);
                    ats = Hls.audioTracks(url, body);
                    sts = Hls.subtitleTracks(url, body);
                    if (vs.isEmpty()) secs = Hls.media(url, body).seconds;
                    else secs = Hls.media(vs.get(0).url, Hls.text(vs.get(0).url, referer, ua)).seconds;
                } catch (Exception ignored) {
                }
                final List<Hls.Variant> fvs = vs;
                final List<Hls.AudioTrack> fats = ats;
                final List<Hls.AudioTrack> fsts = sts;
                final double fsecs = secs;
                runOnUiThread(() -> {
                    if (!dlg.isShowing()) return;
                    tracks.addAll(fats);
                    for (Hls.AudioTrack st : fsts) addSub.accept(st.url, st.label());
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
                    t.subs.clear();
                    t.web.loadDataWithBaseURL(null, homeHtml(), "text/html", "utf-8", null);
                    updateChrome();
                    break;
            }
            return true;
        });
        pm.show();
    }

    // ---------- Menú "Más" ----------

    private void showMore() {
        if (current == null) return;
        final Tab t = current;
        final String host = AdBlocker.host(t.pageUrl);
        final boolean onPage = t.pageUrl.startsWith("http");
        Context dc = ui.dialogContext(this);
        ScrollView scroll = new ScrollView(dc);
        LinearLayout list = new LinearLayout(dc);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        final android.app.Dialog[] d = new android.app.Dialog[1];
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add("Nueva pestaña"); acts.add(() -> newTab(null, true));
        labels.add("Nueva pestaña privada"); acts.add(() -> newTab(null, true, null, true));
        if (t.web.canGoForward()) { labels.add("Adelante"); acts.add(() -> t.web.goForward()); }
        if (onPage) { labels.add("Buscar en la página"); acts.add(this::openFind); }
        labels.add("Favoritos e historial"); acts.add(() -> startActivity(new Intent(this, SavedActivity.class)));
        labels.add("Biblioteca de videos"); acts.add(() -> startActivity(new Intent(this, LibraryActivity.class)));
        if (onPage) { labels.add("Agregar a la pantalla de inicio"); acts.add(() -> addToHome(t)); }
        if (onPage) {
            labels.add("Compartir página");
            acts.add(() -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, t.pageUrl), "Compartir")));
        }
        labels.add(t.desktop ? "Modo escritorio: activado" : "Modo escritorio: apagado");
        acts.add(() -> {
            t.desktop = !t.desktop;
            t.web.getSettings().setUserAgentString(t.desktop ? DESKTOP_UA : mobileUa);
            t.web.reload();
        });
        if (onPage && host != null) {
            labels.add(allowSites.contains(host) ? "Activar bloqueo en este sitio" : "Desactivar bloqueo en este sitio");
            acts.add(() -> {
                Set<String> st = Prefs.allowSites(this);
                if (st.contains(host)) st.remove(host);
                else st.add(host);
                Prefs.setAllowSites(this, st);
                loadSettings();
                t.web.reload();
            });
        }
        labels.add("Página de inicio");
        acts.add(() -> {
            t.pageUrl = "";
            t.title = "";
            t.videos.clear();
            t.infos.clear();
            t.web.loadDataWithBaseURL(null, homeHtml(), "text/html", "utf-8", null);
            updateChrome();
        });
        labels.add("Buscar actualización"); acts.add(() -> UpdateChecker.check(this, true));
        labels.add("Ajustes"); acts.add(() -> startActivity(new Intent(this, SettingsActivity.class)));
        for (int i = 0; i < labels.size(); i++) {
            final Runnable r = acts.get(i);
            TextView row = ui.label(dc, labels.get(i), 16, ui.text);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinHeight(dp(52));
            row.setPadding(dp(12), 0, dp(12), 0);
            row.setBackground(Ui.round(Color.TRANSPARENT, dp(12)));
            row.setOnClickListener(v -> { d[0].dismiss(); r.run(); });
            list.addView(row);
        }
        d[0] = ui.sheet(this, "Más opciones", scroll);
        d[0].show();
        int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.8f);
        scroll.post(() -> {
            if (d[0].getWindow() != null && d[0].getWindow().getDecorView().getHeight() > max)
                Ui.sheetHeight(d[0], this, 0.8f);
        });
    }

    // ---------- Acceso directo en la pantalla de inicio ----------

    private Bitmap letterIcon(String text) {
        int size = 192;
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(ui.accent);
        c.drawRoundRect(0, 0, size, size, 48, 48, p);
        p.setColor(ui.onAccent);
        p.setTextSize(100);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        android.graphics.Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(text, size / 2f, size / 2f - (fm.ascent + fm.descent) / 2f, p);
        return b;
    }

    private void addToHome(Tab t) {
        android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            toast("Tu pantalla de inicio no permite agregar accesos directos");
            return;
        }
        String host = AdBlocker.host(t.pageUrl);
        String label = t.title != null && !t.title.isEmpty() ? t.title : (host != null ? host.replace("www.", "") : "Sitio");
        String shortLabel = label.length() > 12 ? label.substring(0, 11) + "…" : label;
        Bitmap ic = t.icon != null && t.icon.getWidth() >= 48 ? Bitmap.createScaledBitmap(t.icon, 192, 192, true)
                : letterIcon(host != null && host.replace("www.", "").length() > 0 ? host.replace("www.", "").substring(0, 1).toUpperCase(Locale.ROOT) : "N");
        Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse(t.pageUrl), this, MainActivity.class);
        android.content.pm.ShortcutInfo info = new android.content.pm.ShortcutInfo.Builder(this, "sitio_" + Math.abs(t.pageUrl.hashCode()))
                .setShortLabel(shortLabel)
                .setLongLabel(label.length() > 25 ? label.substring(0, 24) + "…" : label)
                .setIcon(android.graphics.drawable.Icon.createWithBitmap(ic))
                .setIntent(open)
                .build();
        try {
            sm.requestPinShortcut(info, null);
        } catch (Exception e) {
            toast("No se pudo agregar el acceso directo");
        }
    }

    // ---------- Enlace copiado en el portapapeles ----------

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || !Prefs.bool(this, "portapapeles", true)) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            ClipData c = cm.getPrimaryClip();
            if (c == null || c.getItemCount() == 0) return;
            CharSequence txt = c.getItemAt(0).coerceToText(this);
            if (txt == null) return;
            Matcher m = Pattern.compile("https?://\\S+").matcher(txt);
            if (!m.find()) return;
            String url = m.group();
            String last = Prefs.get(this).getString("ultimo_portapapeles", "");
            if (url.equals(last) || (current != null && url.equals(current.pageUrl))) return;
            Prefs.get(this).edit().putString("ultimo_portapapeles", url).apply();
            clipUrl = url;
            String host = AdBlocker.host(url);
            clipText.setText("¿Usar el enlace copiado?\n" + (host != null ? host : url));
            clipBar.setVisibility(View.VISIBLE);
        } catch (Exception ignored) {
        }
    }

    private void downloadFromClip(String url) {
        if (url == null) return;
        String lower = url.toLowerCase(Locale.ROOT);
        if (MEDIA.matcher(lower).find() || IMAGE.matcher(lower).find()) {
            Tab t = current != null ? current : newTab(null, true);
            if (IMAGE.matcher(lower).find()) {
                askFolder(() -> {
                    enqueueImage(t, url, suggestedName(t) + " imagen");
                    toast("Descargando imagen. Mírala en Descargas.");
                });
            } else {
                downloadSheet(t, url, null);
            }
        } else {
            Tab t = newTab(url, true);
            t.autoMedia = true;
            toast("Abriendo la página; en cuanto encuentre videos te los muestro");
        }
    }

    /** Accesos de la página de inicio. */
    private class HomeBridge {
        @JavascriptInterface
        public void downloads() {
            runOnUiThread(() -> startActivity(new Intent(MainActivity.this, DownloadsActivity.class)));
        }

        @JavascriptInterface
        public void last() {
            runOnUiThread(() -> {
                String u = Prefs.get(MainActivity.this).getString("ultimo_uri", null);
                if (u == null) return;
                startActivity(new Intent(MainActivity.this, PlayerActivity.class).setData(Uri.parse(u))
                        .putExtra(PlayerActivity.EXTRA_TITLE, Prefs.get(MainActivity.this).getString("ultimo_titulo", "")));
            });
        }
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
