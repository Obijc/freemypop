package io.freemytv;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * The corner's Devices button: a glass panel at the top right, over the dimmed home screen (as on Apple TV's Control
 * Center). One row per Bluetooth device paired with the box: a round icon, the name, its state on a second line
 * (green when connected) and the one thing OK does, on the right. The remote is listed but never disconnected.
 * Connecting goes through the profile's own connect() (Android 10, BLUETOOTH_ADMIN); if the box refuses, Android's
 * Bluetooth settings open instead. Back closes the panel.
 */
public class DevicesActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout rows;
    private TextView status;
    private BluetoothProfile a2dp, hid;
    private String busyAddress;
    private FrameLayout root;
    private LinearLayout panel;
    private boolean closing;

    private static String t(String fr, String en) {
        return Ui.fr ? fr : en;
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.init(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0x8C000000);   // the home screen, dimmed, behind the panel
        root.setOnClickListener(v -> close());
        this.root = root;

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(24), dp(22), dp(22));
        GradientDrawable glass = new GradientDrawable();
        glass.setColor(0xEB26282F);
        glass.setCornerRadius(dp(28));
        panel.setBackground(glass);
        panel.setElevation(dp(24));
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(dp(330), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        pp.topMargin = dp(66);
        pp.rightMargin = dp(36);
        root.addView(panel, pp);
        this.panel = panel;

        TextView title = text(t("Appareils", "Devices"), 22, Color.WHITE, Typeface.BOLD);
        title.setPadding(dp(6), 0, dp(6), dp(2));
        panel.addView(title);
        TextView hint = text(t("OK sur un appareil pour le connecter ou le déconnecter.", "OK on a device to connect or disconnect it."), 12, 0x9EFFFFFF, Typeface.NORMAL);
        hint.setPadding(dp(6), 0, dp(6), dp(12));
        panel.addView(hint);

        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        panel.addView(rows);

        View line = new View(this);
        line.setBackgroundColor(0x1AFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(dp(6), dp(10), dp(6), dp(10));
        panel.addView(line, lp);

        TextView pair = text(t("+   Associer un nouvel appareil", "+   Pair a new device"), 15, Color.WHITE, Typeface.BOLD);
        pair.setGravity(Gravity.CENTER);
        pair.setMinHeight(dp(52));
        focusable(pair, 0x1AFFFFFF);
        pair.setOnFocusChangeListener((v, f) -> pair.setTextColor(f ? 0xFF1C1C1E : Color.WHITE));
        pair.setOnClickListener(v -> openPairing());
        panel.addView(pair, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        status = text("", 12, 0x9EFFFFFF, Typeface.NORMAL);
        status.setPadding(dp(6), dp(10), dp(6), 0);
        panel.addView(status);
        setContentView(root);
        overridePendingTransition(0, 0);
        root.setAlpha(0f);
        root.animate().alpha(1f).setDuration(160).start();
        panel.setAlpha(0f);
        panel.setTranslationY(-dp(10));
        panel.setScaleX(0.97f);
        panel.setScaleY(0.97f);
        panel.setPivotX(dp(330));
        panel.setPivotY(0);
        panel.animate().alpha(1f).translationY(0).scaleX(1f).scaleY(1f).setDuration(200)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();

        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt != null) {
            BluetoothProfile.ServiceListener l = new BluetoothProfile.ServiceListener() {
                @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    if (profile == BluetoothProfile.A2DP) a2dp = proxy; else hid = proxy;
                    handler.post(DevicesActivity.this::refresh);
                }
                @Override public void onServiceDisconnected(int profile) {}
            };
            bt.getProfileProxy(this, l, BluetoothProfile.A2DP);
            bt.getProfileProxy(this, l, 4);   // BluetoothProfile.HID_HOST
        }
        refresh();
    }

    @Override public void onBackPressed() {
        close();
    }

    /** Fades out, then leaves without the system's own transition. */
    private void close() {
        if (closing) return;
        closing = true;
        panel.animate().alpha(0f).translationY(-dp(6)).setDuration(140).start();
        root.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            finish();
            overridePendingTransition(0, 0);
        }).start();
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt != null) {
            if (a2dp != null) bt.closeProfileProxy(BluetoothProfile.A2DP, a2dp);
            if (hid != null) bt.closeProfileProxy(4, hid);
        }
        super.onDestroy();
    }

    private void refresh() {
        int focused = -1;
        for (int i = 0; i < rows.getChildCount(); i++) if (rows.getChildAt(i).hasFocus()) focused = i;
        rows.removeAllViews();
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        List<BluetoothDevice> devices = new ArrayList<>();
        try {
            if (bt != null) devices.addAll(bt.getBondedDevices());
        } catch (SecurityException e) {
            AppLog.w("devices: " + e.getMessage());
        }
        // connected first, the remote last
        devices.sort((a, b) -> Integer.compare(rank(a), rank(b)));
        if (devices.isEmpty()) {
            TextView none = text(t("Aucun appareil associé.", "No paired device."), 15, 0x80FFFFFF, Typeface.NORMAL);
            none.setPadding(dp(6), dp(8), dp(6), dp(8));
            rows.addView(none);
        }
        for (BluetoothDevice d : devices) rows.addView(row(d));
        View first = focused >= 0 && focused < rows.getChildCount() ? rows.getChildAt(focused) : rows.getChildAt(0);
        if (first != null && first.isFocusable()) first.requestFocus();
    }

    private static int rank(BluetoothDevice d) {
        return isRemote(d) ? 2 : connected(d) ? 0 : 1;
    }

    private View row(BluetoothDevice d) {
        boolean remote = isRemote(d), on = connected(d), busy = d.getAddress().equals(busyAddress);
        String name = remote ? t("Télécommande Free", "Remote") : d.getName() == null ? d.getAddress() : d.getName();
        String state = busy ? t("Patientez…", "Please wait…") : on ? t("Connecté", "Connected") : t("Associé · pas connecté", "Paired · not connected");
        String action = remote || busy ? "" : on ? t("Déconnecter", "Disconnect") : t("Connecter", "Connect");

        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(56));
        r.setPadding(dp(12), dp(6), dp(12), dp(6));
        focusable(r, 0x00000000);

        ImageView icon = new ImageView(this);
        icon.setImageBitmap(symbol(kind(d)));
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setPadding(dp(7), dp(7), dp(7), dp(7));
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(0x1FFFFFFF);
        icon.setBackground(disc);
        r.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, dp(8), 0);
        TextView n = text(name, 15, Color.WHITE, Typeface.BOLD);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView s = text(state, 12, on ? 0xFF7EE2A8 : 0x8CFFFFFF, Typeface.NORMAL);
        texts.addView(n);
        texts.addView(s);
        r.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        TextView a = text(action, 12, 0x8CFFFFFF, Typeface.BOLD);
        r.addView(a);

        r.setOnFocusChangeListener((v, f) -> {
            n.setTextColor(f ? 0xFF1C1C1E : Color.WHITE);
            s.setTextColor(f ? 0xFF4A4A52 : on ? 0xFF7EE2A8 : 0x8CFFFFFF);
            a.setTextColor(f ? 0xFF4A4A52 : 0x8CFFFFFF);
            icon.setColorFilter(f ? 0xFF1C1C1E : Color.WHITE, PorterDuff.Mode.SRC_IN);
            disc.setColor(f ? 0xFFE2E2E8 : 0x1FFFFFFF);
        });
        icon.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
        if (!remote) r.setOnClickListener(v -> toggle(d, !on));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = dp(4);
        r.setLayoutParams(rp);
        return r;
    }

    private static String kind(BluetoothDevice d) {
        if (isRemote(d)) return "tv";
        BluetoothClass c = d.getBluetoothClass();
        if (c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO) return "speaker";
        return "gamepad";
    }

    private Bitmap symbol(String name) {
        try (InputStream in = getAssets().open("symbols/" + name + ".png")) {
            return BitmapFactory.decodeStream(in);
        } catch (Exception e) {
            return null;
        }
    }

    /** The box's own remote: never offered for disconnection here. */
    private static boolean isRemote(BluetoothDevice d) {
        String n = d.getName() == null ? "" : d.getName();
        return n.equals("B16E") || n.toLowerCase().contains("remote");
    }

    private static boolean connected(BluetoothDevice d) {
        try {
            Method m = BluetoothDevice.class.getMethod("isConnected");
            return (Boolean) m.invoke(d);
        } catch (Exception e) {
            return false;
        }
    }

    private void toggle(BluetoothDevice d, boolean connect) {
        BluetoothClass c = d.getBluetoothClass();
        boolean audio = c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO;
        BluetoothProfile p = audio ? a2dp : hid;
        boolean ok = false;
        try {
            if (p != null) {
                ok = (Boolean) hidden(p.getClass(), connect ? "connect" : "disconnect", BluetoothDevice.class).invoke(p, d);
            }
        } catch (Exception e) {
            AppLog.w("devices: " + (connect ? "connect" : "disconnect") + " " + e);
        }
        if (!ok) {
            status.setText(t("La box ne permet pas de le faire d'ici : réglages Bluetooth ouverts.", "The box doesn't allow it from here: Bluetooth settings opened."));
            openBluetoothSettings();
            return;
        }
        busyAddress = d.getAddress();
        refresh();
        handler.postDelayed(() -> { busyAddress = null; refresh(); }, 3000);
    }

    /**
     * The profile's connect()/disconnect(): hidden on Android 10 for apps that target a newer Android, so they are
     * looked up through reflection's own getDeclaredMethod (the lookup then comes from the framework itself).
     */
    private static Method hidden(Class<?> type, String name, Class<?>... params) throws Exception {
        Method lookup = Class.class.getDeclaredMethod("getDeclaredMethod", String.class, Class[].class);
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Method m = (Method) lookup.invoke(c, name, params);
                if (m != null) {
                    m.setAccessible(true);
                    return m;
                }
            } catch (java.lang.reflect.InvocationTargetException notHere) {
                // not declared on this class: try its parent
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    private void openPairing() {
        try {
            startActivity(new Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.accessories.AddAccessoryActivity"));
        } catch (RuntimeException e) {
            openBluetoothSettings();
        }
    }

    private void openBluetoothSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
        } catch (RuntimeException e) {
            startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
        }
    }

    // MARK: - Views

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private TextView text(String s, int sp, int color, int style) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", style));
        return t;
    }

    /** Rounded row: white when focused (the tvOS focus), else the given color. */
    private void focusable(View v, int idle) {
        v.setFocusable(true);
        v.setClickable(true);
        android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
        GradientDrawable on = new GradientDrawable();
        on.setColor(0xFFF5F5F7);
        on.setCornerRadius(dp(16));
        GradientDrawable off = new GradientDrawable();
        off.setColor(idle);
        off.setCornerRadius(dp(16));
        bg.addState(new int[] {android.R.attr.state_focused}, on);
        bg.addState(new int[] {}, off);
        v.setBackground(bg);
    }
}
