package io.github.yankneck696.sdroxide;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One connection to SDRoxide's TCI server: a WebSocket, the radio's state as the server tells it,
 * and the audio and IQ streams. No Android in here, so it can be run against a server on a desk.
 *
 * <p>The state fields are written by the reading thread only and may be read from any.
 */
final class TciLink {
    interface Listener {
        /** Something in the state fields changed. */
        void onState();

        /** Receive audio, 48 kHz mono. The array is the listener's to keep. */
        void onAudio(float[] mono);

        /** Interleaved I and Q. The array is the listener's to keep. */
        void onIq(int rate, float[] iq);
    }

    static final int AUDIO_RATE = 48000;
    private static final int CONNECT_MS = 6000;
    private static final int PING_MS = 2000;
    /** Nothing at all for this long, not even an answer to a ping, is a dead link. */
    private static final int SILENCE_MS = 7000;
    private static final int MAX_MESSAGE = 8 * 1024 * 1024;
    /** 400 ms of transmit audio waiting to leave: past that, late sound is worse than none. */
    private static final int MAX_AUDIO_WAITING = 20;

    volatile boolean ready;
    volatile String device = "";
    volatile boolean canTransmit = true;
    volatile String[] modes = {"lsb", "usb", "cw", "am", "nfm"};
    volatile String mode = "";
    volatile double centerHz;
    volatile double vfoA;
    volatile double vfoB;
    volatile double lowHz;
    volatile double highHz;
    volatile boolean split;
    volatile boolean ptt;
    volatile boolean tune;
    volatile boolean muted;
    volatile int drive;
    /** Zero when the radio has no IQ to give. */
    volatile int iqRate;
    volatile float watts;
    volatile float swr;
    /** Goes up each time the server says it is not transmitting, changed or not. */
    volatile int refusals;

    private final Listener listener;
    private final LinkedBlockingQueue<byte[]> out = new LinkedBlockingQueue<>();
    private final AtomicInteger audioWaiting = new AtomicInteger();
    private final SecureRandom random = new SecureRandom();
    private volatile Socket socket;
    private volatile boolean closed;

    TciLink(Listener listener) {
        this.listener = listener;
    }

    /** Connects and reads until the link ends, which is always by an exception. */
    void run(String host, int port) throws IOException {
        Socket s = new Socket();
        socket = s;
        try {
            if (closed) throw new IOException("closed");
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(InetAddress.getByName(host), port), CONNECT_MS);
            s.setSoTimeout(SILENCE_MS);
            DataInputStream in = new DataInputStream(
                    new BufferedInputStream(s.getInputStream(), 64 * 1024));
            OutputStream o = s.getOutputStream();
            shakeHands(in, o, host, port);
            Thread writer = new Thread(() -> write(o), "tci-out");
            writer.setDaemon(true);
            writer.start();
            read(in);
        } catch (SocketTimeoutException e) {
            throw new IOException("The connection went quiet");
        } finally {
            ready = false;
            close();
        }
    }

    /** Safe from any thread, and more than once. */
    void close() {
        closed = true;
        out.offer(new byte[0]);
        Socket s = socket;
        if (s == null) return;
        try {
            s.close();
        } catch (IOException ignored) {
            // already gone
        }
    }

    // --- What the operator can ask for ------------------------------------

    void send(String command) {
        if (!closed) out.offer(frame(1, command.getBytes(StandardCharsets.UTF_8), 0));
    }

    void setVfo(int channel, double hz) {
        send("vfo:0," + channel + "," + Math.round(hz) + ";");
    }

    void setMode(String m) {
        send("modulation:0," + m + ";");
    }

    /**
     * Keys or unkeys. The server takes its audio from this link and unkeys by itself when that
     * stops for a second and a half, so a lost phone does not leave a carrier up.
     */
    void key(boolean on) {
        send(on ? "trx:0,true,tci;" : "trx:0,false;");
    }

    void audio(boolean on) {
        send(on ? "audio_samplerate:48000;audio_start:0;" : "audio_stop:0;");
    }

    void iq(int rate) {
        send(rate > 0 ? "iq_samplerate:" + rate + ";iq_start:0;" : "iq_stop:0;");
    }

    /** Transmit audio, 48 kHz mono. */
    void sendAudio(float[] mono, int n) {
        if (closed || audioWaiting.get() >= MAX_AUDIO_WAITING) return;
        ByteBuffer b = ByteBuffer.allocate(64 + n * 8).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, 0).putInt(4, AUDIO_RATE).putInt(8, 3);
        b.putInt(20, n * 2).putInt(24, 2).putInt(28, 2);
        b.position(64);
        for (int i = 0; i < n; i++) b.putFloat(mono[i]).putFloat(mono[i]);
        audioWaiting.incrementAndGet();
        out.offer(frame(2, b.array(), 0));
    }

    // --- WebSocket ----------------------------------------------------------

    private void shakeHands(DataInputStream in, OutputStream o, String host, int port)
            throws IOException {
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = Base64.getEncoder().encodeToString(nonce);
        String h = host.contains(":") ? "[" + host + "]" : host;
        o.write(("GET / HTTP/1.1\r\nHost: " + h + ":" + port + "\r\nUpgrade: websocket\r\n"
                + "Connection: Upgrade\r\nSec-WebSocket-Key: " + key
                + "\r\nSec-WebSocket-Version: 13\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        String first = line(in);
        String accept = "";
        for (String l; !(l = line(in)).isEmpty(); )
            if (l.regionMatches(true, 0, "sec-websocket-accept:", 0, 21)) accept = l.substring(21).trim();
        String want;
        try {
            want = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(
                    (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        if (!first.contains(" 101 ") || !accept.equals(want))
            throw new IOException("That port isn't a TCI server");
    }

    private static String line(DataInputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.readUnsignedByte()) != '\n'; ) {
            if (c != '\r') b.append((char) c);
            if (b.length() > 4096) throw new IOException("That port isn't a TCI server");
        }
        return b.toString();
    }

    private byte[] frame(int opcode, byte[] payload, int from) {
        int n = payload.length - from;
        int head = n < 126 ? 6 : n < 65536 ? 8 : 14;
        ByteBuffer b = ByteBuffer.allocate(head + n);
        b.put((byte) (0x80 | opcode));
        if (n < 126) b.put((byte) (0x80 | n));
        else if (n < 65536) b.put((byte) (0x80 | 126)).putShort((short) n);
        else b.put((byte) (0x80 | 127)).putLong(n);
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        b.put(mask);
        byte[] a = b.array();
        for (int i = 0; i < n; i++) a[head + i] = (byte) (payload[from + i] ^ mask[i & 3]);
        return a;
    }

    private void write(OutputStream o) {
        try {
            long pinged = System.nanoTime();
            while (!closed) {
                byte[] f = out.poll(PING_MS, TimeUnit.MILLISECONDS);
                if (closed) return;
                if (f != null && f.length > 0) {
                    o.write(f);
                    if ((f[0] & 15) == 2) audioWaiting.decrementAndGet();
                }
                if (System.nanoTime() - pinged > PING_MS * 1_000_000L) {
                    pinged = System.nanoTime();
                    o.write(frame(9, new byte[0], 0));
                }
            }
        } catch (IOException | InterruptedException e) {
            close();
        }
    }

    private void read(DataInputStream in) throws IOException {
        ByteArrayOutputStream parts = new ByteArrayOutputStream();
        int kind = 0;
        while (true) {
            int b0 = in.readUnsignedByte();
            int b1 = in.readUnsignedByte();
            long n = b1 & 127;
            if (n == 126) n = in.readUnsignedShort();
            else if (n == 127) n = in.readLong();
            if ((b1 & 128) != 0 || n < 0 || n + parts.size() > MAX_MESSAGE)
                throw new IOException("The server sent something unreadable");
            byte[] data = new byte[(int) n];
            in.readFully(data);
            int op = b0 & 15;
            if (op == 8) throw new IOException("SDRoxide closed the connection");
            if (op == 9) out.offer(frame(10, data, 0));
            if (op >= 8) continue;
            if (op != 0) kind = op;
            boolean last = (b0 & 128) != 0;
            if (!last || parts.size() > 0) {
                parts.write(data, 0, data.length);
                if (!last) continue;
                data = parts.toByteArray();
                parts.reset();
            }
            if (kind == 1) onText(new String(data, StandardCharsets.UTF_8));
            else onStream(data);
        }
    }

    // --- TCI ------------------------------------------------------------------

    private void onStream(byte[] m) {
        if (m.length < 64) return;
        ByteBuffer b = ByteBuffer.wrap(m).order(ByteOrder.LITTLE_ENDIAN);
        int rate = b.getInt(4);
        int type = b.getInt(24);
        if (b.getInt(8) != 3) return; // 32-bit float is all SDRoxide sends
        int n = Math.min(Math.max(b.getInt(20), 0), (m.length - 64) / 4) & ~1;
        if (n == 0) return;
        if (type == 0) {
            float[] iq = new float[n];
            for (int i = 0; i < n; i++) iq[i] = b.getFloat(64 + i * 4);
            listener.onIq(rate, iq);
        } else if (type == 1) {
            // Both channels are the same sound.
            float[] mono = new float[n / 2];
            for (int i = 0; i < mono.length; i++) mono[i] = b.getFloat(64 + i * 8);
            listener.onAudio(mono);
        }
    }

    private void onText(String text) {
        for (String part : text.split(";")) {
            int colon = part.indexOf(':');
            String cmd = (colon < 0 ? part : part.substring(0, colon)).trim().toLowerCase(Locale.ROOT);
            String[] a = colon < 0 ? new String[0] : part.substring(colon + 1).trim().split("\\s*,\\s*");
            try {
                take(cmd, a);
            } catch (NumberFormatException | ArrayIndexOutOfBoundsException ignored) {
                // A line in a shape not known here: leave the state as it was.
            }
        }
        listener.onState();
    }

    private void take(String cmd, String[] a) {
        String last = a.length == 0 ? "" : a[a.length - 1];
        switch (cmd) {
            case "device": device = a[0]; break;
            case "receive_only": canTransmit = !on(a[0]); break;
            case "modulations_list": modes = a; break;
            case "vfo_limits":
                lowHz = Double.parseDouble(a[0]);
                highHz = Double.parseDouble(a[1]);
                break;
            case "dds": centerHz = Double.parseDouble(a[1]); break;
            case "vfo":
                if (a[1].equals("0")) vfoA = Double.parseDouble(a[2]);
                else vfoB = Double.parseDouble(a[2]);
                break;
            case "modulation": mode = a[1].toLowerCase(Locale.ROOT); break;
            case "split_enable": split = on(last); break;
            case "trx":
                ptt = on(a[1]);
                if (!ptt) refusals++;
                break;
            case "tune": tune = on(last); break;
            case "mute": muted = on(last); break;
            case "drive": drive = Math.round(Float.parseFloat(last)); break;
            case "iq_samplerate": iqRate = Integer.parseInt(a[0]); break;
            case "tx_sensors":
                watts = Float.parseFloat(a[2]);
                swr = Float.parseFloat(a[4]);
                break;
            case "ready": ready = true; break;
            default: break;
        }
    }

    private static boolean on(String s) {
        return s.equalsIgnoreCase("true") || s.equals("1");
    }
}
