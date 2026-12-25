package com.rimdroid.premium;

import android.content.Context;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * How strong this phone is for RimWorld, from what Android tells any app: the chip and the memory.
 * X8 (Dec 19): the chip's class comes from the phone list, phone-classes.json ({@link PhoneClasses}:
 * rimverse.app's copy or the APK's), built from public benchmark scores and tuned weekly from beta
 * runs (tools/phoneclass/make_phone_classes.py). A chip the list doesn't name uses the rules below. Only used to pick a lighter default (PerfPreset: a phone that isn't a
 * current flagship starts on Battery, 30 fps, until the player picks a preset) and for the
 * "Copy phone + FPS" line testers paste in Discord (Dec 19: the first outside tester called the
 * game "super laggy" on an unknown phone and left).
 *
 * Memory decides first: 6 GB or less is LOW, and HIGH needs 8 GB (the list's "ram" can move both).
 *
 * <p>Built-in rules for chips the list doesn't name:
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
    /** Where the class came from, for "Copy phone + FPS": "list v3" or "rules". */
    private static String source = "rules";

    private DeviceClass() {}

    /** Android tells the chip's model from version 12 on; "" before. */
    public static String soc() {
        return android.os.Build.VERSION.SDK_INT >= 31 ? android.os.Build.SOC_MODEL : "";
    }

    public static synchronized int get(Context c) {
        if (cached >= 0) return cached;
        int ram = DeviceResults.ramGb(c);
        String soc = soc();
        String s = soc == null ? "" : soc.trim().toUpperCase(Locale.ROOT);
        int lowRam = 6, highRam = 8;
        int k = -1;
        try {
            String text = PhoneClasses.json(c);
            if (text != null) {
                JSONObject list = new JSONObject(text);
                JSONObject r = list.optJSONObject("ram");
                if (r != null) {
                    lowRam = r.optInt("lowMaxGb", lowRam);
                    highRam = r.optInt("highMinGb", highRam);
                }
                k = fromList(list, s);
                if (k >= 0) source = "list v" + list.optLong("version", 0);
            }
        } catch (Exception e) {
            Log.w("RimDroid/DeviceClass", "phone list unreadable, using the rules: " + e);
            k = -1;
        }
        if (k < 0) {
            source = "rules";
            boolean flagship = false, entry = false;
            for (String f : FLAGSHIP) if (s.startsWith(f)) { flagship = true; break; }
            for (String f : ENTRY) if (s.startsWith(f)) { entry = true; break; }
            k = entry ? LOW : flagship ? HIGH : MID;
        }
        if (ram > 0 && ram <= lowRam) k = LOW;
        else if (k == HIGH && ram > 0 && ram < highRam) k = MID;
        cached = k;
        Log.i("RimDroid/DeviceClass", "class " + name(k) + " (" + source + ", chip " + soc + ", " + ram + " GB)");
        return cached;
    }

    /**
     * The class the list gives this chip, or -1 when it isn't listed. An id matches the chip exactly
     * or as its start ("SM8650" for "SM8650P"), but not a longer name ("TENSOR" is not "TENSOR G9");
     * the longest matching id wins.
     */
    static int fromList(JSONObject list, String soc) {
        if (soc.isEmpty()) return -1;
        JSONArray chips = list.optJSONArray("chips");
        if (chips == null) return -1;
        int best = -1, bestLen = 0;
        for (int i = 0; i < chips.length(); i++) {
            JSONObject chip = chips.optJSONObject(i);
            if (chip == null) continue;
            int k = parse(chip.optString("class", ""));
            JSONArray ids = chip.optJSONArray("soc");
            if (k < 0 || ids == null) continue;
            for (int j = 0; j < ids.length(); j++) {
                String id = ids.optString(j, "").trim();
                if (id.length() <= bestLen || !socMatches(id, soc)) continue;
                best = k;
                bestLen = id.length();
            }
        }
        return best;
    }

    /** Whether a list id names this chip (upper case): exactly, or as its start but not of a longer name. */
    static boolean socMatches(String id, String soc) {
        id = id.trim().toUpperCase(Locale.ROOT);
        if (id.isEmpty() || !soc.startsWith(id)) return false;
        return soc.length() == id.length() || soc.charAt(id.length()) != ' ';
    }

    static int parse(String s) {
        switch (s.toLowerCase(Locale.ROOT)) {
            case "high": return HIGH;
            case "mid": return MID;
            case "low": return LOW;
            default: return -1;
        }
    }

    /** "list v3" when the phone list named this chip, else "rules". */
    public static synchronized String source() { return source; }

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
        sb.append(" · class ").append(name(get(c))).append(" (").append(source()).append(')');
        String preset = PerfPreset.effective(c);
        sb.append(" · ").append(preset).append(PerfPreset.autoPicked() ? " (auto)" : "");
        java.util.Set<String> off = Tricks.off(c);
        if (!off.isEmpty()) sb.append(" · off by list: ").append(String.join(", ", off));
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
