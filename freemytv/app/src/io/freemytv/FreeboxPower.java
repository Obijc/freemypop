package io.freemytv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Freebox Player Pop: what happens around standby, through the TV's own ADB (Adb, 127.0.0.1:5555).
 *
 * - fbxupdater runs at boot and at every wake-up (com.google.android.tvrecommendations starts it with
 *   FORCE_LAUNCH_ON_BOOT) and always ends by opening Free TV. Right after it, Free My TV comes back.
 * - The box only wakes up with its remote when it went to standby through the power key: a standby started by
 *   Android's sleep timeout doesn't arm the remote, and the box then needs to be unplugged. So the sleep timeout is
 *   off (sleep_timeout -1) and the screensaver presses the power key itself after Config.SLEEP_AFTER_SAVER_MIN.
 */
final class FreeboxPower {
    private FreeboxPower() {}

    static final String UPDATER = "fr.freebox.fbx8lc.fbxupdater";
    static final String FREE_TV = "net.oqee.androidtv";
    private static final AtomicBoolean watching = new AtomicBoolean();
    private static boolean registered;

    /** Watch every wake-up (call once per process; the screen-on broadcast only reaches registered receivers). */
    static synchronized void registerWakeWatch(Context c) {
        if (registered) return;
        registered = true;
        c.getApplicationContext().registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                comeBackAfterUpdater(context);
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_ON));
    }

    /**
     * For a few minutes, watch the screen: when Free TV comes up less than a minute after fbxupdater was seen, bring
     * Free My TV back. Free TV opened by hand (without fbxupdater just before) is left alone.
     */
    static void comeBackAfterUpdater(Context c) {
        if (!watching.compareAndSet(false, true)) return;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            long start = SystemClock.uptimeMillis(), seenAt = -1;
            int snap = 0;
            long lastHome = -10_000;
            boolean userActed = false;
            try (Adb adb = Adb.connect(app, 10_000, null)) {
                while (SystemClock.uptimeMillis() - start < 5 * 60_000) {
                    long age = SystemClock.uptimeMillis() - start;
                    if (snap < WAKE_SNAPSHOTS.length && age >= WAKE_SNAPSHOTS[snap]) {
                        snapshot(adb, WAKE_SNAPSHOTS[snap++] / 1000);
                    }
                    String top = adb.shell("dumpsys activity activities | grep -m1 mResumedActivity");
                    long now = SystemClock.uptimeMillis();
                    if (age < AUTO_LAUNCH_MS && top.contains(FREE_TV) && !userActed) {
                        // Right after a wake-up Free TV opens by itself, and fbxupdater, which launches it, is on screen
                        // for less than 100 ms: polling can miss it. But someone may also open it by hand within
                        // seconds (tile, or the remote's Free TV key): once a key was pressed after the wake-up, leave
                        // Free TV alone. The automatic launch comes with no key press.
                        long keyAgo = lastKeyAgoMs(adb.shell("dumpsys power | grep -m1 mLastUserActivityTime="));
                        if (keyAgo >= 0 && age - keyAgo > 2_000) {
                            userActed = true;
                            AppLog.w("Free TV opened by hand after the wake-up: left alone");
                        } else if (now - lastHome > 2_500) {
                            adb.shell("am start -a android.intent.action.MAIN -c android.intent.category.HOME");
                            lastHome = now;
                            AppLog.w("back to Free My TV: Free TV opened by itself after the wake-up");
                        }
                    } else if (top.contains(UPDATER)) {
                        seenAt = now;
                    } else if (seenAt >= 0 && now - seenAt < 60_000 && top.contains(FREE_TV) && !userActed) {
                        adb.shell("am start -a android.intent.action.MAIN -c android.intent.category.HOME");
                        AppLog.w("back to Free My TV after fbxupdater");
                        return;
                    } else if (seenAt >= 0 && now - seenAt > 60_000) {
                        return;
                    }
                    Thread.sleep(250);
                }
            } catch (Exception e) {
                AppLog.w("watching fbxupdater failed: " + e);
            } finally {
                watching.set(false);
            }
        }, "free-updater-watch").start();
    }

    /** Milliseconds since the last remote key, from "mLastUserActivityTime=3712638 (370849 ms ago)"; -1 if unknown. */
    private static long lastKeyAgoMs(String power) {
        int a = power.indexOf('('), b = power.indexOf(" ms ago");
        if (a < 0 || b < a) return -1;
        try { return Long.parseLong(power.substring(a + 1, b).trim()); } catch (NumberFormatException e) { return -1; }
    }

    /** For this long after a wake-up, Free TV in front without any key press is its own automatic launch. */
    private static final long AUTO_LAUNCH_MS = 40_000;
    private static final long[] WAKE_SNAPSHOTS = {2_000, 10_000, 30_000, 90_000};

    /**
     * Black screen after a wake-up (TV on, "no signal"): the logs vanish at the next unplug, so each wake-up leaves a
     * few lines of the HDMI output's state in /sdcard/freemytv-reveil.log, to compare a good wake-up with a bad one.
     */
    private static void snapshot(Adb adb, long seconds) throws java.io.IOException {
        String h = "/sys/class/amhdmitx/amhdmitx0/";
        String line = adb.shell("echo \"$(date '+%F %T') +" + seconds + "s hpd=$(cat " + h + "hpd_state)"
                + " mode=$(cat " + h + "disp_mode) hdcp=$(cat " + h + "hdcp_mode) mute=$(cat " + h + "vid_mute)"
                + " hdr=$(cat " + h + "hdmi_hdr_status) $(dumpsys power | grep -m1 mWakefulness=)"
                + " [$(logcat -d -s PowerManagerService:I | grep 'Waking up' | tail -n 1 | grep -o 'reason=[A-Z_]*')]"
                + " $(dumpsys display | grep -m1 -o 'state [A-Z]*') $(dumpsys activity activities | grep -m1 -o 'mResumedActivity.*u0 [^ ]*')\"");
        adb.shell("echo '" + line.trim().replace("'", " ") + "' >> /sdcard/freemytv-reveil.log; "
                + "tail -n 400 /sdcard/freemytv-reveil.log > /sdcard/.fr.tmp && mv /sdcard/.fr.tmp /sdcard/freemytv-reveil.log");
    }

    /**
     * The box's own CEC "standby" sometimes doesn't reach the TV (the box sleeps, the TV stays on). When the LG's
     * address is known (lg_tv), ask the TV to turn itself off over the network first. Best effort: any failure is
     * logged and the power key follows anyway.
     */
    private static void turnOffTv(Context app) {
        if (!LgTv.configured()) return;
        try {
            LgTv.request(app, "ssap://system/turnOff", null);
            AppLog.w("TV turned off over the network before standby");
            Thread.sleep(1500);
        } catch (Exception e) {
            AppLog.w("TV turn-off failed: " + e);
        }
    }

    /** Standby the way the remote's power key does it, so the remote can wake the box up again. */
    static void standby(Context c) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try (Adb adb = Adb.connect(app, 10_000, null)) {
                String state = adb.shell("dumpsys power | grep -m1 mWakefulness=");
                if (state.contains("Awake") || state.contains("Dreaming")) {
                    turnOffTv(app);
                    // Turning the TV off takes up to a minute, and the box usually follows it into standby by
                    // HDMI-CEC ("Going to sleep due to hdmi"). A power key press on a sleeping box wakes it up, and
                    // it then turns the TV back on: give the CEC standby a few seconds, then check again.
                    Thread.sleep(5_000);
                    state = adb.shell("dumpsys power | grep -m1 mWakefulness=");
                    if (state.contains("Awake") || state.contains("Dreaming")) {
                        adb.shell("input keyevent KEYCODE_POWER");
                        AppLog.w("standby after the screensaver");
                    } else {
                        AppLog.w("standby: the box already followed the TV (" + state.trim() + ")");
                    }
                }
            } catch (Exception e) {
                AppLog.w("standby failed: " + e);
            }
        }, "freebox-standby").start();
    }
}
