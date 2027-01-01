package com.rimdroid;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Why a game of RimWorld 1.7 ended by itself. Android only sees "Aborting process." then, and
 * Player.log may end without a word (Dec 31, a game with 126 mods). Two others say more:
 *
 * the game, when an error nobody caught closes it: Crashes/crash-*.txt, the error first, then the
 * system, the modules and the log once more;
 *
 * and .NET, when it ends the game on its own, because code reached into memory that isn't its:
 * the error and every function it was in, but only to Android's log, where it is gone after a while.
 */
public final class CrashNote {
    private static final int HEAD = 32 * 1024;
    private static final long SAME_GAME = 120_000;   // the note and the log's last line are written within seconds

    private static final long SAME_MOMENT = 5_000;    // no game gets from its start to an error in less

    // "-v threadtime -v epoch":  1767232281.717 19996 23308 E DOTNET  : Fatal error.
    private static final Pattern LINE = Pattern.compile("\\s*(\\d+)\\.(\\d{3})\\d*\\s+(\\d+)\\s+\\d+\\s+E\\s+DOTNET\\s*: ?(.*)");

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

    /** What .NET said when it ended the game this log is from, "" if it didn't or Android's log doesn't have it any more. */
    public static String lastWords(File log) {
        Process p = null;
        try {
            p = new ProcessBuilder("logcat", "-d", "-b", "main", "-v", "threadtime", "-v", "epoch", "-s", "DOTNET:E").redirectErrorStream(true).start();
            try (InputStream in = p.getInputStream()) { return lastWords(new String(LogExporter.first(in, 16 * 1024 * 1024), StandardCharsets.UTF_8), log); }
        } catch (IOException e) {
            return "";
        } finally {
            if (p != null) p.destroy();
        }
    }

    /** The last game's lines, its first ones if there are too many: the error stands at the top. */
    static String lastWords(String logcat, File log) {
        StringBuilder words = new StringBuilder();
        String game = null;
        long at = 0;
        for (String line : logcat.split("\n")) {
            Matcher m = LINE.matcher(line);
            if (!m.matches()) continue;
            if (!m.group(3).equals(game)) words.setLength(0);
            game = m.group(3);
            at = Long.parseLong(m.group(1)) * 1000 + Long.parseLong(m.group(2));
            if (words.length() < HEAD) words.append(m.group(4)).append('\n');
        }
        // Nothing comes after them, and nothing may have come for minutes before. A log that goes on is a later game's.
        return at < log.lastModified() - SAME_MOMENT ? "" : words.toString().trim();
    }

    /** The error and where it was, on one line. */
    static String brief(String words) {
        StringBuilder s = new StringBuilder();
        for (String line : words.split("\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.equals("Fatal error.")) continue;
            s.append(s.length() > 0 ? " " : "").append(t);
            if (t.startsWith("at ") || s.length() > 300) break;
        }
        return s.length() > 400 ? s.substring(0, 400) : s.toString();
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
