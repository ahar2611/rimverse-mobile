package com.rimdroid.premium;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.ClrActivity;
import com.rimdroid.GpuInfo;
import com.rimdroid.Haptics;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

/**
 * "Test my phone" (Dec 31, Lanney, for beta 9): the game plays by itself for some minutes in a small test colony and the
 * player sees how it went. The same run as on Google's phones ({@link TestRun}), without the player's mods, and like a
 * test game of {@link FindMod} it saves nothing and counts nowhere. The result stays on the phone until the player sends
 * it; what goes is exactly what "See what is sent" shows ({@link #payload}).
 */
public final class PhoneTest {
    private static final String TAG = "RimDroid/PhoneTest";
    private static final String ENDPOINT = DeviceResults.ENDPOINT.replace("/devices", "/phone-tests");
    private static final String EXTRA_KIND = "rimverse.phone_test";
    /** The first Mobile UI that knows the test colony. */
    private static final String NEEDS_MOBILE_UI = "0.4.12";

    /** Why one stopped early, in the result. */
    public static final String TOUCH = "touch", BACK = "back", LEFT = "left";
    static final String HEAT = "heat", BATTERY = "battery";

    /** Seconds until a colony that doesn't come up ends it. */
    static final int LIMIT = 900;
    static final int BATTERY_START = 30, BATTERY_STOP = 15;
    private static final long ROOM = 1L << 30;
    private static final int A_DAY = 3;

    enum Kind {
        QUICK(120, ""),
        /** Also the planet and Build, each twice, and a finger that slides over the map. */
        FULL(240, "RIMVERSE_TEST_OPEN=1 RIMVERSE_TEST_SLIDES=60");

        final int seconds;
        final String env;

        Kind(int seconds, String env) {
            this.seconds = seconds;
            this.env = env;
        }

        String word() { return name().toLowerCase(Locale.ROOT); }
    }

    private static final String KEY_KIND = "pd_pt_kind", KEY_LIKE = "pd_pt_like", KEY_BEGAN = "pd_pt_began", KEY_DAY = "pd_pt_day",
            KEY_RESULT = "pd_pt_result", KEY_DUE = "pd_pt_due", KEY_BEFORE = "pd_pt_before_";

    private PhoneTest() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    // ---- The game's side ----

    /** The test this start of the game is for, or null. */
    static Kind asked(Intent i) {
        String k = i == null ? null : i.getStringExtra(EXTRA_KIND);
        for (Kind kind : Kind.values()) if (kind.name().equals(k)) return kind;
        return null;
    }

    /** Rimverse Test: this start is the one a player's phone test makes (quick or full), not one with the package's colony. */
    static void asPlayer(Intent game, String kind) {
        if (kind == null) return;
        game.removeExtra(ClrActivity.EXTRA_LOAD_SAVE);
        game.putExtra(ClrActivity.EXTRA_SEARCH, true).putExtra(EXTRA_KIND, kind.toUpperCase(Locale.ROOT));
    }

    /** Less than this much and no charger. */
    static boolean batteryLow(Context c, int percent) {
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null || b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) return false;
        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), of = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        return level >= 0 && of > 0 && level * 100 / of < percent;
    }

    // ---- Starting ----

    static boolean possible(GameInstance gi) {
        if (gi == null || !AppUpdate.beta()) return false;
        File dir = new File(gi.getGamePath());
        return CrashWatch.order(dir).contains(BundledMobileUiMod.PACKAGE_ID)
                && HarmonyUpdate.compare(BundledMobileUiMod.installedVersion(dir), NEEDS_MOBILE_UI) >= 0;
    }

    /** From Settings: what it is, or the last result while it waits for an answer. */
    static void open(PremiumActivity a, GameInstance gi) {
        if (!possible(gi)) return;
        if (InstanceShortcuts.isGameRunning(a)) { a.say(a.getString(R.string.update_game_running), Haptics.WARNING); return; }
        JsonObject r = result();
        if (r != null) { card(a, r); return; }
        int not = notNow(a, gi);
        Sheet s = new Sheet(a, a.getString(R.string.pd_pt_title)).icon(R.drawable.ic_pd_s_gauge, Sheet.TINT_AMBER);
        if (not != 0) { s.message(a.getString(not)).ok(a.getString(R.string.pd_x_close), null).show(); return; }
        s.message(a.getString(R.string.pd_pt_intro))
                .item(R.drawable.ic_pd_s_pulse, a.getString(R.string.pd_pt_quick), () -> play(a, gi, Kind.QUICK))
                .item(R.drawable.ic_pd_s_gauge, a.getString(R.string.pd_pt_full), () -> play(a, gi, Kind.FULL))
                .cancelLabel(a.getString(R.string.pd_crash_not_now)).show();
    }

    /** What speaks against a test now, 0 = nothing. A warm phone would only measure its own heat. */
    private static int notNow(Context c, GameInstance gi) {
        if (batteryLow(c, BATTERY_START)) return R.string.pd_pt_battery;
        PowerManager pm = c.getSystemService(PowerManager.class);
        if (pm != null && pm.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_MODERATE) return R.string.pd_pt_hot;
        if (new File(gi.getGamePath()).getUsableSpace() < ROOM) return R.string.pd_pt_storage;
        return today() >= A_DAY && OurPhone.why(c) == null ? R.string.pd_pt_enough : 0;
    }

    private static String day() { return java.time.LocalDate.now().toString(); }

    private static int today() {
        String[] d = prefs().getString(KEY_DAY, "").split(" ");
        return d.length == 2 && d[0].equals(day()) ? Integer.parseInt(d[1]) : 0;
    }

    private static void play(PremiumActivity a, GameInstance gi, Kind kind) {
        String like = kind.word() + " " + com.rimdroid.GameBuilds.installedVersion(new File(gi.getGamePath())) + " "
                + PerfPreset.effective(a) + " " + gi.settings().getTexTier();
        prefs().edit().putString(KEY_KIND, kind.name()).putString(KEY_LIKE, like).apply();
        a.play(null, CrashWatch.Run.PHONE_TEST);
    }

    /** Play of a phone test, off the main thread. */
    static void starting(Context c) {
        // The last one's lines: a start that never gets to writing its own would be told with them.
        File lines = TestRun.file(c);
        if (lines.exists() && !lines.delete()) Log.w(TAG, "the last test's lines are still there");
        prefs().edit().putLong(KEY_BEGAN, System.currentTimeMillis()).putString(KEY_DAY, day() + " " + (today() + 1))
                .remove(KEY_RESULT).remove(KEY_DUE).commit();
    }

    static void dress(Context c, Intent game) {
        game.putExtra(EXTRA_KIND, prefs().getString(KEY_KIND, Kind.QUICK.name()));
        game.putExtra(ClrActivity.EXTRA_START_TITLE, c.getString(R.string.pd_pt_run));
        game.putExtra(StartCover.EXTRA_META, c.getString(R.string.pd_pt_cover));
    }

    // ---- After it ----

    /** {@link CrashWatch#check}: the game is over. {@code said}: how Android says it ended, null when it was no crash. */
    static void ended(Context c, GameInstance gi, boolean crashed, boolean memory, String said) {
        SharedPreferences p = prefs();
        Kind kind = Kind.valueOf(p.getString(KEY_KIND, Kind.QUICK.name()));
        String like = p.getString(KEY_LIKE, "");
        JsonObject t = PhoneTestResult.read(lines(c), kind.word(), crashed, memory);
        String end = t.get("end").getAsString();
        Log.i(TAG, "phone test ended: " + end);
        JsonObject s = new JsonObject();
        s.addProperty("session", p.getLong(KEY_BEGAN, 0));
        s.addProperty("appVersion", CrashWatch.ranIn());
        String mod = gi == null ? null : ReportSender.modVersion(gi);
        if (mod != null) s.addProperty("modVersion", mod);
        if (gi != null) s.addProperty("gameVersion", com.rimdroid.GameBuilds.installedVersion(new File(gi.getGamePath())));
        s.addProperty("preset", PerfPreset.effective(c));
        s.addProperty("presetSource", PerfPreset.source(c));
        boolean died = end.equals(PhoneTestResult.CRASH) || end.equals(PhoneTestResult.MEMORY);
        if (died) s.addProperty("crashed", true);
        if (died && said != null) s.addProperty("exitReason", said.length() > 120 ? said.substring(0, 120) : said);
        JsonObject before = parse(p.getString(KEY_BEFORE + kind.name(), null));
        SharedPreferences.Editor e = p.edit();
        if (PhoneTestResult.comparable(before, t, like)) t.add("before", before);
        if (end.equals(PhoneTestResult.DONE) && !PhoneTestResult.hot(t))
            e.putString(KEY_BEFORE + kind.name(), PhoneTestResult.forLater(t, CrashWatch.ranIn(), mod, like).toString());
        s.add("phoneTest", t);
        // Stopped before anything was measured: nothing to show.
        if (end.equals(PhoneTestResult.STOPPED) && PhoneTestResult.fps(t, PhoneTestResult.MAP[0]) < 0 && !t.get("why").getAsString().equals(HEAT)) {
            e.apply();
            return;
        }
        e.putString(KEY_RESULT, s.toString()).putBoolean(KEY_DUE, true).apply();
    }

    private static String lines(Context c) {
        File f = TestRun.file(c);
        try { return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : ""; }
        catch (java.io.IOException e) { Log.w(TAG, "the test's lines can't be read: " + e); return ""; }
    }

    private static JsonObject parse(String s) {
        try { return s == null ? null : JsonParser.parseString(s).getAsJsonObject(); }
        catch (RuntimeException e) { Log.w(TAG, "not readable: " + e); return null; }
    }

    private static JsonObject result() { return parse(prefs().getString(KEY_RESULT, null)); }

    static boolean due() { return prefs().getBoolean(KEY_DUE, false); }

    private static java.lang.ref.WeakReference<PremiumActivity> on = new java.lang.ref.WeakReference<>(null);

    /** Every rebuilt Home looks for a result: one card on this one. */
    static void openDue(PremiumActivity a) {
        JsonObject r = result();
        if (r == null || on.get() == a) return;
        on = new java.lang.ref.WeakReference<>(a);
        card(a, r);
    }

    private static void card(PremiumActivity a, JsonObject s) {
        JsonObject t = s.getAsJsonObject("phoneTest"), before = t.has("before") ? t.getAsJsonObject("before") : null;
        String end = t.get("end").getAsString(), why = t.has("why") ? t.get("why").getAsString() : "";
        boolean died = end.equals(PhoneTestResult.CRASH) || end.equals(PhoneTestResult.MEMORY);
        LinearLayout g = PdUi.group(a);
        if (died) row(a, g, R.string.pd_pt_where, place(a, t.get("where").getAsString()), null);
        if (t.has("loadSec")) row(a, g, R.string.pd_pt_load, seconds(t.get("loadSec").getAsInt()),
                before != null && before.has("loadSec") ? seconds(before.get("loadSec").getAsInt()) : null);
        int[] names = { R.string.pd_pt_slow, R.string.pd_pt_fast, R.string.pd_pt_far };
        for (int i = 0; i < names.length; i++) {
            double fps = PhoneTestResult.fps(t, PhoneTestResult.MAP[i]), was = PhoneTestResult.fps(before, PhoneTestResult.MAP[i]);
            if (fps >= 0) row(a, g, names[i], fps(a, fps), was < 0 ? null : fps(a, was));
        }
        String saw = PhoneTestResult.picture(t);
        if (t.has("loadSec")) row(a, g, R.string.pd_pt_picture, a.getString(saw == null ? R.string.pd_pt_unknown : saw.equals(PictureCheck.OK) ? R.string.pd_pt_fine
                : saw.equals(PictureCheck.STILL) ? R.string.pd_pt_still : R.string.pd_pt_black), null);
        int errors = PhoneTestResult.refused(t);
        if (errors >= 0) row(a, g, R.string.pd_pt_errors, String.format(Locale.getDefault(), "%d", errors), null);
        Sheet sh = new Sheet(a, a.getString(died ? R.string.pd_pt_crashed : end.equals(PhoneTestResult.LATE) ? R.string.pd_pt_late
                : end.equals(PhoneTestResult.DONE) ? R.string.pd_pt_done : R.string.pd_pt_stopped))
                .icon(died ? R.drawable.ic_pd_s_alert : R.drawable.ic_pd_s_gauge, died ? Sheet.TINT_WARN : Sheet.TINT_AMBER);
        String more = end.equals(PhoneTestResult.MEMORY) ? a.getString(R.string.pd_pt_memory) : why.equals(HEAT) ? a.getString(R.string.pd_pt_heat)
                : why.equals(BATTERY) ? a.getString(R.string.pd_pt_low) : null;
        sh.message((more == null ? "" : more + "\n") + a.getString(R.string.pd_pt_ask));
        if (g.getChildCount() > 0) sh.content(g);
        sh.item(R.drawable.ic_pd_s_doc, a.getString(R.string.pd_pt_see), () -> see(a, s))
                .danger(a.getString(R.string.pd_c_delete), PhoneTest::forget)
                .cancelLabel(a.getString(R.string.pd_crash_not_now))
                .confirm(a.getString(R.string.pd_rp_send), false, () -> send(a, s))
                .onClose(() -> prefs().edit().remove(KEY_DUE).apply()).show();
    }

    private static void row(Context c, LinearLayout g, int name, String value, String before) {
        PdUi.addRow(g, PdUi.row(c, c.getString(name), before == null ? null : c.getString(R.string.pd_pt_before, before),
                PdUi.text(c, value, 15, 600, PdUi.TEXT)));
    }

    private static String fps(Context c, double fps) { return String.format(Locale.getDefault(), "%d %s", Math.round(fps), c.getString(R.string.hud_fps)); }

    private static String seconds(int s) {
        return android.icu.text.MeasureFormat.getInstance(Locale.getDefault(), android.icu.text.MeasureFormat.FormatWidth.SHORT)
                .format(new android.icu.util.Measure(s, android.icu.util.MeasureUnit.SECOND));
    }

    static String place(Context c, String part) {
        int i = java.util.Arrays.asList(PhoneTestResult.MAP).indexOf(part);
        return c.getString(part.equals("start") ? R.string.pd_pt_load : i == 0 || part.equals("settle") || part.equals("slides") ? R.string.pd_pt_slow : i == 1 ? R.string.pd_pt_fast
                : i == 2 ? R.string.pd_pt_far : R.string.pd_pt_elsewhere);
    }

    /** Word for word what goes, and back to the card. */
    private static void see(PremiumActivity a, JsonObject s) {
        new Thread(() -> {   // the graphics chip is asked for its name
            String all = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(payload(a.getApplicationContext(), s));
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                android.widget.TextView t = PdUi.text(a, all, 12, 400, PdUi.MUTED);
                t.setTypeface(android.graphics.Typeface.MONOSPACE);
                t.setTextDirection(View.TEXT_DIRECTION_LTR);
                new Sheet(a, a.getString(R.string.pd_pt_see)).icon(R.drawable.ic_pd_s_doc, Sheet.TINT_INFO)
                        .message(a.getString(R.string.pd_pt_see_meta)).content(t)
                        .ok(a.getString(R.string.pd_x_close), null).onClose(() -> { if (!a.isFinishing()) card(a, s); }).show();
            });
        }, "rd-phone-test").start();
    }

    /** A game's own message about the phone, and what the test found. */
    static JsonObject payload(Context c, JsonObject s) {
        JsonObject o = DeviceResults.payload(c, s);
        GpuInfo g = GpuInfo.query();
        if (g.version != null) o.addProperty("driver", g.version);
        o.add("phoneTest", s.get("phoneTest"));
        return o;
    }

    private static void send(PremiumActivity a, JsonObject s) {
        Context app = a.getApplicationContext();
        new Thread(() -> {
            int code;
            try { code = DeviceResults.post(ENDPOINT, payload(app, s)); }
            catch (java.io.IOException e) { Log.i(TAG, "not sent: " + e); code = 0; }
            Log.i(TAG, "sending: " + code);
            boolean ok = code >= 200 && code < 300;
            if (ok) forget();
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                a.say(a.getString(ok ? R.string.pd_pt_sent : R.string.pd_pt_failed), ok ? Haptics.SUCCESS : Haptics.ERROR);
            });
        }, "rd-phone-test").start();
    }

    private static void forget() { prefs().edit().remove(KEY_RESULT).remove(KEY_DUE).apply(); }
}
