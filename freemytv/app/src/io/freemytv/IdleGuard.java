package io.freemytv;

import android.content.Context;
import android.os.SystemClock;

/**
 * Protects the panel when an app keeps the screen on by itself (Jellyfin, for instance, does it even when the video
 * is paused or when nothing plays at all): the system then never starts the screensaver.
 *
 * Every 30 seconds, through the TV's own ADB: if the screen is on, nobody has touched the remote for
 * Config.IDLE_HOME_MIN minutes and no app is playing sound or video, the home screen comes back. It doesn't ask for
 * the screen to stay on, so the usual chain follows: screensaver after the system's timeout, then standby.
 */
final class IdleGuard {
    private IdleGuard() {}

    private static boolean started;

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
        if (idle < Config.IDLE_HOME_MIN * 60_000L) return;
        String top = adb.shell("dumpsys activity activities | grep -m1 mResumedActivity");
        if (top.contains("io.freemytv")) return;
        String audio = adb.shell("dumpsys audio | grep -- '-- state:started --' | grep -v SONIFICATION");
        if (audio.contains("state:started")) return;
        adb.shell("am start -a android.intent.action.MAIN -c android.intent.category.HOME");
        AppLog.w("idle for " + idle / 60_000 + " min, nothing playing: back to the home screen");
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
