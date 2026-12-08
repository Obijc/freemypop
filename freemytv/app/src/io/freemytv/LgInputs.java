package io.freemytv;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The LG TV's own inputs (HDMI 1, HDMI 2…), read over its network API (LgTv) and kept in the "lgtv" preferences, so
 * the drawer can show them at once; refreshed in the background each time the home screen asks. OK on one switches
 * the TV to it; the remote's Home button brings the box back (it becomes the active source over HDMI-CEC).
 */
final class LgInputs {
    private LgInputs() {}

    private static volatile boolean refreshing;

    static final class Input {
        final String id, label;
        final boolean connected;
        Input(String id, String label, boolean connected) { this.id = id; this.label = label; this.connected = connected; }
    }

    static List<Input> cached(Context c) {
        List<Input> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(c.getSharedPreferences("lgtv", Context.MODE_PRIVATE).getString("inputs", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject d = a.getJSONObject(i);
                String id = d.optString("id");
                if (!id.startsWith("HDMI")) continue;
                String label = d.optString("label", id).trim();
                out.add(new Input(id, label.isEmpty() ? id.replace('_', ' ') : label, d.optBoolean("connected")));
            }
        } catch (Exception e) {
            AppLog.w("lg inputs unreadable: " + e.getMessage());
        }
        return out;
    }

    static void refresh(Context c) {
        if (!LgTv.configured() || refreshing) return;
        refreshing = true;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                JSONObject r = LgTv.request(app, "ssap://tv/getExternalInputList", null);
                JSONArray devices = r == null ? null : r.optJSONArray("devices");
                if (devices != null) {
                    app.getSharedPreferences("lgtv", Context.MODE_PRIVATE).edit().putString("inputs", devices.toString()).apply();
                }
            } finally {
                refreshing = false;
            }
        }, "lg-inputs").start();
    }

    static void open(Context c, String id) {
        LgTv.send(c, "ssap://tv/switchInput", "{\"inputId\":\"" + id + "\"}");
    }
}
