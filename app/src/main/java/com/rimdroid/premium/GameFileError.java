package com.rimdroid.premium;

/**
 * Why a game file the player picked didn't install, from the installer's own message. Those are in
 * English, for the classic screens and the log; the setup page says it in the player's language.
 */
enum GameFileError {
    /** Something else than the game, that {@link GameFileKind} didn't know either. */
    NO_GAME,
    /** Installers of the expansions, without the game's own. */
    EXPANSION,
    /** RimWorld is in there, but parts of the base game are missing. */
    PARTS_MISSING,
    /** Not readable as an archive: broken, or its copy or download stopped halfway. */
    DAMAGED,
    /** Anything else: the installer's message is shown as it is. */
    OTHER;

    static GameFileError of(String message) {
        String m = message == null ? "" : message;
        String l = m.toLowerCase(java.util.Locale.ROOT);
        if (leftACopy(m)) return m.contains(com.rimdroid.game.GameInstance.DAMAGED) ? DAMAGED : PARTS_MISSING;
        if (m.contains("only an expansion")) return EXPANSION;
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

    /** The installer found it out at the end: the copy it made is still there. */
    static boolean leftACopy(String message) { return message != null && message.contains("INCOMPLETE"); }

    /** What the picked file was, for the page's text: the look into it, or what the installer found out. */
    static GameFileKind kind(String message) {
        if (message != null && message.startsWith(PremiumSetup.WRONG_FILE))
            return GameFileKind.of(message.substring(PremiumSetup.WRONG_FILE.length()));
        switch (of(message)) {
            case EXPANSION: return GameFileKind.EXPANSION;
            case PARTS_MISSING: return GameFileKind.PARTS;
            case DAMAGED: return GameFileKind.DAMAGED;
            default: return GameFileKind.OTHER;
        }
    }

    /** The one word for it in the setup report, or null when the file isn't what failed. */
    static String word(String message, String error) {
        if (!"bad_file".equals(error)) return null;
        return message != null && message.startsWith(PremiumSetup.OLD_GAME) ? "old" : kind(message).word;
    }

    /** The message as the start of a sentence that goes on: without its own full stop. */
    static String open(String message) {
        String m = message.trim();
        while (m.endsWith(".") && !m.endsWith("..")) m = m.substring(0, m.length() - 1).trim();
        return m;
    }
}
