package com.rimdroid.premium;

import android.content.Context;
import android.system.Os;
import android.util.Log;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * X10 (Dec 21): the per-chip off switch for our speedups. The phone list ({@link PhoneClasses},
 * phone-classes.json) may carry
 * <pre>"tricks": {"pacing": {"offFor": ["SM6225"]}, "bigcores": {"off": true}}</pre>
 * so a speedup that misbehaves on some chip can be stopped there within a day, without a new build.
 *
 * <p>The list can only turn things OFF. It names speedups, never environment values, and nothing in
 * it can switch one on or start a trial: that takes a build. Names this build doesn't know are
 * ignored, and so is anything that doesn't read. The instance's own environment field still wins.
 */
public final class Tricks {
    private static final String TAG = "RimDroid/Tricks";

    /** Even frame pacing (vulkan_wrapper.c). Off by default anyway. */
    public static final String PACING = "pacing";
    /** CPU hints and thread priority, ADPF (glfw_android.c). */
    public static final String ADPF = "adpf";
    /** Busy threads on the big cores (glfw_android.c). */
    public static final String BIG_CORES = "bigcores";
    /** The saved Vulkan pipeline cache (vulkan_wrapper.c). */
    public static final String PIPE_CACHE = "pipecache";
    /** Fewer frames above 60 when the phone says it will be warm soon (ClrActivity.heatTick). */
    public static final String HEAT = "heat";

    /** Sounds played from the game's mapped files instead of a copy (waylithaudio.c). */
    public static final String SOUNDS = "sounds";

    /** Big descriptor pools that start small and grow (vulkan_wrapper/growpool.h). */
    public static final String POOLS = "pools";

    /** Closing the .NET heap's holes after loads and in the background (clrhooks/HeapTidy.cs). */
    public static final String HEAP_TIDY = "heaptidy";

    /** Giving memory back while the player is in another app (clrhooks/AwayMemory.cs). */
    public static final String AWAY_MEMORY = "awaymemory";

    /** .NET's lists of every type's members, let go after a load (clrhooks/MemberLists.cs). */
    public static final String MEMBER_LISTS = "memberlists";

    /** Letting go of pictures nobody sees while the phone runs short, behind loading screens and in play (clrhooks/RoomGuard.cs). */
    public static final String ROOM_GUARD = "roomguard";

    /** The preset moved down, or Balanced suggested, by how this phone's games ran ({@link AutoPreset}). */
    public static final String AUTO_PRESET = "autopreset";

    /** What .NET measured about the game's code, kept for the next start ({@link KeptProfile}). */
    public static final String KEPT_PROFILE = "keptprofile";

    /** The engine's code compiled ahead on a thread of its own (clrhooks/FirstList.cs). */
    public static final String FIRST_LIST = "firstlist";

    /** Name in the list -> the variable whose "0" turns it off. tools/phoneclass has the same names. */
    private static final Map<String, String> ENV = new LinkedHashMap<>();
    static {
        ENV.put(PACING, "RIMVERSE_PACING");
        ENV.put(ADPF, "RIMVERSE_ADPF");
        ENV.put(BIG_CORES, "RIMVERSE_BIGCORES");
        ENV.put(PIPE_CACHE, "RIMVERSE_PIPECACHE");
        ENV.put(HEAT, "RIMVERSE_HEAT_FORECAST");
        ENV.put(SOUNDS, "RIMVERSE_MAPPED_SOUNDS");
        ENV.put(POOLS, "RIMVERSE_POOL_GROW");
        ENV.put(HEAP_TIDY, "RIMVERSE_HEAP_TIDY");
        ENV.put(AWAY_MEMORY, "RIMVERSE_AWAY_MEMORY");
        ENV.put(MEMBER_LISTS, "RIMVERSE_MEMBER_LISTS");
        ENV.put(ROOM_GUARD, "RIMVERSE_ROOM_GUARD");
        ENV.put(AUTO_PRESET, "RIMVERSE_AUTO_PRESET");   // read by nobody: the launcher asks isOff
        ENV.put(KEPT_PROFILE, "RIMVERSE_KEEP_PROFILE");
        ENV.put(FIRST_LIST, "RIMVERSE_FIRST_LIST");
    }

    private Tricks() {}

    /** The speedups the phone list turns off on this phone, by name; empty when there are none. */
    public static Set<String> off(Context c) {
        try { return off(PhoneClasses.json(c), android.os.Build.SOC_MODEL); }
        catch (RuntimeException e) { return Collections.emptySet(); }
    }

    /** The environment variable of a speedup: "0" is off for all of them. */
    static String variable(String trick) { return ENV.get(trick); }

    /** Whether the phone list turns this speedup off here, so it must not be offered or tried. */
    public static boolean isOff(Context c, String trick) { return off(c).contains(trick); }

    /**
     * Puts "0" in the environment for every speedup the list turns off here. Call before the runtime
     * starts and before the instance's environment field is applied, so that field still wins.
     */
    public static void applyOff(Context c) {
        Set<String> off = off(c);
        for (Map.Entry<String, String> e : ENV.entrySet()) {
            try {
                if (off.contains(e.getKey())) Os.setenv(e.getValue(), "0", true);
                else Os.unsetenv(e.getValue());
            } catch (android.system.ErrnoException x) {
                Log.w(TAG, e.getValue() + " not set: " + x);
            }
        }
        if (!off.isEmpty()) Log.i(TAG, "off for " + android.os.Build.SOC_MODEL + " (phone list): " + String.join(", ", off));
    }

    /** The known speedups this list turns off for this chip. Never throws on a list that doesn't read. */
    static Set<String> off(String listJson, String socModel) {
        Set<String> out = new TreeSet<>();
        if (listJson == null) return out;
        String soc = socModel == null ? "" : socModel.trim().toUpperCase(Locale.ROOT);
        JsonObject tricks;
        try { tricks = object(object(JsonParser.parseString(listJson)).get("tricks")); }
        catch (RuntimeException e) { return out; }
        for (String name : ENV.keySet()) {
            JsonObject t = object(tricks.get(name));
            if (isTrue(t.get("off")) || listed(t.get("offFor"), soc)) out.add(name);
        }
        return out;
    }

    private static boolean listed(JsonElement ids, String soc) {
        if (ids == null || !ids.isJsonArray()) return false;
        for (JsonElement id : ids.getAsJsonArray())
            if (id.isJsonPrimitive() && DeviceClass.socMatches(id.getAsString(), soc)) return true;
        return false;
    }

    private static boolean isTrue(JsonElement e) {
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() && e.getAsBoolean();
    }

    private static JsonObject object(JsonElement e) {
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }
}
