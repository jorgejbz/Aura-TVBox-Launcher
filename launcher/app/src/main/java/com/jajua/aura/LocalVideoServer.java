package com.jajua.aura;

import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hands one file of Aura's private cache to the box's video player as http://127.0.0.1:port/video.mp4.
 * Each firmware's player opens a local file its own way: HiSilicon's (a separate root service without the right to
 * read other apps' folders) reopens it by path and gets "Permission denied". Plain HTTP on the box itself works with
 * every player, with seeking (Range requests). Only reachable from the box itself.
 */
final class LocalVideoServer {
    private static final String TAG = "AuraTutoriales";
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d*)-(\\d*)");

    private final File file;
    private final ServerSocket server;
    private volatile boolean open = true;

    LocalVideoServer(File file) throws IOException {
        this.file = file;
        server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(this::accept, "aura-tut-http");
        t.setDaemon(true);
        t.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getLocalPort() + "/video.mp4";
    }

    void close() {
        open = false;
        try {
            server.close();
        } catch (IOException ignored) {
        }
    }

    private void accept() {
        while (open) {
            try {
                final Socket s = server.accept();
                Thread t = new Thread(() -> serve(s), "aura-tut-http-c");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (open) Log.i(TAG, "local server: " + e);
                return;
            }
        }
    }

    private void serve(Socket s) {
        try (Socket sock = s;
             RandomAccessFile in = new RandomAccessFile(file, "r")) {
            sock.setSoTimeout(30000);
            BufferedReader req = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.ISO_8859_1));
            String line = req.readLine();
            if (line == null) return;
            boolean head = line.startsWith("HEAD ");
            String range = null;
            while ((line = req.readLine()) != null && !line.isEmpty()) {
                int c = line.indexOf(':');
                if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase("Range")) range = line.substring(c + 1).trim();
            }
            long size = in.length(), from = 0, to = size - 1;
            boolean partial = false;
            if (range != null) {
                Matcher m = RANGE.matcher(range);
                if (m.matches()) {
                    if (!m.group(1).isEmpty()) {
                        from = Long.parseLong(m.group(1));
                        if (!m.group(2).isEmpty()) to = Math.min(to, Long.parseLong(m.group(2)));
                    } else if (!m.group(2).isEmpty()) {
                        from = Math.max(0, size - Long.parseLong(m.group(2)));
                    }
                    partial = true;
                }
            }
            OutputStream out = sock.getOutputStream();
            if (from > to || from >= size) {
                out.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + size
                        + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                return;
            }
            long length = to - from + 1;
            StringBuilder h = new StringBuilder(partial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            h.append("Content-Type: video/mp4\r\nAccept-Ranges: bytes\r\nConnection: close\r\n");
            h.append("Content-Length: ").append(length).append("\r\n");
            if (partial) h.append(String.format(Locale.ROOT, "Content-Range: bytes %d-%d/%d\r\n", from, to, size));
            h.append("\r\n");
            out.write(h.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (head) return;
            in.seek(from);
            byte[] b = new byte[65536];
            long left = length;
            while (left > 0 && open) {
                int n = in.read(b, 0, (int) Math.min(b.length, left));
                if (n <= 0) break;
                out.write(b, 0, n);
                left -= n;
            }
            out.flush();
        } catch (IOException ignored) {
            // The player closed the connection (seeking or leaving): normal.
        }
    }
}
