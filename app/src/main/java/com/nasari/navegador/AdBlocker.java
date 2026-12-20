package com.nasari.navegador;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Bloqueador de anuncios por dominio con dos niveles:
 * estándar (1 lista) y agresivo (4 listas, más ocultar cajas y frenar redirecciones).
 */
public class AdBlocker {
    private static final String TAG = "AdBlocker";
    private static final long REFRESH_MS = 7L * 24 * 60 * 60 * 1000;

    private static final String[] STANDARD_LISTS = {
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    };
    private static final String[] AGGRESSIVE_LISTS = {
            "https://adaway.org/hosts.txt",
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
            "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/hosts/light.txt"
    };

    private static final String[] BASE = {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "google-analytics.com", "googletagmanager.com", "googletagservices.com",
            "adservice.google.com", "imasdk.googleapis.com",
            "adnxs.com", "adsrvr.org", "advertising.com", "amazon-adsystem.com",
            "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "pubmatic.com",
            "rubiconproject.com", "openx.net", "casalemedia.com", "smartadserver.com",
            "popads.net", "popcash.net", "propellerads.com", "propellerclick.com",
            "adsterra.com", "adsterratech.com", "exoclick.com", "exosrv.com",
            "juicyads.com", "trafficjunky.com", "trafficjunky.net", "hilltopads.net",
            "hilltopads.com", "clickadu.com", "adcash.com", "admaven.com", "ad-maven.com",
            "onclickads.net", "onclkds.com", "popunder.net", "mgid.com", "revcontent.com",
            "zedo.com", "yieldmo.com", "media.net", "bidswitch.net", "moatads.com",
            "scorecardresearch.com", "quantserve.com", "adform.net", "adroll.com",
            "33across.com", "sharethrough.com", "teads.tv", "spotxchange.com",
            "springserve.com", "lijit.com", "sovrn.com", "contextweb.com", "zemanta.com",
            "a-ads.com", "coinzilla.com", "bitmedia.io", "adskeeper.com", "adskeeper.co.uk",
            "galaksion.com", "monetag.com", "richpush.co", "pushame.com", "realsrv.com",
            "tsyndicate.com", "magsrv.com", "acint.net", "highperformanceformat.com",
            "profitablecpmrate.com", "profitablegatecpm.com", "effectiveratecpm.com",
            "displayvertising.com", "cpmrevenuegate.com", "adsco.re", "pushnest.com",
            "notix.io", "pushwhy.com", "fqtag.com", "yandexadexchange.net",
            "hotjar.com", "serving-sys.com", "flashtalking.com",
            "innovid.com", "vidoomy.com", "aniview.com", "primis.tech", "connatix.com",
            "adition.com", "smaato.net", "inmobi.com", "applovin.com",
            "unityads.unity3d.com", "chartboost.com", "vungle.com"
    };

    /** CSS para ocultar cajas típicas de anuncios (modo agresivo). */
    public static final String HIDE_CSS =
            "ins.adsbygoogle,[id^='google_ads'],[id^='div-gpt-ad'],[class*='adsbygoogle'],"
            + "[id*='taboola'],[class*='taboola'],[id*='outbrain'],[class*='outbrain'],"
            + ".ad,.ads,.adv,.advert,.advertisement,.ad-banner,.ad-container,.ad-slot,.ad-wrapper,"
            + ".banner-ad,.sponsored,.sponsor,[aria-label='Advertisement'],[data-ad],[data-ad-slot],"
            + "iframe[src*='doubleclick'],iframe[src*='ads.'],iframe[id^='aswift']"
            + "{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important}";

    private static volatile Set<String> standard = base();
    private static volatile Set<String> aggressive = Collections.emptySet();

    private static Set<String> base() {
        Set<String> s = new HashSet<>();
        Collections.addAll(s, BASE);
        return s;
    }

    public static void init(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            Set<String> s = base();
            for (int i = 0; i < STANDARD_LISTS.length; i++) loadList(app, STANDARD_LISTS[i], "std" + i, s);
            standard = s;
            if (Prefs.adLevel(app) >= 2) loadAggressive(app);
        }, "adblock-init").start();
    }

    public static void loadAggressive(final Context ctx) {
        if (!aggressive.isEmpty()) return;
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            Set<String> s = new HashSet<>();
            for (int i = 0; i < AGGRESSIVE_LISTS.length; i++) loadList(app, AGGRESSIVE_LISTS[i], "agr" + i, s);
            aggressive = s;
        }, "adblock-aggr").start();
    }

    public static int count(int level) {
        return level <= 0 ? 0 : standard.size() + (level >= 2 ? aggressive.size() : 0);
    }

    private static void loadList(Context ctx, String url, String name, Set<String> into) {
        File f = new File(ctx.getFilesDir(), "lista_" + name + ".txt");
        try {
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > REFRESH_MS) {
                File tmp = new File(ctx.getFilesDir(), "lista_" + name + ".tmp");
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setInstanceFollowRedirects(true);
                if (c.getResponseCode() == 200) {
                    try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    if (f.exists()) f.delete();
                    tmp.renameTo(f);
                }
                c.disconnect();
            }
        } catch (Exception e) {
            Log.w(TAG, "No se pudo bajar " + url, e);
        }
        if (!f.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f)))) {
            String line;
            while ((line = r.readLine()) != null) {
                int hash = line.indexOf('#');
                if (hash >= 0) line = line.substring(0, hash);
                line = line.trim();
                if (line.isEmpty()) continue;
                String[] p = line.split("\\s+");
                String h;
                if (p.length >= 2 && (p[0].equals("0.0.0.0") || p[0].equals("127.0.0.1"))) h = p[1];
                else if (p.length == 1) h = p[0];
                else continue;
                h = h.toLowerCase();
                if (h.contains("localhost") || h.equals("0.0.0.0") || !h.contains(".")) continue;
                into.add(h);
            }
        } catch (Exception e) {
            Log.w(TAG, "No se pudo leer " + name, e);
        }
    }

    public static String host(String url) {
        if (url == null) return null;
        String h = Uri.parse(url).getHost();
        return h == null ? null : h.toLowerCase();
    }

    /** Dominio base aproximado (últimas dos partes; tres si es tipo com.mx). */
    public static String baseDomain(String host) {
        if (host == null) return "";
        String[] p = host.split("\\.");
        if (p.length <= 2) return host;
        String last2 = p[p.length - 2] + "." + p[p.length - 1];
        if (p[p.length - 2].length() <= 3 && p[p.length - 1].length() == 2 && p.length >= 3)
            return p[p.length - 3] + "." + last2;
        return last2;
    }

    public static boolean isAd(String url, int level) {
        if (level <= 0 || url == null) return false;
        String host = host(url);
        if (host == null) return false;
        Set<String> s1 = standard;
        Set<String> s2 = level >= 2 ? aggressive : null;
        while (true) {
            if (s1.contains(host) || (s2 != null && s2.contains(host))) return true;
            int dot = host.indexOf('.');
            if (dot < 0 || host.indexOf('.', dot + 1) < 0) return false;
            host = host.substring(dot + 1);
        }
    }
}
