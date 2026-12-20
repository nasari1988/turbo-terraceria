package com.nasari.navegador;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Descarga videos HLS (.m3u8): elige la mejor calidad, baja todos los
 * pedazos (incluso con cifrado AES-128) y los une en un solo archivo
 * dentro de la carpeta Descargas.
 */
public class HlsDownloader {

    public interface Listener {
        void onProgress(int done, int total);
        void onDone(String fileName);
        void onError(String message);
    }

    private final String userAgent;
    private final String referer;
    private final String cookies;

    public HlsDownloader(String userAgent, String referer, String cookies) {
        this.userAgent = userAgent;
        this.referer = referer;
        this.cookies = cookies;
    }

    private HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setInstanceFollowRedirects(true);
        if (userAgent != null) c.setRequestProperty("User-Agent", userAgent);
        if (referer != null) {
            c.setRequestProperty("Referer", referer);
            Uri r = Uri.parse(referer);
            if (r.getScheme() != null && r.getHost() != null)
                c.setRequestProperty("Origin", r.getScheme() + "://" + r.getHost());
        }
        if (cookies != null) c.setRequestProperty("Cookie", cookies);
        return c;
    }

    private byte[] fetch(String url) throws Exception {
        HttpURLConnection c = open(url);
        int code = c.getResponseCode();
        if (code >= 400) throw new Exception("Error " + code + " al bajar " + url);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private static String resolve(String base, String ref) {
        try {
            return new URL(new URL(base), ref).toString();
        } catch (Exception e) {
            return ref;
        }
    }

    private static String attr(String line, String name) {
        int i = line.indexOf(name + "=");
        if (i < 0) return null;
        i += name.length() + 1;
        if (i < line.length() && line.charAt(i) == '"') {
            int end = line.indexOf('"', i + 1);
            return end < 0 ? line.substring(i + 1) : line.substring(i + 1, end);
        }
        int end = line.indexOf(',', i);
        return end < 0 ? line.substring(i) : line.substring(i, end);
    }

    private static class Segment {
        String url;
        String keyUrl;
        byte[] iv;
        long sequence;
    }

    public void download(final ContentResolver resolver, final String m3u8Url,
                         final String baseName, final Listener listener) {
        new Thread(() -> {
            Uri out = null;
            try {
                String playlistUrl = m3u8Url;
                String text = new String(fetch(playlistUrl), "UTF-8");

                // Lista maestra: elegir la variante de mayor calidad
                if (text.contains("#EXT-X-STREAM-INF")) {
                    String[] lines = text.split("\\r?\\n");
                    long best = -1;
                    String bestUrl = null;
                    for (int i = 0; i < lines.length; i++) {
                        if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
                            String bw = attr(lines[i], "BANDWIDTH");
                            long b = 0;
                            try { b = Long.parseLong(bw.trim()); } catch (Exception ignored) {}
                            for (int j = i + 1; j < lines.length; j++) {
                                String l = lines[j].trim();
                                if (l.isEmpty() || l.startsWith("#")) continue;
                                if (b > best) { best = b; bestUrl = resolve(playlistUrl, l); }
                                break;
                            }
                        }
                    }
                    if (bestUrl == null) throw new Exception("Lista de video vacía");
                    playlistUrl = bestUrl;
                    text = new String(fetch(playlistUrl), "UTF-8");
                }

                String[] lines = text.split("\\r?\\n");
                List<Segment> segs = new ArrayList<>();
                String keyUrl = null;
                byte[] keyIv = null;
                String mapUrl = null;
                long seq = 0;
                for (String raw : lines) {
                    String l = raw.trim();
                    if (l.isEmpty()) continue;
                    if (l.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                        try { seq = Long.parseLong(l.substring(22).trim()); } catch (Exception ignored) {}
                    } else if (l.startsWith("#EXT-X-KEY")) {
                        String method = attr(l, "METHOD");
                        if ("NONE".equals(method)) {
                            keyUrl = null;
                            keyIv = null;
                        } else if ("AES-128".equals(method)) {
                            keyUrl = resolve(playlistUrl, attr(l, "URI"));
                            String iv = attr(l, "IV");
                            keyIv = iv == null ? null : hex(iv);
                        } else {
                            throw new Exception("Este video tiene protección (DRM) y no se puede bajar así. Usa la grabación de pantalla.");
                        }
                    } else if (l.startsWith("#EXT-X-MAP")) {
                        mapUrl = resolve(playlistUrl, attr(l, "URI"));
                    } else if (!l.startsWith("#")) {
                        Segment s = new Segment();
                        s.url = resolve(playlistUrl, l);
                        s.keyUrl = keyUrl;
                        s.iv = keyIv;
                        s.sequence = seq++;
                        segs.add(s);
                    }
                }
                if (segs.isEmpty()) throw new Exception("No encontré pedazos de video en la lista");

                String ext = mapUrl != null ? ".mp4" : ".ts";
                String mime = mapUrl != null ? "video/mp4" : "video/mp2t";
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, baseName + ext);
                cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                out = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (out == null) throw new Exception("No pude crear el archivo en Descargas");

                String cachedKeyUrl = null;
                byte[] cachedKey = null;
                try (OutputStream os = resolver.openOutputStream(out)) {
                    if (mapUrl != null) os.write(fetch(mapUrl));
                    for (int i = 0; i < segs.size(); i++) {
                        Segment s = segs.get(i);
                        byte[] data = null;
                        Exception last = null;
                        for (int attempt = 0; attempt < 3 && data == null; attempt++) {
                            try { data = fetch(s.url); } catch (Exception e) { last = e; Thread.sleep(1000); }
                        }
                        if (data == null) throw last;
                        if (s.keyUrl != null) {
                            if (!s.keyUrl.equals(cachedKeyUrl)) {
                                cachedKey = fetch(s.keyUrl);
                                cachedKeyUrl = s.keyUrl;
                            }
                            byte[] iv = s.iv;
                            if (iv == null) {
                                iv = new byte[16];
                                long v = s.sequence;
                                for (int b = 15; b >= 8; b--) { iv[b] = (byte) (v & 0xff); v >>= 8; }
                            }
                            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
                            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cachedKey, "AES"), new IvParameterSpec(iv));
                            data = cipher.doFinal(data);
                        }
                        os.write(data);
                        listener.onProgress(i + 1, segs.size());
                    }
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Downloads.IS_PENDING, 0);
                resolver.update(out, done, null, null);
                listener.onDone(baseName + ext);
            } catch (Throwable e) {
                if (out != null) {
                    try { resolver.delete(out, null, null); } catch (Exception ignored) {}
                }
                String msg = e.getMessage() != null ? e.getMessage() : e.toString();
                listener.onError(msg);
            }
        }, "hls-download").start();
    }

    private static byte[] hex(String s) {
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        if (s.length() % 2 == 1) s = "0" + s;
        byte[] out = new byte[16];
        byte[] raw = new byte[s.length() / 2];
        for (int i = 0; i < raw.length; i++)
            raw[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        System.arraycopy(raw, Math.max(0, raw.length - 16), out, Math.max(0, 16 - raw.length), Math.min(16, raw.length));
        return out;
    }
}
