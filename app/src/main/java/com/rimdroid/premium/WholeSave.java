package com.rimdroid.premium;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;

/**
 * Whether a save was written to its end. A game that Android closed, or a full storage, in the middle of a colony's
 * very first save could leave a piece under its real name (mod 0.4.14 and older). Such a piece stays where it is,
 * but Continue doesn't take it and it goes to no cloud. No Android in here.
 */
public final class WholeSave {
    private WholeSave() {}

    private static final String END = "</savegame>";
    /** What the game puts before the XML (UTF-8's byte order mark). */
    private static final String MARK = "\u00ef\u00bb\u00bf";

    /** Reads only the first and the last few bytes: a save can have 50 MB. */
    public static boolean is(File save) {
        try (RandomAccessFile f = new RandomAccessFile(save, "r")) {
            long size = f.length();
            String start = read(f, 0, (int) Math.min(size, 64)).trim();
            if (start.startsWith(MARK)) start = start.substring(MARK.length());
            if (start.isEmpty() || size < MARK.length()) return false;   // nothing in it, or only zeros
            // The game writes plain XML. A mod that packs saves its own way ends them its own way too.
            if (!start.startsWith("<")) return true;
            int tail = (int) Math.min(size, 512);
            String end = read(f, size - tail, tail);
            int last = end.length();
            while (last > 0 && Character.isWhitespace(end.charAt(last - 1))) last--;
            return end.startsWith(END, last - END.length());
        } catch (IOException e) {
            return true;   // can't be read: that is not for here to judge
        }
    }

    /**
     * The game replaces a save by moving the old one to ".old" and then ".new" into its place. Closed right between the two,
     * the save is in no list, and a sync would put the cloud's older version there. Only for when no game runs: it does this
     * itself. Both must be there without the save, so one the player deleted doesn't come back.
     */
    public static void putBack(File saves) {
        File[] old = saves.listFiles((dir, name) -> name.endsWith(".rws.old"));
        if (old == null) return;
        for (File was : old) {
            String path = was.getPath();
            File save = new File(path.substring(0, path.length() - ".old".length()));
            File next = new File(save.getPath() + ".new");
            if (save.exists() || !next.isFile()) continue;
            // Written to its end before the old one was moved. Only a phone that died itself can have lost some of it.
            //noinspection ResultOfMethodCallIgnored
            (is(next) ? next : was).renameTo(save);
        }
    }

    private static String read(RandomAccessFile f, long at, int n) throws IOException {
        byte[] b = new byte[n];
        f.seek(at);
        f.readFully(b);
        return new String(b, StandardCharsets.ISO_8859_1);
    }
}
