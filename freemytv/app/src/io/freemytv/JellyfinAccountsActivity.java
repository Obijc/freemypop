package io.freemytv;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Settings → Home settings → Jellyfin accounts: the accounts the banner follows, "Add an account" (Quick Connect code
 * to approve from a Jellyfin app already signed in), and removing one (OK on it).
 */
public class JellyfinAccountsActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout list;
    private TextView status, code;
    private Button add;
    private String secret;
    private long until;

    private static String t(String fr, String en) {
        return Ui.fr ? fr : en;
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.init(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(16, 16, 18));
        int pad = dp(48);
        root.setPadding(pad * 2, pad, pad * 2, pad);

        root.addView(text(t("Comptes Jellyfin", "Jellyfin accounts"), 34, Color.WHITE, true));
        root.addView(text(t("Le bandeau « Pour vous » montre ce que ces comptes regardent. Sans compte, il affiche les tendances.",
                "The “For you” banner shows what these accounts are watching. With none, it shows what's trending."),
                18, 0xB3FFFFFF, false));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(24), 0, dp(12));
        root.addView(list);
        add = button(t("Ajouter un compte", "Add an account"));
        add.setOnClickListener(v -> startQuickConnect());
        root.addView(add);
        code = text("", 72, Color.WHITE, true);
        code.setLetterSpacing(0.25f);
        code.setPadding(0, dp(24), 0, 0);
        root.addView(code);
        status = text("", 18, 0xB3FFFFFF, false);
        root.addView(status);
        setContentView(root);
        refresh();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void refresh() {
        list.removeAllViews();
        List<JellyfinAccounts.Account> accounts = JellyfinAccounts.list(this);
        if (accounts.isEmpty()) list.addView(text(t("Aucun compte connecté.", "No account yet."), 20, 0x80FFFFFF, false));
        for (JellyfinAccounts.Account a : accounts) {
            Button b = button(a.name + "   ·   " + t("retirer", "remove"));
            b.setOnClickListener(v -> new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(t("Retirer " + a.name + " ?", "Remove " + a.name + "?"))
                    .setMessage(t("Free My TV se déconnecte de ce compte sur le serveur.", "Free My TV signs out of this account on the server."))
                    .setPositiveButton(t("Retirer", "Remove"), (d, w) -> { JellyfinAccounts.remove(this, a); refresh(); })
                    .setNegativeButton(t("Annuler", "Cancel"), null)
                    .show());
            list.addView(b);
        }
        add.requestFocus();
    }

    private void startQuickConnect() {
        if (JellyfinAccounts.server().isEmpty()) {
            status.setText(t("Aucun serveur Jellyfin dans config.properties (jellyfin_url).", "No Jellyfin server in config.properties (jellyfin_url)."));
            return;
        }
        add.setEnabled(false);
        status.setText(t("Connexion au serveur…", "Contacting the server…"));
        new Thread(() -> {
            try {
                String[] sc = JellyfinAccounts.quickConnectStart(this);
                handler.post(() -> {
                    secret = sc[0];
                    until = System.currentTimeMillis() + 5 * 60_000;
                    code.setText(sc[1]);
                    status.setText(t("Dans l'appli Jellyfin du téléphone (ou sur le site) : Paramètres → Quick Connect, puis entrez ce code.",
                            "In the Jellyfin app on your phone (or the website): Settings → Quick Connect, then enter this code."));
                    handler.postDelayed(this::poll, 3000);
                });
            } catch (Exception e) {
                handler.post(() -> {
                    add.setEnabled(true);
                    status.setText(t("Impossible de démarrer Quick Connect : ", "Couldn't start Quick Connect: ") + e.getMessage());
                });
            }
        }).start();
    }

    private void poll() {
        if (secret == null) return;
        if (System.currentTimeMillis() > until) {
            stop(t("Code expiré. Recommencez.", "The code expired. Try again."));
            return;
        }
        final String s = secret;
        new Thread(() -> {
            try {
                if (JellyfinAccounts.quickConnectApproved(this, s)) {
                    JellyfinAccounts.Account a = JellyfinAccounts.quickConnectFinish(this, s);
                    JellyfinAccounts.add(this, a);
                    handler.post(() -> { stop(t(a.name + " est connecté.", a.name + " is signed in.")); refresh(); });
                } else {
                    handler.postDelayed(this::poll, 3000);
                }
            } catch (Exception e) {
                handler.postDelayed(this::poll, 5000);   // network hiccup: keep waiting until the code expires
                AppLog.w("quick connect: " + e.getMessage());
            }
        }).start();
    }

    private void stop(String message) {
        secret = null;
        code.setText("");
        status.setText(message);
        add.setEnabled(true);
        add.requestFocus();
    }

    // MARK: - Views

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setPadding(dp(24), dp(14), dp(24), dp(14));
        b.setFocusable(true);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, round(0xFFF5F5F7));
        bg.addState(new int[] {}, round(0x1FFFFFFF));
        b.setBackground(bg);
        b.setTextColor(new android.content.res.ColorStateList(
                new int[][] {{android.R.attr.state_focused}, {}}, new int[] {0xFF1C1C1E, Color.WHITE}));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
    }

    private GradientDrawable round(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(14));
        return d;
    }
}
