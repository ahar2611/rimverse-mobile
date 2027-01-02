package com.rimdroid.game;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * RimUnity, a library that mods bring along inside themselves (seen in Nivarian Race, 3624805128). Its loader
 * (RimUnity.Embedded.dll) takes the folder RimUnityRuntime next to it only when each file there has the SHA-256 that
 * runtime.json names, and runtime.json only when it has the SHA-256 the loader carries. The launcher makes every mod's DLLs
 * ready for the phone's .NET, so they differ, and the loader said "Embedded runtime failed; check dependencies and
 * packaging": the mod's things were in the game without any of its code. Both are written again for the files as they are
 * now, the way Lunar's seals are ({@link DotnetEngine}). The mods' own DLLs are called X.rimunity there, so that the game
 * doesn't load them too early; they need the same checks as any DLL (2027-01-01).
 */
final class RimUnityFiles {
    private static final String TAG = "RimDroid/dotnet";
    static final String LOADER = "RimUnity.Embedded.dll", CODE = ".rimunity";

    private static final Pattern DLL = Pattern.compile("\"([^\"\\\\]+\\.dll)\"\\s*:\\s*\"([0-9A-Fa-f]{64})\"");

    private RimUnityFiles() {}

    /** The list of the files that belong to this loader; it need not be there. */
    static File list(File loader) { return new File(new File(loader.getParentFile().getParentFile(), "RimUnityRuntime"), "runtime.json"); }

    /** Looks after every loader among the mods' assemblies; {@code work}: the ones that were new or changed at this start. */
    static void reseal(List<File> all, List<File> work, CheckedFiles checked) {
        for (File f : all) {
            if (!f.getName().equals(LOADER)) continue;
            File list = list(f);
            if (!list.isFile()) continue;   // the kind that carries its files inside
            boolean known = checked.known(list);
            String folder = list.getParent() + File.separator;
            for (File w : work) known &= !w.equals(f) && !w.getPath().startsWith(folder);
            if (known) continue;
            try {
                if (reseal(f)) Log.i(TAG, f.getPath() + ": RimUnity's list of files written again for the patched ones");
                checked.done(f);
                checked.done(list);
            } catch (IOException | RuntimeException | NoSuchAlgorithmException e) {   // the next start tries again
                Log.w(TAG, "cannot write RimUnity's list again for " + f.getPath() + ": " + e);
            }
        }
    }

    /** True if something had to be written. */
    static boolean reseal(File loader) throws IOException, NoSuchAlgorithmException {
        File list = list(loader);
        byte[] dll = Files.readAllBytes(loader.toPath());
        int seal = seal(dll);
        if (seal < 0) return false;   // another loader than the one known here: left as it came
        String was = new String(Files.readAllBytes(list.toPath()), StandardCharsets.ISO_8859_1);   // byte for byte
        StringBuilder text = new StringBuilder(was);
        String root = list.getParentFile().getCanonicalPath() + File.separator;
        for (Matcher m = DLL.matcher(was); m.find(); ) {
            File f = new File(list.getParentFile(), m.group(1));
            if (f.getCanonicalPath().startsWith(root) && f.isFile()) text.replace(m.start(2), m.end(2), sha256(Files.readAllBytes(f.toPath())));
        }
        byte[] now = text.toString().getBytes(StandardCharsets.ISO_8859_1);
        byte[] sum = sha256(now).getBytes(StandardCharsets.US_ASCII);
        boolean same = true;
        for (int i = 0; i < sum.length; i++) same &= dll[seal + i] == sum[i];
        if (same && was.contentEquals(text)) return false;
        DotnetPatcher.put(list, now, false);
        System.arraycopy(sum, 0, dll, seal, sum.length);
        DotnetPatcher.put(loader, dll, false);
        return true;
    }

    /** Where the loader holds the list's SHA-256: a resource of 64 capital hex digits, its length in front. -1 unless there is just one. */
    static int seal(byte[] b) {
        int found = -1;
        for (int i = 4; i + 64 <= b.length; i++) {
            if (b[i - 4] != 64 || b[i - 3] != 0 || b[i - 2] != 0 || b[i - 1] != 0) continue;
            int n = 0;
            while (n < 64 && (b[i + n] >= '0' && b[i + n] <= '9' || b[i + n] >= 'A' && b[i + n] <= 'F')) n++;
            if (n < 64) continue;
            if (found >= 0) return -1;
            found = i;
        }
        return found;
    }

    private static String sha256(byte[] b) throws NoSuchAlgorithmException {
        StringBuilder sb = new StringBuilder(64);
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) sb.append(String.format(Locale.ROOT, "%02X", x));
        return sb.toString();
    }
}
