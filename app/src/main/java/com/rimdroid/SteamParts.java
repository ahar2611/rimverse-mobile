package com.rimdroid;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.Adler32;

import in.dragonbra.javasteam.enums.EDepotFileFlag;
import in.dragonbra.javasteam.types.ChunkData;
import in.dragonbra.javasteam.types.DepotManifest;
import in.dragonbra.javasteam.types.FileData;

/**
 * Whether a download from Steam is really all there, piece by piece.
 *
 * <p>The library (DepotDownloader 1.8.0) can't be asked. It makes every file in its full size first, and it
 * writes a part of the game down as installed as soon as that part's pieces are in the queue, not when they are
 * on the phone. Only the last part is waited for. A download that broke off left the other parts marked as
 * installed, and the next one went past them: files of the right size with holes in them. A piece it can't
 * unpack or write is left out without a word too.
 */
final class SteamParts {
    /** The library's folder inside the download: the lists of pieces, and what it takes for installed. */
    private static final String NOTES = ".DepotDownloader";

    private SteamParts() { }

    /** Before every attempt: the library then looks at each piece on the phone and fetches what is missing. */
    static void lookAgain(File work) throws IOException {
        File f = new File(new File(work, NOTES), "depot.config");
        if (f.exists() && !f.delete()) throw new IOException("cannot delete " + f.getName());
    }

    /**
     * How many pieces are missing or wrong.
     *
     * @param depots    the parts of the game; where two have the same file, the later one's counts, as in the library
     * @param manifests which build of each, side by side with depots
     */
    static int missing(File work, List<Integer> depots, List<Long> manifests) throws IOException {
        List<File> lists = new ArrayList<>();
        for (int k = 0; k < depots.size(); k++) lists.add(new File(new File(work, NOTES), depots.get(k) + "_" + manifests.get(k) + ".manifest"));
        return missing(work, lists);
    }

    /** The same for a folder that holds a single download: every list in it counts. */
    static int missing(File work) throws IOException {
        File[] lists = new File(work, NOTES).listFiles((d, n) -> n.endsWith(".manifest"));
        return lists == null ? 0 : missing(work, List.of(lists));
    }

    private static int missing(File work, List<File> lists) throws IOException {
        int missing = 0;
        Set<String> seen = new HashSet<>();
        byte[] piece = new byte[1 << 20];
        for (int k = lists.size() - 1; k >= 0; k--) {
            // No list: the library left this part out (the account doesn't own it), and there is nothing to hold it to.
            if (!lists.get(k).isFile()) continue;
            DepotManifest list = DepotManifest.loadFromFile(lists.get(k).getPath());
            if (list == null) throw new IOException("cannot read " + lists.get(k).getName());
            for (FileData f : list.getFiles()) {
                String name = f.getFileName().replace('\\', '/');
                if (!seen.add(name) || f.getFlags().contains(EDepotFileFlag.Directory)) continue;
                File file = new File(work, name);
                if (!file.isFile() || file.length() != f.getTotalSize()) { missing += Math.max(1, f.getChunks().size()); continue; }
                try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
                    for (ChunkData c : f.getChunks()) {
                        int n = c.getUncompressedLength();
                        if (piece.length < n) piece = new byte[n];
                        in.seek(c.getOffset());
                        in.readFully(piece, 0, n);
                        if (adler(piece, n) != c.getChecksum()) missing++;
                    }
                }
            }
        }
        return missing;
    }

    /** Steam's checksum of a piece: Adler-32 that starts at 0 instead of 1. The phone's own is native code. */
    static int adler(byte[] b, int n) {
        Adler32 from1 = new Adler32();
        from1.update(b, 0, n);
        int sum = (int) from1.getValue();
        int s1 = Math.floorMod((sum & 0xffff) - 1, 65521);
        int s2 = Math.floorMod((sum >>> 16) - n, 65521);   // the 1 went into it once per byte
        return s2 << 16 | s1;
    }
}
