package com.rimdroid.game;

import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Precompiled (ReadyToRun) copies of the game's assemblies, a test of weaker phones' stutter
 * (2026-12-19): RimWorld 1.7's assemblies are IL only, so every method is JIT-compiled the first
 * time it runs, while the framework comes precompiled. tools/rimworld17/r2r_game.sh compiles the
 * game's assemblies (as the launcher has patched them) with crossgen2 into {@code <game>/r2r/},
 * each with a stamp; while the instance's environment field holds {@code RIMVERSE_R2R=1}, the
 * runtime is given those copies instead of the IL files, one by one, but only while the stamp still
 * matches the file in the game folder. The game folder itself is never changed: deleting r2r/ or
 * the switch puts everything back. RimWorld.dll (the entry assembly, started by its path) stays IL;
 * it is a small launcher of the rest.
 *
 * Open question for the test: an assembly's Location now points into r2r/; game code that finds its
 * folders from Assembly.Location rather than AppContext.BaseDirectory would look in the wrong place.
 *
 * Stamp {@code <name>.stamp}: "size mtimeMs sha256" of the IL file the copy was compiled from. The
 * size and time are a fast path; when they differ the file is hashed, and on a match the stamp
 * takes the new time (a copy pulled off the phone and back does not keep its time).
 */
final class PrecompiledGame {
    private static final String TAG = "RimDroid/r2r";
    static final String DIR = "r2r";

    private PrecompiledGame() {}

    /** The switch: RIMVERSE_R2R=1 in the instance's environment field. */
    static boolean wanted(GameInstance gi) {
        try {
            String raw = gi.settings().getEnvVars();
            if (raw == null) return false;
            for (String token : raw.trim().split("\\s+"))
                if (token.equals("RIMVERSE_R2R=1")) return true;
        } catch (Exception ignored) { }
        return false;
    }

    /** The precompiled copy of {@code il} to load instead, or null to load {@code il} itself. */
    static File pick(File il, File dir) {
        // The entry assembly is started by its path in the game folder (ClrActivity); a second
        // RimWorld.dll of another path in the TPA would be a second copy of it.
        if (il.getName().equalsIgnoreCase("RimWorld.dll")) return null;
        File copy = new File(dir, il.getName());
        File stamp = new File(dir, il.getName() + ".stamp");
        if (!copy.isFile() || !stamp.isFile()) return null;
        try {
            String[] s = new String(Files.readAllBytes(stamp.toPath()), StandardCharsets.UTF_8).trim().split("\\s+");
            if (s.length < 3) return null;
            long size = Long.parseLong(s[0]), mtime = Long.parseLong(s[1]);
            if (size != il.length()) { Log.i(TAG, il.getName() + ": changed since it was precompiled (size)"); return null; }
            if (mtime == il.lastModified()) return copy;
            String hash = sha256(il);
            if (!hash.equalsIgnoreCase(s[2])) { Log.i(TAG, il.getName() + ": changed since it was precompiled"); return null; }
            Files.write(stamp.toPath(), (size + " " + il.lastModified() + " " + hash + "\n").getBytes(StandardCharsets.UTF_8));
            return copy;
        } catch (Exception e) {
            Log.w(TAG, il.getName() + ": stamp not read: " + e);
            return null;
        }
    }

    static String sha256(File f) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            try (InputStream in = new FileInputStream(f)) {
                for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
