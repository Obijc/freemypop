package io.freemytv;

import android.service.dreams.DreamService;

/**
 * The Free My TV screensaver (enabled in Free My TV mode via `settings put secure screensaver_components`). The system
 * still decides when it starts and when the TV turns off (e.g. after 10 min idle, then 2 h later), as before: the app
 * doesn't change those timings. Any key exits.
 */
public class Screensaver extends DreamService {
    private DreamView view;
    /** screensaver=dvd: the bouncing DVD logo instead of the clock (no clock, no black screen). */
    private DvdView dvd;
    /** sleep_after_saver (minutes, counted from the black screen when clock_minutes is set): then the box goes to standby the way its remote does (FreeboxPower). */
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable standby = () -> FreeboxPower.standby(this);
    /** clock_minutes later: the clock goes out and the screen stays plain black (OLED pixels off, signal still there). */
    private final Runnable black = () -> {
        if (view != null) view.stop();
        android.view.View v = new android.view.View(this);
        v.setBackgroundColor(0xFF000000);
        setContentView(v);
        if (Config.SLEEP_AFTER_SAVER_MIN > 0) handler.postDelayed(standby, Config.SLEEP_AFTER_SAVER_MIN * 60_000L);
    };

    @Override public void onAttachedToWindow() {
        super.onAttachedToWindow();
        Watchdog.install(this);
        Ui.init(this);
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(true);
        if (Config.DVD_SAVER) {
            dvd = new DvdView(this);
            setContentView(dvd);
            return;
        }
        view = new DreamView(this);
        setContentView(view);
    }

    @Override public void onDreamingStarted() {
        super.onDreamingStarted();
        if (view != null) view.start();
        if (dvd != null) {
            dvd.start();
            if (Config.SLEEP_AFTER_SAVER_MIN > 0) handler.postDelayed(standby, Config.SLEEP_AFTER_SAVER_MIN * 60_000L);
        } else if (Config.CLOCK_MINUTES > 0) {
            handler.postDelayed(black, Config.CLOCK_MINUTES * 60_000L);
        } else if (Config.SLEEP_AFTER_SAVER_MIN > 0) {
            handler.postDelayed(standby, Config.SLEEP_AFTER_SAVER_MIN * 60_000L);
        }
    }

    @Override public void onDreamingStopped() {
        handler.removeCallbacks(black);
        handler.removeCallbacks(standby);
        if (view != null) view.stop();
        if (dvd != null) dvd.stop();
        super.onDreamingStopped();
    }

    @Override public void onDetachedFromWindow() {
        handler.removeCallbacks(black);
        handler.removeCallbacks(standby);
        if (view != null) view.stop();
        if (dvd != null) dvd.stop();
        super.onDetachedFromWindow();
    }
}
