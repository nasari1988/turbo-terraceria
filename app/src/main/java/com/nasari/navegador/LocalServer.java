package com.nasari.navegador;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.channels.FileChannel;

/**
 * Servidor web mínimo dentro del teléfono para que la TV (Chromecast) pueda leer
 * un video guardado. Solo sirve ese archivo y solo mientras se está enviando.
 */
public class LocalServer {

    private final Context ctx;
    private final Uri uri;
    private final String mime;
    private ServerSocket socket;
    private volatile boolean running;

    private LocalServer(Context ctx, Uri uri, String mime) {
        this.ctx = ctx.getApplicationContext();
        this.uri = uri;
        this.mime = mime;
    }

    public static LocalServer start(Context ctx, Uri uri, String mime) throws Exception {
        LocalServer s = new LocalServer(ctx, uri, mime);
        s.socket = new ServerSocket(0);
        s.running = true;
        new Thread(s::acceptLoop, "servidor-local").start();
        return s;
    }

    public String url() {
        String ip = localIp(ctx);
        return "http://" + ip + ":" + socket.getLocalPort() + "/video";
    }

    public void stop() {
        running = false;
        try {
            socket.close();
        } catch (Exception ignored) {
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket c = socket.accept();
                new Thread(() -> serve(c), "servidor-cliente").start();
            } catch (Exception e) {
                if (!running) return;
            }
        }
    }

    private void serve(Socket c) {
        try (Socket client = c;
             ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream()));
            String line = in.readLine();
            if (line == null) return;
            boolean head = line.startsWith("HEAD");
            long start = 0, end = -1;
            String h;
            while ((h = in.readLine()) != null && !h.isEmpty()) {
                if (h.toLowerCase().startsWith("range:")) {
                    String r = h.substring(6).trim();
                    if (r.startsWith("bytes=")) {
                        String[] p = r.substring(6).split("-", 2);
                        try { start = Long.parseLong(p[0].trim()); } catch (Exception ignored) {}
                        if (p.length > 1 && !p[1].trim().isEmpty()) {
                            try { end = Long.parseLong(p[1].trim()); } catch (Exception ignored) {}
                        }
                    }
                }
            }
            if (pfd == null) return;
            long size = pfd.getStatSize();
            if (end < 0 || end >= size) end = size - 1;
            boolean partial = start > 0 || end < size - 1;
            long len = Math.max(0, end - start + 1);
            OutputStream out = client.getOutputStream();
            StringBuilder resp = new StringBuilder();
            resp.append(partial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            resp.append("Content-Type: ").append(mime != null ? mime : "video/mp4").append("\r\n");
            resp.append("Accept-Ranges: bytes\r\n");
            resp.append("Access-Control-Allow-Origin: *\r\n");
            resp.append("Content-Length: ").append(len).append("\r\n");
            if (partial) resp.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(size).append("\r\n");
            resp.append("Connection: close\r\n\r\n");
            out.write(resp.toString().getBytes("ISO-8859-1"));
            if (!head) {
                try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor())) {
                    FileChannel ch = fis.getChannel();
                    ch.position(start);
                    byte[] buf = new byte[64 * 1024];
                    long left = len;
                    java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(buf);
                    while (left > 0) {
                        bb.clear();
                        if (left < buf.length) bb.limit((int) left);
                        int n = ch.read(bb);
                        if (n <= 0) break;
                        out.write(buf, 0, n);
                        left -= n;
                    }
                }
            }
            out.flush();
        } catch (Exception ignored) {
        }
    }

    public static String localIp(Context ctx) {
        try {
            ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
            Network n = cm.getActiveNetwork();
            LinkProperties lp = cm.getLinkProperties(n);
            if (lp != null) {
                for (LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return "127.0.0.1";
    }
}
