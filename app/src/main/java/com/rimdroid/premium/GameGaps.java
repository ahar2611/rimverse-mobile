package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.GameBuilds;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.Zips;
import com.rimdroid.game.DotnetEngine;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.zip.CRC32;

/**
 * Finds pieces that a cut-off download never brought. Its files were made in their full size before any piece came
 * (see SteamParts), so a missing piece is a long stretch of zeros: the game starts, and its sounds or pictures are
 * silent, black or broken. Looked for once in every copy of the game, and Home offers to put RimWorld back. A copy
 * from a damaged zip has files that are empty or end too early instead.
 *
 * <p>A whole copy of 1.7.5028 with all expansions has no stretch of 16 KB in any file of the Data folder, and up to
 * 0.7 MB in the files beside it, and no empty file. Assets.zip has some of up to 1 MB, all between two of its files.
 */
final class GameGaps {
    private static final String TAG = "RimDroid/GameGaps";
    private static final String KEY = "pd_game_gaps2_";

    /** The shortest stretch that counts in the Data folder, and in the files beside it (one whole piece from Steam). */
    static final int LONG = 64 << 10, PIECE = 1 << 20;
    /** So many empty files in the Data folder are no one's own doing. */
    static final int EMPTY = 5;
    /** One page of each stretch of this length is read; only where that is empty, all of it. */
    private static final int STEP = LONG, PAGE = 4096;

    private final BooleanSupplier stop;
    /** Empty files in the Data folder. */
    private final List<String> empty = new ArrayList<>();
    private final ByteBuffer page = ByteBuffer.allocate(PAGE), block = ByteBuffer.allocate(LONG);

    private GameGaps(BooleanSupplier stop) { this.stop = stop; }

    /**
     * True if this copy of the game has gaps, can be put back and nobody answered yet. The first time it takes some
     * seconds, so never on the screen's thread; ended by {@code stop}, it starts over at the next call.
     */
    static synchronized boolean due(Context c, GameInstance gi, BooleanSupplier stop) {
        File game = new File(gi.getGamePath());
        if (!new File(game, "Assets.zip").isFile()) return false;   // 1.5 and 1.6 keep their files another way
        SharedPreferences p = prefs();
        String copy = copy(game), known = p.getString(KEY + gi.getName(), "");
        if (known.equals(copy)) return false;
        if (!known.equals("!" + copy)) {
            try {
                long began = System.nanoTime();
                List<String> gaps = look(game, stop);
                Log.i(TAG, gaps.size() + " files with gaps, " + (System.nanoTime() - began) / 1_000_000 + " ms"
                        + (gaps.isEmpty() ? "" : ": " + gaps.subList(0, Math.min(gaps.size(), 40))));
                p.edit().putString(KEY + gi.getName(), (gaps.isEmpty() ? "" : "!") + copy).apply();
                if (gaps.isEmpty()) return false;
            } catch (IOException e) {
                Log.i(TAG, "not looked through: " + e.getMessage());
                return false;
            }
        }
        return GameUpdate.reinstalls(c, gi) != null && (GameUpdate.fromGog(c, gi) || SteamAccount.isSignedIn(c));
    }

    /** The player answered: not asked again about this copy. */
    static void answered(GameInstance gi) {
        prefs().edit().putString(KEY + gi.getName(), copy(new File(gi.getGamePath()))).apply();
    }

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** Another one after every update, reinstall or added expansion. */
    private static String copy(File game) {
        return GameBuilds.installedVersion(game) + "/" + new File(game, "Assets.zip").lastModified() + "/" + new File(game, "Data").lastModified();
    }

    /** The names of the game's own files with gaps. */
    static List<String> look(File game, BooleanSupplier stop) throws IOException {
        GameGaps g = new GameGaps(stop);
        List<String> out = new ArrayList<>();
        File[] beside = game.listFiles(File::isFile);
        if (beside != null) for (File f : beside) {
            String n = f.getName();
            if (n.equals("Assets.zip") ? !Zips.ends(f) || g.zipBroken(f)
                    : needed(n) && (f.length() == 0 || n.endsWith(".dll") && !DotnetEngine.usable(f) || g.broken(f, PIECE))) out.add(n);
        }
        g.folder(new File(game, "Data"), "Data", out);
        if (g.empty.size() >= EMPTY || g.empty.stream().anyMatch(n -> n.endsWith("/About/About.xml"))) out.addAll(g.empty);
        return out;
    }

    /** The game's programs. Logs and notes lie beside them too, and a log cut off with the phone's power can be all zeros. */
    private static boolean needed(String name) {
        return name.endsWith(".dll") || name.contains(".so") && !name.endsWith(".log") || name.endsWith(".runtimeconfig.json");
    }

    private void folder(File dir, String name, List<String> out) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String n = name + "/" + f.getName();
            if (f.isDirectory()) folder(f, n, out);
            else if (f.length() == 0) empty.add(n);
            else if (broken(f, LONG)) out.add(n);
        }
    }

    /** Nothing but zeros in the whole file, or for {@code longest} bytes in a row. */
    private boolean broken(File f, int longest) throws IOException {
        if (f.length() == 0) return false;
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            FileChannel in = r.getChannel();
            long size = in.size();
            for (long at = 0; at < size; at += STEP) {
                long[] gap = gap(in, at, size);
                if (gap == null) continue;
                if (gap[1] - gap[0] >= Math.min(longest, size)) return true;
                at = gap[1] / STEP * STEP;
            }
            return false;
        }
    }

    /** The stretch of zeros {from, to} around the page at {@code at}, or null if the page isn't empty. */
    private long[] gap(FileChannel in, long at, long size) throws IOException {
        if (stop.getAsBoolean()) throw new IOException("stopped");
        page.clear();
        page.limit((int) Math.min(PAGE, size - at));
        fill(in, page, at);
        for (int i = 0; i < page.limit(); i++) if (page.get(i) != 0) return null;
        long from = at, to = at + page.limit();
        back:
        while (from > 0) {
            long start = Math.max(0, from - LONG);
            block.clear();
            block.limit((int) (from - start));
            fill(in, block, start);
            for (int i = block.limit() - 1; i >= 0; i--) if (block.get(i) != 0) { from = start + i + 1; break back; }
            from = start;
        }
        on:
        while (to < size) {
            if (stop.getAsBoolean()) throw new IOException("stopped");
            block.clear();
            block.limit((int) Math.min(LONG, size - to));
            fill(in, block, to);
            for (int i = 0; i < block.limit(); i++) if (block.get(i) != 0) { to += i; break on; }
            to += block.limit();
        }
        return new long[]{from, to};
    }

    private static void fill(FileChannel in, ByteBuffer b, long at) throws IOException {
        while (b.hasRemaining()) {
            int n = in.read(b, at + b.position());
            if (n < 0) throw new IOException("the file got shorter");
        }
    }

    /** The game's zip has long empty room between its files. Inside a file it means a missing piece. */
    private boolean zipBroken(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            FileChannel in = r.getChannel();
            long size = in.size();
            List<long[]> files = null;
            for (long at = 0; at < size; at += STEP) {
                long[] gap = gap(in, at, size);
                if (gap == null) continue;
                at = gap[1] / STEP * STEP;
                if (gap[1] - gap[0] < LONG) continue;
                if (files == null) {
                    long[] list = {size - 22, size};   // until its end says more
                    files = files(in, size, list);
                    if (files == null && Math.min(list[1], gap[1]) - Math.max(list[0], gap[0]) >= 22) return true;   // the zip's own list is gone
                    if (files == null) continue;   // a kind of list we can't read: no answer is better than a wrong one
                }
                for (long[] w : files) {
                    if (w[0] >= gap[0] && w[0] < gap[1]) return true;
                    if (Math.min(w[2], gap[1]) - Math.max(w[1], gap[0]) < 64) continue;   // a file may end with a few zeros
                    ByteBuffer head = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
                    fill(in, head, w[0]);
                    long extra = name(head, 28);   // room between the name and the content: none in 1.7.5028
                    long from = w[1] + extra, to = w[2] + extra;
                    if (Math.min(to, gap[1]) - Math.max(from, gap[0]) < 64) continue;
                    if (w[3] < 0 || crc(in, from, to) != w[3]) return true;
                }
            }
            return false;
        }
    }

    /**
     * {start, where the name ends, end, checksum or -1 if packed} of every file in the zip, or null if its list can't
     * be read. {@code where} gets from where to where that list goes, if its end says so.
     */
    private static List<long[]> files(FileChannel in, long size, long[] where) throws IOException {
        int tail = (int) Math.min(size, 22 + 0xFFFF);
        ByteBuffer end = ByteBuffer.allocate(tail).order(ByteOrder.LITTLE_ENDIAN);
        fill(in, end, size - tail);
        int e = tail - 22;
        while (e >= 0 && end.getInt(e) != 0x06054b50) e--;
        if (e < 0) return null;
        long listSize = end.getInt(e + 12) & 0xFFFFFFFFL, listAt = end.getInt(e + 16) & 0xFFFFFFFFL;
        if (listAt == 0xFFFFFFFFL || listAt + listSize > size || listSize > 64 << 20) return null;   // the first: over 4 GB, it stands elsewhere
        where[0] = listAt;
        where[1] = listAt + listSize;
        ByteBuffer list = ByteBuffer.allocate((int) listSize).order(ByteOrder.LITTLE_ENDIAN);
        fill(in, list, listAt);
        List<long[]> out = new ArrayList<>();
        for (int i = 0; i + 46 <= listSize; i += 46 + name(list, i + 28) + name(list, i + 30) + name(list, i + 32)) {
            if (list.getInt(i) != 0x02014b50) return null;
            long at = list.getInt(i + 42) & 0xFFFFFFFFL, from = at + 30 + name(list, i + 28);
            long to = from + (list.getInt(i + 20) & 0xFFFFFFFFL);
            out.add(new long[]{at, from, to, list.getShort(i + 10) == 0 ? list.getInt(i + 16) & 0xFFFFFFFFL : -1});
        }
        return out;
    }

    private static int name(ByteBuffer list, int at) { return list.getShort(at) & 0xFFFF; }

    private long crc(FileChannel in, long from, long to) throws IOException {
        CRC32 crc = new CRC32();
        if (to > in.size()) return -1;
        for (long at = from; at < to; at += block.limit()) {
            if (stop.getAsBoolean()) throw new IOException("stopped");
            block.clear();
            block.limit((int) Math.min(LONG, to - at));
            fill(in, block, at);
            crc.update(block.array(), 0, block.limit());
        }
        return crc.getValue();
    }
}
