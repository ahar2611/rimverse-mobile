package com.rimdroid;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * What RimWorld 1.7 writes down itself when an error closes it: Crashes/crash-*.txt, the error
 * first, then the system, the modules and the log once more. Android only sees "Aborting
 * process." then, and Player.log may end without a word (Dec 31, a game with 126 mods).
 */
public final class CrashNote {
    private static final int HEAD = 32 * 1024;
    private static final long SAME_GAME = 120_000;   // the note and the log's last line are written within seconds

    private static final long SAME_MOMENT = 5_000;    // no game gets from its start to an error in less

    private CrashNote() {}

    /** The newest one in the game's user folder, or null. */
    public static File newest(File userDir) {
        File[] all = new File(userDir, "Crashes").listFiles((d, n) -> n.startsWith("crash-") && n.endsWith(".txt"));
        File newest = null;
        if (all != null) for (File f : all) if (newest == null || f.lastModified() > newest.lastModified()) newest = f;
        return newest;
    }

    /** The error that closed the game this log is from, "" if it wrote none down. */
    public static String error(File userDir, File log) {
        File f = newest(userDir);
        if (f == null || !log.isFile() || Math.abs(f.lastModified() - log.lastModified()) > SAME_GAME) return "";
        // Started again at once and closed again at once: the note is the game before's then, as old as that one's log.
        File before = new File(log.getParentFile(), "Player-prev.log");
        return before.isFile() && !before.equals(log) && f.lastModified() <= before.lastModified() + SAME_MOMENT ? "" : top(f);
    }

    /** A note's first part, up to the error's last line. */
    static String top(File f) {
        try (InputStream in = Files.newInputStream(f.toPath())) {
            byte[] b = new byte[HEAD];
            int n = 0;
            for (int got; n < b.length && (got = in.read(b, n, b.length - n)) > 0;) n += got;
            String s = new String(b, 0, n, StandardCharsets.UTF_8);
            if (s.startsWith("\uFEFF")) s = s.substring(1);
            int end = s.indexOf("\n== System ==");
            return (end < 0 ? s : s.substring(0, end)).trim();
        } catch (IOException e) {
            return "cannot read " + f.getName() + ": " + e;
        }
    }
}
