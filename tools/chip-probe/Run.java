package com.rimverse.chiptest;

import android.app.Instrumentation;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Runs the chip check on a phone, by itself, without a screen. Every line goes into the log under one word and into files/chip.txt. */
public final class Run extends Instrumentation {
    private static final String TAG = "SelfUpdate";   // the word the phone lab picks out of the log
    private final StringBuilder said = new StringBuilder();
    private Bundle args;

    @Override public void onCreate(Bundle a) { super.onCreate(a); args = a == null ? new Bundle() : a; start(); }

    @Override public void onStart() {
        super.onStart();
        Bundle b = new Bundle();
        b.putString("id", "AndroidJUnitRunner");
        b.putString("class", "com.rimverse.chiptest.Run");
        b.putString("test", "shaders");
        b.putInt("numtests", 1);
        b.putInt("current", 1);
        sendStatus(1, b);
        boolean bad = false;
        if (!"true".equals(args.getString("log"))) {
            try { check(); } catch (Throwable t) { bad = true; say("problem: " + Log.getStackTraceString(t)); }
        }
        if (bad) b.putString("stack", said.toString());
        sendStatus(bad ? -2 : 0, b);
        Bundle end = new Bundle();
        end.putString("stream", "\n" + said + "\n" + (bad ? "FAILURES!!!\nTests run: 1,  Failures: 1\n" : "OK (1 test)\n"));
        finish(-1, end);
    }

    private void say(String s) {
        said.append(s).append('\n');
        for (int k = 0; k < s.length(); k += 3500) Log.i(TAG, (k > 0 ? "... " : "") + s.substring(k, Math.min(s.length(), k + 3500)));
        try (FileOutputStream f = new FileOutputStream(new File(getContext().getExternalFilesDir(null), "chip.txt"))) { f.write(said.toString().getBytes()); }
        catch (Exception e) { Log.w(TAG, e); }
    }

    private void check() throws Exception {
        say(Build.MANUFACTURER + " " + Build.MODEL + ", " + Build.HARDWARE + ", Android " + Build.VERSION.RELEASE + ", " + Build.DISPLAY);
        File dir = new File(getContext().getFilesDir(), "cases");
        dir.mkdirs();
        for (String n : getContext().getAssets().list("cases"))
            try (InputStream in = getContext().getAssets().open("cases/" + n)) {
                File f = new File(dir, n);
                f.delete();
                Files.copy(in, f.toPath());
            }
        Map<String, String> env = new HashMap<>();
        if (args.getString("pretend") != null) env.put("PROBE_PRETEND", args.getString("pretend"));
        // More cases than the ones in here: a zip that the phone lab lays on the phone.
        File more = new File("/data/local/tmp/next.apk");
        List<String> others = new ArrayList<>();
        if (more.canRead()) try (ZipFile z = new ZipFile(more)) {
            for (ZipEntry e : Collections.list(z.entries())) {
                String n = new File(e.getName()).getName();
                if (n.equals("order.txt")) others.addAll(List.of(new String(z.getInputStream(e).readAllBytes()).trim().split("\n")));
                else try (InputStream in = z.getInputStream(e)) { File f = new File(dir, n); f.delete(); Files.copy(in, f.toPath()); }
            }
            say(others.size() + " more cases");
        }
        Probe p = new Probe(new File(getContext().getApplicationInfo().nativeLibraryDir, "libprobe.so"), dir, env, 400, this::say);
        List<String> broke = p.all(2), theirs = p.others(others);
        p.together("nothing", 2, 100);
        p.together("full", 4, 100);
        p.reasons(broke, theirs);
        say("done");
    }
}
