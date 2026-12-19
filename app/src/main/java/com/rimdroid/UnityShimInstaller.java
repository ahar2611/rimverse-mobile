package com.rimdroid;

import android.content.Context;
import android.system.Os;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Runs RimWorld 1.6 through a relocatable stand-in for its launcher binary, on the devices that need it.
 *
 * <p>RimWorld's {@code RimWorldLinux} is a non-PIE executable: it only runs from one fixed low address.
 * On some phones that address belongs to someone else — on a Huawei Kirin 8000 the Android runtime's
 * Java heap spans 0x10000-0x32010000 from the moment the process is created — and box64 then cannot
 * load the game at all. A non-PIE image cannot be moved, so the launcher itself has to go.
 *
 * <p>On 1.6 that launcher is 14 KB that loads UnityPlayer.so and calls PlayerMain; our stand-in
 * ({@code shim/rd_unity_shim.c}, built as PIE) does the same and loads at any address. It is installed
 * under the original name, with the original kept as {@code RimWorldLinux.rdorig}, so argv[0] and
 * /proc/self/exe still resolve RimWorldLinux_Data the way Unity expects.
 *
 * <p>This only happens where it is needed: the native constructor in rimdroid.c reserves the low range
 * at library-load time and publishes {@code RIMDROID_ELF_RESERVE} when it succeeds. If that variable is
 * present the game's own binary can be placed as usual and we restore it; the swap is therefore
 * self-correcting and leaves every working device on exactly the path it uses today.
 *
 * <p>1.5 is out of scope: there the launcher is ~2 MB with SDL2 statically linked in, and UnityPlayer.so
 * resolves SDL symbols from it, so a bare stand-in would break windowing and input.
 */
public final class UnityShimInstaller {

    private static final String TAG    = "RimDroid/UnityShim";
    private static final String BIN    = C.files.RIMWORLD_BIN;      // "RimWorldLinux"
    private static final String ORIG   = BIN + ".rdorig";
    private static final String MARKER = ".rd_unity_shim";
    /** Where the stand-in comes from. It is NOT in the APK: one antivirus engine on VirusTotal
     *  (Jiangmin) flagged the whole APK as "Exploit.Linux.dzr" because of this tiny x86_64 launcher
     *  (Dec 19, beta.3; found by the "Virus scan test" workflow: an APK with only this file kept is
     *  still flagged, one without it is clean). Only RimWorld 1.6 on some devices needs it, so it is
     *  fetched once, checked against SHA256 below, and kept in files/shim/. */
    private static final String URL =
            "https://raw.githubusercontent.com/ahar2611/rimverse-mobile/master/downloads/rd_unity_shim.pack";
    /** SHA-256 of the unpacked ELF (shim/rd_unity_shim.c built by unity-shim.yml). Update it
     *  together with downloads/rd_unity_shim.pack. */
    private static final String SHA256 =
            "e33d53cf6535889c255a969abd25e83997501c9ef67a62929013788a61831036";
    private static final String LOCAL_DIR  = "shim";
    private static final String LOCAL_NAME = "rd_unity_shim";

    private UnityShimInstaller() {}

    /** Installs or removes the stand-in as this device requires. Best-effort: never throws. */
    public static void applyTo(Context ctx, File instanceDir) {
        try {
            File bin    = new File(instanceDir, BIN);
            File orig   = new File(instanceDir, ORIG);
            File marker = new File(instanceDir, MARKER);
            boolean installed = marker.isFile() && orig.isFile();

            // The low range was ours to reserve → the game's own launcher will load fine.
            boolean lowRangeAvailable = Os.getenv("RIMDROID_ELF_RESERVE") != null;

            if (lowRangeAvailable || !isVersion16(instanceDir)) {
                if (installed) restore(bin, orig, marker);
                return;
            }
            if (installed) {
                Log.i(TAG, "stand-in already installed in " + instanceDir.getName());
                return;
            }
            if (!bin.isFile()) return;   // nothing installed here yet

            File local = localCopy(ctx);
            if (!local.isFile()) {
                // ensureDownloaded runs at app start and at install time; this launch is offline
                // or came first. The game tries its own launcher this time.
                Log.w(TAG, "stand-in not downloaded yet (" + local + ")");
                GameLauncher.postLog("RimWorld 1.6 needs a small launcher file on this device. "
                        + "Open Rimverse once with internet so it can download it.");
                return;
            }
            File tmp = new File(instanceDir, BIN + ".rdtmp");
            try (InputStream in = new java.io.FileInputStream(local)) {
                copy(in, tmp);
            } catch (IOException e) {
                Log.w(TAG, "cannot copy the stand-in: " + e);
                tmp.delete();
                return;
            }
            if (!orig.exists() && !bin.renameTo(orig)) {
                Log.e(TAG, "cannot move the original launcher aside");
                tmp.delete();
                return;
            }
            if (!tmp.renameTo(bin)) {
                Log.e(TAG, "cannot put the stand-in in place; restoring the original");
                orig.renameTo(bin);
                tmp.delete();
                return;
            }
            bin.setExecutable(true, false);
            marker.createNewFile();
            GameLauncher.postLog("This device cannot give the game its fixed load address, "
                    + "so RimWorld 1.6 is started through RimDroid's relocatable launcher.");
            Log.i(TAG, "stand-in installed in " + instanceDir.getName());
        } catch (Throwable t) {
            Log.w(TAG, "stand-in setup failed", t);
        }
    }

    private static File localCopy(Context ctx) {
        return new File(new File(ctx.getFilesDir(), LOCAL_DIR), LOCAL_NAME);
    }

    /**
     * Downloads the stand-in once if any installed instance is RimWorld 1.6 and it is not here yet
     * (or does not match SHA256). Blocking network call: run it off the UI thread. Never throws.
     */
    public static void ensureDownloaded(Context ctx, File instancesDir) {
        try {
            File local = localCopy(ctx);
            if (local.isFile() && SHA256.equals(sha256(local))) return;
            if (!anyVersion16(instancesDir)) return;
            File dir = local.getParentFile();
            if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) return;
            File tmp = new File(dir, LOCAL_NAME + ".part");
            java.net.HttpURLConnection conn =
                    (java.net.HttpURLConnection) new java.net.URL(URL).openConnection();
            try {
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(15000);
                if (conn.getResponseCode() != java.net.HttpURLConnection.HTTP_OK) {
                    Log.w(TAG, "stand-in download: HTTP " + conn.getResponseCode());
                    return;
                }
                // The file is gzip-compressed in the repository (".pack", as unity-shim.yml makes it).
                try (InputStream in = new java.util.zip.GZIPInputStream(conn.getInputStream())) {
                    copy(in, tmp);
                }
            } finally {
                conn.disconnect();
            }
            if (!SHA256.equals(sha256(tmp))) {
                Log.e(TAG, "stand-in download has the wrong SHA-256; discarded");
                tmp.delete();
                return;
            }
            if (!tmp.renameTo(local)) { tmp.delete(); return; }
            Log.i(TAG, "stand-in downloaded (" + local.length() + " bytes)");
        } catch (Throwable t) {
            Log.w(TAG, "stand-in download failed (will retry next start): " + t);
        }
    }

    private static boolean anyVersion16(File instancesDir) {
        File[] dirs = instancesDir == null ? null : instancesDir.listFiles(File::isDirectory);
        if (dirs == null) return false;
        for (File d : dirs) if (isVersion16(d)) return true;
        return false;
    }

    private static String sha256(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static void restore(File bin, File orig, File marker) {
        if (bin.delete() && orig.renameTo(bin)) {
            bin.setExecutable(true, false);
            marker.delete();
            Log.i(TAG, "restored the game's own launcher — its load address is available here");
        } else {
            Log.w(TAG, "could not restore the game's own launcher");
        }
    }

    private static void copy(InputStream in, File dst) throws IOException {
        try (OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static boolean isVersion16(File instanceDir) {
        File versionFile = new File(instanceDir, "Version.txt");
        if (!versionFile.isFile()) return false;
        byte[] data = new byte[128];
        try (FileInputStream in = new FileInputStream(versionFile)) {
            int count = in.read(data);
            if (count <= 0) return false;
            return new String(data, 0, count, StandardCharsets.UTF_8).trim().startsWith("1.6");
        } catch (IOException ignored) {
            return false;
        }
    }
}
