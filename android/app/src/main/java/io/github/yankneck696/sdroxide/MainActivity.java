package io.github.yankneck696.sdroxide;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** The list of computers. */
public final class MainActivity extends Activity {
    private static final int DIM = Color.rgb(0x9e, 0x9e, 0x9e);
    private static final int CYAN = Color.rgb(0x26, 0xc6, 0xda);

    private List<Station> stations;
    private LinearLayout rows;
    private ExecutorService checks;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout col = column();
        TextView title = text("SDRoxide", 26, CYAN);
        title.setPadding(dp(4), dp(8), 0, dp(12));
        col.addView(title);
        rows = column();
        col.addView(rows);
        Button add = new Button(this);
        add.setText("Add station");
        add.setOnClickListener(v -> edit(null));
        col.addView(add);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        scroll.setClipToPadding(false);
        scroll.setOnApplyWindowInsetsListener((v, in) -> {
            int m = dp(16);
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
        setContentView(scroll);
    }

    @Override
    protected void onStart() {
        super.onStart();
        checks = Executors.newFixedThreadPool(4);
        refresh();
    }

    @Override
    protected void onStop() {
        super.onStop();
        checks.shutdownNow();
    }

    private void refresh() {
        stations = Station.load(this);
        rows.removeAllViews();
        if (stations.isEmpty()) {
            TextView hint = text("On the computer with the radio, in SDRoxide:\n\n"
                    + "1. Open Settings > Servers.\n\n"
                    + "2. Under TCI server, turn on Enable and set Listen on to 0.0.0.0.\n\n"
                    + "3. Press APPLY.\n\n"
                    + "If Windows asks about the firewall, allow private networks. Then add that "
                    + "computer here by its IP address.\n\n"
                    + "TCI has no password: anyone on that network can tune and key the radio.", 16, DIM);
            hint.setPadding(dp(4), dp(8), dp(4), dp(20));
            rows.addView(hint);
        }
        for (Station s : stations) rows.addView(row(s));
    }

    private View row(Station s) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable card = new android.graphics.drawable.GradientDrawable();
        card.setColor(Color.rgb(0x1a, 0x1a, 0x1a));
        card.setCornerRadius(dp(10));
        row.setBackground(card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        row.setLayoutParams(lp);

        LinearLayout words = column();
        words.setPadding(dp(16), dp(14), dp(8), dp(14));
        words.addView(text(s.name, 19, Color.WHITE));
        words.addView(text(s.address, 14, DIM));
        TextView status = text("Checking…", 14, DIM);
        words.addView(status);
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));

        Button edit = new Button(this, null, android.R.attr.borderlessButtonStyle);
        edit.setText("Edit");
        edit.setOnClickListener(v -> edit(s));
        row.addView(edit);
        row.setOnClickListener(v -> startActivity(
                new Intent(this, RemoteActivity.class).putExtra(RadioService.STATION, s.id)));

        checks.execute(() -> {
            String found = check(s.address);
            boolean ok = found.startsWith("Online");
            runOnUiThread(() -> {
                status.setText(found);
                status.setTextColor(ok ? CYAN : DIM);
            });
        });
        return row;
    }

    /** Connects as the remote does, just long enough to hear what the radio is doing. */
    private static String check(String address) {
        CountDownLatch heard = new CountDownLatch(1);
        TciLink[] link = new TciLink[1];
        link[0] = new TciLink(new TciLink.Listener() {
            @Override
            public void onState() {
                if (link[0].ready) heard.countDown();
            }

            @Override
            public void onAudio(float[] mono) {}

            @Override
            public void onIq(int rate, float[] iq) {}
        });
        String[] trouble = {"Not reachable"};
        Thread t = new Thread(() -> {
            try {
                Address a = Address.parse(address);
                link[0].run(a.dialHost(), a.port);
            } catch (IOException | IllegalArgumentException e) {
                if (e.getMessage() != null && e.getMessage().contains("TCI")) trouble[0] = e.getMessage();
                heard.countDown();
            }
        }, "check");
        t.setDaemon(true);
        t.start();
        try {
            heard.await(5, TimeUnit.SECONDS);
            if (!link[0].ready) return trouble[0];
            return String.format(Locale.US, "Online · %.3f MHz %s", link[0].vfoA / 1e6,
                    link[0].mode.toUpperCase(Locale.ROOT));
        } catch (InterruptedException e) {
            return "";
        } finally {
            link[0].close();
        }
    }

    private void edit(Station old) {
        LinearLayout form = column();
        form.setPadding(dp(24), dp(12), dp(24), 0);
        EditText name = new EditText(this);
        name.setHint("Name");
        name.setSingleLine();
        EditText address = new EditText(this);
        address.setHint("Address, such as 192.168.1.10");
        address.setSingleLine();
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (old != null) {
            name.setText(old.name);
            address.setText(old.address);
        }
        form.addView(name);
        form.addView(address);

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(old == null ? "Add station" : "Edit station")
                .setView(form)
                .setPositiveButton("Save", null)
                .setNegativeButton("Cancel", null);
        if (old != null) b.setNeutralButton("Remove", (d, w) -> confirmRemove(old));
        AlertDialog dialog = b.create();
        dialog.show();
        // Set here rather than above, so a bad address keeps the form open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Address a;
            try {
                a = Address.parse(address.getText().toString());
            } catch (IllegalArgumentException e) {
                address.setError(e.getMessage());
                return;
            }
            String n = name.getText().toString().trim();
            if (n.isEmpty()) n = a.host;
            if (old == null) {
                stations.add(new Station(Station.newId(stations), n, a.toString()));
            } else {
                old.name = n;
                old.address = a.toString();
            }
            Station.save(this, stations);
            dialog.dismiss();
            refresh();
        });
    }

    private void confirmRemove(Station s) {
        new AlertDialog.Builder(this)
                .setTitle("Remove " + s.name + "?")
                .setPositiveButton("Remove", (d, w) -> {
                    stations.remove(s);
                    Station.save(this, stations);
                    refresh();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
