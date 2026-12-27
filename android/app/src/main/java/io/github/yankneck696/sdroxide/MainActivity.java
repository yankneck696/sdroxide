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
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;

/** The list of stations. */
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
            TextView hint = text("On the computer with the radio:\n\n"
                    + "1. In SDRoxide, set a password under Settings > General > Remote access.\n\n"
                    + "2. In its config.toml, set\n    server_bind = \"0.0.0.0\"\n\n"
                    + "3. Close SDRoxide and start it with\n    sdroxide --server\n\n"
                    + "Then add that computer here by its IP address.", 16, DIM);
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
                new Intent(this, StationActivity.class).putExtra(StationActivity.SLOT, s.slot)));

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

    /** Asks the station for its radios, which it lists to anyone before sign-in. */
    private static String check(String address) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(Address.parse(address).url() + "radios").openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(4000);
            int code = c.getResponseCode();
            if (code != 200) return "Answered, but not as SDRoxide (HTTP " + code + ")";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) >= 0 && out.size() < 65536; ) out.write(buf, 0, n);
            }
            JSONArray radios = new JSONArray(new String(out.toByteArray(), StandardCharsets.UTF_8));
            StringBuilder names = new StringBuilder("Online");
            for (int i = 0; i < radios.length(); i++)
                names.append(i == 0 ? " · " : ", ").append(radios.getJSONObject(i).getString("name"));
            return names.toString();
        } catch (JSONException e) {
            return "Answered, but not as SDRoxide";
        } catch (IOException | IllegalArgumentException e) {
            return "Not reachable";
        } finally {
            if (c != null) c.disconnect();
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
        CheckBox webgl = new CheckBox(this);
        webgl.setText("Use WebGL (if the screen stays black)");
        if (old != null) {
            name.setText(old.name);
            address.setText(old.address);
            webgl.setChecked(old.webgl);
        }
        form.addView(name);
        form.addView(address);
        form.addView(webgl);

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
                stations.add(new Station(Station.newSlot(this, stations), n, a.toString(),
                        webgl.isChecked()));
            } else {
                old.name = n;
                old.address = a.toString();
                old.webgl = webgl.isChecked();
            }
            Station.save(this, stations);
            dialog.dismiss();
            refresh();
        });
    }

    private void confirmRemove(Station s) {
        new AlertDialog.Builder(this)
                .setTitle("Remove " + s.name + "?")
                .setMessage("Layout settings and any logbook kept on this phone for this station "
                        + "can't be opened again afterwards. Nothing on the station changes.")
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
