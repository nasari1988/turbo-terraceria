package com.nasari.navegador;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.IBinder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Descargas en segundo plano: una a la vez, se reanudan si se corta el internet,
 * pueden esperar a tener Wi-Fi y siguen aunque cierres la app.
 */
public class DownloadService extends Service {

    public static final String ACT_KICK = "kick", ACT_PAUSE = "pause", ACT_RESUME = "resume", ACT_CANCEL = "cancel";
    public static final String EXTRA_ID = "id";
    private static final String CHANNEL = "descargas";
    private static final String CHANNEL_DONE = "descargas_listas";
    private static final int FG_ID = 1;
    private static final int MAX_RETRIES = 25;

    private static class Stopped extends Exception {
        final boolean cancel;

        Stopped(boolean cancel) {
            this.cancel = cancel;
        }
    }

    private final Object lock = new Object();
    private volatile long currentId = -1;
    private volatile int stopRequest = 0; // 1 pausa, 2 cancelar
    private boolean running = false;
    private int lastStartId = 0;
    private final Map<Long, Integer> retries = new HashMap<>();
    private NotificationManager nm;
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback netCallback;
    private long lastNotify = 0;

    public static void kick(Context ctx) {
        ctx.startForegroundService(new Intent(ctx, DownloadService.class).setAction(ACT_KICK));
    }

    public static void command(Context ctx, String action, long id) {
        ctx.startForegroundService(new Intent(ctx, DownloadService.class).setAction(action).putExtra(EXTRA_ID, id));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Descargas en curso", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CHANNEL_DONE, "Descargas terminadas", NotificationManager.IMPORTANCE_DEFAULT));
        cm = getSystemService(ConnectivityManager.class);
        netCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                wake();
            }

            @Override
            public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                wake();
            }
        };
        try {
            cm.registerDefaultNetworkCallback(netCallback);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        try {
            cm.unregisterNetworkCallback(netCallback);
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForegroundCompat(baseNotification("Preparando descargas…", null, -1, 0, true));
        Db db = Db.get(this);
        String action = intent != null ? intent.getAction() : ACT_KICK;
        long id = intent != null ? intent.getLongExtra(EXTRA_ID, -1) : -1;
        if (ACT_PAUSE.equals(action)) {
            if (id == currentId) stopRequest = 1;
            else db.setStatus(id, Db.PAUSED, null);
        } else if (ACT_RESUME.equals(action)) {
            retries.remove(id);
            db.setStatus(id, Db.QUEUED, null);
        } else if (ACT_CANCEL.equals(action)) {
            if (id == currentId) stopRequest = 2;
            else {
                deletePartials(id);
                db.delete(id);
            }
        }
        synchronized (this) {
            lastStartId = startId;
            if (!running) {
                running = true;
                new Thread(this::loop, "descargas").start();
            }
        }
        wake();
        return START_STICKY;
    }

    private void startForegroundCompat(Notification n) {
        try {
            startForeground(FG_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } catch (Exception e) {
            try {
                startForeground(FG_ID, n);
            } catch (Exception ignored) {
            }
        }
    }

    private void wake() {
        synchronized (lock) {
            lock.notifyAll();
        }
    }

    private void sleep(long ms) {
        synchronized (lock) {
            try {
                lock.wait(ms);
            } catch (InterruptedException ignored) {
            }
        }
    }

    private boolean online() {
        Network n = cm.getActiveNetwork();
        if (n == null) return false;
        NetworkCapabilities c = cm.getNetworkCapabilities(n);
        return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private boolean wifiOk() {
        if (!Prefs.bool(this, Prefs.WIFI_ONLY, false)) return true;
        Network n = cm.getActiveNetwork();
        if (n == null) return false;
        NetworkCapabilities c = cm.getNetworkCapabilities(n);
        return c != null && (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                || c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
    }

    private void loop() {
        Db db = Db.get(this);
        while (true) {
            Db.Item it;
            synchronized (this) {
                it = db.nextQueued();
                if (it == null) {
                    running = false;
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelf(lastStartId);
                    return;
                }
            }
            if (!wifiOk()) {
                db.setStatus(it.id, Db.WAITING_WIFI, "Esperando Wi‑Fi");
                notifyFg(baseNotification("Esperando Wi‑Fi", it.name, -1, 0, false));
                sleep(60000);
                continue;
            }
            if (!online()) {
                db.setStatus(it.id, Db.RETRYING, "Sin internet, se reanudará sola");
                notifyFg(baseNotification("Sin internet", it.name + " se reanudará sola", -1, 0, false));
                sleep(60000);
                continue;
            }
            currentId = it.id;
            stopRequest = 0;
            db.setStatus(it.id, Db.RUNNING, null);
            try {
                File part, audioPart = null;
                String ext, mime;
                boolean ts;
                if (it.kind == Db.KIND_HLS) {
                    String[] r = runHls(it);
                    part = new File(r[0]);
                    ext = r[1];
                    mime = r[2];
                    ts = ".ts".equals(ext) || ".aac".equals(ext) || ".mp3".equals(ext);
                    if (r[3] != null) audioPart = new File(r[3]);
                } else {
                    String[] r = runFile(it);
                    part = new File(r[0]);
                    ext = r[1];
                    mime = r[2];
                    ts = ".ts".equals(ext);
                }
                finish(it, part, ext, mime, ts, audioPart);
                retries.remove(it.id);
            } catch (Stopped s) {
                if (s.cancel) {
                    deletePartials(it.id);
                    db.delete(it.id);
                } else {
                    db.setStatus(it.id, Db.PAUSED, null);
                }
            } catch (Hls.HttpError e) {
                if (e.code >= 500 || e.code == 429) retryLater(it, e.getMessage());
                else fail(it, e.code == 403 || e.code == 410
                        ? "El enlace venció (" + e.code + "). Abre la página otra vez y vuelve a descargar."
                        : e.getMessage());
            } catch (IOException e) {
                retryLater(it, "Se cortó la conexión, reintentando…");
            } catch (Exception e) {
                fail(it, e.getMessage() != null ? e.getMessage() : e.toString());
            } finally {
                currentId = -1;
            }
        }
    }

    private void retryLater(Db.Item it, String msg) {
        currentId = -1;
        int n = retries.containsKey(it.id) ? retries.get(it.id) + 1 : 1;
        retries.put(it.id, n);
        if (n > MAX_RETRIES) {
            fail(it, "No se pudo completar después de varios intentos. Toca para reintentar.");
            return;
        }
        Db.get(this).setStatus(it.id, Db.RETRYING, msg);
        notifyFg(baseNotification("Reintentando…", it.name, -1, 0, false));
        sleep(Math.min(60000, 2000L * n));
    }

    private void fail(Db.Item it, String msg) {
        Db.get(this).setStatus(it.id, Db.FAILED, msg);
        retries.remove(it.id);
    }

    private void checkStop() throws Stopped {
        if (stopRequest == 1) throw new Stopped(false);
        if (stopRequest == 2) throw new Stopped(true);
    }

    private void deletePartials(long id) {
        File d = Storage.partialDir(this);
        File[] files = d.listFiles();
        if (files == null) return;
        for (File f : files) if (f.getName().startsWith(id + ".")) f.delete();
    }

    // ---------- Archivo directo (mp4, webm…) con reanudación por rangos ----------

    private String[] runFile(Db.Item it) throws Exception {
        File part = new File(Storage.partialDir(this), it.id + ".part");
        long have = part.exists() ? part.length() : 0;
        HttpURLConnection c = Hls.open(it.url, it.page, it.ua);
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        int code = c.getResponseCode();
        String type = c.getContentType();
        if (code == 416 && have > 0) {
            c.disconnect();
            String e416 = extFor(it, type);
            return new String[]{part.getAbsolutePath(), e416, mimeForExt(e416, mimeFor(type))};
        }
        if (code >= 400) {
            c.disconnect();
            throw new Hls.HttpError(code);
        }
        boolean append = have > 0 && code == 206;
        if (!append) have = 0;
        long len = c.getContentLengthLong();
        long total = len > 0 ? have + len : (it.total > 0 ? it.total : -1);
        Db db = Db.get(this);
        try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part, append)) {
            byte[] buf = new byte[128 * 1024];
            int n;
            long done = have;
            long lastSave = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - lastSave > 800) {
                    lastSave = now;
                    checkStop();
                    db.progress(it.id, done, total, 0, 0);
                    showProgress(it, done, total);
                }
            }
            db.progress(it.id, done, total, 0, 0);
            if (total > 0 && done < total) throw new IOException("incompleto");
        } finally {
            c.disconnect();
        }
        String ext = extFor(it, type);
        return new String[]{part.getAbsolutePath(), ext, mimeForExt(ext, mimeFor(type))};
    }

    private static String mimeFor(String type) {
        if (type == null) return "video/mp4";
        String t = type.split(";")[0].trim().toLowerCase(Locale.ROOT);
        return t.startsWith("video/") || t.startsWith("audio/") || t.startsWith("image/") ? t : "video/mp4";
    }

    /** El tipo según la extensión, para que la carpeta no le cambie el nombre al archivo. */
    private static String mimeForExt(String ext, String fallback) {
        switch (ext) {
            case ".jpg": case ".jpeg": return "image/jpeg";
            case ".png": return "image/png";
            case ".webp": return "image/webp";
            case ".gif": return "image/gif";
            case ".avif": return "image/avif";
            case ".webm": return "video/webm";
            case ".mkv": return "video/x-matroska";
            case ".mov": return "video/quicktime";
            case ".3gp": return "video/3gpp";
            case ".ts": return "video/mp2t";
            case ".mp4": case ".m4v": return "video/mp4";
            default: return fallback;
        }
    }

    private static String extFor(Db.Item it, String type) {
        String path = Uri.parse(it.url).getLastPathSegment();
        if (path != null) {
            String p = path.toLowerCase(Locale.ROOT);
            for (String e : new String[]{".mp4", ".m4v", ".webm", ".mkv", ".mov", ".3gp", ".flv", ".avi", ".ts",
                    ".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif"})
                if (p.endsWith(e)) return e;
        }
        String m = mimeFor(type);
        if (m.equals("image/jpeg")) return ".jpg";
        if (m.equals("image/png")) return ".png";
        if (m.equals("image/webp")) return ".webp";
        if (m.equals("image/gif")) return ".gif";
        if (m.contains("webm")) return ".webm";
        if (m.contains("matroska")) return ".mkv";
        if (m.contains("quicktime")) return ".mov";
        if (m.contains("mp2t")) return ".ts";
        return ".mp4";
    }

    // ---------- HLS con reanudación por pedazo ----------

    /**
     * Baja una transmisión HLS. Si el audio viene en una lista aparte, también lo baja.
     * Devuelve {archivo de video, extensión, tipo, archivo de audio aparte o null}.
     */
    private String[] runHls(Db.Item it) throws Exception {
        Db db = Db.get(this);
        String url = it.url;
        String body = Hls.text(url, it.page, it.ua);
        String audioUrl = it.audioUrl;
        java.util.List<Hls.Variant> vs = Hls.variants(url, body);
        if (!vs.isEmpty()) {
            Hls.Variant v0 = vs.get(0);
            if (audioUrl == null) audioUrl = Hls.audioFor(Hls.audioTracks(url, body), v0.audioGroup);
            url = v0.url;
            body = Hls.text(url, it.page, it.ua);
            ContentValues v = new ContentValues();
            v.put("url", url);
            v.put("audio_url", audioUrl);
            db.update(it.id, v);
        }

        // Solo audio y el audio viene aparte: no hace falta bajar la imagen.
        if (it.audio && audioUrl != null) {
            Hls.Media ma = Hls.media(audioUrl, Hls.text(audioUrl, it.page, it.ua));
            String aext = segExt(ma);
            File apart = new File(Storage.partialDir(this), it.id + ".a" + aext);
            downloadSegments(it, ma, apart, it.segDone, it.done, false, 0, ma.segments.size());
            return new String[]{apart.getAbsolutePath(), aext, "audio/mp4", null};
        }

        Hls.Media m = Hls.media(url, body);
        Hls.Media ma = audioUrl != null ? Hls.media(audioUrl, Hls.text(audioUrl, it.page, it.ua)) : null;
        int grand = m.segments.size() + (ma != null ? ma.segments.size() : 0);
        String ext = m.mapUrl != null ? ".mp4" : ".ts";
        File part = new File(Storage.partialDir(this), it.id + ext);
        if (it.segDone < m.segments.size() || !part.exists()) {
            downloadSegments(it, m, part, it.segDone, it.done, false, 0, grand);
        }
        File apart = null;
        if (ma != null) {
            apart = new File(Storage.partialDir(this), it.id + ".a" + segExt(ma));
            downloadSegments(it, ma, apart, it.asegDone, it.aDone, true, m.segments.size(), grand);
        }
        return new String[]{part.getAbsolutePath(), ext, ".ts".equals(ext) ? "video/mp2t" : "video/mp4",
                apart != null ? apart.getAbsolutePath() : null};
    }

    private static String segExt(Hls.Media m) {
        if (m.mapUrl != null) return ".mp4";
        String u = m.segments.get(0).url.toLowerCase(Locale.ROOT);
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        if (u.endsWith(".aac")) return ".aac";
        if (u.endsWith(".mp3")) return ".mp3";
        return ".ts";
    }

    /** Baja los pedazos de una lista, se reanuda desde el último pedazo completo. */
    private void downloadSegments(Db.Item it, Hls.Media m, File part, int start, long keepBytes,
                                  boolean isAudio, int offset, int grand) throws Exception {
        Db db = Db.get(this);
        int total = m.segments.size();
        if (!part.exists() || start <= 0 || start > total) {
            start = 0;
            try (FileOutputStream out = new FileOutputStream(part, false)) {
                if (m.mapUrl != null) out.write(Hls.stripIndex(Hls.fetch(m.mapUrl, it.page, it.ua, m.mapStart, m.mapLen)));
            }
        } else {
            try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
                if (keepBytes > 0 && raf.length() > keepBytes) raf.setLength(keepBytes);
            }
        }
        Map<String, byte[]> keys = new HashMap<>();
        try (FileOutputStream out = new FileOutputStream(part, true)) {
            for (int i = start; i < total; i++) {
                checkStop();
                Hls.Segment s = m.segments.get(i);
                byte[] data = null;
                Exception last = null;
                for (int a = 0; a < 3 && data == null; a++) {
                    try {
                        data = Hls.fetch(s.url, it.page, it.ua, s.rangeStart, s.rangeLen);
                    } catch (Hls.HttpError e) {
                        if (e.code < 500) throw e;
                        last = e;
                    } catch (IOException e) {
                        last = e;
                        sleep(1500);
                    }
                }
                if (data == null) throw last instanceof IOException ? (IOException) last : new IOException("pedazo");
                if (s.keyUrl != null) {
                    byte[] key = keys.get(s.keyUrl);
                    if (key == null) {
                        key = Hls.fetch(s.keyUrl, it.page, it.ua);
                        keys.put(s.keyUrl, key);
                    }
                    byte[] iv = s.iv;
                    if (iv == null) {
                        iv = new byte[16];
                        long v = s.sequence;
                        for (int b = 15; b >= 8; b--) {
                            iv[b] = (byte) (v & 0xff);
                            v >>= 8;
                        }
                    }
                    Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
                    cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
                    data = cipher.doFinal(data);
                }
                if (m.mapUrl != null) data = Hls.stripIndex(data);
                out.write(data);
                out.flush();
                long done = part.length();
                ContentValues v = new ContentValues();
                if (isAudio) {
                    v.put("aseg_done", i + 1);
                    v.put("a_done", done);
                } else {
                    v.put("seg_done", i + 1);
                    v.put("done", done);
                    v.put("total", done * total / (i + 1));
                }
                v.put("seg_total", grand);
                db.update(it.id, v);
                showProgress(it, offset + i + 1, grand);
            }
        }
    }

    // ---------- Final: convertir y guardar en la carpeta ----------

    /** Un resultado sirve si tiene imagen (o sonido si se pidió solo audio), duración y, si debía, sonido. */
    private static boolean valid(File f, boolean needVideo, boolean needAudio) {
        if (f == null || !f.exists() || f.length() < 1024) return false;
        Remuxer.Probe p = Remuxer.probe(f);
        if (needVideo && p.videoMime == null) return false;
        if (needAudio && p.audioMime == null) return false;
        return p.durationMs > 0;
    }

    private void finish(Db.Item it, File part, String ext, String mime, boolean ts, File audioPart) throws Exception {
        String base = Storage.safeName(it.name).replaceAll("(?i)\\.(mp4|m4v|webm|mkv|mov|3gp|flv|avi|ts|m4a|mp3|jpg|jpeg|png|webp|gif|avif)$", "");
        File toPublish = part;
        String name = base + ext;
        String outMime = mime;
        File tmp = null;
        StringBuilder note = new StringBuilder();
        boolean image = mime != null && mime.startsWith("image/");
        Remuxer.Probe src = image ? null : Remuxer.probe(part);
        if (src != null) note.append("Descargado (").append(ext).append("): ").append(src.describe());
        if (audioPart != null) {
            Remuxer.Probe ap = Remuxer.probe(audioPart);
            note.append("\nEl audio venía aparte: ").append(ap.describe());
        }

        if (audioPart != null && !it.audio) {
            notifyFg(baseNotification("Uniendo imagen y sonido…", it.name, -1, 0, true));
            tmp = new File(Storage.partialDir(this), it.id + ".merged.mp4");
            boolean merged = false;
            boolean fmp4 = ".mp4".equals(ext) && audioPart.getName().endsWith(".mp4");
            if (fmp4) {
                merged = Fmp4Merger.merge(part, audioPart, tmp) && Remuxer.readable(tmp, true, true);
                if (merged) note.append("\nResultado: imagen y sonido unidos en MP4 (por pedazos).");
                else note.append("\nUnión por pedazos falló: ").append(Fmp4Merger.lastError != null ? Fmp4Merger.lastError : "el resultado no se pudo leer");
            }
            if (!merged) {
                tmp.delete();
                Remuxer.lastError = null;
                merged = Remuxer.merge(part, audioPart, tmp) && Remuxer.readable(tmp, true, true);
                if (merged) note.append("\nResultado: imagen y sonido unidos en MP4.");
                else note.append("\nUnión normal falló: ").append(Remuxer.lastError != null ? Remuxer.lastError : "el resultado no se pudo leer");
            }
            if (merged) {
                toPublish = tmp;
                name = base + ".mp4";
                outMime = "video/mp4";
            } else {
                tmp.delete();
                tmp = null;
                File aout = new File(Storage.partialDir(this), it.id + ".solo_audio.m4a");
                boolean ok = Remuxer.remux(audioPart, aout, true) && valid(aout, false, true);
                String an = base + " (audio)" + (ok ? ".m4a" : ".aac");
                Storage.publish(this, ok ? aout : audioPart, an, ok ? "audio/mp4" : "audio/aac");
                aout.delete();
                note.append("\nNo se pudieron unir. El sonido se guardó aparte como \"").append(an).append("\".");
                if (ts && it.convert) {
                    File conv = new File(Storage.partialDir(this), it.id + ".conv.mp4");
                    if (Remuxer.remux(part, conv, false) && valid(conv, true, false)) {
                        tmp = conv;
                        toPublish = conv;
                        name = base + ".mp4";
                        outMime = "video/mp4";
                    } else conv.delete();
                }
            }
        } else if (it.audio) {
            notifyFg(baseNotification("Separando el audio…", it.name, -1, 0, true));
            tmp = new File(Storage.partialDir(this), it.id + ".audio.m4a");
            if (Remuxer.remux(part, tmp, true) && valid(tmp, false, true)) {
                toPublish = tmp;
                name = base + ".m4a";
                outMime = "audio/mp4";
                note.append("\nResultado: solo audio en M4A.");
            } else {
                tmp.delete();
                tmp = null;
                note.append("\nNo se pudo separar el audio; se guardó el archivo completo.");
            }
        } else if (ts && it.convert && src != null) {
            notifyFg(baseNotification("Convirtiendo a MP4…", it.name, -1, 0, true));
            tmp = new File(Storage.partialDir(this), it.id + ".conv.mp4");
            if (Remuxer.remux(part, tmp, false) && valid(tmp, src.videoMime != null, src.audioMime != null)) {
                toPublish = tmp;
                name = base + ".mp4";
                outMime = "video/mp4";
                note.append("\nResultado: convertido a MP4.");
            } else {
                tmp.delete();
                tmp = null;
                note.append("\nNo se pudo convertir a MP4 sin perder algo; se guardó el original (").append(ext)
                        .append("). Se abre con NavNas o con VLC.");
            }
        }
        if (src != null && !src.ok()) note.append("\nAviso: el archivo descargado no parece un video válido.");
        notifyFg(baseNotification("Guardando…", name, -1, 0, true));
        Uri uri = Storage.publish(this, toPublish, name, outMime);
        ContentValues v = new ContentValues();
        v.put("out_uri", uri.toString());
        v.put("mime", outMime);
        v.put("name", name);
        v.put("done", toPublish.length());
        v.put("total", toPublish.length());
        Db.get(this).update(it.id, v);
        Db.get(this).setStatus(it.id, Db.DONE, note.length() > 0 ? note.toString() : null);
        part.delete();
        if (tmp != null) tmp.delete();
        if (audioPart != null) audioPart.delete();
        notifyDone(it.id, name, uri, outMime);
    }

    // ---------- Notificaciones ----------

    private PendingIntent servicePi(String action, long id, int req) {
        Intent i = new Intent(this, DownloadService.class).setAction(action).putExtra(EXTRA_ID, id);
        return PendingIntent.getForegroundService(this, req, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification baseNotification(String title, String text, int progress, int max, boolean indeterminate) {
        Intent open = new Intent(this, DownloadsActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (text != null) b.setContentText(text);
        if (indeterminate) b.setProgress(0, 0, true);
        else if (max > 0) b.setProgress(max, progress, false);
        long id = currentId;
        if (id >= 0) {
            b.addAction(new Notification.Action.Builder(null, "Pausar", servicePi(ACT_PAUSE, id, 10)).build());
            b.addAction(new Notification.Action.Builder(null, "Cancelar", servicePi(ACT_CANCEL, id, 11)).build());
        }
        return b.build();
    }

    private void notifyFg(Notification n) {
        nm.notify(FG_ID, n);
    }

    private void showProgress(Db.Item it, long done, long total) {
        long now = System.currentTimeMillis();
        if (now - lastNotify < 1000) return;
        lastNotify = now;
        String text;
        int max = 1000, prog = 0;
        if (it.kind == Db.KIND_HLS) {
            text = done + " de " + total + " partes";
            if (total > 0) prog = (int) (done * 1000 / total);
        } else if (total > 0) {
            text = Ui.size(done) + " de " + Ui.size(total);
            prog = (int) (done * 1000 / total);
        } else {
            text = Ui.size(done);
            max = 0;
        }
        int pct = max > 0 ? prog / 10 : -1;
        notifyFg(baseNotification((pct >= 0 ? pct + "% · " : "") + it.name, text, prog, max, max == 0));
    }

    private void notifyDone(long id, String name, Uri uri, String mime) {
        Intent play = new Intent(this, PlayerActivity.class).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        PendingIntent pi = PendingIntent.getActivity(this, (int) (2000 + id), play, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent share = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent chooser = Intent.createChooser(share, "Compartir");
        PendingIntent sp = PendingIntent.getActivity(this, (int) (3000 + id), chooser, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CHANNEL_DONE)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Listo: " + name)
                .setContentText("Guardado en " + Storage.folderLabel(this))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .addAction(new Notification.Action.Builder(null, "Ver", pi).build())
                .addAction(new Notification.Action.Builder(null, "Compartir", sp).build())
                .build();
        nm.notify((int) (1000 + id), n);
    }
}
