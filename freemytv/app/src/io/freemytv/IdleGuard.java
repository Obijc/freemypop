package io.freemytv;

import android.content.Context;
import android.os.SystemClock;

/**
 * Protects the panel when an app keeps the screen on by itself (Jellyfin, for instance, does it even when the video
 * is paused or when nothing plays at all): the system then never starts the screensaver.
 *
 * Every 30 seconds, through the TV's own ADB: if the screen is on, nobody has touched the remote for
 * Config.IDLE_HOME_MIN minutes and no app has played sound or video for as long, the DVD logo (DvdOverlay)
 * or the system's screensaver covers the app. Then the usual chain: standby.
 */
final class IdleGuard {
    private IdleGuard() {}

    private static boolean started;
    /** uptimeMillis of the last check that saw sound or video playing (0 before the first check). */
    private static long lastPlayingAt;
    /** uptimeMillis of the key that took the DVD logo away (the system may not count a swallowed key). */
    private static volatile long touchedAt;

    static void touched() {
        touchedAt = SystemClock.uptimeMillis();
    }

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
        if (DvdOverlay.showing()) {
            // Something started playing by itself (cast from a phone...): show it
            if (playing(adb)) DvdOverlay.hide("playing");
            return;
        }
        long idle = Math.min(idleMs(power), SystemClock.uptimeMillis() - touchedAt);
        if (idle < Math.min(3, Config.IDLE_HOME_MIN) * 60_000L) return;
        String top = adb.shell("dumpsys activity activities | grep -m1 mResumedActivity").trim();
        boolean playing = playing(adb);
        long now = SystemClock.uptimeMillis();
        if (playing || lastPlayingAt == 0) lastPlayingAt = now;
        // Nobody touches the remote while watching: at the end of an episode the remote has been idle for the whole
        // episode, but the "next episode" screen must still get its minutes. So the quiet time counts from the last
        // key press and from the last moment something played, whichever is later.
        long quiet = Math.min(idle, now - lastPlayingAt);
        // Never over a firmware update. Our home screen: the system's own screensaver does it, unless it's the DVD logo,
        // which has one path for everything.
        boolean due = quiet >= Config.IDLE_HOME_MIN * 60_000L && !playing && !top.contains(FreeboxPower.UPDATER)
                && (Config.DVD_SAVER || !top.contains("io.freemytv"));
        trace(adb, "idle " + idle / 1000 + " s, quiet " + quiet / 1000 + " s, " + top.replaceAll(".* u0 ", "")
                + ", playing " + playing + (due ? " -> screensaver" : ""));
        if (!due) return;
        if (Config.DVD_SAVER) {
            DvdOverlay.show();   // a window over the app, which goes on undisturbed
            Thread.sleep(2_000);
            if (DvdOverlay.showing()) return;
        }
        // The system's screensaver, right away (SystemUI's Somnambulator). It stops the app underneath, and some then
        // forget where they were (Jellyfin signs out). If the box doesn't start it, back to the home screen.
        adb.shell("am start -n com.android.systemui/.Somnambulator");
        Thread.sleep(3_000);
        if (adb.shell("dumpsys power | grep -m1 mWakefulness=").contains("Dreaming")) {
            AppLog.w("idle for " + idle / 60_000 + " min, nothing playing: screensaver over " + top.replaceAll(".* u0 ", ""));
            return;
        }
        adb.shell("am start -a android.intent.action.MAIN -c android.intent.category.HOME");
        AppLog.w("idle for " + idle / 60_000 + " min, nothing playing: back to the home screen");
    }

    /** Is any app playing sound or video? */
    private static boolean playing(Adb adb) throws Exception {
        return adb.shell("dumpsys audio | grep -- '-- state:started --' | grep -v SONIFICATION").contains("state:started")
                || adb.shell("dumpsys media_session | grep -o 'state=PlaybackState {state=3,'").contains("state=3,");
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
