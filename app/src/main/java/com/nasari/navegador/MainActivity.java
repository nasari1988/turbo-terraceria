package com.nasari.navegador;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputType;
import android.util.TypedValue;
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
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.ByteArrayInputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern MEDIA = Pattern.compile(
            "\\.(mp4|m4v|webm|mkv|mov|flv|3gp|avi|m3u8|mpd)(\\?|#|$)", Pattern.CASE_INSENSITIVE);

    private static final String HOME_HTML =
            "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>"
            + "<body style='font-family:sans-serif;background:#121821;color:#e8edf3;padding:24px'>"
            + "<h2 style='color:#FF6B2C'>Navegador Videos</h2>"
            + "<p>1. Escribe o pega arriba la dirección de la página.</p>"
            + "<p>2. Reproduce el video unos segundos.</p>"
            + "<p>3. Toca el botón <b>Videos</b>: ahí aparecen los videos encontrados. Toca uno y elige <b>Descargar</b>.</p>"
            + "<p>Los videos se guardan en la carpeta <b>Descargas</b> del teléfono.</p>"
            + "<p style='color:#8a96a6'>Los anuncios se bloquean automáticamente. Puedes apagarlo en el menú ⋮ si una página no carga bien.</p>"
            + "</body></html>";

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

    private WebView web;
    private EditText urlBar;
    private Button videosBtn;
    private ProgressBar progress;
    private TextView status;
    private LinearLayout mainLayout;
    private FrameLayout fullscreen;
    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;

    private SharedPreferences prefs;
    private volatile boolean adBlock = true;
    private boolean desktop = false;
    private String mobileUa;
    private volatile String pageUrl = "";
    private volatile boolean sawBlob = false;
    private int activeDownloads = 0;

    /** url del video -> página donde se encontró */
    private final Map<String, String> videos = Collections.synchronizedMap(new LinkedHashMap<>());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("ajustes", MODE_PRIVATE);
        adBlock = prefs.getBoolean("adblock", true);
        AdBlocker.init(this);
        buildUi();
        setupWebView();

        String start = urlFromIntent(getIntent());
        if (start != null) go(start);
        else if (savedInstanceState == null) web.loadDataWithBaseURL(null, HOME_HTML, "text/html", "utf-8", null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String u = urlFromIntent(intent);
        if (u != null) go(u);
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

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private Button smallButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.TRANSPARENT);
        return b;
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#121821"));

        mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#1E2A3A"));
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));

        Button back = smallButton("‹");
        back.setTextSize(22);
        back.setOnClickListener(v -> { if (web.canGoBack()) web.goBack(); });

        urlBar = new EditText(this);
        urlBar.setSingleLine(true);
        urlBar.setHint("Escribe una dirección");
        urlBar.setHintTextColor(Color.parseColor("#8a96a6"));
        urlBar.setTextColor(Color.WHITE);
        urlBar.setTextSize(14);
        urlBar.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        urlBar.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlBar.setSelectAllOnFocus(true);
        urlBar.setBackgroundColor(Color.parseColor("#2A3A50"));
        urlBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        urlBar.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                go(urlBar.getText().toString());
                return true;
            }
            return false;
        });

        videosBtn = smallButton("Videos (0)");
        videosBtn.setTextColor(Color.parseColor("#FF6B2C"));
        videosBtn.setOnClickListener(v -> showVideos());

        Button menu = smallButton("⋮");
        menu.setTextSize(20);
        menu.setOnClickListener(this::showMenu);

        bar.addView(back, new LinearLayout.LayoutParams(dp(40), dp(44)));
        bar.addView(urlBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(videosBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        bar.addView(menu, new LinearLayout.LayoutParams(dp(40), dp(44)));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);

        web = new WebView(this);

        status = new TextView(this);
        status.setBackgroundColor(Color.parseColor("#FF6B2C"));
        status.setTextColor(Color.WHITE);
        status.setPadding(dp(12), dp(6), dp(12), dp(6));
        status.setVisibility(View.GONE);

        mainLayout.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mainLayout.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
        mainLayout.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        mainLayout.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        fullscreen = new FrameLayout(this);
        fullscreen.setBackgroundColor(Color.BLACK);
        fullscreen.setVisibility(View.GONE);

        root.addView(mainLayout, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(fullscreen, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setFitsSystemWindows(true);
        setContentView(root);
    }

    private void setupWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        mobileUa = s.getUserAgentString();

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.addJavascriptInterface(new Bridge(), "VidBridge");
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
                if (scheme == null || !(scheme.equals("http") || scheme.equals("https"))) {
                    return true; // bloquea intent://, market://, etc. (típicos de anuncios)
                }
                if (adBlock && AdBlocker.isAd(u)) {
                    toast("Anuncio bloqueado");
                    return true;
                }
                return false;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String u = request.getUrl().toString();
                if (adBlock && AdBlocker.isAd(u)) {
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                if (MEDIA.matcher(request.getUrl().getPath() == null ? "" : request.getUrl().getPath()).find()
                        || MEDIA.matcher(u).find()) {
                    addVideo(u, pageUrl);
                }
                return null;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (url != null && !url.startsWith("data:") && !url.equals(pageUrl)) {
                    pageUrl = url;
                    videos.clear();
                    sawBlob = false;
                    updateVideosButton();
                }
                if (url != null && url.startsWith("http") && !urlBar.hasFocus()) urlBar.setText(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url != null && url.startsWith("http")) {
                    pageUrl = url;
                    if (!urlBar.hasFocus()) urlBar.setText(url);
                }
                view.evaluateJavascript(SCAN_JS, null);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progress.setProgress(newProgress);
                progress.setVisibility(newProgress < 100 ? View.VISIBLE : View.GONE);
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
                return false; // sin ventanas emergentes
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
            confirmDownload(url, pageUrl, name);
        });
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
        @JavascriptInterface
        public void found(String url, String page) {
            if (url == null) return;
            if (url.startsWith("blob:")) {
                sawBlob = true;
                return;
            }
            if (!url.startsWith("http")) return;
            if (adBlock && AdBlocker.isAd(url)) return;
            addVideo(url, pageUrl.isEmpty() ? page : pageUrl);
        }
    }

    private void addVideo(String url, String page) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.matches(".*\\.(ts|m4s|aac|vtt|srt|jpg|png|gif)(\\?.*)?$")) return;
        if (videos.containsKey(url)) return;
        videos.put(url, page);
        updateVideosButton();
    }

    private void updateVideosButton() {
        runOnUiThread(() -> videosBtn.setText("Videos (" + videos.size() + ")"));
    }

    private void go(String input) {
        String t = input.trim();
        if (t.isEmpty()) return;
        String url;
        if (t.matches("(?i)^https?://.*")) url = t;
        else if (!t.contains(" ") && t.contains(".")) url = "https://" + t;
        else url = "https://duckduckgo.com/?q=" + Uri.encode(t);
        urlBar.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(urlBar.getWindowToken(), 0);
        web.requestFocus();
        web.loadUrl(url);
    }

    private static String label(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        String type = lower.contains(".m3u8") ? "[HLS] " : lower.contains(".mpd") ? "[DASH] " : "[Archivo] ";
        Uri u = Uri.parse(url);
        String last = u.getLastPathSegment();
        String host = u.getHost() == null ? "" : u.getHost();
        return type + (last == null ? "" : last) + "\n" + host;
    }

    private void showVideos() {
        final List<String> list;
        synchronized (videos) {
            list = new ArrayList<>(videos.keySet());
        }
        if (list.isEmpty()) {
            String msg = "Todavía no encontré videos en esta página.\n\n"
                    + "Dale play al video unos segundos y vuelve a tocar este botón.";
            if (sawBlob) {
                msg += "\n\nEsta página usa reproducción por partes; si después de reproducir no aparece nada, "
                        + "prueba activar \"Modo escritorio\" en el menú ⋮.";
            }
            new AlertDialog.Builder(this).setTitle("Videos").setMessage(msg).setPositiveButton("OK", null).show();
            return;
        }
        Collections.reverse(list); // los más recientes primero
        String[] items = new String[list.size()];
        for (int i = 0; i < list.size(); i++) items[i] = label(list.get(i));
        new AlertDialog.Builder(this)
                .setTitle("Videos encontrados (" + list.size() + ")")
                .setItems(items, (d, which) -> videoOptions(list.get(which)))
                .setNegativeButton("Cerrar", null)
                .show();
    }

    private void videoOptions(final String url) {
        final String page = videos.get(url);
        String[] opts = {"Descargar", "Copiar enlace", "Ver solo este video"};
        new AlertDialog.Builder(this)
                .setTitle(label(url))
                .setItems(opts, (d, which) -> {
                    if (which == 0) startDownload(url, page, null);
                    else if (which == 1) {
                        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("video", url));
                        toast("Enlace copiado");
                    } else {
                        web.loadUrl(url);
                    }
                })
                .show();
    }

    private void confirmDownload(final String url, final String page, final String name) {
        new AlertDialog.Builder(this)
                .setTitle("¿Descargar archivo?")
                .setMessage(name)
                .setPositiveButton("Descargar", (d, w) -> startDownload(url, page, name))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private String baseName() {
        return "video_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    }

    private void startDownload(String url, String page, String name) {
        String lower = url.toLowerCase(Locale.ROOT);
        String ua = web.getSettings().getUserAgentString();
        String cookies = CookieManager.getInstance().getCookie(url);
        String referer = (page != null && page.startsWith("http")) ? page : pageUrl;

        if (lower.contains(".mpd")) {
            new AlertDialog.Builder(this).setTitle("Formato DASH")
                    .setMessage("Este formato todavía no se puede bajar desde aquí. Busca en la lista otro enlace del mismo video (mp4 o HLS), o usa la grabación de pantalla.")
                    .setPositiveButton("OK", null).show();
            return;
        }

        if (lower.contains(".m3u8")) {
            activeDownloads++;
            showStatus("Preparando descarga…");
            new HlsDownloader(ua, referer, cookies).download(getContentResolver(), url, baseName(),
                    new HlsDownloader.Listener() {
                        @Override
                        public void onProgress(int done, int total) {
                            runOnUiThread(() -> showStatus("Descargando video: " + (done * 100 / total) + "% (" + done + "/" + total + ")"));
                        }

                        @Override
                        public void onDone(String fileName) {
                            runOnUiThread(() -> {
                                activeDownloads--;
                                showStatus("Listo: " + fileName + " en Descargas");
                                status.postDelayed(() -> { if (activeDownloads == 0) status.setVisibility(View.GONE); }, 6000);
                                toast("Video guardado en Descargas");
                            });
                        }

                        @Override
                        public void onError(String message) {
                            runOnUiThread(() -> {
                                activeDownloads--;
                                status.setVisibility(View.GONE);
                                new AlertDialog.Builder(MainActivity.this).setTitle("No se pudo descargar")
                                        .setMessage(message).setPositiveButton("OK", null).show();
                            });
                        }
                    });
            return;
        }

        if (name == null) {
            String guess = URLUtil.guessFileName(url, null, null);
            String ext = ".mp4";
            int dot = guess.lastIndexOf('.');
            if (dot > 0) {
                String e = guess.substring(dot).toLowerCase(Locale.ROOT);
                if (e.matches("\\.(mp4|m4v|webm|mkv|mov|flv|3gp|avi)")) ext = e;
            }
            name = baseName() + ext;
        }
        name = name.replaceAll("[^\\p{L}\\p{N}._ -]", "_");
        try {
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            if (cookies != null) r.addRequestHeader("Cookie", cookies);
            if (ua != null) r.addRequestHeader("User-Agent", ua);
            if (referer != null && referer.startsWith("http")) r.addRequestHeader("Referer", referer);
            r.setTitle(name);
            r.setDescription("Navegador Videos");
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            dm.enqueue(r);
            toast("Descargando " + name + " (mira la barra de notificaciones)");
        } catch (Exception e) {
            new AlertDialog.Builder(this).setTitle("No se pudo descargar")
                    .setMessage(String.valueOf(e.getMessage())).setPositiveButton("OK", null).show();
        }
    }

    private void showStatus(String text) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    private void showMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, "Recargar");
        pm.getMenu().add(0, 2, 1, "Adelante");
        pm.getMenu().add(0, 3, 2, adBlock ? "Bloqueo de anuncios: ACTIVADO" : "Bloqueo de anuncios: APAGADO");
        pm.getMenu().add(0, 4, 3, desktop ? "Modo escritorio: ACTIVADO" : "Modo escritorio: APAGADO");
        pm.getMenu().add(0, 5, 4, "Ver mis descargas");
        pm.getMenu().add(0, 6, 5, "Inicio / ayuda");
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    web.reload();
                    break;
                case 2:
                    if (web.canGoForward()) web.goForward();
                    break;
                case 3:
                    adBlock = !adBlock;
                    prefs.edit().putBoolean("adblock", adBlock).apply();
                    toast(adBlock ? "Bloqueo de anuncios activado" : "Bloqueo de anuncios apagado");
                    web.reload();
                    break;
                case 4:
                    desktop = !desktop;
                    web.getSettings().setUserAgentString(desktop ? DESKTOP_UA : mobileUa);
                    web.reload();
                    break;
                case 5:
                    try {
                        startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
                    } catch (Exception e) {
                        toast("Abre la app Archivos > Descargas");
                    }
                    break;
                case 6:
                    web.loadDataWithBaseURL(null, HOME_HTML, "text/html", "utf-8", null);
                    urlBar.setText("");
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
        if (customView != null) {
            exitFullscreen();
        } else if (web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    @Override
    protected void onRestoreInstanceState(Bundle savedInstanceState) {
        super.onRestoreInstanceState(savedInstanceState);
        web.restoreState(savedInstanceState);
    }
}
