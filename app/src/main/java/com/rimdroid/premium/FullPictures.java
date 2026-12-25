package com.rimdroid.premium;

import android.content.Context;

import com.rimdroid.InstanceSettings;

/**
 * The map's pictures at the size the PC has them, as far as the phone's memory allows. libvulkan.so halves the big
 * ones (see vulkan_wrapper.c, "texture shrink"), which shows on the ground and the plants once the player zooms in
 * all the way. It keeps pictures whole up to this many MB, the ones that matter most first, and halves the rest, so
 * a long mod list can't fill the phone.
 */
public final class FullPictures {
    /** The variable libvulkan.so reads. */
    public static final String ENV = "RIMDROID_TEX_FULL_MB";
    /** The instance's environment field: MB to try, 0 = everything halved as before. */
    public static final String TEST = "RIMVERSE_FULL_PICTURES";

    /** Everything: ground, plants and the big building sheets. */
    static final int ALL = 320;
    /** Ground and plants, which make most of the difference up close. */
    static final int GROUND = 96;
    /** The ground, and a few plants. */
    static final int LITTLE = 48;

    private FullPictures() {}

    public static int budgetMb(Context c, int tier, boolean converted, String test) {
        return budget(DeviceResults.ramGb(c), tier, converted, test);
    }

    /**
     * {@code converted}: this phone's graphics chip can't read the PC's pictures, every one is made anew while the
     * game loads. Whole ones would take four times as long there.
     */
    static int budget(int ramGb, int tier, boolean converted, String test) {
        if (test != null) {
            try { return Math.max(0, Math.min(2048, Integer.parseInt(test.trim()))); }
            catch (NumberFormatException ignored) { }
        }
        // "Smaller pictures", also after a game the phone closed for memory and in a light start.
        if (tier == InstanceSettings.TEX_ULTRA || converted) return 0;
        return ramGb >= 12 ? ALL : ramGb >= 8 ? GROUND : ramGb >= 6 ? LITTLE : 0;
    }
}
