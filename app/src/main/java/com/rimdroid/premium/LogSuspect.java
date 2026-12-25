package com.rimdroid.premium;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The mod a game log names, for the first game of "Find the mod" (L17). The same rule as our Discord bot's: in
 * each error, the first line that isn't the game's own code. No Android here: unit-tested.
 */
final class LogSuspect {
    private static final Pattern TIMED = Pattern.compile("^\\d{4}-\\d\\d-\\d\\d [\\d:.]+\\s+(\\w+)");
    private static final Pattern EXCEPTION = Pattern.compile("^(?:Exception: |Error while )?(?:\\w+\\.)*\\w*Exception: ");
    private static final Pattern MOD_CLASS = Pattern.compile("instantiating a mod of type ([\\w.+]+)");
    private static final Pattern FRAME = Pattern.compile("^\\s+at (?:\\(wrapper [^)]*\\) )?\\.?([\\w.+`<>|\\[\\]]+)\\(");
    private static final Pattern HARMLESS = Pattern.compile(
            "Steamworks|SteamAPI|field injection|Prepare Carefully\\]|Translation data|rimworldgame\\.com|GpuCrash|native displays",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern OWN = Pattern.compile(
            "^(System|Verse|RimWorld|RimWorldWaylith|RimWorldMobileUI|Waylith|HarmonyLib|MonoMod|Microsoft|StartupHook|Unity\\w*|Ludeon|LudeonTK)\\b");

    private LogSuspect() {}

    /**
     * The one mod that all errors with mod code in them point to; null when none does, or several.
     * @param mods which mod a code file belongs to, by its name in lower case without ".dll"; one that several
     *             mods bring must not be in it
     */
    static String find(BufferedReader log, Map<String, String> mods) throws IOException {
        Set<String> named = new HashSet<>();
        boolean looking = false;
        for (String line; (line = log.readLine()) != null; ) {
            if (line.length() > 2000) line = line.substring(0, 2000);
            Matcher timed = TIMED.matcher(line);
            boolean at = timed.find(), error = at && ("ERROR".equals(timed.group(1)) || "FATAL".equals(timed.group(1)));
            Matcher type = MOD_CLASS.matcher(line);
            if (type.find()) {
                String mod = of(type.group(1), mods);
                if (mod != null) named.add(mod);
                looking = mod == null;
                continue;
            }
            // An error's second line can start with "Exception: " too: still the same error.
            if (error || !at && !looking && EXCEPTION.matcher(line).find()) {
                looking = !HARMLESS.matcher(line).find();
                continue;
            }
            if (at) { looking = false; continue; }
            if (!looking) continue;
            Matcher frame = FRAME.matcher(line);
            if (!frame.find() || OWN.matcher(frame.group(1)).find()) continue;
            String mod = of(frame.group(1), mods);
            if (mod != null) named.add(mod);
            looking = false;
        }
        return named.size() == 1 ? named.iterator().next() : null;
    }

    /** "VanillaGravshipExpanded.GravshipsMod..ctor" is in VanillaGravshipExpanded.dll; "A.B.Class" may be in A.B.dll or A.dll. */
    private static String of(String code, Map<String, String> mods) {
        String name = code.toLowerCase(Locale.ROOT);
        for (int dot = name.lastIndexOf('.'); dot > 0; dot = name.lastIndexOf('.', dot - 1)) {
            String mod = mods.get(name.substring(0, dot));
            if (mod != null) return mod;
        }
        return null;
    }
}
