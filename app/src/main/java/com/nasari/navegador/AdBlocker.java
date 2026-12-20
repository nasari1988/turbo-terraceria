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
 * Bloqueador de anuncios por dominio.
 * Trae una lista base integrada y, en segundo plano, descarga la lista
 * pública de StevenBlack (anuncios y rastreadores) y la guarda una semana.
 */
public class AdBlocker {
    private static final String TAG = "AdBlocker";
    private static final String LIST_URL =
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts";
    private static final long REFRESH_MS = 7L * 24 * 60 * 60 * 1000;

    private static final String[] BASE = {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "google-analytics.com", "googletagmanager.com", "googletagservices.com",
            "adservice.google.com", "pagead2.googlesyndication.com", "imasdk.googleapis.com",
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
            "notix.io", "pushwhy.com", "fqtag.com", "yandexadexchange.net", "an.yandex.ru",
            "mc.yandex.ru", "hotjar.com", "facebook.net", "connect.facebook.net",
            "ads.yahoo.com", "adtech.de", "serving-sys.com", "flashtalking.com",
            "innovid.com", "vidoomy.com", "aniview.com", "primis.tech", "connatix.com",
            "ex.co", "adition.com", "smaato.net", "inmobi.com", "applovin.com",
            "unityads.unity3d.com", "chartboost.com", "vungle.com", "ironsrc.com"
    };

    private static volatile Set<String> hosts = buildBase();

    private static Set<String> buildBase() {
        Set<String> s = new HashSet<>();
        Collections.addAll(s, BASE);
        return s;
    }

    public static void init(final Context ctx) {
        new Thread(() -> {
            File f = new File(ctx.getFilesDir(), "hosts.txt");
            try {
                if (f.exists()) hosts = merge(load(new FileInputStream(f)));
                if (!f.exists() || System.currentTimeMillis() - f.lastModified() > REFRESH_MS) {
                    File tmp = new File(ctx.getFilesDir(), "hosts.tmp");
                    HttpURLConnection c = (HttpURLConnection) new URL(LIST_URL).openConnection();
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    if (tmp.renameTo(f)) hosts = merge(load(new FileInputStream(f)));
                }
            } catch (Exception e) {
                Log.w(TAG, "No se pudo actualizar la lista", e);
            }
        }, "adblock-init").start();
    }

    private static Set<String> merge(Set<String> loaded) {
        Collections.addAll(loaded, BASE);
        return loaded;
    }

    private static Set<String> load(InputStream in) throws Exception {
        Set<String> s = new HashSet<>(200000);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] p = line.split("\\s+");
                if (p.length < 2) continue;
                if (!p[0].equals("0.0.0.0") && !p[0].equals("127.0.0.1")) continue;
                String h = p[1].toLowerCase();
                if (h.equals("localhost") || h.equals("0.0.0.0") || h.contains("localhost")) continue;
                s.add(h);
            }
        }
        return s;
    }

    public static boolean isAd(String url) {
        if (url == null) return false;
        String host = Uri.parse(url).getHost();
        if (host == null) return false;
        host = host.toLowerCase();
        Set<String> set = hosts;
        while (true) {
            if (set.contains(host)) return true;
            int dot = host.indexOf('.');
            if (dot < 0 || host.indexOf('.', dot + 1) < 0) return false;
            host = host.substring(dot + 1);
        }
    }
}
