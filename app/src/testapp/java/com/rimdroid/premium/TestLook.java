package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.LauncherPreferences;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * What a start of the phone test looks like: RIMVERSE_TEST_SIZE=85 draws the game at 85 percent of the screen,
 * RIMVERSE_TEST_PRESET=smooth plays on that preset, both as if a player had chosen them. Without the words it is
 * the app's own choice again. RIMVERSE_TEST_PICTURE=1 (TestRun) takes pictures, which go to the results here.
 */
final class TestLook {
    private static final String SIZE = "render_scale_pct";   // LauncherPreferences, a copy without its own value uses it

    private TestLook() {}

    /** Before the game's process starts and reads the settings, so written out at once. */
    @SuppressWarnings("ApplySharedPref")
    static String set(String env) {
        String size = TestRun.word(env, "RIMVERSE_TEST_SIZE"), preset = TestRun.word(env, "RIMVERSE_TEST_PRESET");
        SharedPreferences.Editor e = LauncherPreferences.requireSingleton().getSharedPrefs().edit();
        if (size == null) e.remove(SIZE); else e.putInt(SIZE, Integer.parseInt(size));
        if (preset == null) e.remove(PerfPreset.KEY); else e.putString(PerfPreset.KEY, preset);
        e.commit();
        return (size == null ? "The app's own size" : size + " % of the screen") + ", " + (preset == null ? "the phone's own preset" : preset);
    }

    static void forgetPictures(Context c) {
        File[] all = TestRun.pictureDir(c).listFiles((dir, name) -> name.endsWith(".png"));
        if (all != null) for (File f : all) if (!f.delete()) Log.w("RimverseTest", "still there: " + f);
    }

    /** Next to lab-result.txt: picture-CHECK-START-map.png and so on. */
    static void keepPictures(Context c, int check, int start) {
        File to = c.getExternalFilesDir(null);
        File[] all = TestRun.pictureDir(c).listFiles((dir, name) -> name.endsWith(".png"));
        if (to == null || all == null) return;
        for (File f : all) try {
            Files.copy(f.toPath(), new File(to, "picture-" + check + "-" + start + "-" + f.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING);
            Files.delete(f.toPath());
        } catch (IOException e) {
            Log.w("RimverseTest", "picture not kept: " + e);
        }
    }
}
