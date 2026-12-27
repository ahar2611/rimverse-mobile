package com.rimdroid;

import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Brings one of GOG's installers onto the phone and keeps at it: a dropped connection is tried again by itself, a
 * phone that is offline waits for its network, and what is there already (from before the app was closed, too) is
 * never fetched twice. A file has its real name only when it is whole and GOG's checksum fits.
 */
class GogFetch {
    private static final String TAG = "RimDroid/GOG";

    interface Listener {
        /** Of the file that is coming now. */
        void onBytes(long done, long size);
        /** It stands still and will go on by itself (no network, or GOG doesn't answer). */
        void onWaiting(boolean waiting);
    }

    /** A step that needs the network. */
    interface Step<T> { T run() throws IOException; }

    /** Fetched twice and wrong twice. */
    static final class Damaged extends IOException {
        Damaged(String name) { super(name + " arrived damaged (crc)"); }
    }

    /** Tried again after so many seconds; it gives up after the last one without a single new byte. */
    static final int[] PAUSES = {1, 2, 4, 8, 15, 30, 30};
    /** So long it waits for a phone without any network. */
    private static final long OFFLINE_MS = 30 * 60_000L;

    private final File dir;
    private final BooleanSupplier online;
    private final Listener listener;
    private boolean waiting;

    GogFetch(File dir, BooleanSupplier online, Listener listener) {
        this.dir = dir;
        this.online = online;
        this.listener = listener;
    }

    /** {@code p}'s installer, whole and checked. */
    File fetch(GogGame.Part p) throws IOException {
        File whole = new File(dir, p.fileName());
        if (whole.isFile()) return whole;
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        boolean[] damaged = new boolean[1];
        keepTrying(() -> { once(p, whole, damaged); return null; }, () -> GogGame.have(p, dir));
        return whole;
    }

    /**
     * Runs {@code step} until it works. Without a network it waits; with one it tries again, sooner first, and only
     * gives up when nothing new came in all that time ({@code got}: the bytes there so far).
     */
    <T> T keepTrying(Step<T> step, LongSupplier got) throws IOException {
        int failed = 0;
        long had = got.getAsLong(), offlineSince = -1;
        while (true) {
            try {
                T t = step.run();
                waiting(false);
                return t;
            } catch (IOException e) {
                if (!again(e)) throw e;
                Log.w(TAG, "interrupted: " + e);
                if (!online.getAsBoolean()) {
                    long now = System.nanoTime() / 1_000_000;
                    if (offlineSince < 0) offlineSince = now;
                    if (now - offlineSince > OFFLINE_MS) throw e;
                    waiting(true);
                    pause(2);
                    continue;
                }
                offlineSince = -1;
                if (got.getAsLong() > had) { had = got.getAsLong(); failed = 0; }
                if (failed == PAUSES.length) throw e;
                if (failed > 1) waiting(true);
                pause(PAUSES[failed++]);
            }
        }
    }

    /** Whether trying again can help: not for a sign-in that is over, a full phone or a file GOG doesn't have. */
    static boolean again(IOException e) {
        if (e instanceof GogAuth.SignedOut || e instanceof Damaged || e instanceof InterruptedIOException
                && !(e instanceof java.net.SocketTimeoutException)) return false;
        String m = String.valueOf(e.getMessage());
        if (m.contains("ENOSPC") || m.contains("No space left")) return false;
        int code = e instanceof GogApi.Refused ? ((GogApi.Refused) e).code : 0;
        return code != 403 && code != 404 && code != 410;
    }

    private void waiting(boolean now) {
        if (waiting != now) listener.onWaiting(waiting = now);
    }

    /** Tests don't want to sit it out. */
    void pause(int seconds) throws IOException {
        try {
            Thread.sleep(seconds * 1000L);
        } catch (InterruptedException e) {
            throw new InterruptedIOException("stopped");
        }
    }

    /** Where the file is: GOG's answer, or a test's. */
    GogApi.Link link(GogGame.Part p) throws IOException { return GogApi.link(p); }

    private void once(GogGame.Part p, File whole, boolean[] damaged) throws IOException {
        File part = new File(dir, whole.getName() + ".part");
        GogApi.Link link = link(p);   // a new one each time: they run out
        HttpURLConnection c = GogApi.open(link.url);
        try {
            take(c, part, p.size);
        } finally {
            c.disconnect();
        }
        String want = GogApi.md5(link);
        if (want != null && !want.equals(md5(part))) {
            part.delete();
            if (damaged[0]) throw new Damaged(p.name);
            damaged[0] = true;
            throw new IOException("the checksum doesn't fit: once more");
        }
        if (!part.renameTo(whole)) throw new IOException("cannot rename " + part.getName());
        Log.i(TAG, "here: " + whole.getName() + ", " + whole.length() + " bytes"
                + (want == null ? ", no checksum to compare" : ", checksum fits"));
    }

    /** The connection's file into {@code part}, going on where it stopped. {@code about}: its size, if GOG doesn't say. */
    void take(HttpURLConnection c, File part, long about) throws IOException {
        // Some phones leave a connection hanging when the network goes: seen after 15 s, not half a minute.
        c.setReadTimeout(15_000);
        long have = part.length();
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        int code = c.getResponseCode();
        if (code == 416) {
            // Nothing left to send: the last try ended just before the file got its name.
            String range = c.getHeaderField("Content-Range");
            if (range != null && range.endsWith("/" + have)) return;
            part.delete();
            throw new IOException("can't go on at " + have + " bytes: from the start");
        }
        boolean goesOn = code == HttpURLConnection.HTTP_PARTIAL;
        // A signed address that ran out answers 403: the next try has a new one.
        if (!goesOn && code != 200) throw new IOException("the file's server answered HTTP " + code);
        if (!goesOn) have = 0;
        long length = c.getContentLengthLong(), size = length >= 0 ? have + length : Math.max(about, have);
        waiting(false);
        long done = have, told = 0;
        try (InputStream in = c.getInputStream();
             BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(part, goesOn), 1 << 18)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                done += n;
                long now = System.nanoTime() / 1_000_000;
                if (now - told >= 200) { told = now; listener.onBytes(done, size); }
            }
        }
        if (length >= 0 && done != size) throw new IOException("ended at " + done + " of " + size + " bytes");
        listener.onBytes(done, done);
    }

    static String md5(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest d = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[1 << 18];
            for (int n; (n = in.read(buf)) > 0; ) d.update(buf, 0, n);
            StringBuilder s = new StringBuilder();
            for (byte b : d.digest()) s.append(String.format(java.util.Locale.ROOT, "%02x", b));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
