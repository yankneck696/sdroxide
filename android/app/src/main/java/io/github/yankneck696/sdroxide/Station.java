package io.github.yankneck696.sdroxide;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One saved computer running SDRoxide. */
final class Station {
    final int id;
    String name;
    String address;

    Station(int id, String name, String address) {
        this.id = id;
        this.name = name;
        this.address = address;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tci", Context.MODE_PRIVATE);
    }

    static List<Station> load(Context c) {
        List<Station> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("list", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Station(o.getInt("id"), o.getString("name"), o.getString("address")));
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
                a.put(new JSONObject().put("id", s.id).put("name", s.name).put("address", s.address));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        prefs(c).edit().putString("list", a.toString()).apply();
    }

    static Station find(Context c, int id) {
        for (Station s : load(c)) if (s.id == id) return s;
        return null;
    }

    static int newId(List<Station> list) {
        int id = 1;
        for (Station s : list) id = Math.max(id, s.id + 1);
        return id;
    }
}
