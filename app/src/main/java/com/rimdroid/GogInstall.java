package com.rimdroid;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * RimWorld from GOG without a single choice: finds what the account owns of it, and brings the game and every
 * expansion one after the other: download, unpack, delete the installer. So it never takes much more room than the
 * finished game. Everything happens in the app's own storage ({@link #folder}, {@link #added}), so it needs no
 * permission, and it goes on where it stopped after the app was closed. Blocks: call from a worker thread.
 */
public final class GogInstall {
    private static final String TAG = "RimDroid/GOG";
    /** Of the whole way, so much is downloading; the rest is unpacking. */
    private static final float DOWNLOAD = 0.85f;
    /** In the unpacked game: which installers are in already. It moves with it, and the install removes it. */
    static final String DONE = ".gog_done";

    public interface Listener {
        /** What the account owns is known: these expansions come with the game. */
        void onExpansions(List<String> names);
        /** 0 to 1, over everything. */
        void onProgress(float all);
        void onWaiting(boolean waiting);
    }

    /** The signed-in account has no RimWorld. */
    public static final class NoGame extends IOException {
        NoGame() { super("RimWorld is not available from this account"); }
    }

    /** Too little room; {@link #free} is what there is. */
    public static final class NoRoom extends IOException {
        public final long free, needed;
        NoRoom(long free, long needed) {
            super("No space left: " + free + " free, about " + needed + " needed");
            this.free = free;
            this.needed = needed;
        }
    }

    private final File dir;
    private final Listener listener;
    private final GogFetch fetch;
    private List<GogGame.Part> parts;
    private int at;

    /** {@code dir}: {@link #folder} or {@link #added}. */
    public GogInstall(Context c, File dir, Listener listener) {
        this(dir, l -> new GogFetch(dir, () -> online(c), l), listener);
    }

    GogInstall(File dir, java.util.function.Function<GogFetch.Listener, GogFetch> fetch, Listener listener) {
        this.dir = dir;
        this.listener = listener;
        this.fetch = fetch.apply(new GogFetch.Listener() {
            @Override public void onBytes(long done, long size) { report(size <= 0 ? 0 : DOWNLOAD * done / size); }
            @Override public void onWaiting(boolean waiting) { listener.onWaiting(waiting); }
        });
    }

    /** Where a new game copy is made. */
    public static File folder(File home) { return new File(home, "gog_download"); }

    /** Where an update or an expansion for a game that is here already is made: never in a new copy's way. */
    public static File added(File home) { return new File(home, "gog_added"); }

    /** A new game copy that was begun and never ended. */
    public static boolean unfinished(File home) {
        String[] there = folder(home).list();
        return there != null && there.length > 0;
    }

    public static void forget(File dir) { delete(dir); }

    /** The unpacked game with its expansions, ready to be moved into place. */
    public File game() throws IOException {
        List<GogGame.Part> owned = fetch.keepTrying(GogApi::ownedParts, () -> 0);
        if (owned.isEmpty()) throw new NoGame();
        listener.onExpansions(GogGame.expansions(owned));
        File game = new File(dir, "game");
        install(owned, game);
        return game;
    }

    /** One expansion, unpacked into a folder of its own that is laid out like the game. */
    public File expansion(int steamApp) throws IOException {
        for (GogGame.Part p : fetch.keepTrying(GogApi::ownedParts, () -> 0)) {
            if (GogGame.steamApp(p.product) != steamApp) continue;
            File out = new File(dir, "expansion");
            install(new ArrayList<>(Arrays.asList(p)), out);
            return out;
        }
        throw new NoGame();
    }

    void install(List<GogGame.Part> all, File out) throws IOException {
        parts = all;
        File done = new File(out, DONE);
        Set<String> in = names(done);
        Set<String> plan = new HashSet<>();
        for (GogGame.Part p : all) plan.add(p.fileName());
        // Begun with another account, or before the game was updated: its parts don't go with these.
        if (!plan.containsAll(in)) {
            Log.i(TAG, "what was begun doesn't fit any more: from the start");
            delete(out);
            in.clear();
        }
        tidy(plan, out);
        List<GogGame.Part> left = new ArrayList<>();
        for (GogGame.Part p : all) if (!in.contains(p.fileName())) left.add(p);
        long needed = GogGame.room(left, dir);
        dir.mkdirs();
        long free = dir.getUsableSpace();
        if (free > 0 && free < needed) throw new NoRoom(free, needed);
        for (at = 0; at < all.size(); at++) {
            GogGame.Part p = all.get(at);
            if (in.contains(p.fileName())) continue;
            report(0);
            File sh = fetch.fetch(p);
            report(DOWNLOAD);
            try {
                GogInstallerExtractor.extract(sh, out, dir, new GogInstallerExtractor.Progress() {
                    @Override public void report(String message) { Log.i(TAG, message); }
                    @Override public void bytes(long done, long of) {
                        GogInstall.this.report(DOWNLOAD + (1 - DOWNLOAD) * (of <= 0 ? 1 : (float) done / of));
                    }
                });
            } catch (IOException e) {
                // Not for want of room: then the file itself is no good, and the next try needs a new one.
                if (GogFetch.again(e)) sh.delete();
                throw e;
            }
            if (!done.isDirectory() && !done.mkdirs() || !new File(done, p.fileName()).createNewFile())
                throw new IOException("cannot write into " + done);
            sh.delete();
        }
    }

    private static Set<String> names(File folder) {
        String[] there = folder.list();
        return there == null ? new HashSet<>() : new HashSet<>(Arrays.asList(there));
    }

    /** Installers of an older version, or of another account, only take room. */
    private void tidy(Set<String> plan, File out) {
        File[] there = dir.listFiles();
        if (there == null) return;
        for (File f : there) {
            String n = f.getName();
            if (f.equals(out) || plan.contains(n) || n.endsWith(".part") && plan.contains(n.substring(0, n.length() - 5))) continue;
            Log.i(TAG, "a leftover goes: " + n);
            delete(f);
        }
    }

    /** {@code part}: 0 to 1 of the one that is on its way. Each weighs what it is big. */
    private void report(float part) {
        double all = 0, done = 0;
        for (int i = 0; i < parts.size(); i++) {
            double size = Math.max(1, parts.get(i).size);
            all += size;
            done += i < at ? size : i == at ? size * part : 0;
        }
        listener.onProgress((float) (done / all));
    }

    /** The expansion {@link #expansion} unpacked goes into {@code game}: whole folders, so never half of one. */
    public static void moveIn(File unpacked, File game) throws IOException {
        File[] folders = new File(unpacked, "Data").listFiles(File::isDirectory);
        if (folders == null || folders.length == 0) throw new IOException("no game payload found in the expansion");
        for (File f : folders) {
            File to = new File(new File(game, "Data"), f.getName());
            delete(to);   // a broken one; a good one isn't offered for download
            if (!f.renameTo(to)) throw new IOException("cannot move " + f.getName() + " into the game");
        }
    }

    static boolean online(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        return n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    static void delete(File f) {
        File[] in = java.nio.file.Files.isSymbolicLink(f.toPath()) ? null : f.listFiles();
        if (in != null) for (File c : in) delete(c);
        f.delete();
    }
}
