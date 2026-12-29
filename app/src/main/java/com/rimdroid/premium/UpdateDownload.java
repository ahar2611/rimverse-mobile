package com.rimdroid.premium;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.security.MessageDigest;

/**
 * Gets the new version's app file. What an earlier try left goes on where it stopped (a phone leaves its Wi-Fi, a
 * game starts), and the finished file has to be the one GitHub names. No Android here: unit-tested.
 */
final class UpdateDownload {
    enum End {
        DONE,
        /** Asked to stop; what came so far waits for the next try. */
        STOPPED,
        /** The connection broke, or the server didn't want to; what came so far waits too. */
        FAILED,
        /** All there, but not the file GitHub names: thrown away. */
        WRONG
    }

    interface Watch {
        boolean stop();
        void progress(long done, long total);
    }

    private static final long LOOK_EVERY = 1000;   // ms between two looks at stop(): it asks Android for the running apps

    private UpdateDownload() {}

    /** {@code size} 0 and {@code sha256} null: not known. */
    static End get(String url, long size, String sha256, File part, File dest, String agent, Watch watch) {
        HttpURLConnection http = null;
        try {
            File dir = dest.getParentFile();
            if (dir != null) dir.mkdirs();
            long have = part.length();
            if (size > 0 && have > size) { part.delete(); have = 0; }
            if (size <= 0 || have < size) {
                if (watch.stop()) return End.STOPPED;
                URLConnection u = new URL(url).openConnection();
                u.setConnectTimeout(15_000);
                u.setReadTimeout(30_000);   // a stall, not the whole download
                u.setRequestProperty("User-Agent", agent);
                if (u instanceof HttpURLConnection) {
                    http = (HttpURLConnection) u;
                    http.setRequestProperty("Accept-Encoding", "identity");
                    if (have > 0) http.setRequestProperty("Range", "bytes=" + have + "-");
                    int code = http.getResponseCode();
                    if (code == 416) part.delete();   // more than there is: from the start next time
                    if (code != 200 && code != 206) return End.FAILED;
                    if (code != 206 || !goesOnAt(http.getHeaderField("Content-Range"), have)) {
                        if (code == 206) { part.delete(); return End.FAILED; }
                        have = 0;   // the whole file came
                    }
                } else have = 0;
                long len = u.getContentLengthLong(), total = len > 0 ? have + len : size;
                if (size > 0 && total != size) { part.delete(); return End.FAILED; }
                long done = have, looked = System.nanoTime();
                watch.progress(done, total);
                try (InputStream in = u.getInputStream(); OutputStream out = new FileOutputStream(part, have > 0)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        watch.progress(done, total);
                        if (System.nanoTime() - looked > LOOK_EVERY * 1_000_000L) {
                            looked = System.nanoTime();
                            if (watch.stop()) return End.STOPPED;
                        }
                    }
                }
                if (total > 0 && done != total) return End.FAILED;
            }
            if (sha256 != null && !sha256.equalsIgnoreCase(sha256(part))) { part.delete(); return End.WRONG; }
            return part.renameTo(dest) ? End.DONE : End.FAILED;
        } catch (IOException e) {
            return End.FAILED;
        } finally {
            if (http != null) http.disconnect();
        }
    }

    /** "bytes 1000-1999/2000" goes on at 1000. */
    private static boolean goesOnAt(String range, long have) { return range != null && range.trim().startsWith("bytes " + have + "-"); }

    /** GitHub's "sha256:0123…" as the 64 letters, or null. */
    static String sha(String digest) {
        String s = digest != null && digest.startsWith("sha256:") ? digest.substring(7) : "";
        return s.matches("[0-9a-fA-F]{64}") ? s : null;
    }

    private static String sha256(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            StringBuilder s = new StringBuilder();
            for (byte b : md.digest()) s.append(Character.forDigit(b >> 4 & 15, 16)).append(Character.forDigit(b & 15, 16));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
