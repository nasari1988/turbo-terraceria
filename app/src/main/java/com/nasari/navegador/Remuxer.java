package com.nasari.navegador;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * Cambia el contenedor sin volver a codificar: .ts → .mp4, o extrae solo el audio a .m4a.
 * Es rápido porque copia los datos tal cual.
 */
public final class Remuxer {

    /** Qué pistas tiene un archivo. */
    public static class Probe {
        public String videoMime, audioMime;
        public long durationMs;

        public boolean ok() {
            return videoMime != null || audioMime != null;
        }

        public String describe() {
            StringBuilder b = new StringBuilder();
            b.append("imagen ").append(videoMime != null ? videoMime.replace("video/", "") : "ninguna");
            b.append(", sonido ").append(audioMime != null ? audioMime.replace("audio/", "") : "ninguno");
            if (durationMs > 0) b.append(", ").append(durationMs / 1000).append(" s");
            return b.toString();
        }
    }

    public static String lastError;

    /**
     * Recorta un pedazo de un video sin volver a codificar. Empieza en el cuadro clave
     * anterior al inicio pedido, así que puede iniciar un poco antes.
     */
    public static boolean trim(android.content.Context ctx, android.net.Uri in, File out, long startUs, long endUs) {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        boolean started = false;
        try {
            ex.setDataSource(ctx, in, null);
            int n = ex.getTrackCount();
            int[] map = new int[n];
            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vt = -1;
            for (int i = 0; i < n; i++) {
                map[i] = -1;
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m == null || !(m.startsWith("video/") || m.startsWith("audio/"))) continue;
                map[i] = mux.addTrack(f);
                ex.selectTrack(i);
                if (m.startsWith("video/") && vt < 0) vt = i;
            }
            if (vt < 0 && n == 0) return false;
            try {
                android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
                r.setDataSource(ctx, in);
                String rot = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                r.release();
                if (rot != null) mux.setOrientationHint(Integer.parseInt(rot));
            } catch (Exception ignored) {
            }
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            long base = Math.max(0, ex.getSampleTime());
            mux.start();
            started = true;
            ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int wrote = 0;
            while (true) {
                int t = ex.getSampleTrackIndex();
                if (t < 0) break;
                long time = ex.getSampleTime();
                if (time > endUs) break;
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                if (map[t] >= 0 && time >= base) {
                    info.set(0, size, time - base,
                            (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                    mux.writeSampleData(map[t], buf, info);
                    wrote++;
                }
                ex.advance();
            }
            started = false;
            mux.stop();
            return wrote > 0;
        } catch (Exception e) {
            lastError = e.getMessage();
            return false;
        } finally {
            try { if (mux != null) { if (started) mux.stop(); mux.release(); } } catch (Exception ignored) {}
            ex.release();
        }
    }

    /** Comprueba que se puedan leer muestras de imagen y/o sonido (sirve aunque no tenga duración). */
    public static boolean readable(File f, boolean needVideo, boolean needAudio) {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(f.getAbsolutePath());
            int vt = -1, at = -1;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (m == null) continue;
                if (m.startsWith("video/") && vt < 0) vt = i;
                if (m.startsWith("audio/") && at < 0) at = i;
            }
            if ((needVideo && vt < 0) || (needAudio && at < 0)) return false;
            if (vt >= 0) ex.selectTrack(vt);
            if (at >= 0) ex.selectTrack(at);
            boolean gotV = vt < 0, gotA = at < 0;
            ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
            for (int n = 0; n < 2000 && !(gotV && gotA); n++) {
                int t = ex.getSampleTrackIndex();
                if (t < 0) break;
                if (ex.readSampleData(buf, 0) > 0) {
                    if (t == vt) gotV = true;
                    if (t == at) gotA = true;
                }
                ex.advance();
            }
            return gotV && gotA;
        } catch (Exception e) {
            return false;
        } finally {
            ex.release();
        }
    }

    public static Probe probe(File f) {
        Probe p = new Probe();
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(f.getAbsolutePath());
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat fm = ex.getTrackFormat(i);
                String m = fm.getString(MediaFormat.KEY_MIME);
                if (m == null) continue;
                if (m.startsWith("video/") && p.videoMime == null) p.videoMime = m;
                if (m.startsWith("audio/") && p.audioMime == null) p.audioMime = m;
                if (fm.containsKey(MediaFormat.KEY_DURATION))
                    p.durationMs = Math.max(p.durationMs, fm.getLong(MediaFormat.KEY_DURATION) / 1000);
            }
        } catch (Exception ignored) {
        } finally {
            ex.release();
        }
        if (p.durationMs <= 0) {
            android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
            try {
                r.setDataSource(f.getAbsolutePath());
                String d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (d != null) p.durationMs = Long.parseLong(d);
            } catch (Exception ignored) {
            } finally {
                try { r.release(); } catch (Exception ignored) {}
            }
        }
        return p;
    }

    /** Une la imagen de un archivo con el sonido de otro en un solo MP4, sin volver a codificar. */
    public static boolean merge(File video, File audio, File out) {
        MediaExtractor ev = new MediaExtractor();
        MediaExtractor ea = new MediaExtractor();
        MediaMuxer mux = null;
        boolean started = false;
        try {
            ev.setDataSource(video.getAbsolutePath());
            ea.setDataSource(audio.getAbsolutePath());
            int vt = -1, at = -1;
            for (int i = 0; i < ev.getTrackCount(); i++) {
                String m = ev.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) { vt = i; break; }
            }
            for (int i = 0; i < ea.getTrackCount(); i++) {
                String m = ea.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { at = i; break; }
            }
            if (vt < 0 || at < 0) return false;
            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int mv = mux.addTrack(ev.getTrackFormat(vt));
            int ma = mux.addTrack(ea.getTrackFormat(at));
            ev.selectTrack(vt);
            ea.selectTrack(at);
            mux.start();
            started = true;
            long v0 = Math.max(0, ev.getSampleTime());
            long a0 = Math.max(0, ea.getSampleTime());
            ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean vDone = false, aDone = false;
            while (!vDone || !aDone) {
                long vtm = vDone ? Long.MAX_VALUE : ev.getSampleTime();
                long atm = aDone ? Long.MAX_VALUE : ea.getSampleTime();
                if (!vDone && vtm < 0) { vDone = true; continue; }
                if (!aDone && atm < 0) { aDone = true; continue; }
                boolean useVideo = (vtm - v0) <= (atm - a0);
                MediaExtractor ex = useVideo ? ev : ea;
                int size = ex.readSampleData(buf, 0);
                if (size < 0) {
                    if (useVideo) vDone = true; else aDone = true;
                    continue;
                }
                long base = useVideo ? v0 : a0;
                info.set(0, size, Math.max(0, ex.getSampleTime() - base),
                        (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                mux.writeSampleData(useVideo ? mv : ma, buf, info);
                ex.advance();
            }
            started = false;
            mux.stop();
            return true;
        } catch (Exception e) {
            lastError = e.getMessage() != null ? e.getMessage() : e.toString();
            return false;
        } finally {
            try { if (mux != null) { if (started) mux.stop(); mux.release(); } } catch (Exception ignored) {}
            ev.release();
            ea.release();
        }
    }

    /** @return true si salió bien. */
    public static boolean remux(File in, File out, boolean audioOnly) {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        boolean started = false;
        try {
            ex.setDataSource(in.getAbsolutePath());
            int n = ex.getTrackCount();
            int[] map = new int[n];
            int used = 0;
            for (int i = 0; i < n; i++) {
                map[i] = -1;
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                boolean video = mime.startsWith("video/");
                boolean audio = mime.startsWith("audio/");
                if (audioOnly ? !audio : !(video || audio)) continue;
                if (mux == null) mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                try {
                    map[i] = mux.addTrack(f);
                    ex.selectTrack(i);
                    used++;
                } catch (Exception e) {
                    // Si el sonido no cabe en MP4, mejor no convertir que entregar un video mudo.
                    return false;
                }
                if (audioOnly && used > 0) break;
            }
            if (mux == null || used == 0) return false;
            mux.start();
            started = true;
            ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long firstUs = -1;
            while (true) {
                int t = ex.getSampleTrackIndex();
                if (t < 0) break;
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                long time = ex.getSampleTime();
                if (firstUs < 0) firstUs = time;
                if (map[t] >= 0) {
                    info.offset = 0;
                    info.size = size;
                    info.presentationTimeUs = Math.max(0, time - firstUs);
                    info.flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                    mux.writeSampleData(map[t], buf, info);
                }
                ex.advance();
            }
            started = false;
            mux.stop();
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (mux != null) { if (started) mux.stop(); mux.release(); } } catch (Exception ignored) {}
            ex.release();
        }
    }
}
