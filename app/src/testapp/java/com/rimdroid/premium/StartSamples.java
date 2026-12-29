package com.rimdroid.premium;

import android.content.Context;
import android.system.Os;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * RIMVERSE_SAMPLES=NAME:SECONDS in a start's line of test-env.txt: notes a hundred times a second where the game's
 * threads are, from the first moment on (src/testapp/cpp/startwatch.c), and leaves samples-NAME.zip for the lab to
 * pull. The start itself gets a few percent longer: .NET writes down where it puts each method. In the game's process.
 */
final class StartSamples {
    private static final String TAG = "RimverseTest";
    private static final int EVERY_MS = 10;
    /** The threads a player waits for: the game's own and, with RIMVERSE_START_CORES, the one that loads. */
    private static final String WATCHED = "rd-clr\ngame loading";

    private StartSamples() { }

    /** Called by TestRun before .NET starts. */
    @SuppressWarnings("unused")
    static void begin(Context app, String what) throws Exception {
        String[] w = what.split(":");
        if (w.length != 2 || !w[0].matches("[\\w-]+")) throw new IOException("RIMVERSE_SAMPLES is NAME:SECONDS, not " + what);
        int seconds = Integer.parseInt(w[1]);
        File dir = new File(app.getCacheDir(), "samples"), lists = new File(dir, "net");
        clear(lists);
        clear(dir);
        Files.createDirectories(lists.toPath());
        Os.setenv("DOTNET_PerfMapEnabled", "3", true);
        // 4 = no lines for .NET's small helper code. It writes them while it holds a lock, and a clean-up that begins in
        // that moment waits for ever (seen in one of about 15 starts in the cloud game).
        Os.setenv("DOTNET_PerfMapStubGranularity", "4", true);
        Os.setenv("DOTNET_PerfMapJitDumpPath", lists.getCanonicalPath(), true);
        System.loadLibrary("startwatch");
        new Thread(() -> {
            int result = watch(dir.getPath(), lists.getPath(), seconds, EVERY_MS, WATCHED);
            clear(lists);
            File out = new File(app.getExternalFilesDir(null), "samples-" + w[0] + ".zip");
            if (result == 0) try { zip(dir, out); } catch (IOException e) { Log.w(TAG, "samples not kept: " + e); }
            clear(dir);
            Log.i(TAG, "samples: result " + result + ", " + out.length() / 1024 + " KB in " + out.getName());
        }, "rd-samples").start();
    }

    private static native int watch(String folder, String netFolder, int seconds, int everyMs, String watched);

    private static void zip(File dir, File to) throws IOException {
        File[] all = dir.listFiles(File::isFile);
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(to))) {
            if (all != null) for (File f : all) {
                z.putNextEntry(new ZipEntry(f.getName()));
                Files.copy(f.toPath(), z);
                z.closeEntry();
            }
        }
    }

    /** The files in it, and the folder itself when nothing else is left. */
    private static void clear(File dir) {
        File[] all = dir.listFiles(File::isFile);
        //noinspection ResultOfMethodCallIgnored
        if (all != null) for (File f : all) f.delete();
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }
}
