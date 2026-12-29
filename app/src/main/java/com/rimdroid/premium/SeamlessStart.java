package com.rimdroid.premium;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import com.rimdroid.ClrActivity;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Seamless start (L1), the launcher's half: Play hands the game screen the picture Home is showing
 * (the picked world's art, never a colony picture: Lanney's rule) and the colony's name. The game screen keeps that
 * picture up from its first frame, the Mobile UI mod takes it over (RIMVERSE_START_IMAGE /
 * RIMVERSE_START_TITLE) and cross-fades into the menu or the colony.
 */
final class SeamlessStart {
    private static final String KEY_ON = "pd_seamless_start";

    private SeamlessStart() {}

    static boolean switchedOn() {
        // A Developer-mode switch: outside Developer mode it is always on.
        return !SettingsPage.devMode() || LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_ON, true);
    }

    static void setSwitchedOn(boolean on) {
        LauncherPreferences.requireSingleton().getSharedPrefs().edit().putBoolean(KEY_ON, on).apply();
    }

    /**
     * Adds the cover's picture and title to the game's start intent. {@code picked}: the save that
     * opens when it isn't Home's (null = Home's colony). Call off the UI thread.
     */
    static void prepare(Context c, Intent game, HomeModel m, SaveFiles.Save picked) {
        if (!switchedOn()) return;
        // Home and the loading screen always show the world's planet; colony pictures live on Colonies cards.
        File pic = homeArt(c);
        game.putExtra(ClrActivity.EXTRA_SEAMLESS, true);
        if (pic != null) game.putExtra(ClrActivity.EXTRA_START_IMAGE, pic.getAbsolutePath());
        if (picked != null) {
            game.putExtra(ClrActivity.EXTRA_START_TITLE, picked.colony);
            StringBuilder sb = new StringBuilder();
            if (picked.day > 0) sb.append(c.getString(R.string.pd_c_day, picked.day));
            if (picked.colonists >= 0)
                sep(sb).append(c.getResources().getQuantityString(R.plurals.pd_c_colonists, picked.colonists, picked.colonists));
            if (sb.length() > 0) game.putExtra(StartCover.EXTRA_META, sb.toString());
            return;
        }
        if (m != null && m.colonyName != null) game.putExtra(ClrActivity.EXTRA_START_TITLE, HomeModel.displayName(c, m.colonyName));
        if (m != null && m.colonyName != null) {
            StringBuilder sb = new StringBuilder();
            String day = m.dayText(c);
            if (day != null) sb.append(day);
            if (m.colonists != null) sep(sb).append(HomeModel.colonistsText(c, m.colonists));
            if (m.biome != null) sep(sb).append(m.biome);
            if (sb.length() > 0) game.putExtra(StartCover.EXTRA_META, sb.toString());
        }
    }

    private static StringBuilder sep(StringBuilder sb) {
        return sb.length() > 0 ? sb.append("  \u00B7  ") : sb;
    }

    /** Home's art as a file the game can read (written once per app version). */
    private static File homeArt(Context c) {
        // The game is landscape: the landscape art, whichever way the phone is held on Home.
        File f = new File(c.getCacheDir(), "shared/start-cover-" + com.rimdroid.BuildConfig.VERSION_CODE
                + "-" + HomeBackground.current(c) + "-land.jpg");
        if (f.isFile()) return f;
        File dir = f.getParentFile();
        if (dir == null || !(dir.isDirectory() || dir.mkdirs())) return null;
        try {
            android.content.res.Configuration conf = new android.content.res.Configuration(c.getResources().getConfiguration());
            conf.orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            Context land = c.createConfigurationContext(conf);
            Bitmap b = BitmapFactory.decodeResource(land.getResources(), HomeBackground.art(land));
            if (b == null) return null;
            try (FileOutputStream out = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.JPEG, 90, out); }
            File[] old = dir.listFiles((d, n) -> n.startsWith("start-cover-") && !n.equals(f.getName()));
            if (old != null) for (File o : old) o.delete();
            return f;
        } catch (Throwable t) {
            Log.w("RimDroid/Seamless", "cannot write the start cover: " + t);
            f.delete();
            return null;
        }
    }
}
