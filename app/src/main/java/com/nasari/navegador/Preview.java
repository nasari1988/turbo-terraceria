package com.nasari.navegador;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;
import android.webkit.CookieManager;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Miniaturas y datos (duración, calidad, tamaño) de un video antes de bajarlo. */
public final class Preview {

    /** Lo que sabemos de un video encontrado en la página. */
    public static class Info {
        public final String url;
        public volatile String referer;
        public volatile boolean playing;
        public final long foundAt = System.currentTimeMillis();
        public volatile boolean started, done, failed;
        public volatile long durationMs;
        public volatile int width, height;
        public volatile long sizeBytes;
        public volatile Bitmap thumb;
        public volatile List<String> variantUrls = new ArrayList<>();

        public Info(String url, String referer) {
            this.url = url;
            this.referer = referer;
        }

        public boolean hls() {
            return url.toLowerCase(Locale.ROOT).contains(".m3u8");
        }

        public boolean dash() {
            return url.toLowerCase(Locale.ROOT).contains(".mpd");
        }

        public boolean isShort() {
            return done && durationMs > 0 && durationMs < 8000;
        }

        public String summary() {
            if (!done) return "Analizando…";
            List<String> parts = new ArrayList<>();
            if (height > 0) parts.add(height + "p");
            if (durationMs > 0) parts.add(duration(durationMs));
            if (sizeBytes > 0) parts.add("≈ " + Ui.size(sizeBytes));
            if (parts.isEmpty()) return failed ? "Sin vista previa" : "Video";
            return android.text.TextUtils.join(" · ", parts);
        }
    }

    public static String duration(long ms) {
        long s = ms / 1000;
        if (s >= 3600) return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private static final ExecutorService pool = Executors.newFixedThreadPool(4);
    private static final ExecutorService thumbs = Executors.newFixedThreadPool(2);
    private static final long PROBE_TIMEOUT_MS = 15000;
    private static final Handler main = new Handler(Looper.getMainLooper());

    public static Map<String, String> headers(String url, String referer, String ua) {
        Map<String, String> h = new HashMap<>();
        if (ua != null) h.put("User-Agent", ua);
        if (referer != null && referer.startsWith("http")) h.put("Referer", referer);
        try {
            String c = CookieManager.getInstance().getCookie(url);
            if (c != null) h.put("Cookie", c);
        } catch (Exception ignored) {
        }
        return h;
    }

    /** Analiza el video en segundo plano y avisa en el hilo principal cuando termina. */
    public static void probe(final Context ctx, final Info info, final String ua, final Runnable onUpdate) {
        if (info.started) return;
        info.started = true;
        // Si el servidor no responde en 15 s, se da por terminado sin datos.
        main.postDelayed(() -> {
            if (!info.done) {
                info.failed = true;
                info.done = true;
                onUpdate.run();
            }
        }, PROBE_TIMEOUT_MS);
        pool.execute(() -> {
            try {
                if (info.dash()) info.failed = true;
                else if (info.hls()) probeHls(ctx, info, ua);
                else probeFile(info, ua);
            } catch (Throwable e) {
                info.failed = true;
            }
            info.done = true;
            main.post(onUpdate);
        });
    }

    private static Bitmap scale(Bitmap b) {
        if (b == null) return null;
        int w = 320;
        if (b.getWidth() <= w) return b;
        int h = Math.max(1, b.getHeight() * w / b.getWidth());
        Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
        if (s != b) b.recycle();
        return s;
    }

    private static void readMeta(Info info, MediaMetadataRetriever r) {
        try {
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null && info.durationMs <= 0) info.durationMs = Long.parseLong(d);
        } catch (Exception ignored) {
        }
        try {
            String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            String rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            if (w != null && h != null && info.height <= 0) {
                int iw = Integer.parseInt(w), ih = Integer.parseInt(h);
                boolean turned = "90".equals(rot) || "270".equals(rot);
                info.width = turned ? ih : iw;
                info.height = turned ? iw : ih;
            }
        } catch (Exception ignored) {
        }
    }

    private static void probeFile(Info info, String ua) throws Exception {
        // Tamaño: se pide solo el primer byte para leer el total.
        try {
            HttpURLConnection c = Hls.open(info.url, info.referer, ua);
            c.setRequestProperty("Range", "bytes=0-0");
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            int code = c.getResponseCode();
            String range = c.getHeaderField("Content-Range");
            if (code == 206 && range != null && range.contains("/")) {
                try { info.sizeBytes = Long.parseLong(range.substring(range.lastIndexOf('/') + 1).trim()); } catch (Exception ignored) {}
            } else if (code == 200) {
                info.sizeBytes = c.getContentLengthLong();
            }
            c.disconnect();
        } catch (Exception ignored) {
        }
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(info.url, headers(info.url, info.referer, ua));
            readMeta(info, r);
            long at = info.durationMs > 10000 ? 3_000_000L : 500_000L;
            Bitmap b = r.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) b = r.getFrameAtTime();
            info.thumb = scale(b);
            if (info.thumb == null) info.failed = true;
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
    }

    private static void probeHls(Context ctx, Info info, String ua) throws Exception {
        String url = info.url;
        String body = Hls.text(url, info.referer, ua);
        List<Hls.Variant> vs = Hls.variants(url, body);
        long bestBw = 0;
        if (!vs.isEmpty()) {
            List<String> urls = new ArrayList<>();
            for (Hls.Variant v : vs) urls.add(v.url);
            info.variantUrls = urls;
            Hls.Variant best = vs.get(0);
            Hls.Variant small = vs.get(vs.size() - 1);
            bestBw = best.bandwidth;
            if (best.height > 0) info.height = best.height;
            url = small.url;
            body = Hls.text(url, info.referer, ua);
        }
        Hls.Media m = Hls.media(url, body);
        info.durationMs = (long) (m.seconds * 1000);
        if (bestBw > 0 && m.seconds > 0) info.sizeBytes = (long) (bestBw / 8.0 * m.seconds);

        // Miniatura: baja un solo pedazo de la calidad más baja.
        int idx = Math.min(m.segments.size() - 1, m.segments.size() > 3 ? 2 : 0);
        Hls.Segment s = m.segments.get(idx);
        byte[] data = Hls.fetch(s.url, info.referer, ua, s.rangeStart, s.rangeLen);
        if (s.keyUrl != null) {
            byte[] key = Hls.fetch(s.keyUrl, info.referer, ua);
            byte[] iv = s.iv;
            if (iv == null) {
                iv = new byte[16];
                long v = s.sequence;
                for (int b = 15; b >= 8; b--) { iv[b] = (byte) (v & 0xff); v >>= 8; }
            }
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            data = cipher.doFinal(data);
        }
        File tmp = new File(ctx.getCacheDir(), "vista_" + Math.abs(info.url.hashCode()) + (m.mapUrl != null ? ".mp4" : ".ts"));
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            if (m.mapUrl != null) out.write(Hls.fetch(m.mapUrl, info.referer, ua, m.mapStart, m.mapLen));
            out.write(data);
        }
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(tmp.getAbsolutePath());
            long keepDuration = info.durationMs;
            int keepHeight = info.height;
            readMeta(info, r);
            info.durationMs = keepDuration > 0 ? keepDuration : info.durationMs;
            if (keepHeight > 0) info.height = keepHeight;
            Bitmap b = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) b = r.getFrameAtTime();
            info.thumb = scale(b);
        } finally {
            try { r.release(); } catch (Exception ignored) {}
            tmp.delete();
        }
    }

    // ---------- Miniaturas de archivos ya descargados ----------

    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    /** Pone la miniatura de un archivo descargado en el ImageView (en segundo plano, con caché). */
    public static void thumbOf(final Context ctx, final String uri, final ImageView view) {
        view.setTag(uri);
        Bitmap c = uri == null ? null : cache.get(uri);
        view.setImageBitmap(c);
        if (c != null || uri == null) return;
        thumbs.execute(() -> {
            Bitmap b = null;
            try {
                b = ctx.getContentResolver().loadThumbnail(Uri.parse(uri), new Size(320, 180), null);
            } catch (Exception e) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(ctx, Uri.parse(uri));
                    b = scale(r.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC));
                } catch (Exception ignored) {
                } finally {
                    try { r.release(); } catch (Exception ignored) {}
                }
            }
            if (b == null) return;
            cache.put(uri, b);
            final Bitmap fb = b;
            main.post(() -> {
                if (uri.equals(view.getTag())) view.setImageBitmap(fb);
            });
        });
    }

    // ---------- Imágenes de la página ----------

    public static class ImageInfo {
        public final String url;
        public volatile String referer;
        public volatile int width, height;
        public volatile long bytes;
        public volatile Bitmap thumb;
        public volatile boolean started, done, failed, selected;

        public ImageInfo(String url, String referer) {
            this.url = url;
            this.referer = referer;
        }

        /** Las que no cargaron o quedan bajo los mínimos elegidos (0 = sin límite). */
        public boolean hidden(int minKb, int minPx) {
            if (!done) return false;
            if (failed || thumb == null) return true;
            if (minKb > 0 && bytes > 0 && bytes < minKb * 1024L) return true;
            return minPx > 0 && width > 0 && height > 0 && (width < minPx || height < minPx);
        }
    }

    private static byte[] readAll(String url, String referer, String ua, long max, long[] lengthOut) throws Exception {
        HttpURLConnection c = Hls.open(url, referer, ua);
        c.setConnectTimeout(10000);
        c.setReadTimeout(12000);
        try {
            int code = c.getResponseCode();
            if (code >= 400) throw new Hls.HttpError(code);
            long len = c.getContentLengthLong();
            if (lengthOut != null) lengthOut[0] = len;
            if (len > 0 && len < 2 * 1024 && max < 0) return null; // diminuta: no hace falta bajarla
            try (java.io.InputStream in = c.getInputStream()) {
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[32768];
                int n;
                long limit = max > 0 ? max : 25L * 1024 * 1024;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                    if (bos.size() > limit) break;
                }
                return bos.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    private static Bitmap decode(byte[] data, int target) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= target && o.outHeight / (sample * 2) >= target) sample *= 2;
        android.graphics.BitmapFactory.Options d = new android.graphics.BitmapFactory.Options();
        d.inSampleSize = sample;
        return android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, d);
    }

    public static void probeImage(final ImageInfo info, final String ua, final Runnable onUpdate) {
        if (info.started) return;
        info.started = true;
        if (info.width > 0 && info.height > 0 && (info.width < 24 || info.height < 24)) {
            info.done = true; // ícono: no vale la pena bajarlo
            return;
        }
        main.postDelayed(() -> {
            if (!info.done) {
                info.failed = true;
                info.done = true;
                onUpdate.run();
            }
        }, PROBE_TIMEOUT_MS);
        pool.execute(() -> {
            try {
                long[] len = {0};
                byte[] data = readAll(info.url, info.referer, ua, -1, len);
                if (data == null) {
                    info.bytes = len[0];
                } else {
                    info.bytes = len[0] > 0 ? len[0] : data.length;
                    android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    if (o.outWidth > 0) {
                        info.width = o.outWidth;
                        info.height = o.outHeight;
                    }
                    info.thumb = decode(data, 240);
                }
            } catch (Throwable e) {
                info.failed = true;
            }
            info.done = true;
            main.post(onUpdate);
        });
    }

    /** Carga la imagen más grande para verla completa. */
    public static void loadFull(final ImageInfo info, final String ua, final ImageView view) {
        pool.execute(() -> {
            try {
                byte[] data = readAll(info.url, info.referer, ua, 0, null);
                final Bitmap b = decode(data, 1280);
                main.post(() -> {
                    if (b != null) view.setImageBitmap(b);
                });
            } catch (Throwable ignored) {
            }
        });
    }
}
