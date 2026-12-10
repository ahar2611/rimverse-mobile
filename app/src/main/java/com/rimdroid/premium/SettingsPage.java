package com.rimdroid.premium;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.rimdroid.BuildConfig;
import com.rimdroid.InstanceSettings;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

/**
 * Settings: the few choices a player makes, in plain words. Everything technical (game copies,
 * engines, drivers, imports) waits behind Developer mode, opened by tapping the version 7 times.
 */
final class SettingsPage {

    static final String KEY_DEV = "pd_dev_mode";
    private static final int TAPS = 7;

    private final PremiumActivity host;
    private final Context c;
    private int versionTaps;

    SettingsPage(PremiumActivity host) {
        this.host = host;
        this.c = host;
    }

    static boolean devMode() {
        return LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_DEV, false);
    }

    static void setDevMode(boolean on) {
        LauncherPreferences.requireSingleton().getSharedPrefs().edit().putBoolean(KEY_DEV, on).apply();
    }

    View build() {
        boolean port = PdUi.portrait(c);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(PdUi.titleRow(c, c.getString(R.string.pd_set_title), null));

        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout cols = new LinearLayout(c);
        cols.setOrientation(port ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        sv.addView(cols, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(-1, 0, 1f);
        svlp.topMargin = PdUi.dp(c, port ? 16 : 18);
        root.addView(sv, svlp);

        LinearLayout left = column(), right = port ? left : column();
        cols.addView(left, port ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1f));
        if (!port) {
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -2, 1f);
            rlp.setMarginStart(PdUi.dp(c, 18));
            cols.addView(right, rlp);
        }

        GameInstance gi = host.instance();
        if (gi != null) addGame(left, new InstanceSettings(gi.getName()));
        addAccount(right);
        addAbout(right);
        if (devMode()) addDeveloper(right);
        return root;
    }

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }

    private void addSection(LinearLayout col, int label, LinearLayout group) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (col.getChildCount() > 0) lp.topMargin = PdUi.dp(c, 22);
        col.addView(PdUi.section(c, c.getString(label)), lp);
        col.addView(group, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addGame(LinearLayout col, InstanceSettings is) {
        LinearLayout g = PdUi.group(c);
        LinearLayout[] fps = new LinearLayout[1];
        fps[0] = PdUi.linkRow(c, c.getString(R.string.pd_set_fps), fpsLabel(is.getFpsCap()), v -> {
            PopupMenu m = new PopupMenu(c, v, Gravity.END);
            m.getMenu().add(0, 0, 0, R.string.pd_set_fps_max);
            m.getMenu().add(0, 60, 1, c.getString(R.string.pd_set_fps_n, 60));
            m.getMenu().add(0, 30, 2, c.getString(R.string.pd_set_fps_n, 30));
            m.setOnMenuItemClickListener(item -> {
                is.setFpsCap(item.getItemId());
                PdUi.setValue(fps[0], fpsLabel(item.getItemId()));
                return true;
            });
            m.show();
        });
        PdUi.addRow(g, fps[0]);

        LauncherPreferences prefs = LauncherPreferences.requireSingleton();
        LinearLayout[] hud = new LinearLayout[1];
        hud[0] = PdUi.linkRow(c, c.getString(R.string.pd_set_hud), hudLabel(prefs.getHudMode()), v -> {
            PopupMenu m = new PopupMenu(c, v, Gravity.END);
            m.getMenu().add(0, LauncherPreferences.HUD_OFF, 0, R.string.pd_set_hud_off);
            m.getMenu().add(0, LauncherPreferences.HUD_FPS, 1, R.string.pd_set_hud_fps);
            m.getMenu().add(0, LauncherPreferences.HUD_FULL, 2, R.string.pd_set_hud_full);
            m.setOnMenuItemClickListener(item -> {
                prefs.setHudMode(item.getItemId());
                PdUi.setValue(hud[0], hudLabel(item.getItemId()));
                return true;
            });
            m.show();
        });
        PdUi.addRow(g, hud[0]);

        MaterialSwitch haptics = PdUi.toggle(c, is.isHapticFeedback());
        haptics.setOnCheckedChangeListener((b, on) -> is.setHapticFeedback(on));
        LinearLayout hr = PdUi.row(c, c.getString(R.string.pd_set_haptics), null, haptics);
        hr.setOnClickListener(v -> haptics.toggle());
        PdUi.addRow(g, hr);
        addSection(col, R.string.pd_set_game, g);
    }

    private void addAccount(LinearLayout col) {
        LinearLayout g = PdUi.group(c);
        LinearLayout[] steam = new LinearLayout[1];
        steam[0] = PdUi.linkRow(c, c.getString(R.string.pd_set_steam), steamLabel(), v -> {
            if (!SteamAccount.isSignedIn(c)) {
                Toast.makeText(c, R.string.pd_set_steam_later, Toast.LENGTH_SHORT).show();
                return;
            }
            String name = SteamAccount.accountName(c);
            new MaterialAlertDialogBuilder(c)
                    .setTitle(R.string.pd_set_sign_out_title)
                    .setMessage(name == null ? null : c.getString(R.string.pd_set_sign_out_meta, name))
                    .setPositiveButton(R.string.pd_set_sign_out, (d, w) -> {
                        SteamAccount.signOut(c);
                        PdUi.setValue(steam[0], steamLabel());
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        });
        PdUi.addRow(g, steam[0]);
        addSection(col, R.string.pd_set_account, g);
    }

    private void addAbout(LinearLayout col) {
        LinearLayout g = PdUi.group(c);
        String version = BuildConfig.VERSION_NAME.replace("-mobile", "");
        LinearLayout ver = PdUi.row(c, c.getString(R.string.pd_set_version), null,
                PdUi.text(c, version, 14, 400, PdUi.MUTED));
        ver.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
        ver.setClickable(true);
        ver.setOnClickListener(v -> tapVersion());
        PdUi.addRow(g, ver);
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_set_report), null, v -> host.openClassic("bug_report")));
        addSection(col, R.string.pd_set_about, g);
    }

    private void addDeveloper(LinearLayout col) {
        LinearLayout g = PdUi.group(c);
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_classic), null, v -> host.openClassic(null)));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_add_copy), null, v -> host.openClassic("new_instance")));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_download), null, v -> host.openClassic("download")));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_gog), null, v -> host.openClassic("gog")));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_cloud), null, v -> host.openClassic("cloud_saves")));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_mods), null, v -> host.openClassic("mods")));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_welcome), null, v -> host.openWelcomePreview()));
        MaterialSwitch on = PdUi.toggle(c, true);
        on.setOnCheckedChangeListener((b, checked) -> {
            if (checked) return;
            setDevMode(false);
            Toast.makeText(c, R.string.pd_dev_off, Toast.LENGTH_SHORT).show();
            host.showPage(PremiumActivity.PAGE_SETTINGS);
        });
        PdUi.addRow(g, PdUi.row(c, c.getString(R.string.pd_dev_mode), null, on));
        addSection(col, R.string.pd_dev_title, g);
    }

    /** Seven taps on the version, as on Android itself; the last few count down. */
    private void tapVersion() {
        if (devMode()) {
            Toast.makeText(c, R.string.pd_dev_already, Toast.LENGTH_SHORT).show();
            return;
        }
        versionTaps++;
        int left = TAPS - versionTaps;
        if (left <= 0) {
            setDevMode(true);
            Toast.makeText(c, R.string.pd_dev_on, Toast.LENGTH_SHORT).show();
            host.showPage(PremiumActivity.PAGE_SETTINGS);
        } else if (left <= 3) {
            Toast.makeText(c, c.getResources().getQuantityString(R.plurals.pd_dev_taps, left, left), Toast.LENGTH_SHORT).show();
        }
    }

    private String fpsLabel(int cap) {
        return cap > 0 ? c.getString(R.string.pd_set_fps_n, cap) : c.getString(R.string.pd_set_fps_max);
    }

    private String hudLabel(int mode) {
        switch (mode) {
            case LauncherPreferences.HUD_FPS: return c.getString(R.string.pd_set_hud_fps);
            case LauncherPreferences.HUD_FULL: return c.getString(R.string.pd_set_hud_full);
            default: return c.getString(R.string.pd_set_hud_off);
        }
    }

    private String steamLabel() {
        return c.getString(SteamAccount.isSignedIn(c) ? R.string.pd_set_signed_in : R.string.pd_set_signed_out);
    }
}
