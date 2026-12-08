package io.freemytv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;

/**
 * Freebox Player Pop + LG TV: one volume, the TV's. The remote's volume keys are handled by Android before any app
 * (WindowManager), so they can't be intercepted; instead the box's own music volume is pinned one step below the
 * top, and every step away from it is sent to the TV (LgTv), then the box goes back to the pinned step. Mute does the
 * same with the TV's mute. Runs in the home screen's process (registered by App).
 */
final class TvVolume {
    private TvVolume() {}

    private static final String VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION";
    private static final String EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final String EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE";
    private static final String EXTRA_MUTED = "android.media.EXTRA_STREAM_VOLUME_MUTED";
    private static boolean registered, tvMuted;

    static synchronized void register(Context c) {
        if (registered || !LgTv.configured() || !Config.LG_VOLUME) return;
        registered = true;
        final Context app = c.getApplicationContext();
        final AudioManager audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        final int pin = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) - 1;
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, pin, 0);
        IntentFilter f = new IntentFilter(VOLUME_CHANGED);
        f.addAction(MUTE_CHANGED);
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (intent.getIntExtra(EXTRA_STREAM, -1) != AudioManager.STREAM_MUSIC) return;
                if (MUTE_CHANGED.equals(intent.getAction())) {
                    if (!intent.getBooleanExtra(EXTRA_MUTED, false)) return;   // our own unmute below
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
                    tvMuted = !tvMuted;
                    LgTv.send(app, "ssap://audio/setMute", "{\"mute\":" + tvMuted + "}");
                    return;
                }
                int value = intent.getIntExtra(EXTRA_VALUE, pin);
                if (value == pin) return;   // the box back on its step (our own reset)
                int steps = value - pin;
                String uri = steps > 0 ? "ssap://audio/volumeUp" : "ssap://audio/volumeDown";
                for (int i = 0; i < Math.abs(steps); i++) LgTv.send(app, uri, null);
                if (tvMuted && steps > 0) tvMuted = false;   // the TV unmutes itself when the volume goes up
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, pin, 0);
            }
        }, f);
        AppLog.w("tv volume: box pinned at " + pin + ", steps go to the TV");
    }
}
