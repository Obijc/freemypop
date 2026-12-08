package io.freemytv;

import android.service.dreams.DreamService;

/**
 * The Free My TV screensaver (enabled in Free My TV mode via `settings put secure screensaver_components`). The system
 * still decides when it starts and when the TV turns off (e.g. after 10 min idle, then 2 h later), as before: the app
 * doesn't change those timings. Any key exits.
 */
public class Screensaver extends DreamService {
    private DreamView view;
    /** sleep_after_saver (minutes): then the box goes to standby the way its remote does (FreeboxPower). */
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable standby = () -> FreeboxPower.standby(this);

    @Override public void onAttachedToWindow() {
        super.onAttachedToWindow();
        Watchdog.install(this);
        Ui.init(this);
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(true);
        view = new DreamView(this);
        setContentView(view);
    }

    @Override public void onDreamingStarted() {
        super.onDreamingStarted();
        if (view != null) view.start();
        if (Config.SLEEP_AFTER_SAVER_MIN > 0) handler.postDelayed(standby, Config.SLEEP_AFTER_SAVER_MIN * 60_000L);
    }

    @Override public void onDreamingStopped() {
        handler.removeCallbacks(standby);
        if (view != null) view.stop();
        super.onDreamingStopped();
    }

    @Override public void onDetachedFromWindow() {
        handler.removeCallbacks(standby);
        if (view != null) view.stop();
        super.onDetachedFromWindow();
    }
}
