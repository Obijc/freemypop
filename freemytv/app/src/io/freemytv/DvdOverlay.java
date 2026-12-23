package io.freemytv;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.WindowManager;

/**
 * The DVD logo as a window over whatever is on screen, instead of a system screensaver. A system screensaver stops the
 * app underneath, and Jellyfin signs out as soon as it is stopped: a key then led to its account page, and the paused
 * video was lost. Under this window the app isn't even paused.
 *
 * It belongs to the key service (RemoteKeyService), the only part allowed to draw over every app, and which sees the
 * keys first: the key that takes the logo away never reaches the app.
 */
final class DvdOverlay {
    private DvdOverlay() {}

    /** If the standby didn't happen (the box's ADB didn't answer...), try again this much later. */
    private static final long RETRY_MS = 5 * 60_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static AccessibilityService service;
    private static DvdView view;
    /** The key that took the logo away: its repeats and its release are swallowed too. */
    private static int swallowed = KeyEvent.KEYCODE_UNKNOWN;
    private static volatile boolean showing;
    private static final Runnable STANDBY = new Runnable() {
        @Override public void run() {
            if (!showing) return;
            FreeboxPower.standby(service);
            MAIN.postDelayed(this, RETRY_MS);
        }
    };

    static void attach(AccessibilityService s) {
        service = s;
        // In standby the logo goes away, so waking up shows the app right away
        s.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { hide("screen off"); }
        }, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    static boolean showing() {
        return showing;
    }

    /** From any thread. Check showing() a moment later: the system may refuse the window. */
    static void show() {
        MAIN.post(() -> {
            if (showing || service == null) return;
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON   // no system screensaver meanwhile
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.OPAQUE);
            DvdView v = new DvdView(service);
            try {
                service.getSystemService(WindowManager.class).addView(v, p);
            } catch (RuntimeException e) {
                AppLog.w("DVD logo refused: " + e);
                return;
            }
            view = v;
            showing = true;
            v.start();
            AppLog.w("DVD logo on");
            if (Config.SLEEP_AFTER_SAVER_MIN > 0) MAIN.postDelayed(STANDBY, Config.SLEEP_AFTER_SAVER_MIN * 60_000L);
        });
    }

    /** From any thread. */
    static void hide(String why) {
        MAIN.post(() -> remove(why));
    }

    private static void remove(String why) {
        if (!showing) return;
        showing = false;
        MAIN.removeCallbacks(STANDBY);
        DvdView v = view;
        view = null;
        v.stop();
        try {
            service.getSystemService(WindowManager.class).removeViewImmediate(v);
        } catch (RuntimeException e) {
            AppLog.w("DVD logo removal: " + e);
        }
        AppLog.w("DVD logo off: " + why);
    }

    /** On the main thread, before any app. True: the key only served to take the logo away. */
    static boolean onKey(KeyEvent e) {
        int code = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (showing) {
                swallowed = code;
                IdleGuard.touched();
                remove("key " + code);
                return true;
            }
            if (code == swallowed && e.getRepeatCount() > 0) return true;
            if (code == swallowed) swallowed = KeyEvent.KEYCODE_UNKNOWN;   // a new press
            return false;
        }
        if (code != swallowed) return false;
        swallowed = KeyEvent.KEYCODE_UNKNOWN;
        return true;
    }
}