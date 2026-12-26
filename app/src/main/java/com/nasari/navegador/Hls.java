package com.nasari.navegador;

import android.net.Uri;
import android.webkit.CookieManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/** Conexiones con los encabezados de la página y lectura de listas HLS (.m3u8). */
public final class Hls {

    public static HttpURLConnection open(String url, String referer, String ua) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(45000);
        c.setInstanceFollowRedirects(true);
        if (ua != null) c.setRequestProperty("User-Agent", ua);
        if (referer != null && referer.startsWith("http")) {
            c.setRequestProperty("Referer", referer);
            Uri r = Uri.parse(referer);
            if (r.getScheme() != null && r.getHost() != null)
                c.setRequestProperty("Origin", r.getScheme() + "://" + r.getHost());
        }
        try {
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) c.setRequestProperty("Cookie", cookies);
        } catch (Exception ignored) {
        }
        return c;
    }

    public static class HttpError extends Exception {
        public final int code;

        HttpError(int code) {
            super("El servidor respondió " + code);
            this.code = code;
        }
    }

    public static byte[] fetch(String url, String referer, String ua) throws Exception {
        HttpURLConnection c = open(url, referer, ua);
        try {
            int code = c.getResponseCode();
            if (code >= 400) throw new HttpError(code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                return bos.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    public static String text(String url, String referer, String ua) throws Exception {
        return new String(fetch(url, referer, ua), "UTF-8");
    }

    public static String resolve(String base, String ref) {
        if (ref == null) return null;
        try {
            return new URL(new URL(base), ref).toString();
        } catch (Exception e) {
            return ref;
        }
    }

    public static String attr(String line, String name) {
        int i = line.indexOf(name + "=");
        while (i > 0 && line.charAt(i - 1) != ',' && line.charAt(i - 1) != ':') i = line.indexOf(name + "=", i + 1);
        if (i < 0) return null;
        i += name.length() + 1;
        if (i < line.length() && line.charAt(i) == '"') {
            int end = line.indexOf('"', i + 1);
            return end < 0 ? line.substring(i + 1) : line.substring(i + 1, end);
        }
        int end = line.indexOf(',', i);
        return end < 0 ? line.substring(i) : line.substring(i, end);
    }

    public static class Variant {
        public String url, resolution, audioGroup;
        public long bandwidth;
        public int height;

        public String label() {
            String q = height > 0 ? height + "p" : (resolution != null ? resolution : "Calidad");
            return bandwidth > 0 ? q + " · " + String.format(java.util.Locale.US, "%.1f Mbps", bandwidth / 1e6) : q;
        }
    }

    /** Variantes de una lista maestra; vacía si ya es una lista de pedazos. Mayor calidad primero. */
    public static List<Variant> variants(String playlistUrl, String body) {
        List<Variant> out = new ArrayList<>();
        if (!body.contains("#EXT-X-STREAM-INF")) return out;
        String[] lines = body.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].startsWith("#EXT-X-STREAM-INF")) continue;
            Variant v = new Variant();
            try { v.bandwidth = Long.parseLong(attr(lines[i], "BANDWIDTH").trim()); } catch (Exception ignored) {}
            v.resolution = attr(lines[i], "RESOLUTION");
            v.audioGroup = attr(lines[i], "AUDIO");
            if (v.resolution != null && v.resolution.contains("x")) {
                try { v.height = Integer.parseInt(v.resolution.substring(v.resolution.indexOf('x') + 1).trim()); } catch (Exception ignored) {}
            }
            for (int j = i + 1; j < lines.length; j++) {
                String l = lines[j].trim();
                if (l.isEmpty() || l.startsWith("#")) continue;
                v.url = resolve(playlistUrl, l);
                break;
            }
            if (v.url != null) out.add(v);
        }
        out.sort((a, b) -> Long.compare(b.bandwidth == 0 ? b.height : b.bandwidth, a.bandwidth == 0 ? a.height : a.bandwidth));
        return out;
    }

    /** Pista de audio que viene aparte del video (#EXT-X-MEDIA TYPE=AUDIO con URI). */
    public static class AudioTrack {
        public String group, name, lang, url;
        public boolean isDefault;

        public String label() {
            String n = name != null && !name.isEmpty() ? name : (lang != null ? lang : "Audio");
            return lang != null && name != null && !name.equalsIgnoreCase(lang) ? n + " (" + lang + ")" : n;
        }
    }

    public static List<AudioTrack> audioTracks(String playlistUrl, String body) {
        List<AudioTrack> out = new ArrayList<>();
        for (String raw : body.split("\\r?\\n")) {
            String l = raw.trim();
            if (!l.startsWith("#EXT-X-MEDIA:") || !"AUDIO".equals(attr(l, "TYPE"))) continue;
            String uri = attr(l, "URI");
            if (uri == null) continue; // el audio va dentro del video
            AudioTrack t = new AudioTrack();
            t.group = attr(l, "GROUP-ID");
            t.name = attr(l, "NAME");
            t.lang = attr(l, "LANGUAGE");
            t.isDefault = "YES".equals(attr(l, "DEFAULT"));
            t.url = resolve(playlistUrl, uri);
            out.add(t);
        }
        return out;
    }

    /** Pista de audio para una calidad: la predeterminada de su grupo, o la primera. */
    public static String audioFor(List<AudioTrack> tracks, String group) {
        if (tracks.isEmpty()) return null;
        AudioTrack first = null;
        for (AudioTrack t : tracks) {
            if (group != null && !group.equals(t.group)) continue;
            if (first == null) first = t;
            if (t.isDefault) return t.url;
        }
        if (first != null) return first.url;
        return group == null ? tracks.get(0).url : null;
    }

    public static class Segment {
        public String url, keyUrl;
        public byte[] iv;
        public long sequence;
    }

    public static class Media {
        public final List<Segment> segments = new ArrayList<>();
        public String mapUrl;
        public double seconds;
    }

    public static Media media(String playlistUrl, String body) throws Exception {
        Media m = new Media();
        String keyUrl = null;
        byte[] keyIv = null;
        long seq = 0;
        for (String raw : body.split("\\r?\\n")) {
            String l = raw.trim();
            if (l.isEmpty()) continue;
            if (l.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                try { seq = Long.parseLong(l.substring(22).trim()); } catch (Exception ignored) {}
            } else if (l.startsWith("#EXTINF:")) {
                try {
                    String d = l.substring(8);
                    int comma = d.indexOf(',');
                    m.seconds += Double.parseDouble(comma >= 0 ? d.substring(0, comma) : d);
                } catch (Exception ignored) {}
            } else if (l.startsWith("#EXT-X-KEY")) {
                String method = attr(l, "METHOD");
                if (method == null || "NONE".equals(method)) {
                    keyUrl = null;
                    keyIv = null;
                } else if ("AES-128".equals(method)) {
                    keyUrl = resolve(playlistUrl, attr(l, "URI"));
                    String iv = attr(l, "IV");
                    keyIv = iv == null ? null : hex(iv);
                } else {
                    throw new Exception("Este video tiene protección (DRM) y no se puede descargar.");
                }
            } else if (l.startsWith("#EXT-X-MAP")) {
                m.mapUrl = resolve(playlistUrl, attr(l, "URI"));
            } else if (!l.startsWith("#")) {
                Segment s = new Segment();
                s.url = resolve(playlistUrl, l);
                s.keyUrl = keyUrl;
                s.iv = keyIv;
                s.sequence = seq++;
                m.segments.add(s);
            }
        }
        if (m.segments.isEmpty()) throw new Exception("No encontré pedazos de video en la lista");
        return m;
    }

    private static byte[] hex(String s) {
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        if (s.length() % 2 == 1) s = "0" + s;
        byte[] raw = new byte[s.length() / 2];
        for (int i = 0; i < raw.length; i++)
            raw[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        byte[] out = new byte[16];
        int n = Math.min(16, raw.length);
        System.arraycopy(raw, raw.length - n, out, 16 - n, n);
        return out;
    }
}
