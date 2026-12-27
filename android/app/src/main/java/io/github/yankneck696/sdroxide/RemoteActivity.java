package io.github.yankneck696.sdroxide;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The remote control for one computer. */
public final class RemoteActivity extends Activity implements RadioService.Watcher {
    private static final int ASK_MIC = 1;
    private static final int ASK_NOTIFY = 2;
    private static final int CYAN = Color.rgb(0x26, 0xc6, 0xda);
    private static final int GREY = Color.rgb(0x2a, 0x2a, 0x2a);
    private static final int RED = Color.rgb(0xd3, 0x2f, 0x2f);
    private static final int DIM = Color.rgb(0x9e, 0x9e, 0x9e);
    private static final int[] STEPS = {10, 100, 500, 1000, 2500, 5000, 9000, 10000, 12500, 25000};
    /** Where each band was left, and the operator's own frequencies. */
    private static final String BAND_PLACES = "bands";
    private static final String MINE = "mine";

    private final Handler main = new Handler(Looper.getMainLooper());
    private RadioService service;
    private boolean bound;
    private int channel;
    private String chosenBand = "";
    private int step = 1000;
    /** Where the dial was last sent, and when: the server's echo of an earlier turn is older. */
    private double sentHz;
    private long sentAt;

    private LinearLayout root;
    private TextView status;
    private FrequencyView dial;
    private TextView otherDial;
    private WaterfallView falls;
    private ProgressBar meter;
    private TextView meterText;
    private Button vfoButton;
    private Button splitButton;
    private Button modeButton;
    private Button bandButton;
    private Button stepButton;
    private Button phoneSound;
    private Button pcSound;
    private Button ptt;
    private Button driveButton;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
            service = ((RadioService.Door) b).service();
            service.watch(RemoteActivity.this);
            onChange();
        }

        @Override
        public void onServiceDisconnected(ComponentName n) {
            service = null;
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        step = getPreferences(MODE_PRIVATE).getInt("step", 1000);
        build();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, ASK_NOTIFY);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
    }

    @Override
    protected void onStart() {
        super.onStart();
        Intent i = new Intent(this, RadioService.class)
                .putExtra(RadioService.STATION, getIntent().getIntExtra(RadioService.STATION, -1));
        startForegroundService(i);
        bound = bindService(i, connection, 0);
    }

    /** Whatever takes the screen takes the key: nobody is left holding it. */
    @Override
    protected void onPause() {
        letGo();
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (service != null) service.watch(null);
        if (bound) unbindService(connection);
        bound = false;
        service = null;
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        letGo();
        build();
        onChange();
    }

    // --- Layout -------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private void build() {
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        root = box(!wide);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int m = dp(8);
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets b = in.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(m + b.left, m + b.top, m + b.right, m + b.bottom);
            } else {
                v.setPadding(m + in.getSystemWindowInsetLeft(), m + in.getSystemWindowInsetTop(),
                        m + in.getSystemWindowInsetRight(), m + in.getSystemWindowInsetBottom());
            }
            return in;
        });
        LinearLayout controls = box(true);
        falls = new WaterfallView(this, hz -> tuneTo(Math.round(hz / tapStep()) * (double) tapStep()));

        status = label(14, DIM);
        dial = new FrequencyView(this, new FrequencyView.OnTune() {
            @Override
            public void turn(long by) {
                tuneTo(shown() + by);
            }

            @Override
            public void type() {
                askFrequency();
            }
        });
        otherDial = label(14, DIM);
        otherDial.setGravity(Gravity.CENTER);
        meter = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        meter.setMax(100);
        meterText = label(13, DIM);
        LinearLayout meterRow = box(false);
        meterRow.setGravity(Gravity.CENTER_VERTICAL);
        meterRow.addView(meter, new LinearLayout.LayoutParams(0, -2, 1));
        meterRow.addView(meterText, new LinearLayout.LayoutParams(dp(128), -2));
        meterText.setGravity(Gravity.END);

        controls.addView(status);
        controls.addView(dial);
        controls.addView(otherDial);
        controls.addView(meterRow);
        if (!wide) controls.addView(falls, new LinearLayout.LayoutParams(-1, 0, 1));

        modeButton = button("Mode", v -> chooseMode());
        bandButton = button("Band", v -> chooseBand());
        bandButton.setContentDescription("Choose a band");
        vfoButton = button("VFO A", v -> {
            channel = 1 - channel;
            sentAt = 0;
            onChange();
        });
        splitButton = button("Split", v -> with(l -> l.send("split_enable:0," + !l.split + ";")));
        controls.addView(row(modeButton, bandButton, vfoButton, splitButton));

        Button down = button("−", null);
        Button up = button("+", null);
        repeat(down, -1);
        repeat(up, 1);
        stepButton = button("", v -> chooseStep());
        controls.addView(row(down, stepButton, up));

        phoneSound = button("", v -> {
            if (service != null) service.setSilent(!service.silent());
            onChange();
        });
        pcSound = button("", v -> with(l -> l.send("mute:0," + !l.muted + ";")));
        driveButton = button("Drive", v -> chooseDrive());
        controls.addView(row(phoneSound, pcSound, driveButton));


        ptt = button("PTT", null);
        ptt.setTextSize(20);
        ptt.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: hold(); return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: letGo(); return true;
                default: return true;
            }
        });
        LinearLayout.LayoutParams big = new LinearLayout.LayoutParams(-1, dp(wide ? 60 : 84));
        big.setMargins(dp(2), dp(2), dp(2), dp(2));
        controls.addView(ptt, big);

        if (wide) {
            root.addView(falls, new LinearLayout.LayoutParams(0, -1, 1));
            ScrollView s = new ScrollView(this);
            s.addView(controls);
            root.addView(s, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            root.addView(controls, new LinearLayout.LayoutParams(-1, -1));
        }
        setContentView(root);
    }

    private LinearLayout box(boolean vertical) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        return l;
    }

    private TextView label(int sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setPadding(dp(4), dp(2), dp(4), dp(2));
        return t;
    }

    private Button button(String text, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setMaxLines(1);
        b.setPadding(dp(2), 0, dp(2), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setCornerRadius(dp(8));
        shape.setColor(Color.WHITE);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(0x40ffffff), shape, null));
        b.setBackgroundTintList(null);
        paint(b, GREY);
        if (click != null) b.setOnClickListener(click);
        return b;
    }

    private static void paint(Button b, int color) {
        android.graphics.drawable.RippleDrawable r =
                (android.graphics.drawable.RippleDrawable) b.getBackground();
        ((android.graphics.drawable.GradientDrawable) r.getDrawable(0)).setColor(color);
        b.setTextColor(color == CYAN ? Color.BLACK : Color.WHITE);
    }

    private LinearLayout row(Button... buttons) {
        LinearLayout r = box(false);
        for (Button b : buttons) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            r.addView(b, lp);
        }
        return r;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** One step on a press, then more while it is held. */
    @SuppressLint("ClickableViewAccessibility")
    private void repeat(Button b, int sign) {
        b.setContentDescription(sign < 0 ? "Tune down" : "Tune up");
        Runnable[] again = new Runnable[1];
        again[0] = () -> {
            tuneTo(shown() + sign * step);
            main.postDelayed(again[0], 120);
        };
        b.setOnClickListener(v -> tuneTo(shown() + sign * step));
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                v.setPressed(true);
                tuneTo(shown() + sign * step);
                main.postDelayed(again[0], 450);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                v.setPressed(false);
                main.removeCallbacks(again[0]);
            }
            return true;
        });
    }

    // --- Doing things ---------------------------------------------------------

    private interface Use {
        void on(TciLink l);
    }

    private TciLink link() {
        return service == null ? null : service.link();
    }

    private void with(Use u) {
        TciLink l = link();
        if (l != null) u.on(l);
    }

    private double shown() {
        TciLink l = link();
        if (System.currentTimeMillis() - sentAt < 700) return sentHz;
        return l == null ? 0 : channel == 0 ? l.vfoA : l.vfoB;
    }

    /** Fine enough to land on a signal, coarse enough to land on a round number. */
    private int tapStep() {
        return step <= 100 ? step : step <= 1000 ? 100 : step;
    }

    private void tuneTo(double hz) {
        TciLink l = link();
        if (l == null || service.talking()) return;
        if (l.highHz > 0) hz = Math.max(l.lowHz, Math.min(l.highHz, hz));
        sentHz = Math.max(0, hz);
        sentAt = System.currentTimeMillis();
        l.setVfo(channel, sentHz);
        dial.show(sentHz, true);
        // Once the echoes have had time to arrive, show what the radio actually did.
        main.removeCallbacks(settle);
        main.postDelayed(settle, 750);
    }

    private final Runnable settle = this::onChange;

    private void askFrequency() {
        EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        in.setHint("MHz, such as 14.225");
        LinearLayout pad = box(true);
        pad.setPadding(dp(24), dp(8), dp(24), 0);
        pad.addView(in);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Frequency").setView(pad)
                .setPositiveButton("Tune", (x, w) -> {
                    try {
                        double mhz = Double.parseDouble(in.getText().toString().replace(',', '.'));
                        tuneTo(Math.round(mhz * 1e6));
                    } catch (NumberFormatException e) {
                        onNotice("That isn't a frequency");
                    }
                }).setNegativeButton("Cancel", null).create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        in.requestFocus();
    }

    private void chooseMode() {
        with(l -> {
            PopupMenu m = new PopupMenu(this, modeButton);
            for (String s : l.modes) m.getMenu().add(s.toUpperCase(Locale.ROOT));
            m.setOnMenuItemClickListener(i -> {
                with(k -> k.setMode(i.getTitle().toString().toLowerCase(Locale.ROOT)));
                return true;
            });
            m.show();
        });
    }

    private SharedPreferences places() {
        return getSharedPreferences(BAND_PLACES, MODE_PRIVATE);
    }

    private boolean reaches(TciLink l, double hz) {
        return l.highHz <= 0 || hz >= l.lowHz && hz <= l.highHz;
    }

    private void chooseBand() {
        TciLink l = link();
        if (l == null) return;
        LinearLayout list = box(true);
        list.setPadding(dp(12), dp(4), dp(12), dp(8));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Band").setView(scroll)
                .setNegativeButton("Cancel", null).create();
        Bands.Band now = Bands.at(shown(), chosenBand);

        List<Button> group = new ArrayList<>();
        JSONArray mine = mine();
        for (int i = 0; i < mine.length(); i++) {
            JSONObject m = mine.optJSONObject(i);
            if (m == null) continue;
            int at = i;
            Button b = button(m.optString("name"), v -> {
                d.dismiss();
                leaveBand();
                go(m.optDouble("hz"), m.optString("mode"));
            });
            b.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this).setMessage("Remove " + m.optString("name") + "?")
                        .setPositiveButton("Remove", (x, w) -> {
                            JSONArray left = mine();
                            left.remove(at);
                            places().edit().putString(MINE, left.toString()).apply();
                            d.dismiss();
                        }).setNegativeButton("Cancel", null).show();
                return true;
            });
            group.add(b);
        }
        group.add(button("+ Save this", v -> {
            d.dismiss();
            saveMine();
        }));
        addGroup(list, "My frequencies", group);

        String heading = null;
        for (Bands.Band band : Bands.ALL) {
            if (!band.group.equals(heading)) {
                addGroup(list, heading, group);
                heading = band.group;
            }
            if (!reaches(l, band.start)) continue;
            Button b = button(band.label, v -> {
                d.dismiss();
                chooseBand(band);
            });
            if (band == now) paint(b, CYAN);
            group.add(b);
        }
        addGroup(list, heading, group);
        d.show();
    }

    /** Four to a row under a heading; empties the list it was given. */
    private void addGroup(LinearLayout list, String heading, List<Button> group) {
        if (heading != null && !group.isEmpty()) {
            TextView t = label(14, CYAN);
            t.setText(heading);
            t.setPadding(dp(4), dp(12), 0, dp(2));
            list.addView(t);
            for (int i = 0; i < group.size(); i += 4) {
                LinearLayout r = row(group.subList(i, Math.min(i + 4, group.size()))
                        .toArray(new Button[0]));
                for (int pad = group.size() - i; pad < 4; pad++) {
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1);
                    lp.setMargins(dp(2), 0, dp(2), 0);
                    r.addView(new View(this), lp);
                }
                list.addView(r);
            }
        }
        group.clear();
    }

    /** Goes back to where this band was left, as SDRoxide's own band buttons do. */
    private void chooseBand(Bands.Band band) {
        leaveBand();
        chosenBand = band.key;
        double hz = band.start;
        String mode = band.mode;
        String[] was = band.isChannel() ? new String[0]
                : places().getString(band.key, "").split(" ");
        if (was.length == 2) {
            hz = Double.parseDouble(was[0]);
            mode = was[1];
        }
        go(hz, mode);
    }

    private void leaveBand() {
        TciLink l = link();
        if (l == null) return;
        Bands.Band band = Bands.at(shown(), chosenBand);
        if (band != null && !band.isChannel() && !l.mode.isEmpty())
            places().edit().putString(band.key, Math.round(shown()) + " " + l.mode).apply();
    }

    private void go(double hz, String mode) {
        TciLink l = link();
        if (l == null || service.talking() || Double.isNaN(hz)) return;
        tuneTo(hz);
        if (Arrays.asList(l.modes).contains(mode)) l.setMode(mode);
    }

    private JSONArray mine() {
        try {
            return new JSONArray(places().getString(MINE, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private void saveMine() {
        TciLink l = link();
        if (l == null) return;
        double hz = shown();
        String mode = l.mode;
        EditText in = new EditText(this);
        in.setSingleLine();
        in.setHint("Name");
        in.setText(String.format(Locale.US, "%.3f", hz / 1e6));
        in.selectAll();
        LinearLayout pad = box(true);
        pad.setPadding(dp(24), dp(8), dp(24), 0);
        pad.addView(in);
        new AlertDialog.Builder(this)
                .setTitle(String.format(Locale.US, "Save %.5f MHz %s", hz / 1e6,
                        mode.toUpperCase(Locale.ROOT)))
                .setMessage("It appears at the top of the Band list. Press and hold it there to remove it.")
                .setView(pad)
                .setPositiveButton("Save", (d, w) -> {
                    String name = in.getText().toString().trim();
                    try {
                        places().edit().putString(MINE, mine().put(new JSONObject()
                                .put("name", name.isEmpty() ? in.getHint().toString() : name)
                                .put("hz", hz).put("mode", mode)).toString()).apply();
                    } catch (JSONException e) {
                        onNotice("Couldn't save that");
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private static String stepName(int hz) {
        return hz < 1000 ? hz + " Hz"
                : (hz % 1000 == 0 ? Integer.toString(hz / 1000) : Double.toString(hz / 1000.0)) + " kHz";
    }

    private void chooseStep() {
        PopupMenu m = new PopupMenu(this, stepButton);
        for (int i = 0; i < STEPS.length; i++) m.getMenu().add(0, i, i, stepName(STEPS[i]));
        m.setOnMenuItemClickListener(i -> {
            step = STEPS[i.getItemId()];
            getPreferences(MODE_PRIVATE).edit().putInt("step", step).apply();
            onChange();
            return true;
        });
        m.show();
    }

    /** Set in a dialog, so that no stray touch beside PTT can raise the power. */
    private void chooseDrive() {
        TciLink l = link();
        if (l == null) return;
        TextView words = label(18, Color.WHITE);
        words.setGravity(Gravity.CENTER);
        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setProgress(l.drive);
        words.setText(getString(R.string.drive, l.drive));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int p, boolean mine) {
                words.setText(getString(R.string.drive, p));
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) {}

            @Override
            public void onStopTrackingTouch(SeekBar b) {}
        });
        LinearLayout pad = box(true);
        pad.setPadding(dp(24), dp(16), dp(24), dp(8));
        pad.addView(words);
        pad.addView(bar);
        new AlertDialog.Builder(this).setTitle("Transmit drive").setView(pad)
                .setPositiveButton("Set", (d, w) ->
                        with(k -> k.send("drive:0," + bar.getProgress() + ";")))
                .setNegativeButton("Cancel", null).show();
    }

    private void hold() {
        TciLink l = link();
        if (l == null) return;
        // Also the way to stop a tune carrier or an over that the PC started.
        if (l.tune) {
            l.send("tune:0,false;");
            return;
        }
        if (!l.canTransmit) {
            onNotice("This radio can only receive");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, ASK_MIC);
            return;
        }
        ptt.setPressed(true);
        service.press();
        onChange();
    }

    private void letGo() {
        if (ptt != null) ptt.setPressed(false);
        if (service != null) service.release();
        onChange();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        if (request != ASK_MIC || results.length == 0) return;
        onNotice(results[0] == PackageManager.PERMISSION_GRANTED
                ? "Ready. Hold PTT to talk."
                : "Without the microphone you can listen, but not talk");
    }

    // --- What the radio says ----------------------------------------------------

    @Override
    public void onChange() {
        if (service == null || root == null) return;
        TciLink l = link();
        boolean live = l != null;
        for (View v : new View[] {modeButton, bandButton, vfoButton, splitButton, pcSound, driveButton, ptt})
            v.setEnabled(live);
        stepButton.setText(stepName(step));
        phoneSound.setText(service.silent() ? "Phone: muted" : "Phone: on");
        paint(phoneSound, service.silent() ? CYAN : GREY);
        if (!live) {
            String t = service.trouble();
            status.setText(t.isEmpty() ? service.name() + " · connecting…" : t);
            dial.show(0, false);
            otherDial.setText("");
            falls.say("Not connected");
            ptt.setText("PTT");
            paint(ptt, GREY);
            meter.setProgress(0);
            meterText.setText("");
            return;
        }
        status.setText(String.format(Locale.US, "%s · %s", service.name(), l.device));
        dial.show(shown(), true);
        otherDial.setText(String.format(Locale.US, "VFO %s  %.5f%s", channel == 0 ? "B" : "A",
                (channel == 0 ? l.vfoB : l.vfoA) / 1e6, l.split ? "   split" : ""));
        modeButton.setText(l.mode.toUpperCase(Locale.ROOT));
        vfoButton.setText(channel == 0 ? "VFO A" : "VFO B");
        Bands.Band band = Bands.at(shown(), chosenBand);
        bandButton.setText(band == null ? "Band" : band.fullName());
        bandButton.setContentDescription("Choose a band"
                + (band == null ? "" : ", now " + band.fullName()));
        paint(splitButton, l.split ? CYAN : GREY);
        pcSound.setText(l.muted ? "PC: muted" : "PC: on");
        paint(pcSound, l.muted ? CYAN : GREY);
        driveButton.setText(getString(R.string.drive, l.drive));

        boolean hidden = Spectrum.rateFor(l.centerHz, l.vfoA) == 0;
        falls.place(l.centerHz, l.vfoA, l.mode);
        falls.say(l.iqRate == 0 ? "This radio sends no waterfall over TCI"
                : hidden ? "The dial is too far from the radio's center to show" : "");

        if (service.talking()) {
            ptt.setText("ON AIR");
            paint(ptt, RED);
        } else if (l.tune) {
            ptt.setText("TUNE is on at the PC. Tap to stop");
            paint(ptt, RED);
        } else if (l.ptt) {
            ptt.setText("The PC is transmitting");
            paint(ptt, RED);
        } else {
            ptt.setText(l.canTransmit ? "Hold to talk" : "Receive only");
            paint(ptt, GREY);
        }
        if (l.ptt || l.tune) {
            meter.setProgress(service.talking() ? Math.round(service.micPeak() * 100) : 0);
            meterText.setText(String.format(Locale.US, "%.1f W  SWR %.1f", l.watts, l.swr));
        }
    }

    @Override
    public void onLine(double[] line, int rate) {
        TciLink l = link();
        if (l == null) return;
        falls.add(line, rate);
        if (l.ptt || l.tune) return;
        double level = Spectrum.level(line, rate, l.centerHz, l.vfoA, l.mode);
        if (Double.isNaN(level)) {
            meter.setProgress(0);
            meterText.setText("");
        } else {
            meter.setProgress((int) Math.max(0, Math.min(100, (level + 120) / 1.2)));
            meterText.setText(String.format(Locale.US, "%.0f dBFS", level));
        }
    }

    @Override
    public void onNotice(String words) {
        Toast.makeText(this, words, Toast.LENGTH_LONG).show();
    }

    @Override
    public void onEnd() {
        finish();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        new AlertDialog.Builder(this)
                .setMessage("Keep listening to " + (service == null ? "SDRoxide" : service.name()) + "?")
                .setPositiveButton("Keep listening", (d, w) -> finish())
                .setNegativeButton("Disconnect", (d, w) -> {
                    if (service != null) service.shut();
                    else finish();
                })
                .setNeutralButton("Cancel", null)
                .show();
    }
}
