package io.github.yankneck696.sdroxide;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.IOException;
import java.util.Locale;

/**
 * Holds the connection, so the radio plays on with the screen off or another app in front.
 *
 * <p>Transmitting needs the screen: {@link RemoteActivity} lets go of the key whenever it leaves.
 * Public methods are for the main thread.
 */
public final class RadioService extends Service {
    static final String STATION = "station";
    private static final String STOP = "stop";
    private static final int RETRY_MS = 3000;
    private static final int KEY_WAIT_MS = 2000;
    private static final int REST_MS = 500;

    /** What the screen wants to hear about. Called on the main thread. */
    interface Watcher {
        void onChange();

        void onLine(double[] line, int rate);

        void onNotice(String words);

        /** Disconnected on purpose. */
        void onEnd();
    }

    final class Door extends Binder {
        RadioService service() {
            return RadioService.this;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable retry = this::dial;
    private final Runnable keyTimeout = () -> refused("SDRoxide didn't answer the key");
    private final Runnable changed = this::afterChange;
    private final Runnable keyAgain = this::tryKey;
    private Station station;
    private TciLink link;
    private Spectrum spectrum;
    private Sound.Player player;
    private volatile Sound.Mic mic;
    private Watcher watcher;
    private boolean silent;
    private boolean ducked;
    private boolean streaming;
    private int askedIq;
    private boolean pressed;
    private volatile long unkeyedAt;
    private int refusalsBefore;
    private String trouble = "";
    private String noted = "";
    private PowerManager.WakeLock awake;
    private WifiManager.WifiLock wifi;
    private AudioFocusRequest focus;

    @Override
    public IBinder onBind(Intent intent) {
        return new Door();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            shut();
            return START_NOT_STICKY;
        }
        Station s = Station.find(this, intent.getIntExtra(STATION, -1));
        if (s == null) s = station;
        if (s == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean same = station != null && station.id == s.id && station.address.equals(s.address);
        station = s;
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("radio", "Radio", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        if (!same) begin();
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent root) {
        shut();
    }

    @Override
    public void onDestroy() {
        end();
        super.onDestroy();
    }

    // --- For the screen ---------------------------------------------------

    void watch(Watcher w) {
        watcher = w;
        askStreams();
    }

    /** The live link, or null while there is none. */
    TciLink link() {
        return link != null && link.ready ? link : null;
    }

    String name() {
        return station == null ? "" : station.name;
    }

    String trouble() {
        return trouble;
    }

    boolean silent() {
        return silent;
    }

    void setSilent(boolean on) {
        silent = on;
        setGain();
    }

    /** On the air with this phone's microphone. */
    boolean talking() {
        return mic != null && link != null && link.ptt;
    }

    float micPeak() {
        return mic == null ? 0 : mic.peak;
    }

    void press() {
        pressed = true;
        tryKey();
    }

    void release() {
        pressed = false;
        unkey();
    }

    void shut() {
        end();
        station = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        if (watcher != null) watcher.onEnd();
    }

    // --- Transmit -----------------------------------------------------------

    private void tryKey() {
        TciLink l = link();
        if (!pressed || l == null || mic != null) return;
        // SDRoxide plays out the end of the last over before it will take another.
        long rest = unkeyedAt + REST_MS - SystemClock.elapsedRealtime();
        if (rest > 0) {
            main.removeCallbacks(keyAgain);
            main.postDelayed(keyAgain, rest);
            return;
        }
        if (l.ptt || l.tune) {
            pressed = false;
            notice("SDRoxide is already transmitting");
            return;
        }
        refusalsBefore = l.refusals;
        mic = new Sound.Mic(l);
        if (player != null) player.clear();
        mic.start();
        l.key(true);
        main.postDelayed(keyTimeout, KEY_WAIT_MS);
    }

    private void unkey() {
        main.removeCallbacks(keyTimeout);
        if (mic == null) return;
        mic.stop();
        mic = null;
        unkeyedAt = SystemClock.elapsedRealtime();
        if (link != null) link.key(false);
    }

    private void refused(String words) {
        if (mic == null) return;
        pressed = false;
        unkey();
        notice(words);
    }

    // --- The connection -----------------------------------------------------

    private void begin() {
        end();
        awake = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sdroxide:radio");
        awake.acquire();
        wifi = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE))
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "sdroxide:radio");
        wifi.acquire();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(Sound.attributes())
                .setOnAudioFocusChangeListener(this::onFocus, main).build();
        getSystemService(AudioManager.class).requestAudioFocus(focus);
        ducked = false;
        player = new Sound.Player();
        setGain();
        player.start();
        dial();
    }

    private void end() {
        main.removeCallbacks(retry);
        pressed = false;
        unkey();
        TciLink l = link;
        link = null;
        // A moment for the unkey to leave first; the server unkeys on the close as well.
        if (l != null) main.postDelayed(l::close, 150);
        if (player != null) player.stop();
        player = null;
        if (focus != null) getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
        focus = null;
        if (awake != null) awake.release();
        awake = null;
        if (wifi != null) wifi.release();
        wifi = null;
    }

    private void dial() {
        spectrum = new Spectrum();
        askedIq = 0;
        streaming = false;
        Station to = station;
        TciLink l = new TciLink(new TciLink.Listener() {
            @Override
            public void onState() {
                main.removeCallbacks(changed);
                main.post(changed);
            }

            @Override
            public void onAudio(float[] mono) {
                Sound.Player p = player;
                // A full-duplex radio goes on receiving through an over. From the speaker into the
                // microphone beside it that howls, so the phone is quiet until the over is out.
                boolean over = mic != null || SystemClock.elapsedRealtime() - unkeyedAt < REST_MS;
                if (p != null && !over) p.add(mono);
            }

            @Override
            public void onIq(int rate, float[] iq) {
                Spectrum s = spectrum;
                double[] line = s == null ? null : s.add(rate, iq);
                if (line != null) main.post(() -> {
                    if (watcher != null) watcher.onLine(line, rate);
                });
            }
        });
        link = l;
        Thread t = new Thread(() -> {
            String why;
            try {
                Address a = Address.parse(to.address);
                l.run(a.dialHost(), a.port);
                why = "";
            } catch (IOException | IllegalArgumentException e) {
                why = reason(e, to.address);
            }
            String w = why;
            main.post(() -> lost(l, w));
        }, "tci");
        t.start();
    }

    private static String reason(Exception e, String address) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        if (m.startsWith("That ") || m.startsWith("The ") || m.startsWith("SDRoxide ")) return m;
        return "Can't reach SDRoxide at " + address + ". Check that it is running, that its TCI server "
                + "listens on 0.0.0.0 (Settings > Servers), and that this phone is on the same network.";
    }

    private void lost(TciLink l, String why) {
        if (l != link) return;
        boolean talking = mic != null;
        trouble = why;
        pressed = false;
        unkey();
        link = null;
        if (player != null) player.clear();
        if (talking) notice("Connection lost while transmitting");
        main.postDelayed(retry, RETRY_MS);
        afterChange();
    }

    private void afterChange() {
        TciLink l = link();
        if (l != null) {
            trouble = "";
            askStreams();
            if (mic != null && l.ptt) {
                main.removeCallbacks(keyTimeout);
                mic.onAir();
            } else if (mic != null && l.refusals != refusalsBefore) {
                // Refused outright, or the PC took the transmitter back mid-over.
                refused("SDRoxide isn't transmitting for this phone. Check Allow clients to transmit "
                        + "in Settings > Servers, and that the frequency is in band. SDRoxide Brown also "
                        + "needs the radio's TX and RX band lists confirmed in Settings > Radio.");
            }
        }
        if (watcher != null) watcher.onChange();
        String now = words();
        if (station != null && !now.equals(noted))
            getSystemService(NotificationManager.class).notify(1, notification());
    }

    /** Sound always; IQ only while somebody is looking, since it is most of the traffic. */
    private void askStreams() {
        TciLink l = link();
        if (l == null) return;
        if (!streaming) {
            streaming = true;
            l.audio(true);
            l.send("tx_sensors_enable:true;");
        }
        int want = 0;
        if (watcher != null && l.iqRate > 0) {
            want = Spectrum.rateFor(l.centerHz, l.vfoA);
            // Going back down for every small move would restart the stream each time.
            if (want > 0 && askedIq > want && want * 2 >= askedIq) want = askedIq;
        }
        if (want == askedIq) return;
        askedIq = want;
        l.iq(want);
    }

    private void onFocus(int change) {
        // Silent for a phone call or another player, back when the system says so.
        ducked = change < 0;
        if (change < 0) release();
        setGain();
    }

    private void setGain() {
        if (player != null) player.gain = silent || ducked ? 0 : 1;
    }

    private void notice(String words) {
        if (watcher != null) watcher.onNotice(words);
    }

    private String words() {
        TciLink l = link();
        return l == null ? "Connecting…"
                : String.format(Locale.US, "%.3f MHz %s", l.vfoA / 1e6, l.mode.toUpperCase(Locale.ROOT));
    }

    private Notification notification() {
        noted = words();
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, RemoteActivity.class).putExtra(STATION, station.id),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, RadioService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "radio")
                .setSmallIcon(R.drawable.icon_small)
                .setContentTitle(station.name).setContentText(noted)
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "Disconnect", stop).build())
                .build();
    }
}
