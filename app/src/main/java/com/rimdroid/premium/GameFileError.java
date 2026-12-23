package com.rimdroid.premium;

/**
 * Why a game file the player picked didn't install, from the installer's own message. Those are in
 * English, for the classic screens and the log; the setup page says it in the player's language.
 */
enum GameFileError {
    /** Another app's zip, a mod, an expansion on its own, RimWorld for Windows or Mac. */
    NO_GAME,
    /** RimWorld is in there, but parts of the base game are missing. */
    PARTS_MISSING,
    /** Not readable as an archive: broken, or its copy or download stopped halfway. */
    DAMAGED,
    /** Anything else: the installer's message is shown as it is. */
    OTHER;

    static GameFileError of(String message) {
        String m = message == null ? "" : message;
        String l = m.toLowerCase(java.util.Locale.ROOT);
        if (m.contains("INCOMPLETE")) return PARTS_MISSING;
        // One expansion's installer out of several: the message names it, so it stays.
        if (m.startsWith("Could not add ")) return OTHER;
        if (m.startsWith("RimWorldLinux not found") || m.startsWith("No RimWorld game files")
                || m.startsWith("Not a GOG installer") || m.startsWith("No .sh installers found")
                || m.contains("no game payload found")) return NO_GAME;
        if (l.contains("opening zip file") || l.contains("not a zip archive") || l.contains("truncated")
                || l.contains("unexpected end of") || l.contains("end header") || l.contains("zip file is empty")
                || l.contains("central directory") || l.contains("invalid stored block")
                || l.contains("invalid distance") || l.contains("invalid block type") || l.contains("invalid code")
                || l.contains("crc")) return DAMAGED;
        return OTHER;
    }

    /** The message as the start of a sentence that goes on: without its own full stop. */
    static String open(String message) {
        String m = message.trim();
        while (m.endsWith(".") && !m.endsWith("..")) m = m.substring(0, m.length() - 1).trim();
        return m;
    }
}
