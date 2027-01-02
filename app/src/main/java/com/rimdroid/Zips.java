package com.rimdroid;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.Enumeration;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * Unpacks a zip on the phone by its index (the list at its end), with no Android in sight (unit-tested).
 *
 * <p>Not with ZipInputStream, which walks the file from the front: in a zip written in one go with 64-bit
 * sizes after each file (servers and some file managers do that) it stops after the first file without an
 * error. A pack with seven GOG installers read as empty that way (a player's report, 2026-12-22).
 */
public final class Zips {
    private Zips() {}

    public interface Progress { void at(int done, int total); }

    /** An entry's name with "/" between the folders: Windows PowerShell packs them with "\\". */
    public static String path(ZipEntry e) { return e.getName().replace('\\', '/'); }

    /** Unpacks everything in {@code zip} into {@code dest}. {@code progress} may be null. */
    public static void unpack(File zip, File dest, Progress progress) throws IOException {
        dest.mkdirs();
        String root = dest.getCanonicalPath() + File.separator;
        try (ZipFile zf = new ZipFile(zip)) {
            int total = zf.size(), done = 0;
            for (Enumeration<? extends ZipEntry> all = zf.entries(); all.hasMoreElements(); ) {
                ZipEntry e = all.nextElement();
                if (progress != null) progress.at(++done, total);
                String path = path(e);
                File out = new File(dest, path);
                if (!(out.getCanonicalPath() + File.separator).startsWith(root))
                    throw new IOException("Path traversal in archive: " + e.getName());
                if (path.endsWith("/")) out.mkdirs();
                else save(zf, e, out);
            }
        }
    }

    /** Writes one file of an open zip to {@code out}, making its folders. Stops at one that came out wrong. */
    public static long save(ZipFile zf, ZipEntry e, File out) throws IOException {
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        long written = 0;
        CRC32 sum = new CRC32();
        try (InputStream in = zf.getInputStream(e); OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) != -1; written += n) {
                os.write(buf, 0, n);
                sum.update(buf, 0, n);
            }
        }
        check(e.getName(), e.getCrc(), sum);
        return written;
    }

    /** Neither Java's zip reader nor the one for GOG's installers compares a file with the checksum in the zip's list. */
    static void check(String name, long listed, CRC32 got) throws ZipException {
        if (listed > 0 && listed != got.getValue()) throw new ZipException(name + ": wrong CRC, this zip is damaged");
    }

    /** Whether the zip still has its end, where its list of files is. One that was cut off doesn't. */
    public static boolean ends(File zip) {
        try (RandomAccessFile f = new RandomAccessFile(zip, "r")) {
            for (int room : new int[]{0, 0xFFFF}) {   // a comment may follow
                byte[] b = new byte[(int) Math.min(f.length(), 22 + room)];
                f.seek(f.length() - b.length);
                f.readFully(b);
                for (int i = b.length - 22; i >= 0; i--) if (b[i] == 'P' && b[i + 1] == 'K' && b[i + 2] == 5 && b[i + 3] == 6) return true;
            }
        } catch (IOException ignored) { }
        return false;
    }
}
