package com.rimverse.selfupdate;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * One-off check on a real phone: does the launcher's own update go in with one tap, without a question? The app is a
 * debuggable build; its "new version" is its own file under a higher number. Runs in its own package, because Android
 * ends every test of an app that is replaced. Results: files/selfupdate of this package.
 */
public final class Run extends Instrumentation {
    private static final String APP = "com.rimverse.mobile", TAG = "SelfUpdate";
    private UiAutomation ui;
    private File out;
    private final StringBuilder said = new StringBuilder();
    private boolean bad;
    private int shots;
    private boolean listing;

    @Override public void onCreate(Bundle args) { super.onCreate(args); listing = args != null && "true".equals(args.getString("log")); start(); }   // log = only name the tests

    @Override public void onStart() {
        super.onStart();
        Bundle b = new Bundle();
        b.putString("id", "AndroidJUnitRunner");
        b.putString("class", "com.rimverse.selfupdate.Run");
        b.putString("test", "oneTap");
        b.putInt("numtests", 1);
        b.putInt("current", 1);
        sendStatus(1, b);
        try {
            if (!listing) check();
        } catch (Throwable t) {
            problem("broke: " + Log.getStackTraceString(t));
        }
        try (FileOutputStream f = new FileOutputStream(new File(out, "facts.txt"))) { f.write(said.toString().getBytes()); }
        catch (Exception e) { Log.w(TAG, e); }
        if (bad) b.putString("stack", said.toString());
        sendStatus(bad ? -2 : 0, b);
        Bundle end = new Bundle();
        end.putString("stream", "\n" + said + "\n" + (bad ? "FAILURES!!!\nTests run: 1,  Failures: 1\n" : "OK (1 test)\n"));
        finish(-1, end);
    }

    private void check() throws Exception {
        ui = getUiAutomation();
        AccessibilityServiceInfo info = ui.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        ui.setServiceInfo(info);
        out = new File(getContext().getExternalFilesDir(null), "selfupdate");
        out.mkdirs();
        fact(Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + ", " + Build.DISPLAY
                + ", One UI " + sh("getprop ro.build.version.oneui").trim());
        for (String s : new String[]{"auto_blocker_on", "rampart_main_switch_enabled"})
            fact(s + ": " + sh("settings get secure " + s).trim() + " / " + sh("settings get global " + s).trim());
        sh("input keyevent KEYCODE_WAKEUP");
        sh("wm dismiss-keyguard");
        sh("appops set " + APP + " REQUEST_INSTALL_PACKAGES allow");
        sh("pm grant " + APP + " android.permission.POST_NOTIFICATIONS");
        fact("may install: " + sh("appops get " + APP + " REQUEST_INSTALL_PACKAGES").trim());
        // A made-up game, so Home opens, and settings that keep other cards away.
        put("standin.tar", getContext().getAssets().open("standin.tar"));
        fact("stand-in: " + sh("run-as " + APP + " tar xf /data/local/tmp/standin.tar") + sh("run-as " + APP + " ls files/instances"));
        String prefs = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n";
        for (String k : new String[]{"pd_beta_welcome_shown", "pd_played_mods_told", "pd_low_memory_try"}) prefs += "<boolean name=\"" + k + "\" value=\"true\" />\n";
        for (String k : new String[]{"pd_share_device_results", "pd_data_ask"}) prefs += "<boolean name=\"" + k + "\" value=\"false\" />\n";
        put("prefs.xml", new java.io.ByteArrayInputStream((prefs + "</map>\n").getBytes()));
        sh("run-as " + APP + " mkdir -p shared_prefs files");
        sh("run-as " + APP + " cp /data/local/tmp/prefs.xml shared_prefs/" + PREFS);
        // The new version: another file with a higher number if the lab brought one, else the app's own file.
        boolean other = sh("ls /data/local/tmp/next.apk").contains("next.apk");
        if (other) sh("chmod 644 /data/local/tmp/next.apk");
        fact("the new version is " + (other ? "another file" : "the same file") + ": " + sh("run-as " + APP + " cp " + (other ? "/data/local/tmp/next.apk" : source()) + " files/next.apk")
                + sh("run-as " + APP + " ls -l files/next.apk").trim());
        // Android asks again when an app was updated without a question less than 30 seconds ago (seen Dec 29, Android 14 and 16).
        if (once(1)) { sleep(45); once(2); }
    }

    private boolean once(int n) throws Exception {
        String version = "9.9." + n + "-beta.1";
        String sha = sh("run-as " + APP + " sha256sum files/next.apk").trim().split("\\s+")[0], size = sh("run-as " + APP + " stat -c %s files/next.apk").trim();
        String json = "{\"tag_name\":\"v" + version + "\",\"prerelease\":true,\"draft\":false,\"body\":\"## New\\n- One tap\",\"assets\":[{\"name\":\"Rimverse-Mobile-"
                + version + ".apk\",\"browser_download_url\":\"file:///data/user/0/" + APP + "/files/next.apk\",\"size\":" + size + ",\"digest\":\"sha256:" + sha + "\"}]}";
        put("update-test.json", new java.io.ByteArrayInputStream(json.getBytes()));
        sh("run-as " + APP + " cp /data/local/tmp/update-test.json files/update-test.json");
        if (n == 1) {
            sh("am start -W -n " + APP + "/com.rimdroid.premium.PremiumActivity");
            sleep(10); shot("home");
        }
        sh("input keyevent KEYCODE_HOME");
        sleep(4);
        fact("job: " + sh("cmd jobscheduler run -f " + APP + " 1380974594").trim());
        boolean told = false;
        for (int i = 0; i < 45 && !told; i++) { sleep(2); told = sh("dumpsys notification --noredact").contains("Rimverse " + version); }
        if (!told) { problem("no notification for " + version + "; files: " + sh("run-as " + APP + " ls -l cache/updates")); return false; }
        long before = updated(), number = code();
        sh("cmd statusbar expand-notifications");
        sleep(3); shot(n + "-shade");
        Rect at = null;
        for (int i = 0; i < 8; i++) {
            // Samsung explains its two panels over the very first one (Galaxy S25, One UI 8, Dec 31): only what lies in front is found.
            Rect help = help();
            if (help != null) {
                fact("the phone's own help lies over the notifications: " + texts());
                tap(help.centerX(), help.centerY());
                sleep(2); shot(n + "-help-gone");
                if (find(version) == null) { sh("cmd statusbar expand-notifications"); sleep(3); shot(n + "-shade-again"); }
            }
            at = help() == null ? find(version) : null;
            if (at != null) break;
            sh("input swipe 500 1400 500 700 300");   // quiet ones lie at the bottom, some phones show them only after a swipe
            sleep(2); shot(n + "-shade-lower");
        }
        if (at == null) { problem("the notification can't be seen: " + texts()); return false; }
        fact("the notification: " + at.toShortString());
        tap(at.centerX(), at.centerY());
        long began = SystemClock.elapsedRealtime();
        String last = "";
        boolean in = false;
        while (SystemClock.elapsedRealtime() - began < 120_000 && !in) {
            String now = front();
            if (!now.equals(last)) { fact(time(began) + now); shot(n + "-" + (SystemClock.elapsedRealtime() - began) / 1000); last = now; }
            in = updated() != before;
            SystemClock.sleep(250);
        }
        if (!in) { problem(version + " isn't in after two minutes; " + texts()); shot(n + "-not-in"); return false; }
        fact(time(began) + version + " is in, with one tap; number " + number + " to " + code());
        sleep(8); shot(n + "-after");
        fact("afterwards in front: " + front() + "; told: " + sh("dumpsys notification --noredact").contains("is installed"));
        fact("log: " + sh("logcat -d -v time -s RimDroid/AppInstall RimDroid/AppUpdate").trim());
        return true;
    }

    private static final String PREFS = "@PREFS@";

    private String source() throws PackageManager.NameNotFoundException {
        return getContext().getPackageManager().getApplicationInfo(APP, 0).sourceDir;
    }

    private long updated() {
        try { return getContext().getPackageManager().getPackageInfo(APP, 0).lastUpdateTime; }
        catch (PackageManager.NameNotFoundException e) { return -1; }   // for a moment, while it is exchanged
    }

    private long code() throws PackageManager.NameNotFoundException { return getContext().getPackageManager().getPackageInfo(APP, 0).getLongVersionCode(); }

    /** Through this package's own folder, which the shell can read, to where the app can read it. */
    private void put(String name, InputStream from) throws Exception {
        File f = new File(out, name);
        try (InputStream in = from; FileOutputStream o = new FileOutputStream(f)) { in.transferTo(o); }
        sh("cp " + f.getPath() + " /data/local/tmp/" + name);
        sh("chmod 644 /data/local/tmp/" + name);
        f.delete();
    }

    private String sh(String command) throws Exception {
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))) { return new String(in.readAllBytes()); }
    }

    private List<AccessibilityNodeInfo> roots() {
        List<AccessibilityNodeInfo> l = new ArrayList<>();
        for (AccessibilityWindowInfo w : ui.getWindows()) if (w.getRoot() != null) l.add(w.getRoot());
        return l;
    }

    /** Android's own search by text finds nothing in the notifications (Dec 29, Android 14 and 16), so look at each node. */
    private Rect find(String text) {
        for (AccessibilityNodeInfo r : roots()) { Rect b = find(r, text); if (b != null) return b; }
        return null;
    }

    private static Rect find(AccessibilityNodeInfo n, String text) {
        if (n == null) return null;
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        if (n.getText() != null && n.getText().toString().contains(text) && n.isVisibleToUser() && b.width() > 20 && b.height() > 20) return b;
        for (int i = 0; i < n.getChildCount(); i++) { Rect c = find(n.getChild(i), text); if (c != null) return c; }
        return null;
    }

    /** The "OK" of a help that lies over the notifications. */
    private Rect help() {
        for (AccessibilityNodeInfo r : roots()) { Rect b = exact(r, "OK"); if (b != null) return b; }
        return null;
    }

    private static Rect exact(AccessibilityNodeInfo n, String text) {
        if (n == null) return null;
        if (n.getText() != null && n.getText().toString().trim().equalsIgnoreCase(text) && n.isVisibleToUser()) {
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            if (b.width() > 20 && b.height() > 20) return b;
        }
        for (int i = 0; i < n.getChildCount(); i++) { Rect c = exact(n.getChild(i), text); if (c != null) return c; }
        return null;
    }

    private String texts() {
        StringBuilder s = new StringBuilder();
        for (AccessibilityNodeInfo r : roots()) walk(r, s);
        return s.toString();
    }

    private static void walk(AccessibilityNodeInfo n, StringBuilder s) {
        if (n == null || s.length() > 600) return;
        if (n.getText() != null && n.getText().length() > 0) s.append(n.getText()).append(" | ");
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), s);
    }

    /** The app in front and what it says. */
    private String front() {
        AccessibilityNodeInfo r = ui.getRootInActiveWindow();
        if (r == null) return "nothing in front";
        StringBuilder s = new StringBuilder();
        walk(r, s);
        return r.getPackageName() + ": " + s.toString().replaceAll("\\d+ ?%|\\d+ of \\d+ MB", "…");
    }

    private void tap(int x, int y) {
        long t = SystemClock.uptimeMillis();
        for (int a : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, x, y, 0);
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            ui.injectInputEvent(e, true);
            SystemClock.sleep(60);
        }
    }

    private void shot(String name) {
        Bitmap b = ui.takeScreenshot();
        if (b == null) return;
        try (FileOutputStream f = new FileOutputStream(new File(out, String.format("%02d-%s.jpg", ++shots, name)))) { b.compress(Bitmap.CompressFormat.JPEG, 85, f); }
        catch (Exception e) { Log.w(TAG, e); }
    }

    private static void sleep(int s) { SystemClock.sleep(s * 1000L); }
    private static String time(long began) { return String.format("%.1f s: ", (SystemClock.elapsedRealtime() - began) / 1000.0); }
    private void fact(String s) { said.append(s).append('\n'); for (String l : s.split("\n")) Log.i(TAG, l); }   // the log is what always comes back
    private void problem(String s) { bad = true; fact("PROBLEM " + s); }
}
