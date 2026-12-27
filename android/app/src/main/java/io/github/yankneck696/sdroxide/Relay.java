package io.github.yankneck696.sdroxide;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Carries the station to a loopback address on this phone.
 *
 * <p>A browser engine withholds audio playback and the microphone from a page served over plain
 * HTTP, unless it comes from the device itself (user manual, 9.3). A station on a LAN or a VPN is
 * plain HTTP. Fetching it through here makes it local as far as the WebView can tell, so sound and
 * transmit work without an HTTPS proxy.
 *
 * <p>Loopback is shared by every app on the phone, so each connection has to open with a cookie
 * only this app's WebView holds. Without that check any app, or any web page in a browser, could
 * reach a transmitter through here.
 *
 * <p>Closing the relay cuts every connection, and the station drops PTT, TUNE and the CW key when
 * its client goes.
 */
final class Relay implements Closeable {
    static final String COOKIE = "sdroxide_relay";
    private static final int CONNECT_MS = 8000;
    private static final int HEAD_MS = 10000;
    private static final int HEAD_MAX = 64 * 1024;

    private final ServerSocket server;
    private final String host;
    private final int port;
    private final byte[] pass;
    private final Set<Socket> open = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile boolean closed;

    Relay(InetAddress local, int localPort, String host, int port, String token) throws IOException {
        this.host = host;
        this.port = port;
        this.pass = (COOKIE + "=" + token).getBytes(StandardCharsets.US_ASCII);
        server = new ServerSocket();
        try {
            // The port must not change: the page's saved settings and logbook belong to it.
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(local, localPort), 32);
        } catch (IOException e) {
            server.close();
            throw e;
        }
        run("relay-accept", this::accept);
    }

    private static void run(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }

    private void accept() {
        while (!closed) {
            Socket s;
            try {
                s = server.accept();
            } catch (IOException e) {
                if (closed) return;
                try {
                    Thread.sleep(100); // out of descriptors, most likely: let some go
                } catch (InterruptedException i) {
                    return;
                }
                continue;
            }
            if (track(s)) run("relay-up", () -> serve(s));
        }
    }

    /** False, and the socket shut, if the relay closed meanwhile. */
    private boolean track(Socket s) {
        open.add(s);
        if (!closed) return true;
        drop(s);
        return false;
    }

    private void drop(Socket s) {
        open.remove(s);
        try {
            s.close();
        } catch (IOException ignored) {
            // already gone
        }
    }

    private void serve(Socket client) {
        Socket station = new Socket();
        try {
            client.setTcpNoDelay(true);
            client.setSoTimeout(HEAD_MS);
            byte[] head = readHead(client.getInputStream());
            if (head == null) return;
            if (!allowed(head)) {
                answer(client, "403 Forbidden", "This address is private to the SDRoxide app.");
                return;
            }
            client.setSoTimeout(0);
            if (!track(station)) return;
            try {
                station.connect(new InetSocketAddress(InetAddress.getByName(host), port), CONNECT_MS);
            } catch (IOException e) {
                if (!closed) answer(client, "502 Bad Gateway", unreachable());
                return;
            }
            station.setTcpNoDelay(true);
            station.setKeepAlive(true);
            station.getOutputStream().write(head);
            run("relay-down", () -> {
                pipe(station, client);
                drop(station);
                drop(client);
            });
            pipe(client, station);
        } catch (IOException ignored) {
            // either end went away: both are closed below
        } finally {
            drop(client);
            drop(station);
        }
    }

    private static void pipe(Socket from, Socket to) {
        byte[] buf = new byte[32 * 1024];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            for (int n; (n = in.read(buf)) >= 0; ) out.write(buf, 0, n);
        } catch (IOException ignored) {
            // the caller closes both ends
        }
    }

    /** Everything up to at least the blank line, or null if none came. */
    private static byte[] readHead(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        while (head.size() < HEAD_MAX) {
            int n = in.read(buf);
            if (n < 0) return null;
            head.write(buf, 0, n);
            if (headEnd(head.toByteArray()) >= 0) return head.toByteArray();
        }
        return null;
    }

    private static int headEnd(byte[] b) {
        for (int i = 0; i + 3 < b.length; i++)
            if (b[i] == '\r' && b[i + 1] == '\n' && b[i + 2] == '\r' && b[i + 3] == '\n') return i;
        return -1;
    }

    private boolean allowed(byte[] request) {
        String head = new String(request, 0, headEnd(request), StandardCharsets.ISO_8859_1);
        String want = new String(pass, StandardCharsets.US_ASCII);
        for (String line : head.split("\r\n")) {
            if (!line.regionMatches(true, 0, "cookie:", 0, 7)) continue;
            for (String c : line.substring(7).split(";")) if (c.trim().equals(want)) return true;
        }
        return false;
    }

    private String unreachable() {
        return "Can't reach " + host + " on port " + port + ".<br><br>Check that SDRoxide is running "
                + "with <b>--server</b> on that computer, that <b>server_bind</b> in its config.toml is "
                + "<b>0.0.0.0</b> and a password is set, that its firewall allows port " + port
                + ", and that this phone is on the same network or VPN."
                + "<br><br><a href=\"\">Try again</a>";
    }

    private static void answer(Socket s, String status, String text) throws IOException {
        byte[] body = page(text).getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + "\r\nContent-Type: text/html; charset=utf-8\r\n"
                + "Content-Length: " + body.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        OutputStream out = s.getOutputStream();
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    /** A plain message page in the client's colors. */
    static String page(String html) {
        return "<!DOCTYPE html><meta name=viewport content='width=device-width'><style>"
                + "body{background:#0a0a0a;color:#ddd;font:17px/1.5 sans-serif;padding:15vh 24px 0;"
                + "max-width:34em;margin:auto}a{color:#26c6da;display:inline-block;padding:12px 0}"
                + "</style>" + html;
    }

    @Override
    public void close() {
        closed = true;
        try {
            server.close();
        } catch (IOException ignored) {
            // nothing to do about it
        }
        for (Socket s : open) drop(s);
    }
}
