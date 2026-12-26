package com.rimdroid.premium;

import com.rimdroid.R;
import android.content.Context;
import android.content.SharedPreferences;

import com.rimdroid.LauncherPreferences;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * The Thrumbo that lives on Home: how happy it is, how many berries it had today, whether it naps,
 * and the news it brings (saves synced, an update, the colony's day). Kept in the launcher's prefs.
 *
 * <p>Happiness drifts down slowly while nobody visits and goes up with pats and berries; it never
 * drops below a fifth, so a Thrumbo left alone for a week is lonely, not sad. Three berries a day.
 */
final class ThrumboPet {
    private ThrumboPet() {}

    static final int BERRIES_PER_DAY = 3;

    private static final String KEY_ON = "pd_pet_on";          // shown on Home (Settings switch)
    private static final String KEY_MET = "pd_pet_met";        // first day together, ms
    private static final String KEY_HAPPY = "pd_pet_happy";    // 0..1, as of KEY_AT
    private static final String KEY_AT = "pd_pet_at";
    private static final String KEY_FED_DAY = "pd_pet_fed_day"; // yyyymmdd of KEY_FED
    private static final String KEY_FED = "pd_pet_fed";
    private static final String KEY_SEEN = "pd_pet_seen";      // the news last seen on the page

    private static final float FLOOR = 0.2f, START = 0.6f;
    private static final float DRIFT_PER_HOUR = 0.02f, PAT = 0.06f, BERRY = 0.12f;

    private static SharedPreferences prefs() {
        return LauncherPreferences.requireSingleton().getSharedPrefs();
    }

    static boolean switchedOn() { return prefs().getBoolean(KEY_ON, true); }

    static void setSwitchedOn(boolean on) { prefs().edit().putBoolean(KEY_ON, on).apply(); }

    private static long met() {
        long met = prefs().getLong(KEY_MET, 0);
        if (met == 0) {
            met = System.currentTimeMillis();
            prefs().edit().putLong(KEY_MET, met).putFloat(KEY_HAPPY, START).putLong(KEY_AT, met).apply();
        }
        return met;
    }

    /** Days since the two of you met, counting the first as 1. */
    static int friendDays() {
        return (int) ((System.currentTimeMillis() - met()) / 86_400_000L) + 1;
    }

    static float happiness() {
        met();
        float h = prefs().getFloat(KEY_HAPPY, START);
        long at = prefs().getLong(KEY_AT, System.currentTimeMillis());
        float hours = Math.max(0, (System.currentTimeMillis() - at) / 3_600_000f);
        return Math.max(FLOOR, h - hours * DRIFT_PER_HOUR);
    }

    private static void setHappiness(float h) {
        prefs().edit().putFloat(KEY_HAPPY, Math.max(FLOOR, Math.min(1f, h)))
                .putLong(KEY_AT, System.currentTimeMillis()).apply();
    }

    /** One to five hearts. */
    static int hearts() { return Math.max(1, Math.min(5, 1 + Math.round(happiness() * 4))); }

    private static int today() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH);
    }

    static int berriesToday() {
        return prefs().getInt(KEY_FED_DAY, 0) == today() ? prefs().getInt(KEY_FED, 0) : 0;
    }

    static int berriesLeft() { return Math.max(0, BERRIES_PER_DAY - berriesToday()); }

    /** Gives a berry if any are left today. */
    static boolean feed() {
        int left = berriesLeft();
        if (left <= 0) return false;
        prefs().edit().putInt(KEY_FED_DAY, today()).putInt(KEY_FED, berriesToday() + 1).apply();
        setHappiness(happiness() + BERRY);
        return true;
    }

    static void pat() { setHappiness(happiness() + PAT); }

    /** Late at night it naps (11 PM to 7 AM, the phone's time). */
    static boolean napping() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h >= 23 || h < 7;
    }

    static String moodWord() {
        android.content.Context c = com.rimdroid.RimDroidApplication.APP;
        if (napping()) return c.getString(R.string.pd_th_mood_sleepy);
        float h = happiness();
        if (h >= 0.7f) return c.getString(R.string.pd_th_mood_happy);
        if (h >= 0.4f) return c.getString(R.string.pd_th_mood_content);
        return c.getString(R.string.pd_th_mood_missed);
    }

    // ---- news ----

    static final int SYNC = 0, UPDATE = 1, MILESTONE = 2, DISCORD = 3;

    static final class News {
        final int kind;
        final String text;
        /** The Discord announcement, for DISCORD news. */
        final DiscordNews.Post post;
        News(int kind, String text) { this(kind, text, null); }
        News(int kind, String text, DiscordNews.Post post) { this.kind = kind; this.text = text; this.post = post; }
    }

    /** The colony's day as a number, from Home's "Day 60" (0 when unknown). */
    static int colonyDay(HomeModel m) {
        if (m == null || m.day == null) return 0;
        String digits = m.day.replaceAll("[^0-9]", "");
        try { return digits.isEmpty() ? 0 : Integer.parseInt(digits); } catch (NumberFormatException e) { return 0; }
    }

    static List<News> news(Context c, HomeModel m) {
        List<News> out = new ArrayList<>();
        if (m != null && m.instance != null && CloudSync.isOn(c) && CloudSync.lastSync(m.instance) > 0)
            out.add(new News(SYNC, c.getString(CloudSync.gog(c) ? R.string.pd_th_news_sync_gog : R.string.pd_th_news_sync)));
        if (AppUpdate.switchedOn() && AppUpdate.known() != null)
            out.add(new News(UPDATE, c.getString(R.string.pd_th_news_update)));
        DiscordNews.Post post = DiscordNews.latest(c);
        if (post != null) out.add(new News(DISCORD, post.title, post));
        int day = colonyDay(m);
        if (day > 0) {
            out.add(new News(MILESTONE, c.getString(R.string.pd_th_news_day, HomeModel.displayName(c, m.colonyName), day)));
        }
        return out;
    }

    /** What the news says right now, to tell new news from news already seen. */
    private static String newsKey(Context c, HomeModel m) {
        AppUpdate.Release r = AppUpdate.switchedOn() ? AppUpdate.known() : null;
        DiscordNews.Post post = DiscordNews.latest(c);
        return (r != null ? r.tag : "") + "|" + (colonyDay(m) / 10) + "|" + (post != null ? post.at : 0);
    }

    /** Old seen-keys had no Discord part: read them as "no announcement seen yet" rather than as new news. */
    private static String upgrade(String seen) {
        return seen != null && seen.indexOf('|') == seen.lastIndexOf('|') ? seen + "|0" : seen;
    }

    /** Something new since the page was last opened: an update, a Discord announcement, or another ten colony days. */
    static boolean hasNews(Context c, HomeModel m) {
        String seen = upgrade(prefs().getString(KEY_SEEN, null));
        if (seen == null) return false;   // a new friend brings no news on day one
        return !seen.equals(newsKey(c, m));
    }

    static void markSeen(Context c, HomeModel m) { prefs().edit().putString(KEY_SEEN, newsKey(c, m)).apply(); }

    /** Seen-news starts from today on first meeting, so the marks pulse only for what comes later. */
    static void meet(Context c, HomeModel m) {
        met();
        if (prefs().getString(KEY_SEEN, null) == null) markSeen(c, m);
    }

    /** What the Thrumbo says when the page opens. */
    static String greeting(HomeModel m) {
        android.content.Context c = com.rimdroid.RimDroidApplication.APP;
        if (napping()) return c.getString(R.string.pd_th_hi_nap);
        if (AppUpdate.switchedOn() && AppUpdate.known() != null) return c.getString(R.string.pd_th_hi_update);
        int day = colonyDay(m);
        if (day > 0 && day % 10 == 0) return c.getString(R.string.pd_th_hi_day10, day);
        if (berriesToday() == 0) return c.getString(R.string.pd_th_hi_berry);
        if (happiness() < 0.4f) return c.getString(R.string.pd_th_hi_missed);
        if (day > 0) return c.getString(R.string.pd_th_hi_day, day);
        return c.getString(R.string.pd_th_hi);
    }
}
