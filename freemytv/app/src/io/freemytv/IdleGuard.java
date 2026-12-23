package io.freemytv;

import android.content.Context;
import android.os.SystemClock;

/**
 * Protects the panel when an app keeps the screen on by itself (Jellyfin, for instance, does it even when the video
 * is paused or when nothing plays at all): the system then never starts the screensaver.
 *
 * Every 30 seconds, through the TV's own ADB: if the screen is on, nobody has touched the remote for
 * Config.IDLE_HOME_MIN minutes and no app has played sound or video for as long, the screensaver starts over the app (or,
 * if the box refuses, the home screen comes back and the system's timeout starts it). Then the usual chain: standby.
 */
final class IdleGuard {
    private IdleGuard() {}

    private static boolean started;
    /** uptimeMillis of the last check that saw sound or video playing (0 before the first check). */
    private static long lastPlayingAt;

    static synchronized void start(Context c) {
        if (started || Config.IDLE_HOME_MIN <= 0) return;
        started = true;
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> loop(app), "idle-guard");
        t.setDaemon(true);
        t.start();
    }

    private static void loop(Context app) {
        Adb adb = null;
        while (true) {
            try {
                Thread.sleep(30_000);
                if (adb == null) adb = Adb.connect(app, 10_000, null);
                check(adb);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                AppLog.w("idle guard: " + e);
                try { if (adb != null) adb.close(); } catch (Exception ignored) {}
                adb = null;
            }
        }
    }

    private static void check(Adb adb) throws Exception {
        String power = adb.shell("dumpsys power | grep -E 'mWakefulness=|mLastUserActivityTime='");
        if (!power.contains("mWakefulness=Awake")) return;
        long idle = idleMs(power);
        if (idle < 3 * 60_000L) return;
        String top = adb.shell("dumpsys activity activities | grep -m1 mResumedActivity").trim();
        String audio = adb.shell("dumpsys audio | grep -- '-- state:started --' | grep -v SONIFICATION");
        String session = adb.shell("dumpsys media_session | grep -m1 -o 'state=PlaybackState {state=[0-9]*'").trim();
        boolean playing = audio.contains("state:started") || session.endsWith("{state=3");
        long now = SystemClock.uptimeMillis();
        if (playing || lastPlayingAt == 0) lastPlayingAt = now;
        // Nobody touches the remote while watching: at the end of an episode the remote has been idle for the whole
        // episode, but the "next episode" screen must still get its minutes. So the quiet time counts from the last
        // key press and from the last moment something played, whichever is later.
        long quiet = Math.min(idle, now - lastPlayingAt);
        boolean due = quiet >= Config.IDLE_HOME_MIN * 60_000L && !top.contains("io.freemytv") && !playing;
        trace(adb, "idle " + idle / 1000 + " s, quiet " + quiet / 1000 + " s, " + top.replaceAll(".* u0 ", "")
                + ", sound " + playing + ", " + session + (due ? " -> screensaver" : ""));
        if (!due) return;
        // Start the screensaver right over the app (SystemUI's Somnambulator asks the system to dream now): a key then
        // brings back the very same screen, a paused video included. If the box doesn't start it, back to the home
        // screen, where the system's own timeout starts it.
        adb.shell("am start -n com.android.systemui/.Somnambulator");
        Thread.sleep(3_000);
        if (adb.shell("dumpsys power | grep -m1 mWakefulness=").contains("Dreaming")) {
            AppLog.w("idle for " + idle / 60_000 + " min, nothing playing: screensaver over " + top.replaceAll(".* u0 ", ""));
            return;
        }
        adb.shell("am start -a android.intent.action.MAIN -c android.intent.category.HOME");
        AppLog.w("idle for " + idle / 60_000 + " min, nothing playing: back to the home screen");
    }

    /** A line per check while idle, in /sdcard/freemytv-veille.log: to see afterwards why the screen stayed on. */
    private static void trace(Adb adb, String line) throws Exception {
        adb.shell("echo \"$(date '+%F %T') " + line.replace("\"", "").replace("$", "").replace("`", "")
                + "\" >> /sdcard/freemytv-veille.log; "
                + "[ $(wc -l < /sdcard/freemytv-veille.log) -gt 500 ] && tail -n 300 /sdcard/freemytv-veille.log > /sdcard/.fv.tmp && mv /sdcard/.fv.tmp /sdcard/freemytv-veille.log");
    }

    /** Milliseconds since the last remote key, from "mLastUserActivityTime=3712638 (370849 ms ago)". */
    private static long idleMs(String power) {
        int i = power.indexOf("mLastUserActivityTime=");
        if (i < 0) return 0;
        int a = power.indexOf('(', i), b = power.indexOf(" ms ago", i);
        if (a < 0 || b < a) return 0;
        try { return Long.parseLong(power.substring(a + 1, b).trim()); } catch (NumberFormatException e) { return 0; }
    }
}
