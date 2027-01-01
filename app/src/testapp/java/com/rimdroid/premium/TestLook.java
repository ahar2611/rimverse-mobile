package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.AppStorage;
import com.rimdroid.InstanceSettings;
import com.rimdroid.LauncherPreferences;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * What a start of the phone test looks like: RIMVERSE_TEST_SIZE=85 draws the game at 85 percent of the screen,
 * RIMVERSE_TEST_PRESET=smooth plays on that preset, both as if a player had chosen them. Without the words it is
 * the app's own choice again. RIMVERSE_TEST_PICTURES=smallest is the setting for phones with little memory. RIMVERSE_TEST_PICTURE=1 (TestRun) takes pictures, which go to the results here.
 */
final class TestLook {
    private static final String SIZE = "render_scale_pct";   // LauncherPreferences, a copy without its own value uses it
    private static final String WAS = "test_pictures_were";

    private TestLook() {}

    /** Before the game's process starts and reads the settings, so written out at once. */
    @SuppressWarnings("ApplySharedPref")
    static String set(String env) {
        String size = TestRun.word(env, "RIMVERSE_TEST_SIZE"), preset = TestRun.word(env, "RIMVERSE_TEST_PRESET");
        SharedPreferences.Editor e = LauncherPreferences.requireSingleton().getSharedPrefs().edit();
        if (size == null) e.remove(SIZE); else e.putInt(SIZE, Integer.parseInt(size));
        if (preset == null) e.remove(PerfPreset.KEY); else e.putString(PerfPreset.KEY, preset);
        e.commit();
        boolean small = "smallest".equals(TestRun.word(env, "RIMVERSE_TEST_PICTURES"));
        pictures(small);
        return (small ? "The smallest pictures, " : "") + (size == null ? "The app's own size" : size + " % of the screen") + ", " + (preset == null ? "the phone's own preset" : preset);
    }

    /** The game's pictures as small as they get, and after that start as they were: the app decides their size only once. */
    @SuppressWarnings("ApplySharedPref")
    private static void pictures(boolean smallest) {
        InstanceSettings is = new InstanceSettings(AppStorage.DEFAULT_INSTANCE_NAME);
        SharedPreferences p = LauncherPreferences.requireSingleton().getSharedPrefs();
        int now = is.getTexTier(), was = p.getInt(WAS, -1);
        if (smallest && was < 0) {
            p.edit().putInt(WAS, now).commit();
            is.setTexTier(InstanceSettings.TEX_ULTRA);
        } else if (!smallest && was >= 0) {
            is.setTexTier(was);
            p.edit().remove(WAS).commit();
        }
        p.edit().commit();   // setTexTier only asks for it, and the game's process reads the file
    }

    /** False when the phone has the smallest pictures anyway, as those with 4 GB do. */
    static boolean canShrinkPictures() {
        return new InstanceSettings(AppStorage.DEFAULT_INSTANCE_NAME).getTexTier() != InstanceSettings.TEX_ULTRA;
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
