package com.rimdroid.premium;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.util.Log;
import android.widget.LinearLayout;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.rimdroid.Haptics;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Mobile data guard (L11): before a big download (over 50 MB: the game, DLC, Workshop mods, app
 * updates) on mobile data or a metered Wi-Fi (a hotspot), a sheet with the size, "Wait for Wi-Fi"
 * and "Use mobile data", and "Don't ask again". Waiting starts the download by itself the moment an
 * unmetered network is back. Small transfers (cloud saves, reports, update checks) never ask.
 */
final class DataGuard {
    private static final String TAG = "RimDroid/DataGuard";
    private static final String KEY_ASK = "pd_data_ask";        // Settings > Downloads (on)
    private static final String KEY_ALWAYS = "pd_data_always";  // "" ask, "wifi" or "mobile" (Don't ask again)
    static final long LIMIT = 50L * 1024 * 1024;

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final List<Wait> waiting = new ArrayList<>();
    private static ConnectivityManager.NetworkCallback watch;

    /** The first setup's download: its page comes back to it by itself, so the wait has a name there. */
    static final String SETUP = "setup";

    private static final class Wait {
        final String name;   // null: nobody asks for it again
        final Runnable go;
        Wait(String name, Runnable go) { this.name = name; this.go = go; }
    }

    private DataGuard() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** The Settings switch: on while the guard asks (no remembered answer). */
    static boolean asking() { return prefs().getBoolean(KEY_ASK, true) && always().isEmpty(); }

    static String always() { return prefs().getString(KEY_ALWAYS, ""); }

    /** Switched on: ask again (a remembered answer is forgotten). Off: big downloads just go. */
    static void setAsking(boolean on) {
        prefs().edit().putBoolean(KEY_ASK, on).putString(KEY_ALWAYS, "").apply();
    }

    /** Settings' line under the switch. */
    static String meta() {
        switch (always()) {
            case "wifi": return com.rimdroid.RimDroidApplication.APP.getString(R.string.pd_dg_meta_wifi);
            case "mobile": return com.rimdroid.RimDroidApplication.APP.getString(R.string.pd_dg_meta_mobile);
            default: return com.rimdroid.RimDroidApplication.APP.getString(R.string.pd_dg_meta);
        }
    }

    /** On mobile data, or on a Wi-Fi that counts like it (a phone's hotspot). */
    static boolean metered(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        if (cm == null || cm.getActiveNetwork() == null) return false;   // offline: the download says so itself
        return cm.isActiveNetworkMetered();
    }

    /**
     * Runs {@code go} now, unless it's a big download on mobile data: then the sheet asks first.
     * {@code bytes} below 0 means the size isn't known (a collection): it asks without one.
     */
    static void check(Activity a, long bytes, Runnable go) { check(a, null, bytes, go, null); }

    /** Whether a download of this size would not just go: the sheet, or "always wait for Wi-Fi". */
    static boolean holds(Context c, long bytes) {
        return prefs().getBoolean(KEY_ASK, true) && metered(c) && (bytes < 0 || bytes >= LIMIT) && !always().equals("mobile");
    }

    /**
     * The same with a name for the wait ({@link #waits}). {@code closed} runs when the sheet is gone,
     * whatever was picked. True: the sheet is open now.
     */
    static boolean check(Activity a, String name, long bytes, Runnable go, Runnable closed) {
        if (!holds(a, bytes)) { go.run(); return false; }
        if (always().equals("wifi")) { waitForWifi(a, name, go); if (name == null) say(a); return false; }
        LinearLayout rows = PdUi.group(a);
        MaterialSwitch remember = PdUi.toggle(a, false);
        LinearLayout rr = PdUi.row(a, a.getString(R.string.pd_dg_remember), a.getString(R.string.pd_dg_remember_meta), remember);
        rr.setOnClickListener(v -> remember.toggle());
        PdUi.addRow(rows, rr);
        String message = bytes >= 0 ? a.getString(R.string.pd_dg_msg_size, Formatter.formatShortFileSize(a, bytes)) : a.getString(R.string.pd_dg_msg);
        new Sheet(a, a.getString(R.string.pd_dg_title))
                .icon(R.drawable.ic_pd_s_download, Sheet.TINT_AMBER)
                .message(message)
                .content(rows)
                .other(a.getString(R.string.pd_dg_use_mobile), () -> {
                    if (remember.isChecked()) prefs().edit().putString(KEY_ALWAYS, "mobile").apply();
                    go.run();
                })
                .confirm(a.getString(R.string.pd_dg_wait), false, () -> {
                    if (remember.isChecked()) prefs().edit().putString(KEY_ALWAYS, "wifi").apply();
                    waitForWifi(a, name, go);
                    if (name == null) say(a);   // a page with a name for it says so itself
                })
                .onClose(closed)
                .show();
        return true;
    }

    private static void say(Activity a) {
        if (a instanceof PremiumActivity) ((PremiumActivity) a).say(a.getString(R.string.pd_dg_waiting), Haptics.TAP);
        else android.widget.Toast.makeText(a, a.getString(R.string.pd_dg_waiting), android.widget.Toast.LENGTH_SHORT).show();
    }

    /** Whether a download waits for Wi-Fi now (the Workshop and the update card can say so). */
    static synchronized boolean anyWaiting() { return !waiting.isEmpty(); }

    static synchronized boolean waits(String name) {
        for (Wait w : waiting) if (name.equals(w.name)) return true;
        return false;
    }

    /** Doesn't wait any longer; what would have started, or null. */
    static synchronized Runnable take(String name) {
        for (Wait w : waiting) {
            if (name.equals(w.name)) { waiting.remove(w); return w.go; }
        }
        return null;
    }

    private static synchronized void waitForWifi(Context c, String name, Runnable go) {
        if (name != null) take(name);   // asked again: one download, not two
        waiting.add(new Wait(name, go));
        if (watch != null) return;
        ConnectivityManager cm = c.getApplicationContext().getSystemService(ConnectivityManager.class);
        if (cm == null) return;
        watch = new ConnectivityManager.NetworkCallback() {
            @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    UI.post(() -> release(cm));
                }
            }
        };
        try {
            cm.registerDefaultNetworkCallback(watch);
        } catch (RuntimeException e) {
            Log.w(TAG, "can't watch the network", e);
            watch = null;
        }
    }

    private static void release(ConnectivityManager cm) {
        List<Wait> go;
        synchronized (DataGuard.class) {
            if (watch == null) return;
            try { cm.unregisterNetworkCallback(watch); } catch (RuntimeException ignored) {}
            watch = null;
            go = new ArrayList<>(waiting);
            waiting.clear();
        }
        Log.i(TAG, "on Wi-Fi again: starting " + go.size() + " waiting download(s)");
        for (Wait w : go) {
            try { w.go.run(); } catch (RuntimeException e) { Log.w(TAG, "waiting download failed to start", e); }
        }
    }
}
