package com.rimdroid.premium;

import android.content.Context;

import java.util.Locale;

/**
 * How strong this phone is for RimWorld, from what Android tells any app: the chip, the memory and
 * the GPU's texture support. Only used to pick a lighter default (PerfPreset: a phone that isn't a
 * current flagship starts on Battery, 30 fps, until the player picks a preset) and for the
 * "Copy phone + FPS" line testers paste in Discord (Dec 19: the first outside tester called the
 * game "super laggy" on an unknown phone and left).
 *
 * <ul>
 * <li>HIGH: a flagship chip (Snapdragon 8 Gen 1 and newer, Dimensity 9000 and newer, Exynos 2200 and
 *     newer) with 8 GB or more.</li>
 * <li>LOW: 6 GB or less, or an entry chip (Snapdragon 4 / 6 series, Helio).</li>
 * <li>MID: everything else (Snapdragon 7, Dimensity 7000 / 8000, Exynos 1x80, Tensor...).</li>
 * </ul>
 */
public final class DeviceClass {
    public static final int LOW = 0, MID = 1, HIGH = 2;

    /** Chip model prefixes (Build.SOC_MODEL) that count as flagship. */
    private static final String[] FLAGSHIP = {
            // Snapdragon 8 Gen 1 .. 8 Elite Gen 5, 8s Gen 3 / Gen 4
            "SM8450", "SM8475", "SM8550", "SM8635", "SM8650", "SM8735", "SM8750", "SM8845", "SM8850",
            // Dimensity 9000 .. 9500
            "MT6983", "MT6985", "MT6989", "MT6991", "MT6993",
            // Exynos 2200 / 2400 / 2500
            "S5E9925", "S5E9945", "S5E9955",
    };

    /**
     * Entry chips that count as LOW whatever the memory: Snapdragon 4 / 6 series and 6xx (SM4xxx,
     * SM6xxx), Helio (MT676x/MT678x). Dec 19: a Redmi Note 12 (Snapdragon 4 Gen 1 or 685) swung
     * between 7 and 100 fps at 1x.
     */
    private static final String[] ENTRY = { "SM4", "SM6", "MT676", "MT678" };

    private static int cached = -1;

    private DeviceClass() {}

    public static synchronized int get(Context c) {
        if (cached >= 0) return cached;
        int ram = DeviceResults.ramGb(c);
        String soc = android.os.Build.SOC_MODEL;
        boolean flagship = false, entry = false;
        if (soc != null) {
            String s = soc.toUpperCase(Locale.ROOT);
            for (String f : FLAGSHIP) if (s.startsWith(f)) { flagship = true; break; }
            for (String f : ENTRY) if (s.startsWith(f)) { entry = true; break; }
        }
        if (entry || (ram > 0 && ram <= 6)) cached = LOW;
        else if (flagship) cached = HIGH;
        else cached = MID;
        return cached;
    }

    public static String name(int k) { return k == HIGH ? "high" : k == LOW ? "low" : "mid"; }

    /**
     * One line for Discord: app, phone, chip, GPU, memory, Android, the preset in force, whether the
     * game's textures are converted for this GPU, and the last colony session's frame rate.
     */
    public static String summary(Context c) {
        StringBuilder sb = new StringBuilder("Rimverse ");
        sb.append(com.rimdroid.BuildConfig.VERSION_NAME.replace("-mobile", ""));
        sb.append(" · ").append(cap(android.os.Build.MANUFACTURER)).append(' ').append(android.os.Build.MODEL);
        sb.append(" · ").append(DeviceResults.chip());
        String gpu = DeviceResults.gpu();
        if (gpu != null) sb.append(" · ").append(gpu);
        int ram = DeviceResults.ramGb(c);
        if (ram > 0) sb.append(" · ").append(ram).append(" GB");
        sb.append(" · Android ").append(android.os.Build.VERSION.RELEASE);
        sb.append(" · class ").append(name(get(c)));
        String preset = PerfPreset.effective(c);
        sb.append(" · ").append(preset).append(PerfPreset.autoPicked() ? " (auto)" : "");
        try {
            int bc = com.rimdroid.game.TextureCache.gpuBc();
            if (bc == 0) sb.append(" · textures converted");
        } catch (Throwable ignored) { }
        String last = DeviceResults.lastGame();
        sb.append(" · ").append(last != null ? last : "no game yet");
        return sb.toString();
    }

    private static String cap(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
