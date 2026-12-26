package com.nasari.navegador;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Revisa en GitHub si hay una versión nueva de NavNas y ofrece instalarla. */
public final class UpdateChecker {

    private static final String RELEASES = "https://api.github.com/repos/nasari1988/turbo-terraceria/releases?per_page=15";
    private static final long EVERY_MS = 12L * 60 * 60 * 1000;

    public static int currentRun() {
        return BuildConfig.RUN;
    }

    public static void check(final Activity a, final boolean manual) {
        long last = Prefs.get(a).getLong("ultima_revision", 0);
        if (!manual && System.currentTimeMillis() - last < EVERY_MS) return;
        if (manual) Toast.makeText(a, "Buscando actualización…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASES).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "NavNas");
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                }
                JSONArray arr = new JSONArray(bos.toString("UTF-8"));
                int best = -1;
                String apk = null;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject r = arr.getJSONObject(i);
                    String tag = r.optString("tag_name", "");
                    if (!tag.startsWith("navegador-v")) continue;
                    int v;
                    try {
                        v = Integer.parseInt(tag.substring("navegador-v".length()));
                    } catch (Exception e) {
                        continue;
                    }
                    JSONArray assets = r.optJSONArray("assets");
                    if (assets == null) continue;
                    for (int j = 0; j < assets.length(); j++) {
                        JSONObject as = assets.getJSONObject(j);
                        if (as.optString("name").endsWith(".apk") && v > best) {
                            best = v;
                            apk = as.optString("browser_download_url");
                        }
                    }
                }
                Prefs.get(a).edit().putLong("ultima_revision", System.currentTimeMillis()).apply();
                final int fbest = best;
                final String furl = apk;
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    int mine = currentRun();
                    if (fbest > mine && furl != null) {
                        if (!manual && Prefs.get(a).getInt("version_omitida", 0) == fbest) return;
                        Ui.get(a).dialog(a).setTitle("Hay una versión nueva de NavNas")
                                .setMessage("Versión " + fbest + " disponible. Tienes la " + mine + ".\n\nSe descarga y luego Android te pide confirmar la instalación. Se instala encima, sin perder nada.")
                                .setPositiveButton("Actualizar", (d, w) -> download(a, furl, fbest))
                                .setNeutralButton("Omitir esta", (d, w) -> Prefs.get(a).edit().putInt("version_omitida", fbest).apply())
                                .setNegativeButton("Después", null).show();
                    } else if (manual) {
                        Toast.makeText(a, "Ya tienes la versión más reciente (" + mine + ")", Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                if (manual) a.runOnUiThread(() -> Toast.makeText(a, "No se pudo revisar. Revisa tu internet.", Toast.LENGTH_LONG).show());
            }
        }, "actualizaciones").start();
    }

    private static void download(final Activity a, String url, int version) {
        try {
            final DownloadManager dm = (DownloadManager) a.getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url))
                    .setTitle("NavNas versión " + version)
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "NavNas-" + version + ".apk");
            final long id = dm.enqueue(r);
            final Context app = a.getApplicationContext();
            BroadcastReceiver rec = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != id) return;
                    try {
                        app.unregisterReceiver(this);
                    } catch (Exception ignored) {
                    }
                    Uri file = dm.getUriForDownloadedFile(id);
                    if (file == null) return;
                    Intent install = new Intent(Intent.ACTION_VIEW)
                            .setDataAndType(file, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        app.startActivity(install);
                    } catch (Exception e) {
                        Toast.makeText(app, "Abre el archivo NavNas-" + version + ".apk en Descargas para instalar", Toast.LENGTH_LONG).show();
                    }
                }
            };
            IntentFilter f = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(rec, f, Context.RECEIVER_EXPORTED);
            else app.registerReceiver(rec, f);
            Toast.makeText(a, "Descargando la nueva versión…", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        }
    }
}
