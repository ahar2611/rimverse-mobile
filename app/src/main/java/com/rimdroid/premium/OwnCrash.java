package com.rimdroid.premium;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An error the game catches itself: it writes it into its own log and ends with an exit code, so Android has
 * nothing to tell about it (Dec 27: a phone where the sound library didn't start). What that log says, short
 * enough for a crash report and the same for every phone with the same error. No Android here: unit-tested.
 */
final class OwnCrash {
    /** The error stands at the very end of the log; this much of it is enough. */
    static final int TAIL = 256 * 1024;

    private static final String MARK = "=== CRASH ===";
    private static final Pattern ERROR = Pattern.compile("\\s*(?:Crash report written to: [^\\n]*\\n\\s*)?");
    /** How every entry of the game's log starts: "2026-12-27 20:14:03.512 ". */
    private static final Pattern NEXT = Pattern.compile("^\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3} ", Pattern.MULTILINE);

    private OwnCrash() {}

    /** The error in the end of the game's log ({@link LoadFailure} takes it apart), or null when there is none. */
    static LoadFailure in(String log) {
        int at = log == null ? -1 : log.lastIndexOf(MARK);
        if (at < 0) return null;
        String s = log.substring(at + MARK.length());
        Matcher m = ERROR.matcher(s);
        if (m.lookingAt()) s = s.substring(m.end());
        m = NEXT.matcher(s);
        if (m.find()) s = s.substring(0, m.start());
        LoadFailure f = new LoadFailure(s);
        return f.where().isEmpty() ? null : f;
    }
}
