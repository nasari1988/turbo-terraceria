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
                    map[i] = -1;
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
