package io.github.yankneck696.sdroxide;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One saved station. */
final class Station {
    /**
     * Last number of the station's own loopback address, 127.0.0.slot. Each has its own because
     * cookies ignore the port: on a shared address one station's sign-in would go to the next.
     */
    final int slot;
    String name;
    String address;
    /** Asks the page for WebGL rather than WebGPU. */
    boolean webgl;

    Station(int slot, String name, String address, boolean webgl) {
        this.slot = slot;
        this.name = name;
        this.address = address;
        this.webgl = webgl;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("stations", Context.MODE_PRIVATE);
    }

    static List<Station> load(Context c) {
        List<Station> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("list", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Station(o.getInt("slot"), o.getString("name"), o.getString("address"),
                        o.optBoolean("webgl")));
            }
        } catch (JSONException e) {
            android.util.Log.w("sdroxide", "saved stations unreadable", e);
        }
        return out;
    }

    static void save(Context c, List<Station> list) {
        JSONArray a = new JSONArray();
        try {
            for (Station s : list)
                a.put(new JSONObject().put("slot", s.slot).put("name", s.name)
                        .put("address", s.address).put("webgl", s.webgl));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        prefs(c).edit().putString("list", a.toString()).apply();
    }

    static Station find(Context c, int slot) {
        for (Station s : load(c)) if (s.slot == slot) return s;
        return null;
    }

    /** An address no saved station holds, and not one just given up while others are free. */
    static int newSlot(Context c, List<Station> list) {
        int slot = prefs(c).getInt("lastSlot", 1);
        for (int tries = 0; tries < 253; tries++) {
            slot = slot >= 254 ? 2 : slot + 1;
            boolean taken = false;
            for (Station s : list) taken |= s.slot == slot;
            if (!taken) break;
        }
        prefs(c).edit().putInt("lastSlot", slot).apply();
        return slot;
    }
}
