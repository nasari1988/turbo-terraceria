package com.nasari.navegador;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Une un MP4 fragmentado solo con imagen y otro solo con sonido (como los de HLS en MP4)
 * en un único MP4 fragmentado con las dos pistas. Copia los datos tal cual, sin recodificar:
 * agrega la pista de sonido al encabezado y acomoda los pedazos de ambos en orden de tiempo.
 */
public final class Fmp4Merger {

    private static class Box {
        String type;
        long start, size;
        int header;
    }

    private static class Frag {
        RandomAccessFile file;
        boolean audio;
        double time;
        int order;
        byte[] moof;
        final List<long[]> rest = new ArrayList<>(); // rangos {inicio, largo} que siguen al moof (mdat, etc.)
    }

    public static String lastError;

    private static long u32(byte[] b, int o) {
        return ((b[o] & 0xffL) << 24) | ((b[o + 1] & 0xffL) << 16) | ((b[o + 2] & 0xffL) << 8) | (b[o + 3] & 0xffL);
    }

    private static long u64(byte[] b, int o) {
        return (u32(b, o) << 32) | u32(b, o + 4);
    }

    private static void put32(byte[] b, int o, long v) {
        b[o] = (byte) (v >>> 24);
        b[o + 1] = (byte) (v >>> 16);
        b[o + 2] = (byte) (v >>> 8);
        b[o + 3] = (byte) v;
    }

    private static List<Box> fileBoxes(RandomAccessFile f) throws Exception {
        List<Box> out = new ArrayList<>();
        long len = f.length(), pos = 0;
        byte[] h = new byte[16];
        while (pos + 8 <= len) {
            f.seek(pos);
            f.readFully(h, 0, 8);
            Box b = new Box();
            b.start = pos;
            b.size = u32(h, 0);
            b.type = new String(h, 4, 4, StandardCharsets.ISO_8859_1);
            b.header = 8;
            if (b.size == 1) {
                f.readFully(h, 8, 8);
                b.size = u64(h, 8);
                b.header = 16;
            } else if (b.size == 0) {
                b.size = len - pos;
            }
            if (b.size < 8 || pos + b.size > len) break;
            out.add(b);
            pos += b.size;
        }
        return out;
    }

    private static List<Box> children(byte[] d, int from, int to) {
        List<Box> out = new ArrayList<>();
        int pos = from;
        while (pos + 8 <= to) {
            Box b = new Box();
            b.start = pos;
            b.size = u32(d, pos);
            b.type = new String(d, pos + 4, 4, StandardCharsets.ISO_8859_1);
            b.header = 8;
            if (b.size == 1) {
                b.size = u64(d, pos + 8);
                b.header = 16;
            } else if (b.size == 0) {
                b.size = to - pos;
            }
            if (b.size < 8 || pos + b.size > to) break;
            out.add(b);
            pos += (int) b.size;
        }
        return out;
    }

    private static Box find(byte[] d, int from, int to, String type) {
        for (Box b : children(d, from, to)) if (b.type.equals(type)) return b;
        return null;
    }

    /** Busca una caja siguiendo una ruta, p. ej. "trak/mdia/mdhd", dentro de la caja contenedora. */
    private static Box path(byte[] d, Box parent, String path) {
        Box cur = parent;
        for (String t : path.split("/")) {
            cur = find(d, (int) cur.start + cur.header, (int) (cur.start + cur.size), t);
            if (cur == null) return null;
        }
        return cur;
    }

    private static byte[] read(RandomAccessFile f, long pos, int len) throws Exception {
        byte[] b = new byte[len];
        f.seek(pos);
        f.readFully(b);
        return b;
    }

    private static byte[] box(String type, byte[]... parts) {
        int len = 8;
        for (byte[] p : parts) len += p.length;
        byte[] out = new byte[len];
        put32(out, 0, len);
        byte[] t = type.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(t, 0, out, 4, 4);
        int pos = 8;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, pos, p.length);
            pos += p.length;
        }
        return out;
    }

    private static byte[] slice(byte[] d, Box b) {
        byte[] out = new byte[(int) b.size];
        System.arraycopy(d, (int) b.start, out, 0, out.length);
        return out;
    }

    /** Id de pista en tkhd. */
    private static int tkhdIdOffset(byte[] d, Box tkhd) {
        int c = (int) tkhd.start + tkhd.header;
        return c + (d[c] == 1 ? 4 + 8 + 8 : 4 + 4 + 4);
    }

    private static long timescale(byte[] d, Box mdhd) {
        int c = (int) mdhd.start + mdhd.header;
        return u32(d, c + (d[c] == 1 ? 4 + 8 + 8 : 4 + 4 + 4));
    }

    private static void collectFrags(RandomAccessFile f, boolean audio, long timescale, int newTrackId, List<Frag> out) throws Exception {
        List<Box> top = fileBoxes(f);
        Frag cur = null;
        int idx = 0;
        for (Box b : top) {
            if (b.type.equals("moof")) {
                cur = new Frag();
                cur.file = f;
                cur.audio = audio;
                cur.order = idx++;
                cur.moof = read(f, b.start, (int) b.size);
                Box moofBox = new Box();
                moofBox.start = 0;
                moofBox.size = cur.moof.length;
                moofBox.header = b.header;
                Box tfhd = path(cur.moof, moofBox, "traf/tfhd");
                if (tfhd == null) throw new Exception("pedazo sin tfhd");
                int c = (int) tfhd.start + tfhd.header;
                long flags = u32(cur.moof, c) & 0xffffff;
                if ((flags & 0x1) != 0) throw new Exception("pedazos con posición absoluta (no compatible)");
                if (newTrackId > 0) put32(cur.moof, c + 4, newTrackId);
                Box tfdt = path(cur.moof, moofBox, "traf/tfdt");
                if (tfdt != null && timescale > 0) {
                    int t = (int) tfdt.start + tfdt.header;
                    long base = cur.moof[t] == 1 ? u64(cur.moof, t + 4) : u32(cur.moof, t + 4);
                    cur.time = (double) base / timescale;
                } else {
                    cur.time = cur.order; // sin tiempo: respeta el orden
                }
                out.add(cur);
            } else if (cur != null && !b.type.equals("mfra") && !b.type.equals("sidx") && !b.type.equals("styp")) {
                cur.rest.add(new long[]{b.start, b.size});
            }
        }
    }

    public static boolean merge(File video, File audio, File out) {
        lastError = null;
        try (RandomAccessFile fa = new RandomAccessFile(video, "r");
             RandomAccessFile fb = new RandomAccessFile(audio, "r")) {
            Box ftyp = null, moovA = null, moovB = null;
            for (Box b : fileBoxes(fa)) {
                if (b.type.equals("ftyp") && ftyp == null) ftyp = b;
                if (b.type.equals("moov") && moovA == null) moovA = b;
            }
            for (Box b : fileBoxes(fb)) if (b.type.equals("moov") && moovB == null) moovB = b;
            if (moovA == null || moovB == null) throw new Exception("falta el encabezado moov");

            byte[] ma = read(fa, moovA.start, (int) moovA.size);
            byte[] mb = read(fb, moovB.start, (int) moovB.size);
            Box ra = new Box();
            ra.size = ma.length;
            ra.header = moovA.header;
            Box rb = new Box();
            rb.size = mb.length;
            rb.header = moovB.header;

            Box trakA = path(ma, ra, "trak"), trakB = path(mb, rb, "trak");
            if (trakA == null || trakB == null) throw new Exception("falta una pista");
            Box tkhdA = path(ma, trakA, "tkhd"), tkhdB = path(mb, trakB, "tkhd");
            Box mdhdA = path(ma, trakA, "mdia/mdhd"), mdhdB = path(mb, trakB, "mdia/mdhd");
            Box mvexA = path(ma, ra, "mvex"), trexB = path(mb, rb, "mvex/trex");
            if (tkhdA == null || tkhdB == null || mdhdA == null || mdhdB == null || mvexA == null || trexB == null)
                throw new Exception("encabezado incompleto");
            long idA = u32(ma, tkhdIdOffset(ma, tkhdA));
            int newIdB = (int) idA + 1;

            byte[] trakBBytes = slice(mb, trakB);
            Box tkhdInB = new Box();
            tkhdInB.start = tkhdB.start - trakB.start;
            tkhdInB.header = tkhdB.header;
            put32(trakBBytes, tkhdIdOffset(trakBBytes, tkhdInB), newIdB);
            byte[] trexBBytes = slice(mb, trexB);
            put32(trexBBytes, trexB.header + 4, newIdB);

            // Nuevo moov: el de la imagen + la pista de sonido + su trex.
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            List<Box> kids = children(ma, moovA.header, ma.length);
            int lastTrak = -1;
            for (int i = 0; i < kids.size(); i++) if (kids.get(i).type.equals("trak")) lastTrak = i;
            for (int i = 0; i < kids.size(); i++) {
                Box k = kids.get(i);
                byte[] kb = slice(ma, k);
                if (k.type.equals("mvhd")) {
                    int c = k.header;
                    int off = c + (kb[c] == 1 ? 108 : 96);
                    if (off + 4 <= kb.length) put32(kb, off, newIdB + 1);
                    body.write(kb);
                } else if (k.type.equals("mvex")) {
                    ByteArrayOutputStream mv = new ByteArrayOutputStream();
                    mv.write(kb, k.header, kb.length - k.header);
                    mv.write(trexBBytes);
                    body.write(box("mvex", mv.toByteArray()));
                } else {
                    body.write(kb);
                }
                if (i == lastTrak) body.write(trakBBytes);
            }
            byte[] newMoov = box("moov", body.toByteArray());

            List<Frag> frags = new ArrayList<>();
            collectFrags(fa, false, timescale(ma, mdhdA), 0, frags);
            collectFrags(fb, true, timescale(mb, mdhdB), newIdB, frags);
            if (frags.isEmpty()) throw new Exception("sin pedazos");
            frags.sort((x, y) -> {
                int c = Double.compare(x.time, y.time);
                if (c != 0) return c;
                if (x.audio != y.audio) return x.audio ? 1 : -1;
                return Integer.compare(x.order, y.order);
            });

            byte[] buf = new byte[256 * 1024];
            try (OutputStream o = new java.io.BufferedOutputStream(new FileOutputStream(out), 512 * 1024)) {
                if (ftyp != null) o.write(read(fa, ftyp.start, (int) ftyp.size));
                o.write(newMoov);
                long seq = 1;
                for (Frag fr : frags) {
                    Box root = new Box();
                    root.size = fr.moof.length;
                    root.header = 8;
                    Box mfhd = path(fr.moof, root, "mfhd");
                    if (mfhd != null) put32(fr.moof, (int) mfhd.start + mfhd.header + 4, seq);
                    seq++;
                    o.write(fr.moof);
                    for (long[] r : fr.rest) {
                        fr.file.seek(r[0]);
                        long left = r[1];
                        while (left > 0) {
                            int n = fr.file.read(buf, 0, (int) Math.min(buf.length, left));
                            if (n <= 0) throw new Exception("archivo incompleto");
                            o.write(buf, 0, n);
                            left -= n;
                        }
                    }
                }
            }
            return true;
        } catch (Exception e) {
            lastError = e.getMessage() != null ? e.getMessage() : e.toString();
            out.delete();
            return false;
        }
    }
}
