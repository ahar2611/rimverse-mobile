package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.BuildConfig;
import com.rimdroid.LauncherPreferences;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * How far a first setup gets (Dec 28, Lanney: "Yes, count the steps"). {@link SetupReport} only tells of
 * setups that end with a game; who gave up is in none of them. So each step that opens is told to
 * rimverse.app once per version of the app, as one word and nothing else: no install number, phone, time
 * or error. As the first open (D14, {@link PhoneClasses}) it goes out unless sharing was switched off,
 * and never from a phone of ours.
 */
final class SetupCount {
    private static final String TAG = "RimDroid/SetupCount";
    private static final String KEY_VERSION = "pd_steps_version", KEY_TOLD = "pd_steps_told";
    static final String FINISH = "finish";
    /** The steps of {@link SetupReport}. The site takes no other word. */
    static final Set<String> WORDS = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "welcome", "signin", "approve", "code", "gog_signin", "gog_library", "download", "copy", "install", FINISH)));

    /** What this version has told and what waits for a connection. No Android here: unit-tested. */
    static final class Steps {
        private final Set<String> told = new HashSet<>();
        private final Set<String> waiting = new LinkedHashSet<>();

        /** @param keptVersion the version that told {@code kept}: another one starts over */
        Steps(String version, String keptVersion, String kept) {
            if (version.equals(keptVersion) && kept != null) told.addAll(Arrays.asList(kept.split(" ")));
        }

        /** A step opened: true when it is new. */
        boolean open(String word) { return WORDS.contains(word) && !told.contains(word) && waiting.add(word); }

        List<String> waiting() { return new ArrayList<>(waiting); }

        /** @return everything told so far, to keep */
        String told(String word) {
            waiting.remove(word);
            told.add(word);
            return String.join(" ", told);
        }

        void drop() { waiting.clear(); }
    }

    /** Whether a step counts. {@code first}: the setup that runs began without a game. */
    static boolean counts(boolean answered, boolean switchedOn, boolean first) { return first && (switchedOn || !answered); }

    private static Steps steps;
    private static boolean first;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "rd-setup-count");
        t.setDaemon(true);
        return t;
    });

    private SetupCount() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    private static boolean mayGo(boolean first) { return counts(DeviceResults.answered(), DeviceResults.switchedOn(), first); }

    /** A step opened, or was drawn again. */
    static synchronized void step(Context context, String word) {
        if (context == null || !mayGo(true)) return;
        if (!first && (FINISH.equals(word) || HomeModel.hasGame())) return;
        first = !FINISH.equals(word);
        if (steps == null) steps = new Steps(BuildConfig.VERSION_NAME, prefs().getString(KEY_VERSION, null), prefs().getString(KEY_TOLD, null));
        if (!steps.open(word)) return;
        Context c = context.getApplicationContext();
        String ours = OurPhone.why(c);
        if (ours != null) { Log.i(TAG, word + ": not counted, a phone of ours (" + ours + ")"); return; }
        IO.execute(() -> send(c));
    }

    /** What waits, each in a request of its own; without a connection the next step takes it along. */
    private static void send(Context c) {
        List<String> words;
        synchronized (SetupCount.class) {
            if (!mayGo(true)) steps.drop();
            words = steps.waiting();
        }
        for (String word : words) try {
            HttpURLConnection h = (HttpURLConnection) new URL(PhoneClasses.URL_LIST + "?step=" + word).openConnection();
            try {
                h.setConnectTimeout(10_000);
                h.setReadTimeout(15_000);
                h.setRequestProperty("User-Agent", OurPhone.agent(c));
                int code = h.getResponseCode();   // the list itself isn't read here
                Log.i(TAG, word + ": " + code);
                if (code != 200) return;
            } finally {
                h.disconnect();
            }
            synchronized (SetupCount.class) {
                prefs().edit().putString(KEY_VERSION, BuildConfig.VERSION_NAME).putString(KEY_TOLD, steps.told(word)).apply();
            }
        } catch (Exception e) {
            Log.i(TAG, word + " waits: " + e);
            return;
        }
    }
}
