package com.rimdroid.premium;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Test builds only (debuggable): finds text that doesn't fit, for the language tour (Lanney, Dec 21:
 * "Please do proper checks for all languages"). A broadcast opens a page and, a moment later, walks
 * every shown text of the screen (the whole page, scrolled or not) and of an open sheet, and writes
 * what it finds to files/textfit/&lt;label&gt;.txt in the app's external folder (adb pull-able):
 * <ul>
 * <li>CUT: the text ends in "…"</li>
 * <li>WIDE: a line is wider than its box</li>
 * <li>GONE: the text is shown but has no room at all (its neighbours take it)</li>
 * <li>HINT: an empty field's hint runs past the field</li>
 * <li>SPLIT: a line ends in the middle of a word</li>
 * <li>EDGE: the words of a button touch its edge</li>
 * <li>TALL: the lines are taller than their box (the bottom is cut)</li>
 * <li>CLIP: the box itself runs past a parent that cuts it (or the screen edge)</li>
 * <li>ROW: a sideways-scrolling row whose items don't all show (fine if meant to scroll)</li>
 * <li>ENGLISH: the text is a launcher text this language has no translation for</li>
 * </ul>
 * adb shell am broadcast -a com.rimverse.TEXTFIT -p com.rimverse.mobile --es label et-home [--es page mods]
 * [--es open ThrumboActivity] [--es press pd_wb_filters] [--ei scroll 1 [--ez side true]] ; tools/textfit/tour.py
 * runs it for every language. open hands every extra on to the screen it opens. press taps what shows the text
 * of that name, whatever the language, or has it as its description; scroll moves an open sheet if there is one.
 * --es ask STEAM (or GOG) shows the question about save sync, which only a real sign-in brings up.
 * --es ask CODE shows the step that asks for Steam's Guard code, APPROVE the one that waits for a yes in the Steam app.
 * --es ask SIGNED goes on as after a sign-in with a password on mobile data, with an account that doesn't exist.
 * --es say pd_s_dl_busy shows the text of that name as one of the app's short messages, over a sheet if one is open.
 * --es start minutes puts the game's start picture over the screen ({@link StartCover#sample}); off takes it away.
 * --es start phone-test does the same with the picture of a running phone test.
 */
public final class TextFitAudit {
    static final String ACTION = "com.rimverse.TEXTFIT";
    private static final String TAG = "TextFit";
    private static WeakReference<Activity> top = new WeakReference<>(null);
    private static WeakReference<Dialog> lastSheet = new WeakReference<>(null);
    private static StartCover picture;
    private static PhoneTestCover testing;
    private static Map<String, String> englishOnly;

    private TextFitAudit() {}

    static boolean on(Context c) {
        return (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    public static void install(Application app) {
        if (!on(app)) return;
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) { top = new WeakReference<>(a); }
            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        });
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { handle(app, i); }
        }, new IntentFilter(ACTION), Context.RECEIVER_EXPORTED);
    }

    static void sheet(Dialog d) {
        if (on(d.getContext())) lastSheet = new WeakReference<>(d);
    }

    private static void handle(Application app, Intent i) {
        String label = i.getStringExtra("label");
        String page = i.getStringExtra("page");
        String open = i.getStringExtra("open"), press = i.getStringExtra("press"), start = i.getStringExtra("start"), ask = i.getStringExtra("ask"),
                say = i.getStringExtra("say");
        int scroll = i.getIntExtra("scroll", -1);
        boolean side = i.getBooleanExtra("side", false);
        Handler h = new Handler(Looper.getMainLooper());
        if (open != null) {
            try {
                Intent go = new Intent(app, Class.forName("com.rimdroid.premium." + open));
                go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtras(i);
                app.startActivity(go);
            } catch (ClassNotFoundException e) {
                Log.w(TAG, "no screen " + open);
            }
        }
        Activity a = top.get();
        if (page != null && a instanceof PremiumActivity) ((PremiumActivity) a).showPage(page);
        h.postDelayed(() -> {
            Activity now = top.get();
            if (now == null) return;
            // As if Steam had asked for its Guard code, or for a yes in its app: those steps can be looked at without an account.
            if ("CODE".equals(ask) || "APPROVE".equals(ask)) {
                PremiumSetup.get().requestSteamGuardCode(false, null);
                if ("APPROVE".equals(ask)) PremiumSetup.get().submitCode("");
            }
            else if ("SIGNED".equals(ask)) PremiumSetup.get().asIfSignedIn(app);
            else if (ask != null) SaveSyncAsk.show(now, SaveSyncAsk.Cloud.valueOf(ask), null);
            if (press != null && !press(now, press)) Log.w(TAG, "nothing to press for " + press);
            if (say != null && now instanceof PremiumActivity) ((PremiumActivity) now).say(String.valueOf(ours(now, say)), com.rimdroid.Haptics.WARNING);
            if (start != null) {
                if (picture != null) picture.drop();
                if (testing != null) ((android.view.ViewGroup) testing.getParent()).removeView(testing);
                testing = null;
                boolean test = start.equals("phone-test");
                picture = test || start.equals("off") ? null : StartCover.sample(now, start);
                if (test) {
                    testing = new PhoneTestCover(now, () -> {});
                    testing.tell(PhoneTestResult.MAP[2], 48, 130);
                    ((android.view.ViewGroup) now.findViewById(android.R.id.content)).addView(testing);
                }
            }
            if (scroll >= 0) scrollPage(shownRoot(now), scroll, side);
            if (label != null) h.postDelayed(() -> write(app, now, label), 500);
        }, open != null ? 1500 : 900);
    }

    /** The open sheet, or the page when there is none. */
    private static View shownRoot(Activity a) {
        Dialog d = lastSheet.get();
        return d != null && d.isShowing() && d.getWindow() != null ? d.getWindow().getDecorView() : a.getWindow().getDecorView();
    }

    /** Our text of that name in the app's language, or null. */
    private static String ours(Activity a, String name) {
        @android.annotation.SuppressLint("DiscouragedApi")
        int id = a.getResources().getIdentifier(name, "string", a.getPackageName());
        return id == 0 ? null : a.getString(id);
    }

    /** Taps the last shown button with this text of ours, or one that begins with it ("Popular · Week"). */
    private static boolean press(Activity a, String name) {
        String want = ours(a, name);
        if (want == null) return false;
        List<View> all = new ArrayList<>();
        collect(shownRoot(a), all);
        View best = null;
        boolean whole = false;
        for (View v : all) {
            if (!v.isShown() || !v.isEnabled()) continue;
            String says = v instanceof TextView ? ((TextView) v).getText().toString() : "";
            String about = v.getContentDescription() == null ? "" : v.getContentDescription().toString();
            boolean same = says.equals(want) || about.equals(want);
            if (!same && (whole || !says.startsWith(want))) continue;
            View b = v;
            while (b != null && !b.hasOnClickListeners()) b = parentOf(b);
            if (b == null) continue;
            best = b;
            whole = same;
        }
        return best != null && best.performClick();
    }

    /** Scrolls the page's biggest up-and-down list to screenful n (0 = top), for screenshots; with side a wide page's second column. */
    private static void scrollPage(View root, int n, boolean side) {
        ScrollView best = null;
        List<View> all = new ArrayList<>();
        collect(root, all);
        int[] at = new int[2];
        int most = Integer.MIN_VALUE;
        for (View v : all) {
            if (!(v instanceof ScrollView) || !v.isShown()) continue;
            v.getLocationInWindow(at);
            int counts = side ? at[0] : v.getHeight();
            if (best == null || counts > most) {
                best = (ScrollView) v;
                most = counts;
            }
        }
        if (best != null) best.scrollTo(0, (int) (n * best.getHeight() * 0.85f));
    }

    private static void collect(View v, List<View> out) {
        out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }

    private static void write(Application app, Activity a, String label) {
        List<String> found = new ArrayList<>();
        boolean covered = picture != null && picture.up();
        audit(a, covered ? picture.view() : a.getWindow().getDecorView(), covered ? "start picture" : "page", found);
        Dialog d = lastSheet.get();
        if (!covered && d != null && d.isShowing() && d.getWindow() != null) audit(a, d.getWindow().getDecorView(), "sheet", found);
        StringBuilder out = new StringBuilder();
        out.append("# ").append(label).append(" · ").append(a.getClass().getSimpleName())
                .append(" · ").append(a.getResources().getConfiguration().getLocales().get(0).toLanguageTag())
                .append(" · ").append(found.size()).append(" found\n");
        for (String f : found) out.append(f).append('\n');
        File dir = new File(app.getExternalFilesDir(null), "textfit");
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("mkdir " + dir);
            try (FileOutputStream o = new FileOutputStream(new File(dir, label.replaceAll("[^A-Za-z0-9._-]", "_") + ".txt"))) {
                o.write(out.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (java.io.IOException e) {
            Log.w(TAG, "cannot write " + label, e);
        }
        Log.i(TAG, label + ": " + found.size() + " found");
    }

    static void audit(Activity a, View root, String where, List<String> found) {
        List<View> all = new ArrayList<>();
        collect(root, all);
        int screenW = root.getWidth();
        Map<String, String> english = englishOnly(a);
        float px = a.getResources().getDisplayMetrics().density;
        for (View v : all) {
            if (v instanceof HorizontalScrollView && v.isShown()) {
                ViewGroup g = (ViewGroup) v;
                if (g.getChildCount() > 0 && g.getChildAt(0).getWidth() > v.getWidth() + 1)
                    found.add("ROW   " + where + " " + name(v) + " items " + px(g.getChildAt(0).getWidth(), px)
                            + "dp in " + px(v.getWidth(), px) + "dp: " + texts(g.getChildAt(0)));
            }
            if (!(v instanceof TextView) || !v.isShown()) continue;
            TextView t = (TextView) v;
            CharSequence text = t.getText();
            String id = name(t);
            if (text == null || text.length() == 0) {
                hint(t, where, id, px, found);
                continue;
            }
            String s = text.toString().replace('\n', ' ');
            // Shown, but its neighbours left it no room: nothing to read at all.
            if (t.getWidth() <= t.getCompoundPaddingLeft() + t.getCompoundPaddingRight() || t.getHeight() <= 0) {
                found.add("GONE  " + where + " " + id + " \"" + s + "\" " + px(t.getWidth(), px) + "x" + px(t.getHeight(), px) + "dp");
                continue;
            }
            Layout l = t.getLayout();
            if (l != null) {
                int boxW = t.getWidth() - t.getCompoundPaddingLeft() - t.getCompoundPaddingRight();
                int boxH = t.getHeight() - t.getCompoundPaddingTop() - t.getCompoundPaddingBottom();
                boolean cut = false;
                for (int i = 0; i < l.getLineCount(); i++) if (l.getEllipsisCount(i) > 0) cut = true;
                if (cut) found.add("CUT   " + where + " " + id + " \"" + s + "\"");
                String split = WordRow.splitWord(l);
                if (split != null) found.add("SPLIT " + where + " " + id + " \"" + s + "\" at " + split);
                float free = toEdge(t, l) / px;
                if (!cut && free < 2.5f) found.add("EDGE  " + where + " " + id + " \"" + s + "\" " + Math.round(free) + "dp left");
                float widest = 0;
                for (int i = 0; i < l.getLineCount(); i++) widest = Math.max(widest, l.getLineMax(i));   // without the space it wrapped at
                if (!cut && !t.isHorizontallyScrollable() && widest > boxW + px)
                    found.add("WIDE  " + where + " " + id + " \"" + s + "\" " + px((int) widest, px) + "dp in " + px(boxW, px) + "dp");
                else if (!cut && t.isHorizontallyScrollable() && widest > boxW + px)
                    found.add("WIDE  " + where + " " + id + " \"" + s + "\" one line " + px((int) widest, px) + "dp in " + px(boxW, px) + "dp");
                if (l.getHeight() > boxH + 2 * px)
                    found.add("TALL  " + where + " " + id + " \"" + s + "\" " + l.getLineCount() + " lines, "
                            + px(l.getHeight(), px) + "dp in " + px(boxH, px) + "dp");
            }
            String clip = clippedBy(t, screenW);
            if (clip != null) found.add("CLIP  " + where + " " + id + " \"" + s + "\" by " + clip);
            String key = english.get(s);
            if (key != null) found.add("ENGLISH " + where + " " + id + " \"" + s + "\" (" + key + ")");
        }
    }

    /** An empty field's hint: cut at the side (one line that runs on) or at the bottom. */
    private static void hint(TextView t, String where, String id, float px, List<String> found) {
        CharSequence hint = t.getHint();
        if (hint == null || hint.length() == 0 || t.getWidth() <= 0) return;
        int boxW = t.getWidth() - t.getCompoundPaddingLeft() - t.getCompoundPaddingRight();
        int boxH = t.getHeight() - t.getCompoundPaddingTop() - t.getCompoundPaddingBottom();
        String s = hint.toString().replace('\n', ' ');
        if (t.isHorizontallyScrollable()) {
            float w = Layout.getDesiredWidth(hint, t.getPaint());   // with a size of its own, if it has one
            if (w > boxW + px) found.add("HINT  " + where + " " + id + " \"" + s + "\" one line "
                    + px((int) w, px) + "dp in " + px(boxW, px) + "dp");
            return;
        }
        Layout l = android.text.StaticLayout.Builder.obtain(hint, 0, hint.length(), t.getPaint(), Math.max(1, boxW))
                .setLineSpacing(t.getLineSpacingExtra(), t.getLineSpacingMultiplier())
                .setIncludePad(t.getIncludeFontPadding()).build();
        if (l.getHeight() > boxH + 2 * px) found.add("HINT  " + where + " " + id + " \"" + s + "\" "
                + l.getLineCount() + " lines, " + px(l.getHeight(), px) + "dp in " + px(boxH, px) + "dp");
    }

    /** The first parent that cuts this box off at the side, or at the top or bottom, unless it scrolls that way. */
    private static String clippedBy(View v, int screenW) {
        int[] me = new int[2];
        v.getLocationInWindow(me);
        int left = me[0], right = me[0] + v.getWidth(), top = me[1], bottom = me[1] + v.getHeight();
        boolean scrolls = false;
        for (View p = parentOf(v); p != null; p = parentOf(p)) {
            if (p instanceof HorizontalScrollView || p instanceof androidx.recyclerview.widget.RecyclerView
                    || p.getClass().getName().contains("ViewPager")) return null;
            int[] at = new int[2];
            p.getLocationInWindow(at);
            boolean clips = !(p instanceof ViewGroup) || ((ViewGroup) p).getClipChildren();
            if (clips && (left < at[0] - 1 || right > at[0] + p.getWidth() + 1)) return name(p);
            if (p instanceof ScrollView || p instanceof androidx.core.widget.NestedScrollView) scrolls = true;
            if (clips && !scrolls && top < at[1] - 1) return name(p) + " at the top";
            if (clips && !scrolls && bottom > at[1] + p.getHeight() + 1) return name(p) + " at the bottom";
        }
        if (left < -1 || right > screenW + 1) return "screen edge";
        return null;
    }

    /** The room between the words and the side of the button they stand in, in pixels; plenty where there is no button. */
    private static float toEdge(TextView t, Layout l) {
        View button = t;
        while (button != null && !(button.isClickable() && button.getBackground() != null)) button = parentOf(button);
        // A link is as wide as its words: only a label in the middle of its button counts.
        boolean link = button == t && (t.getGravity() & android.view.Gravity.HORIZONTAL_GRAVITY_MASK) != android.view.Gravity.CENTER_HORIZONTAL;
        if (button == null || link) return Float.MAX_VALUE;
        int[] me = new int[2], at = new int[2];
        t.getLocationInWindow(me);
        button.getLocationInWindow(at);
        float first = Float.MAX_VALUE, last = 0;
        for (int i = 0; i < l.getLineCount(); i++) {
            first = Math.min(first, l.getLineLeft(i));
            last = Math.max(last, l.getLineLeft(i) + l.getLineMax(i));
        }
        float from = me[0] + t.getTotalPaddingLeft() - t.getScrollX() - at[0];
        return Math.min(from + first, button.getWidth() - from - last);
    }

    private static View parentOf(View v) {
        return v.getParent() instanceof View ? (View) v.getParent() : null;
    }

    private static String texts(View v) {
        List<View> all = new ArrayList<>();
        collect(v, all);
        StringBuilder b = new StringBuilder();
        for (View x : all)
            if (x instanceof TextView && x.isShown()) {
                if (b.length() > 0) b.append(" | ");
                b.append(((TextView) x).getText().toString().replace('\n', ' '));
            }
        return b.toString();
    }

    private static int px(int value, float density) { return Math.round(value / density); }

    private static String name(View v) {
        if (v.getId() == View.NO_ID) return v.getClass().getSimpleName();
        try {
            return v.getResources().getResourceEntryName(v.getId());
        } catch (Resources.NotFoundException e) {
            return v.getClass().getSimpleName();
        }
    }

    /**
     * English texts the current language shows in English because it has no translation for them
     * (a launcher text, not a name: names like Mods, Steam or Ko-fi are the same in many languages,
     * so a hit is a hint to look at, not proof). Empty for English.
     */
    private static Map<String, String> englishOnly(Context c) {
        Locale now = c.getResources().getConfiguration().getLocales().get(0);
        if ("en".equals(now.getLanguage())) return new HashMap<>();
        if (englishOnly != null && now.toLanguageTag().equals(englishOnly.get("\u0000lang"))) return englishOnly;
        Map<String, String> out = new HashMap<>();
        Configuration en = new Configuration(c.getResources().getConfiguration());
        en.setLocale(Locale.ENGLISH);
        Resources enRes = c.createConfigurationContext(en).getResources();
        Resources here = c.getResources();
        for (Field f : com.rimdroid.R.string.class.getFields()) {
            try {
                int id = f.getInt(null);
                String e = enRes.getString(id), l = here.getString(id);
                if (e.equals(l) && e.trim().length() > 3 && e.contains(" ") && !e.startsWith("http"))
                    out.put(e.replace('\n', ' '), f.getName());
            } catch (IllegalAccessException | Resources.NotFoundException | IllegalArgumentException ignored) {
            }
        }
        out.put("\u0000lang", now.toLanguageTag());
        englishOnly = out;
        return out;
    }
}
