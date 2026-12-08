package io.freemytv;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * An LG webOS TV on the network (lg_tv in config.properties), driven over its SSAP websocket (wss, port 3001), the way
 * LG's own remote app and Home Assistant do it. The first time, the TV asks on screen whether to allow Free My TV; the
 * key it gives back is kept ("lgtv" preferences), so it never asks again. Registration payload: aiowebostv
 * (Home Assistant, Apache 2.0), app/assets/lgtv-register.json.
 *
 * One connection is kept open while keys come in (closed after a minute of quiet), on a single thread, so a burst of
 * volume steps goes out in order and fast.
 */
final class LgTv {
    private LgTv() {}

    private static final ExecutorService ONE = Executors.newSingleThreadExecutor();
    private static SSLSocket socket;
    private static InputStream in;
    private static OutputStream out;
    private static int nextId;
    private static long lastUse;

    static boolean configured() {
        return !Config.LG_TV.trim().isEmpty();
    }

    /** Sends an SSAP request ("ssap://audio/volumeUp"…), with an optional JSON payload. Never blocks the caller. */
    static void send(Context c, String uri, String payload) {
        if (!configured()) return;
        final Context app = c.getApplicationContext();
        ONE.execute(() -> {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    if (socket == null || System.currentTimeMillis() - lastUse > 60_000) {
                        close();
                        open(app);
                    }
                    String id = "r" + (nextId++);
                    writeText("{\"type\":\"request\",\"id\":\"" + id + "\",\"uri\":\"" + uri + "\""
                            + (payload == null ? "" : ",\"payload\":" + payload) + "}");
                    lastUse = System.currentTimeMillis();
                    return;
                } catch (Exception e) {
                    AppLog.w("lg tv: " + e.getMessage());
                    close();
                }
            }
        });
    }

    /**
     * Sends an SSAP request and waits for its answer (at most a few seconds); the answer's payload, or null. Runs on
     * the same single thread as send(), so it never interleaves with other requests. Call it off the main thread.
     */
    static JSONObject request(Context c, String uri, String payload) {
        if (!configured()) return null;
        final Context app = c.getApplicationContext();
        try {
            return ONE.submit(() -> {
                for (int attempt = 0; attempt < 2; attempt++) {
                    try {
                        if (socket == null || System.currentTimeMillis() - lastUse > 60_000) {
                            close();
                            open(app);
                        }
                        String id = "q" + (nextId++);
                        writeText("{\"type\":\"request\",\"id\":\"" + id + "\",\"uri\":\"" + uri + "\""
                                + (payload == null ? "" : ",\"payload\":" + payload) + "}");
                        lastUse = System.currentTimeMillis();
                        long until = System.currentTimeMillis() + 5000;
                        while (System.currentTimeMillis() < until) {
                            JSONObject r = new JSONObject(readText());
                            if (id.equals(r.optString("id"))) return r.optJSONObject("payload");
                        }
                        return null;
                    } catch (Exception e) {
                        AppLog.w("lg tv: " + e.getMessage());
                        close();
                    }
                }
                return null;
            }).get(15, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            return null;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("lgtv", Context.MODE_PRIVATE);
    }

    private static void open(Context c) throws Exception {
        SSLContext ssl = SSLContext.getInstance("TLS");
        // The TV's certificate is self-signed: accepted for this one address only (lg_tv), on the local network.
        ssl.init(null, new TrustManager[] {new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) {}
            @Override public void checkServerTrusted(X509Certificate[] chain, String type) {}
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, new SecureRandom());
        String host = Config.LG_TV.trim();
        SSLSocket s = (SSLSocket) ssl.getSocketFactory().createSocket();
        s.connect(new InetSocketAddress(host, 3001), 4000);
        s.setSoTimeout(8000);
        s.startHandshake();
        socket = s;
        in = s.getInputStream();
        out = s.getOutputStream();
        byte[] nonce = new byte[16];
        new SecureRandom().nextBytes(nonce);
        out.write(("GET / HTTP/1.1\r\nHost: " + host + ":3001\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + Base64.encodeToString(nonce, Base64.NO_WRAP) + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        String status = readHttpHeaders();
        if (!status.contains(" 101")) throw new IOException("no websocket: " + status);
        register(c);
    }

    /** Registers with the saved key, or asks the TV (prompt on screen, up to a minute) and saves the key it gives. */
    private static void register(Context c) throws Exception {
        String json;
        try (InputStream a = c.getAssets().open("lgtv-register.json")) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = a.read(buf)) > 0; ) b.write(buf, 0, n);
            json = b.toString("UTF-8");
        }
        JSONObject msg = new JSONObject(json);
        String key = sp(c).getString("client-key", "");
        if (!key.isEmpty()) msg.getJSONObject("payload").put("client-key", key);
        boolean unsigned = sp(c).getBoolean("unsigned", false);
        if (unsigned) unsign(msg);
        writeText(msg.toString());
        long until = System.currentTimeMillis() + (key.isEmpty() ? 60_000 : 8_000);
        socket.setSoTimeout(60_000);
        while (System.currentTimeMillis() < until) {
            JSONObject r = new JSONObject(readText());
            if ("registered".equals(r.optString("type"))) {
                String got = r.optJSONObject("payload") == null ? "" : r.getJSONObject("payload").optString("client-key");
                if (!got.isEmpty() && !got.equals(key)) sp(c).edit().putString("client-key", got).commit();
                socket.setSoTimeout(8000);
                AppLog.w("lg tv: registered");
                return;
            }
            if ("error".equals(r.optString("type"))) {
                // webOS 25/26 blacklist the old LG Remote App signature: register again, unsigned, on the same socket
                // (as Home Assistant's aiowebostv does). CONTROL_AUDIO, all the volume needs, is in the unsigned list.
                if (!unsigned) {
                    unsigned = true;
                    sp(c).edit().putBoolean("unsigned", true).commit();
                    unsign(msg);
                    writeText(msg.toString());
                    continue;
                }
                throw new IOException("TV refused: " + r.optString("error"));
            }
            // "response" with pairingType PROMPT: the TV is asking on screen, keep waiting
        }
        throw new IOException("the TV didn't answer the pairing request");
    }

    /** The manifest without its signature: the signed block's permissions merged into the plain list. */
    private static void unsign(JSONObject msg) throws org.json.JSONException {
        JSONObject manifest = msg.getJSONObject("payload").getJSONObject("manifest");
        org.json.JSONArray perms = manifest.getJSONArray("permissions");
        JSONObject signed = manifest.optJSONObject("signed");
        java.util.Set<String> all = new java.util.LinkedHashSet<>();
        for (int i = 0; i < perms.length(); i++) all.add(perms.getString(i));
        if (signed != null && signed.optJSONArray("permissions") != null) {
            org.json.JSONArray sp = signed.getJSONArray("permissions");
            for (int i = 0; i < sp.length(); i++) all.add(sp.getString(i));
        }
        manifest.put("permissions", new org.json.JSONArray(all));
        manifest.remove("signed");
        manifest.remove("signatures");
    }

    private static String readHttpHeaders() throws IOException {
        StringBuilder sb = new StringBuilder();
        int prev3 = 0, prev2 = 0, prev1 = 0;
        for (int b; (b = in.read()) >= 0; ) {
            sb.append((char) b);
            if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') break;
            prev3 = prev2; prev2 = prev1; prev1 = b;
        }
        int eol = sb.indexOf("\r\n");
        return eol < 0 ? sb.toString() : sb.substring(0, eol);
    }

    /** A client frame: text, final, masked (RFC 6455). */
    private static void writeText(String text) throws IOException {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write(0x81);
        if (data.length < 126) {
            f.write(0x80 | data.length);
        } else {
            f.write(0x80 | 126);
            f.write((data.length >> 8) & 0xFF);
            f.write(data.length & 0xFF);
        }
        byte[] mask = new byte[4];
        new SecureRandom().nextBytes(mask);
        f.write(mask);
        for (int i = 0; i < data.length; i++) f.write(data[i] ^ mask[i % 4]);
        out.write(f.toByteArray());
        out.flush();
    }

    /** The next text message from the TV (answers pings, joins fragments). */
    private static String readText() throws IOException {
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        while (true) {
            int b0 = in.read(), b1 = in.read();
            if (b0 < 0 || b1 < 0) throw new IOException("connection closed");
            long len = b1 & 0x7F;
            if (len == 126) len = (in.read() << 8) | in.read();
            else if (len == 127) { len = 0; for (int i = 0; i < 8; i++) len = (len << 8) | in.read(); }
            byte[] payload = new byte[(int) len];
            for (int read = 0; read < len; ) {
                int n = in.read(payload, read, (int) len - read);
                if (n < 0) throw new IOException("connection closed");
                read += n;
            }
            int op = b0 & 0x0F;
            if (op == 0x8) throw new IOException("closed by the TV");
            if (op == 0x9) continue;   // ping: the TV doesn't need a pong for this short session
            msg.write(payload);
            if ((b0 & 0x80) != 0 && op != 0xA) return msg.toString("UTF-8");
        }
    }

    private static void close() {
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
            // already gone
        }
        socket = null;
    }
}
