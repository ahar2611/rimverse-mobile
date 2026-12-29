package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.rimdroid.BuildConfig;
import com.rimdroid.GameBuilds;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "Looks wrong on my phone" on a mod's page: one tap says that a mod runs but has, for example, a broken window.
 * We check such a mod before it says "Works on phone" again ({@link PhoneVotes#HOLD}). Offered only for Workshop mods
 * that a game on this phone has run with. Nothing goes out before the tap, and then: the mod's Workshop number, the
 * phone's model and screen, the app, Mobile UI and RimWorld versions, and the install number, so one phone counts
 * once. A second tap takes it back. Contract: data-api.md, "Looks wrong from the app".
 *
 * Only the newest answer about a mod counts, so what waits for the network is the mod, not the message.
 */
final class LooksWrong {
    private static final String TAG = "RimDroid/LooksWrong";
    private static final String KEY_PLAYED = "pd_mods_run_here", KEY_TOLD = "pd_looks_wrong", KEY_WAITING = "pd_looks_wrong_waiting";
    private static final int KEPT_DAYS = 14;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> new Thread(r, "rd-looks"));

    private LooksWrong() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    private static Set<String> get(String key) { return new HashSet<>(prefs().getStringSet(key, Collections.emptySet())); }

    /** A game with these mods has just ended (Workshop numbers, {@link PlayedMods}). */
    static synchronized void played(JsonArray mods) {
        Set<String> s = get(KEY_PLAYED);
        boolean more = false;
        for (JsonElement e : mods) more |= s.add(e.getAsString());
        if (more) prefs().edit().putStringSet(KEY_PLAYED, s).apply();
    }

    /** Whether to offer it: this phone has seen the mod in a game. */
    static boolean offered(String workshopId) {
        return workshopId != null && !TestApp.ON && get(KEY_PLAYED).contains(workshopId);
    }

    /** Whether this phone says so. The server forgets it after two weeks, and then the button is back too. */
    static boolean told(String workshopId) { return fresh(get(KEY_TOLD), today()).contains(workshopId); }

    // What was said, and what still has to go out, are kept as "id@day" for two weeks.

    /** The mods of the entries that aren't too old yet. */
    static Set<String> fresh(Set<String> all, long today) {
        Set<String> ids = new HashSet<>();
        for (String e : all) if (dayOf(e) + KEPT_DAYS > today) ids.add(e.substring(0, e.indexOf('@')));
        return ids;
    }

    private static long dayOf(String e) { return Long.parseLong(e.substring(e.indexOf('@') + 1)); }

    /** The entries with this mod in or out, and without the old ones. */
    static Set<String> with(Set<String> all, String id, boolean in, long today) {
        Set<String> s = new HashSet<>();
        for (String e : all) if (!e.startsWith(id + "@") && dayOf(e) + KEPT_DAYS > today) s.add(e);
        if (in) s.add(id + "@" + today);
        return s;
    }

    private static synchronized void put(String key, String id, boolean in) {
        prefs().edit().putStringSet(key, with(get(key), id, in, today())).apply();
    }

    /** A mod this phone says looks wrong doesn't say "Works on phone" here, whatever the server's list still says. */
    static java.util.Map<String, String> over(java.util.Map<String, String> tags) {
        for (String id : fresh(get(KEY_TOLD), today())) tags.put(id, PhoneVotes.HOLD);
        return tags;
    }

    private static long today() { return System.currentTimeMillis() / 86_400_000L; }

    /** The player's tap: says it, or takes it back. {@code gi} may be null. */
    static void tell(Context context, GameInstance gi, String workshopId, boolean wrong) {
        Context c = context.getApplicationContext();
        put(KEY_TOLD, workshopId, wrong);
        put(KEY_WAITING, workshopId, true);
        IO.execute(() -> {
            sendWaiting(c, gi);
            if (waiting()) ReportJob.schedule(c);
        });
    }

    static boolean waiting() { return !fresh(get(KEY_WAITING), today()).isEmpty(); }

    static void flush(Context context) {
        Context c = context.getApplicationContext();
        if (waiting()) IO.execute(() -> sendWaiting(c, null));
    }

    /** Home and the network job at once send one after the other. A tap never waits for this lock. */
    private static final Object SENDING = new Object();

    /** Sends what waits and stops at the first that doesn't get through. Off the main thread. */
    static void sendWaiting(Context c, GameInstance gi) {
        synchronized (SENDING) { sendAll(c, gi); }
    }

    private static void sendAll(Context c, GameInstance gi) {
        for (String id : fresh(get(KEY_WAITING), today())) {
            boolean on = told(id);
            int code;
            try {
                code = JsonPost.send(ReportSender.ENDPOINT, message(c, gi != null ? gi : HomeModel.homeInstance(), id, on));
            } catch (IOException e) {
                return;
            }
            Log.i(TAG, id + (on ? ": " : " taken back: ") + code);
            if (later(code)) return;
            sent(id, on);
        }
    }

    /** Off the list, unless the player changed their mind while it was on its way. */
    private static synchronized void sent(String id, boolean on) {
        if (told(id) == on) put(KEY_WAITING, id, false);
    }

    /** 200 and 400 (a mod the server doesn't take) are the end of it; too many, or a server that is down, is not. */
    static boolean later(int code) { return code == 429 || code >= 500; }

    private static JsonObject message(Context c, GameInstance gi, String id, boolean on) {
        JsonObject o = new JsonObject();
        OurPhone.sign(c, o);
        o.addProperty("kind", "looks");
        o.addProperty("mod", id);
        o.addProperty("on", on);
        JsonObject info = new JsonObject();
        info.addProperty("appVersion", BuildConfig.VERSION_NAME.replace("-mobile", ""));
        String mod = gi != null ? ReportSender.modVersion(gi) : null, game = gi != null ? GameBuilds.installedVersion(new File(gi.getGamePath())) : null;
        if (mod != null) info.addProperty("modVersion", mod);
        if (game != null) info.addProperty("gameVersion", game);
        info.addProperty("device", ReportSender.device());
        info.addProperty("screen", screen(c));
        o.add("info", info);
        return o;
    }

    /** "2340x1080@420": the long side, the short side, dots per inch. */
    private static String screen(Context c) {
        DisplayMetrics m = new DisplayMetrics();
        c.getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(m);
        return Math.max(m.widthPixels, m.heightPixels) + "x" + Math.min(m.widthPixels, m.heightPixels) + "@" + m.densityDpi;
    }

    /** The small button on a mod's page. {@code done} hears whether it was said (true) or taken back. */
    static TextView button(Context c, GameInstance gi, String workshopId, java.util.function.Consumer<Boolean> done) {
        TextView b = PdUi.text(c, "", 13, 600, PdUi.MUTED);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setMinHeight(PdUi.dp(c, 44));
        b.setCompoundDrawablePadding(PdUi.dp(c, 8));
        b.setPadding(PdUi.dp(c, 12), PdUi.dp(c, 6), PdUi.dp(c, 14), PdUi.dp(c, 6));
        b.setBackground(GlassLook.pressable(c, PdUi.BUTTON_RADIUS));
        b.setClickable(true);
        b.setFocusable(true);
        label(b, told(workshopId));
        b.setOnClickListener(v -> {
            boolean wrong = !told(workshopId);
            tell(c, gi, workshopId, wrong);
            label(b, wrong);
            done.accept(wrong);
        });
        return b;
    }

    private static void label(TextView b, boolean told) {
        Context c = b.getContext();
        b.setText(text(told));
        int color = told ? PdUi.AMBER_TEXT : PdUi.MUTED;
        b.setTextColor(color);
        Drawable flag = c.getDrawable(R.drawable.ic_pd_s_flag);
        int size = PdUi.dp(c, 18);
        flag.setBounds(0, 0, size, size);
        b.setCompoundDrawablesRelative(flag, null, null, null);
        b.setCompoundDrawableTintList(ColorStateList.valueOf(color));
    }

    static int text(boolean told) { return told ? R.string.pd_lw_back : R.string.pd_lw_tell; }

    static int answer(boolean wrong) { return wrong ? R.string.pd_lw_thanks : R.string.pd_lw_taken_back; }
}
