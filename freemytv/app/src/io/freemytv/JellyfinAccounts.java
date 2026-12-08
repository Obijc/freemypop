package io.freemytv;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The Jellyfin accounts the banner follows, added with Quick Connect: Free My TV shows a code, a Jellyfin app already
 * signed in (phone, computer) approves it, and the server gives Free My TV a token for that account only. No admin key.
 * Each token can be revoked on the server (Dashboard → Devices). Kept in the "jellyfin" preferences of the :home
 * process (the home screen and the accounts screen both run there).
 */
final class JellyfinAccounts {
    private JellyfinAccounts() {}

    static final class Account {
        final String id, name, token;
        Account(String id, String name, String token) { this.id = id; this.name = name; this.token = token; }
    }

    private static Context app;

    /** From App.onCreate: lets the banner read the accounts without a context at hand. */
    static void init(Context c) {
        app = c.getApplicationContext();
    }

    static List<Account> list() {
        return app == null ? new ArrayList<>() : list(app);
    }

    static String stamp() {
        return app == null ? "" : stamp(app);
    }

    static String server() {
        return Config.JELLYFIN_URL.trim().replaceAll("/+$", "");
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("jellyfin", Context.MODE_PRIVATE);
    }

    static List<Account> list(Context c) {
        List<Account> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("accounts", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Account(o.getString("id"), o.optString("name"), o.getString("token")));
            }
        } catch (Exception e) {
            AppLog.w("jellyfin accounts unreadable: " + e.getMessage());
        }
        return out;
    }

    /** Changes whenever an account is added or removed (the banner fetches again). */
    static String stamp(Context c) {
        return sp(c).getString("accounts", "[]");
    }

    private static void save(Context c, List<Account> accounts) {
        JSONArray a = new JSONArray();
        try {
            for (Account x : accounts) a.put(new JSONObject().put("id", x.id).put("name", x.name).put("token", x.token));
        } catch (Exception ignored) {
            // only strings
        }
        sp(c).edit().putString("accounts", a.toString()).commit();
    }

    static void add(Context c, Account account) {
        List<Account> all = list(c);
        for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).id.equals(account.id)) all.remove(i);
        all.add(account);
        save(c, all);
    }

    /** Forgets the account here and signs this device out of it on the server (its token stops working). */
    static void remove(Context c, Account account) {
        List<Account> all = list(c);
        for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).id.equals(account.id)) all.remove(i);
        save(c, all);
        new Thread(() -> {
            try {
                request(c, "POST", "/Sessions/Logout", account.token, "");
            } catch (Exception e) {
                AppLog.w("jellyfin logout: " + e.getMessage());
            }
        }).start();
    }

    // MARK: - Quick Connect

    /** {secret, code}: show the code; the server is asked with the secret whether it was approved. */
    static String[] quickConnectStart(Context c) throws Exception {
        JSONObject o = new JSONObject(request(c, "POST", "/QuickConnect/Initiate", null, ""));
        return new String[] {o.getString("Secret"), o.getString("Code")};
    }

    static boolean quickConnectApproved(Context c, String secret) throws Exception {
        return new JSONObject(request(c, "GET", "/QuickConnect/Connect?Secret=" + secret, null, null))
                .optBoolean("Authenticated");
    }

    static Account quickConnectFinish(Context c, String secret) throws Exception {
        JSONObject o = new JSONObject(request(c, "POST", "/Users/AuthenticateWithQuickConnect", null,
                new JSONObject().put("Secret", secret).toString()));
        JSONObject user = o.getJSONObject("User");
        return new Account(user.getString("Id"), user.optString("Name"), o.getString("AccessToken"));
    }

    // MARK: - HTTP

    /** Who is asking, as every Jellyfin client says it; the token, once signed in. */
    static String authorization(Context c, String token) {
        String device = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
        return "MediaBrowser Client=\"Free My TV\", Device=\"" + android.os.Build.MODEL.replace("\"", "")
                + "\", DeviceId=\"freemytv-" + device + "\", Version=\"1.0\""
                + (token == null ? "" : ", Token=\"" + token + "\"");
    }

    static String request(Context c, String method, String path, String token, String body) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(server() + path).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(15000);
        h.setRequestMethod(method);
        h.setRequestProperty("Accept", "application/json");
        h.setRequestProperty("Authorization", authorization(c, token));
        try {
            if (body != null) {
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = h.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = h.getResponseCode();
            if (code == 401 || code == 403) throw new IOException("Jellyfin refused (" + code + ")");
            if (code == 404 && path.startsWith("/QuickConnect")) throw new IOException("Quick Connect is off on the server");
            if (code / 100 != 2) throw new IOException("Jellyfin returned HTTP " + code);
            if (code == 204) return "";
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally {
            h.disconnect();
        }
    }
}
