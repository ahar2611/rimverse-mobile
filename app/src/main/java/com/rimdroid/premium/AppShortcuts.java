package com.rimdroid.premium;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;

import java.util.ArrayList;
import java.util.List;

/**
 * The app icon's long-press actions (B5): Continue (straight into the newest save), Colonies and
 * Mods. They replace the classic launcher's one-per-game-copy shortcuts.
 */
final class AppShortcuts {
    static final String ACTION_CONTINUE = "com.rimdroid.premium.CONTINUE";
    static final String ACTION_OPEN_PAGE = "com.rimdroid.premium.OPEN_PAGE";
    static final String EXTRA_PAGE = "page";
    private static final String KEY_ON = "pd_app_shortcuts";

    private AppShortcuts() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** Off only by the Developer-mode switch; leaving Developer mode turns them back on. */
    static boolean switchedOn() { return !SettingsPage.devMode() || prefs().getBoolean(KEY_ON, true); }

    static void setSwitchedOn(Context c, boolean on) {
        prefs().edit().putBoolean(KEY_ON, on).apply();
        if (!on) ShortcutManagerCompat.removeAllDynamicShortcuts(c);
    }

    /** Puts the actions in step with Home: Continue only once there is a save. Cheap; call on resume. */
    static void publish(Context c, HomeModel m) {
        if (!switchedOn()) return;
        List<ShortcutInfoCompat> list = new ArrayList<>();
        if (m != null && m.instance != null && m.saveName != null) {
            String colony = m.colonyName != null ? m.colonyName : c.getString(R.string.pd_sc_continue);
            list.add(new ShortcutInfoCompat.Builder(c, "continue")
                    .setShortLabel(c.getString(R.string.pd_sc_continue))
                    .setLongLabel(c.getString(R.string.pd_sc_continue_long, colony))
                    .setIcon(IconCompat.createWithResource(c, R.drawable.pd_shortcut_continue))
                    .setIntent(intent(c, ACTION_CONTINUE, null))
                    .setRank(0)
                    .build());
        }
        if (m != null && m.instance != null) {
            list.add(page(c, "colonies", R.string.pd_sc_colonies, R.drawable.pd_shortcut_colonies,
                    PremiumActivity.PAGE_COLONIES, 1));
            list.add(page(c, "mods", R.string.pd_sc_mods, R.drawable.pd_shortcut_mods, PremiumActivity.PAGE_MODS, 2));
        }
        try {
            ShortcutManagerCompat.setDynamicShortcuts(c, list);
        } catch (Throwable ignored) { /* a launcher that refuses shortcuts */ }
    }

    private static ShortcutInfoCompat page(Context c, String id, int label, int icon, String page, int rank) {
        return new ShortcutInfoCompat.Builder(c, id)
                .setShortLabel(c.getString(label))
                .setIcon(IconCompat.createWithResource(c, icon))
                .setIntent(intent(c, ACTION_OPEN_PAGE, page))
                .setRank(rank)
                .build();
    }

    private static Intent intent(Context c, String action, String page) {
        Intent i = new Intent(c, PremiumActivity.class).setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        if (page != null) i.putExtra(EXTRA_PAGE, page);
        return i;
    }
}
