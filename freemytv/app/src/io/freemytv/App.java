package io.freemytv;

import android.app.Application;
import android.os.Build;

/** Gives Prefs a context in every process. */
public class App extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Prefs.init(this);
        wipeOldWebViewData();
        JellyfinAccounts.init(this);
        // Freebox Player Pop: bring Free My TV back after fbxupdater at every wake-up (in the home screen's process)
        if (Build.VERSION.SDK_INT >= 28 && getProcessName().endsWith(":home")) {
            try {
                getPackageManager().getPackageInfo(FreeboxPower.UPDATER, 0);
                FreeboxPower.registerWakeWatch(this);
                TvVolume.register(this);   // lg_tv set: the remote's volume keys drive the TV
            } catch (android.content.pm.PackageManager.NameNotFoundException notAFreebox) {
                // not a Freebox
            }
        }
    }

    /**
     * The Xbox Cloud Gaming screen (removed) kept its web view's cookies and storage in app_webview, with a Microsoft
     * sign-in in them. Deleted once, from the main process, as plain files (no web view is started to do it).
     */
    private void wipeOldWebViewData() {
        if (!getPackageName().equals(Application.getProcessName())) return;
        final android.content.SharedPreferences p = getSharedPreferences("cleanup", MODE_PRIVATE);
        if (p.getBoolean("webview", false)) return;
        new Thread(() -> {
            delete(new java.io.File(getDataDir(), "app_webview"));
            delete(new java.io.File(getCacheDir(), "WebView"));
            p.edit().putBoolean("webview", true).apply();
        }, "wipe-webview").start();
    }

    private static void delete(java.io.File f) {
        java.io.File[] kids = f.listFiles();
        if (kids != null) for (java.io.File k : kids) delete(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
