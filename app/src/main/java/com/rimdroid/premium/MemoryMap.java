package com.rimdroid.premium;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the game's memory is made of: every piece of /proc/self/smaps under its owner's name (C memory, the
 * graphics driver, libraries, ...), how much of it is in memory and how much the phone has pushed into its swap.
 * The two totals in the "memory:" line can't say that, and what fills a PC's memory isn't what fills a phone's.
 * Reading it takes a weak phone a few tenths of a second, so only Rimverse Test does, once a minute.
 */
public final class MemoryMap {
    private MemoryMap() {}

    /** One line, biggest owner first: "memory map: unnamed 512+210, C memory 140+60, ... MB (in memory + in swap)"; null when it can't be read. */
    public static String read() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/smaps"), 1 << 16)) { return line(r); }
        catch (IOException | RuntimeException e) { return null; }
    }

    static String line(BufferedReader r) throws IOException {
        Map<String, long[]> sums = new HashMap<>();
        long[] now = null;
        long big = 0;   // in pages of 2 MB (AnonHugePages), only where .NET asked for them: DOTNET_BigPages
        for (String l; (l = r.readLine()) != null; ) {
            if (l.isEmpty()) continue;
            char c = l.charAt(0);
            if (c >= '0' && c <= '9' || c >= 'a' && c <= 'f') {   // "7f12-7f34 rw-p 0000 00:00 0   name"; the numbers' names start with a capital
                String[] p = l.trim().split(" +", 6);
                now = sums.computeIfAbsent(owner(p.length > 5 ? p[5] : "", p.length > 1 ? p[1] : ""), k -> new long[2]);
            } else if (now != null) {
                if (l.startsWith("Pss:")) now[0] += kb(l);
                else if (l.startsWith("SwapPss:")) now[1] += kb(l);
                else if (l.startsWith("AnonHugePages:")) big += kb(l);
            }
        }
        List<Map.Entry<String, long[]>> all = new ArrayList<>(sums.entrySet());
        all.sort((a, b) -> Long.compare(b.getValue()[0] + b.getValue()[1], a.getValue()[0] + a.getValue()[1]));
        StringBuilder s = new StringBuilder("memory map:");
        long in = 0, out = 0;
        for (Map.Entry<String, long[]> e : all) {
            long[] v = e.getValue();
            in += v[0]; out += v[1];
            if (v[0] + v[1] >= 1024) s.append(String.format(Locale.US, " %s %d+%d,", e.getKey(), v[0] >> 10, v[1] >> 10));
        }
        s.append(String.format(Locale.US, " all %d+%d MB (in memory + in swap)", in >> 10, out >> 10));
        if (big > 0) s.append(String.format(Locale.US, ", %d MB of it in big pages", big >> 10));
        return s.toString();
    }

    /** Whose memory a piece is, by the name Android gives it. .NET doesn't name its own: "unnamed", its compiled code "unnamed code". */
    static String owner(String name, String access) {
        if (name.isEmpty()) return access.contains("x") ? "unnamed code" : "unnamed";
        if (name.startsWith("[anon:")) {
            if (name.startsWith("[anon:scudo") || name.startsWith("[anon:libc_malloc") || name.startsWith("[anon:GWP")) return "C memory";
            if (name.startsWith("[anon:dalvik")) return "Java";
            if (name.startsWith("[anon:stack") || name.startsWith("[anon:thread")) return "stacks";
            if (name.startsWith("[anon:.bss")) return "libraries' own";
            int end = name.indexOf(':', 6);
            return name.substring(6, end > 0 ? end : name.endsWith("]") ? name.length() - 1 : name.length());
        }
        if (name.startsWith("[heap")) return "C memory";
        if (name.startsWith("[stack")) return "stacks";
        if (name.startsWith("/dev/kgsl") || name.startsWith("/dev/mali") || name.startsWith("/dev/pvr") || name.startsWith("/dev/dri")
                || name.contains("dmabuf") || name.startsWith("/dev/ion")) return "graphics";
        if (name.startsWith("/memfd:")) return "memfd " + name.substring(7).replace(" (deleted)", "");
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".dll")) return "C# files";
        if (n.endsWith(".so") || n.contains(".so.") || n.endsWith(".apk")) return "libraries";
        if (n.endsWith(".oat") || n.endsWith(".odex") || n.endsWith(".art") || n.endsWith(".vdex") || n.endsWith(".jar") || n.startsWith("/memfd:jit")) return "Java";
        if (n.startsWith("/dev/")) return "other devices";
        return "other files";
    }

    private static long kb(String line) {
        long v = 0;
        for (int i = line.indexOf(':') + 1; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c >= '0' && c <= '9') v = v * 10 + c - '0';
            else if (v > 0) break;
        }
        return v;
    }
}
