package com.rimverse.powtest;

import android.app.Instrumentation;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/** Runs the power check on a phone, by itself, without a screen. Every line goes into the log under one word. */
public final class Run extends Instrumentation {
    private static final String TAG = "SelfUpdate";   // the word the phone lab picks out of the log
    private final StringBuilder said = new StringBuilder();
    private boolean list;

    @Override public void onCreate(Bundle a) { super.onCreate(a); list = a != null && "true".equals(a.getString("log")); start(); }

    @Override public void onStart() {
        super.onStart();
        Bundle b = new Bundle();
        b.putString("id", "AndroidJUnitRunner");
        b.putString("class", "com.rimverse.powtest.Run");
        b.putString("test", "powers");
        b.putInt("numtests", 1);
        b.putInt("current", 1);
        sendStatus(1, b);
        boolean bad = false;
        if (!list) {
            try { bad = !check(); } catch (Throwable t) { bad = true; say("problem: " + Log.getStackTraceString(t)); }
        }
        if (bad) b.putString("stack", said.toString());
        sendStatus(bad ? -2 : 0, b);
        Bundle end = new Bundle();
        end.putString("stream", "\n" + said + "\n" + (bad ? "FAILURES!!!\nTests run: 1,  Failures: 1\n" : "OK (1 test)\n"));
        finish(-1, end);
    }

    private void say(String s) { said.append(s).append('\n'); Log.i(TAG, s); }

    private boolean check() throws Exception {
        say(Build.MANUFACTURER + " " + Build.MODEL + ", " + Build.HARDWARE + ", Android " + Build.VERSION.RELEASE + ", " + Build.DISPLAY);
        // In a process of its own: a driver that breaks doesn't take the test with it.
        Process p = new ProcessBuilder(new File(getContext().getApplicationInfo().nativeLibraryDir, "libpow.so").getPath()).redirectErrorStream(true).start();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) { byte[] a = new byte[4096]; for (int n; (n = in.read(a)) > 0; ) o.write(a, 0, n); }
        boolean ended = p.waitFor(90, TimeUnit.SECONDS);
        for (String line : o.toString("UTF-8").split("\n")) { say(line); Thread.sleep(5); }
        say("exit " + (ended ? "" + p.exitValue() : "never"));
        return ended && p.exitValue() == 0;
    }
}
