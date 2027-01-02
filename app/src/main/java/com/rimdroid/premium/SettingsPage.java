package com.rimdroid.premium;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.rimdroid.BuildConfig;
import com.rimdroid.GogAuth;
import com.rimdroid.Haptics;
import com.rimdroid.InstanceSettings;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.util.ArrayList;
import java.util.List;

/**
 * Settings: the few choices a player makes, in plain words. Everything technical (game copies,
 * engines, drivers, imports) waits behind Developer mode, opened by tapping the version 7 times.
 */
final class SettingsPage {
    private static final String KEY_READY_NOTICES = "pd_ready_notices";

    /** "Ready to play" when a download finishes in the background (L9). On by default. */
    private static final String KEY_NATIVE_WORKSHOP = "pd_native_workshop";

    /** The Workshop drawn by the app (on) or Steam's own page (off). */
    static boolean nativeWorkshop() {
        return !devMode() || LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_NATIVE_WORKSHOP, true);
    }

    static boolean readyNotices() {
        return !devMode() || LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_READY_NOTICES, true);
    }


    static final String KEY_DEV = "pd_dev_mode";
    private static final int TAPS = 7;

    private final PremiumActivity host;
    private final Context c;
    private int versionTaps;
    private Runnable resetVersion;

    SettingsPage(PremiumActivity host) {
        this.host = host;
        this.c = host;
    }

    static boolean devMode() {
        return LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_DEV, false);
    }

    static void setDevMode(boolean on) {
        LauncherPreferences.requireSingleton().getSharedPrefs().edit().putBoolean(KEY_DEV, on).apply();
    }

    View build() {
        boolean port = PdUi.portrait(c);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(PdUi.titleRow(c, c.getString(R.string.pd_set_title), null));

        LinearLayout left = column(), right = port ? left : column();
        if (port) {
            root.addView(scroller(left), scrollerParams(port));
        } else {
            // Two columns that scroll on their own, so Developer never pushes Game off screen.
            LinearLayout cols = new LinearLayout(c);
            cols.setOrientation(LinearLayout.HORIZONTAL);
            cols.addView(scroller(left), new LinearLayout.LayoutParams(0, -1, 1f));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -1, 1f);
            rlp.setMarginStart(PdUi.dp(c, 18));
            cols.addView(scroller(right), rlp);
            root.addView(cols, scrollerParams(port));
        }

        GameInstance gi = host.instance();
        addPerformance(left);
        if (gi != null) addGame(left, new InstanceSettings(gi.getName()));
        addDownloads(left);
        addBackground(right);
        addCommunity(right);
        addAccount(right);
        addPrivacy(right);
        addAbout(right);
        if (devMode()) addDeveloper(right);
        unclamp(root);
        return root;
    }

    /** Settings explains its switches: a row's description shows whole, never cut with "...". */
    private static void unclamp(View v) {
        if (v instanceof TextView && "subtitle".equals(v.getTag())) {
            ((TextView) v).setMaxLines(Integer.MAX_VALUE);
            ((TextView) v).setEllipsize(null);
        } else if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) unclamp(g.getChildAt(i));
        }
    }

    private ScrollView scroller(View content) {
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        PdUi.fadeV(sv);
        sv.addView(content, new FrameLayout.LayoutParams(-1, -2));
        return sv;
    }

    private LinearLayout.LayoutParams scrollerParams(boolean port) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1f);
        lp.topMargin = PdUi.dp(c, port ? 16 : 18);
        return lp;
    }

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }

    /** Theme (previews only, no names): a row of square planet tiles, the picked one ringed. */
    private void addBackground(LinearLayout col) {
        LinearLayout g = PdUi.group(c);
        g.setPadding(PdUi.dp(c, 10), PdUi.dp(c, 10), PdUi.dp(c, 10), PdUi.dp(c, 10));
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        PdUi.fadeH(hs);
        hs.setClipToPadding(false);
        LinearLayout strip = new LinearLayout(c);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(strip);
        String[] names = c.getResources().getStringArray(R.array.pd_bg_names);
        List<FrameLayout> frames = new ArrayList<>();
        for (int i = 0; i < HomeBackground.count(); i++) {
            String id = HomeBackground.id(i);
            FrameLayout f = new FrameLayout(c);
            f.setBackground(PdUi.rounded(0xFF0B0B0C, 0, c, 16));
            f.setClipToOutline(true);
            ImageView pic = new ImageView(c);
            pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pic.setImageResource(HomeBackground.thumb(i));
            pic.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            f.addView(pic, new FrameLayout.LayoutParams(-1, -1));
            TextView check = PdUi.text(c, "✓", 9.5f, 800, PdUi.ON_AMBER);
            check.setGravity(android.view.Gravity.CENTER);
            check.setBackground(PdUi.rounded(PdUi.AMBER, 0, c, 8));
            check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            check.setTag("check");
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(PdUi.dp(c, 16), PdUi.dp(c, 16),
                    android.view.Gravity.TOP | android.view.Gravity.END);
            clp.topMargin = PdUi.dp(c, 4);
            clp.setMarginEnd(PdUi.dp(c, 4));
            f.addView(check, clp);
            // Names stay for screen readers only.
            f.setContentDescription(i < names.length ? names[i] : null);
            f.setTag(id);
            f.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.RadioButton.class.getName());
                    info.setCheckable(true);
                    info.setChecked(id.equals(HomeBackground.current(c)));
                }
            });
            TouchHaptics.kind(f, TouchHaptics.NONE);
            f.setOnClickListener(v -> {
                if (id.equals(HomeBackground.current(c))) return;
                Haptics.play(v, Haptics.SELECT);
                HomeBackground.set(c, id);
                markBackground(frames);
                host.backgroundChanged();
            });
            frames.add(f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(PdUi.dp(c, 84), PdUi.dp(c, 84));
            if (i > 0) lp.setMarginStart(PdUi.dp(c, 8));
            // Room for the 2 dp ring around the picked one.
            lp.topMargin = lp.bottomMargin = PdUi.dp(c, 2);
            if (i == 0) lp.setMarginStart(PdUi.dp(c, 2));
            strip.addView(f, lp);
        }
        markBackground(frames);
        g.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        addSection(col, R.string.pd_set_bg, g);

        // The app's own icon sits with the look settings (Lanney, Dec 16).
        LinearLayout pg = PdUi.group(c);
        LinearLayout[] icon = new LinearLayout[1];
        icon[0] = PdUi.linkRow(c, c.getString(R.string.pd_set_icon), AppIcon.label(c, AppIcon.current(c)),
                v -> showIconPicker(icon[0]));
        PdUi.addRow(pg, icon[0]);
        // The launcher's language: the phone's by default, or one picked here (Lanney, Dec 20).
        LinearLayout[] lang = new LinearLayout[1];
        lang[0] = PdUi.linkRow(c, c.getString(R.string.pd_set_lang), Language.label(c, Language.current(c)),
                v -> showLanguagePicker());
        PdUi.addRow(pg, lang[0]);
        // RimWorld's own text, as long as the mod that brings this language is missing or off.
        GameInstance copy = host.instance();
        if (copy != null && LanguagePack.possible(c)) {
            LinearLayout slot = new LinearLayout(c);
            slot.setOrientation(LinearLayout.VERTICAL);
            slot.setVisibility(View.GONE);
            View line = new View(c);
            line.setBackgroundColor(PdUi.DIVIDER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, PdUi.dp(c, 1)));
            lp.setMargins(PdUi.dp(c, 16), 0, PdUi.dp(c, 16), 0);
            slot.addView(line, lp);
            Runnable look = () -> LanguagePack.look(copy,
                    s -> slot.setVisibility(s == LanguagePack.State.FINE ? View.GONE : View.VISIBLE));
            slot.addView(PdUi.linkRow(c, c.getString(R.string.pd_lp_row), c.getString(R.string.pd_lp_row_meta), null,
                    v -> LanguagePack.ask(host, copy, look)), new LinearLayout.LayoutParams(-1, -2));
            pg.addView(slot, new LinearLayout.LayoutParams(-1, -2));
            look.run();
        }
        // Any text of the launcher can be better in a translation (L15): the player picks it and writes it.
        if (WordPicker.possible(c))
            PdUi.addRow(pg, PdUi.linkRow(c, c.getString(R.string.pd_wd_title), c.getString(R.string.pd_wd_meta), null,
                    v -> WordPicker.start(host)));
        // The Thrumbo in Home's corner (its page opens from there).
        MaterialSwitch pet = PdUi.toggle(c, ThrumboPet.switchedOn());
        pet.setOnCheckedChangeListener((b, on) -> ThrumboPet.setSwitchedOn(on));
        LinearLayout pr = PdUi.row(c, c.getString(R.string.pd_set_pet), null, pet);
        pr.setOnClickListener(v -> pet.toggle());
        PdUi.addRow(pg, pr);
        // Home's planet turns slowly, its clouds drift, the rings shimmer and the stars twinkle.
        if (PlanetMotion.can()) {
            MaterialSwitch moving = PdUi.toggle(c, PlanetMotion.switchedOn());
            moving.setOnCheckedChangeListener((b, on) -> PlanetMotion.setSwitchedOn(on));
            LinearLayout mr = PdUi.row(c, c.getString(R.string.pd_set_moving), null, moving);
            mr.setOnClickListener(v -> moving.toggle());
            PdUi.addRow(pg, mr);
        }
        // The launcher's springs, page moves and the press bounce; off, everything switches at once
        // (like Android's Remove animations, for our screens only).
        MaterialSwitch anim = PdUi.toggle(c, Motion.switchedOn());
        anim.setOnCheckedChangeListener((b, on) -> Motion.setSwitchedOn(on));
        LinearLayout ar = PdUi.row(c, c.getString(R.string.pd_set_anim), null, anim);
        ar.setOnClickListener(v -> anim.toggle());
        PdUi.addRow(pg, ar);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.topMargin = PdUi.dp(c, 10);
        col.addView(pg, plp);
    }

    private void markBackground(List<FrameLayout> frames) {
        String cur = HomeBackground.current(c);
        for (FrameLayout f : frames) {
            boolean on = cur.equals(f.getTag());
            f.setForeground(PdUi.rounded(0, on ? PdUi.AMBER : PdUi.GLASS_STROKE, c, 16));
            if (on) ((android.graphics.drawable.GradientDrawable) f.getForeground()).setStroke(PdUi.dp(c, 2), PdUi.AMBER);
            f.setAlpha(on ? 1f : 0.82f);
            View check = f.findViewWithTag("check");
            if (check != null) check.setVisibility(on ? View.VISIBLE : View.GONE);
            f.setSelected(on);
        }
    }

    /** L11: big downloads over mobile data ask first. A remembered "Don't ask again" shows below. */
    private void addDownloads(LinearLayout col) {
        LinearLayout g = PdUi.group(c);
        MaterialSwitch ask = PdUi.toggle(c, DataGuard.asking());
        LinearLayout ar = PdUi.row(c, c.getString(R.string.pd_set_ask_data), DataGuard.meta(), ask);
        ask.setOnCheckedChangeListener((b, on) -> {
            DataGuard.setAsking(on);
            TextView sub = ar.findViewWithTag("subtitle");
            if (sub != null) sub.setText(DataGuard.meta());
        });
        ar.setOnClickListener(v -> ask.toggle());
        PdUi.addRow(g, ar);
        MaterialSwitch app = PdUi.toggle(c, AppUpdate.autoSwitch());
        app.setOnCheckedChangeListener((b, on) -> AppUpdate.setAuto(c, on));
        LinearLayout apr = PdUi.row(c, c.getString(R.string.pd_set_auto_app), c.getString(R.string.pd_set_auto_app_sub), app);
        apr.setOnClickListener(v -> app.toggle());
        PdUi.addRow(g, apr);
        // Workshop mods update themselves (off by default): a mod update can change a running playthrough.
        MaterialSwitch auto = PdUi.toggle(c, ModUpdater.autoUpdate());
        auto.setOnCheckedChangeListener((b, on) -> ModUpdater.setAutoUpdate(on));
        LinearLayout aur = PdUi.row(c, c.getString(R.string.pd_set_auto_mods), c.getString(R.string.pd_set_auto_mods_sub), auto);
        aur.setOnClickListener(v -> auto.toggle());
        PdUi.addRow(g, aur);
        addSection(col, R.string.pd_set_downloads, g);
    }

    private void addSection(LinearLayout col, int label, LinearLayout group) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (col.getChildCount() > 0) lp.topMargin = PdUi.dp(c, 22);
        col.addView(PdUi.section(c, c.getString(label)), lp);
        col.addView(group, new LinearLayout.LayoutParams(-1, -2));
    }

    /** How sharp the game is drawn ({@link Sharpness}); no row where there is nothing to choose. */
    private void addSharpness(LinearLayout g) {
        com.rimdroid.game.GameInstance gi = host.instance();
        if (gi == null) return;
        InstanceSettings is = gi.settings();
        java.util.List<Integer> choices = Sharpness.offered(c, is);
        if (choices == null) return;
        LinearLayout[] row = new LinearLayout[1];
        row[0] = PdUi.linkRow(c, c.getString(R.string.pd_sharp_title), c.getString(R.string.pd_sharp_meta),
                sharpnessLabel(Sharpness.current(c, is)), v -> {
            int cur = Sharpness.current(c, is);
            Sheet sh = new Sheet(host, c.getString(R.string.pd_sharp_title)).message(c.getString(R.string.pd_sharp_about))
                    .icon(R.drawable.ic_pd_s_image, Sheet.TINT_AMBER);
            for (int choice : choices) {
                sh.option(sharpnessLabel(choice), choice == cur, () -> {
                    Sharpness.set(is, choice);
                    PdUi.setValue(row[0], sharpnessLabel(choice));
                });
            }
            sh.show();
        });
        PdUi.addRow(g, row[0]);
    }

    private String sharpnessLabel(int choice) {
        return c.getString(choice == Sharpness.FULL ? R.string.pd_sharp_full
                : choice == Sharpness.SHARPER ? R.string.pd_sharp_more : R.string.pd_sharp_auto);
    }

    /**
     * Performance presets: three choices in one strip, a line on what the picked one does, and the
     * low-battery switch. Applies from the next start of the game.
     */
    private void addPerformance(LinearLayout col) {
        LinearLayout g = PdUi.group(c);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(PdUi.dp(c, 12), PdUi.dp(c, 12), PdUi.dp(c, 12), PdUi.dp(c, 4));

        TextView head = PdUi.text(c, "", 14, 600, PdUi.TEXT);
        TextView meta = PdUi.text(c, "", 12, 400, PdUi.MUTED);
        meta.setLineSpacing(PdUi.dp(c, 2), 1f);
        String[] ids = { PerfPreset.BATTERY, PerfPreset.BALANCED, PerfPreset.SMOOTH };
        int[] labels = { R.string.pd_perf_battery, R.string.pd_perf_balanced, R.string.pd_perf_smooth };
        TextView[] opts = new TextView[ids.length];
        Runnable[] paint = new Runnable[1];
        for (int i = 0; i < ids.length; i++) {
            String id = ids[i];
            TextView o = PdUi.text(c, c.getString(labels[i]), 14, 700, PdUi.TEXT);
            o.setMaxLines(1);
            o.setGravity(Gravity.CENTER);
            o.setClickable(true);
            o.setFocusable(true);
            o.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.RadioButton.class.getName());
                    info.setCheckable(true);
                    info.setChecked(id.equals(PerfPreset.effective(c)));
                }
            });
            TouchHaptics.kind(o, TouchHaptics.NONE);
            o.setOnClickListener(v -> {
                // B8: while Game Booster (Android's game mode) sets the preset, it wins: say how to undo it.
                if (PerfPreset.systemPreset(c) != null) {
                    host.say(c.getString(R.string.pd_perf_by_system_tap, PerfPreset.gameModeApp()), Haptics.WARNING);
                    return;
                }
                // The one already on, but picked by the phone: a tap makes it the player's, and it stays.
                if (id.equals(PerfPreset.current()) && !PerfPreset.autoPicked()) return;
                PerfPreset.set(id);
                Haptics.play(v, Haptics.SELECT);
                paint[0].run();
            });
            opts[i] = o;
        }
        int in = PdUi.dp(c, 4), sides = PdUi.dp(c, 12);
        WordStrip strip = new WordStrip(c, PdUi.dp(c, 44), in, opts, opts, new int[] { sides, sides, sides });
        strip.setPadding(in, in, in, in);
        strip.setBackground(PdUi.rounded(0x0FFFFFFF, 0, c, PdUi.BUTTON_RADIUS));
        paint[0] = () -> {
            String sys = PerfPreset.systemPreset(c);
            String cur = sys != null ? sys : PerfPreset.current();
            for (int i = 0; i < ids.length; i++) {
                boolean on = ids[i].equals(cur);
                opts[i].setTextColor(on ? PdUi.ON_PRIMARY : PdUi.TEXT);
                // Nested corners: the strip's 16 dp less its 4 dp inset.
                opts[i].setBackground(PdUi.pressable(c, PdUi.rounded(on ? 0xFFF3EFE6 : 0, 0, c, 12), 12));
            }
            int k = PerfPreset.BATTERY.equals(cur) ? 0 : PerfPreset.SMOOTH.equals(cur) ? 2 : 1;
            int[] heads = { R.string.pd_perf_battery_head, R.string.pd_perf_balanced_head, R.string.pd_perf_smooth_head };
            int[] metas = { R.string.pd_perf_battery_meta, R.string.pd_perf_balanced_meta, R.string.pd_perf_smooth_meta };
            head.setText(sys != null ? c.getString(R.string.pd_perf_by_system, c.getString(labels[k]), PerfPreset.gameModeApp())
                    : PerfPreset.autoPicked() ? c.getString(R.string.pd_perf_auto_head) : c.getString(heads[k]));
            meta.setText(metas[k]);
        };
        paint[0].run();
        box.addView(strip, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.topMargin = PdUi.dp(c, 10);
        hlp.setMarginStart(PdUi.dp(c, 4));
        box.addView(head, hlp);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
        mlp.topMargin = PdUi.dp(c, 3);
        mlp.setMarginStart(PdUi.dp(c, 4));
        mlp.bottomMargin = PdUi.dp(c, 8);
        box.addView(meta, mlp);
        PdUi.addRow(g, box);
        addSharpness(g);
        // X1+X5: plays on Battery when the battery is low or the phone runs hot (on by default).
        MaterialSwitch low = PdUi.toggle(c, PerfPreset.easeOffSwitch());
        low.setOnCheckedChangeListener((b, on) -> PerfPreset.setEaseOffSwitch(on));
        LinearLayout lowr = PdUi.row(c, c.getString(R.string.pd_perf_low), c.getString(R.string.pd_perf_low_meta), low);
        lowr.setOnClickListener(v -> low.toggle());
        PdUi.addRow(g, lowr);
        // B10: a paused colony lets the screen dim and sleep (on by default).
        MaterialSwitch sleep = PdUi.toggle(c, PerfPreset.sleepWhenPaused());
        sleep.setOnCheckedChangeListener((b, on) -> PerfPreset.setSleepWhenPaused(on));
        LinearLayout sleepr = PdUi.row(c, c.getString(R.string.pd_perf_sleep), c.getString(R.string.pd_perf_sleep_meta), sleep);
        sleepr.setOnClickListener(v -> sleep.toggle());
        PdUi.addRow(g, sleepr);
        // X10: a speedup that isn't sure yet, in every other game (beta only, off by default).
        if (SpeedupTrial.offered(c)) {
            MaterialSwitch tryNew = PdUi.toggle(c, SpeedupTrial.switchedOn());
            tryNew.setOnCheckedChangeListener((b, on) -> SpeedupTrial.setSwitchedOn(on));
            LinearLayout tr = PdUi.row(c, c.getString(R.string.pd_perf_try), c.getString(R.string.pd_perf_try_meta), tryNew);
            tr.setOnClickListener(v -> tryNew.toggle());
            PdUi.addRow(g, tr);
        }
        // A frame-rate counter in the game's corner, for everyone (the full performance bar stays in Developer mode).
        LauncherPreferences lp = LauncherPreferences.requireSingleton();
        MaterialSwitch fpsOn = PdUi.toggle(c, lp.getHudMode() != LauncherPreferences.HUD_OFF);
        fpsOn.setOnCheckedChangeListener((b, on) -> lp.setHudMode(on ? LauncherPreferences.HUD_FPS : LauncherPreferences.HUD_OFF));
        LinearLayout fpsr = PdUi.row(c, c.getString(R.string.pd_set_show_fps), c.getString(R.string.pd_set_show_fps_meta), fpsOn);
        fpsr.setOnClickListener(v -> fpsOn.toggle());
        PdUi.addRow(g, fpsr);
        // Send to devs (Dec 19, Lanney: "We need data"): one tap posts the phone, the last game's frame
        // rate and stutters, and the game's log to us. A long press still copies the one-line summary.
        boolean[] sending = { false };
        LinearLayout sendr = PdUi.linkRow(c, c.getString(R.string.pd_perf_send), c.getString(R.string.pd_perf_send_meta), null, v -> {
            if (sending[0]) return;
            sending[0] = true;
            host.say(c.getString(R.string.pd_perf_sending));
            com.rimdroid.game.GameInstance gi = host.instance();
            android.content.Context app = c.getApplicationContext();
            new Thread(() -> {
                ReportSender.Outcome o = ReportSender.quick(app, gi, ReportSender.KIND_SEND, null);
                v.post(() -> {
                    sending[0] = false;
                    if (o == null) host.say(c.getString(R.string.pd_report_failed), Haptics.ERROR);
                    else if (o.kind == ReportSender.Outcome.Kind.SENT) {
                        if (o.code == null || host.isFinishing() || host.isDestroyed()) host.say(c.getString(R.string.pd_perf_sent), Haptics.SUCCESS);
                        else ReportSheets.sent(host, o.code, o.url, host::showPageKeepingScroll);   // "Your reports" appears with the first one
                    }
                    else if (o.kind == ReportSender.Outcome.Kind.QUEUED) host.say(c.getString(R.string.pd_perf_queued));
                    else host.say(o.message != null ? o.message : c.getString(R.string.pd_report_failed), Haptics.ERROR);
                });
            }, "rd-send-devs").start();
        });
        sendr.setOnLongClickListener(v -> {
            android.content.ClipboardManager cm = c.getSystemService(android.content.ClipboardManager.class);
            if (cm == null) return false;
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Rimverse phone + FPS", DeviceClass.summary(c)));
            host.say(c.getString(R.string.pd_perf_copied), Haptics.SUCCESS);
            return true;
        });
        PdUi.addRow(g, sendr);

        addSection(col, R.string.pd_perf_title, g);
    }

    private void addGame(LinearLayout col, InstanceSettings is) {
        LinearLayout g = PdUi.group(c);
        LauncherPreferences prefs = LauncherPreferences.requireSingleton();

        // One switch for the whole app: launcher, game and the on-screen controls.
        MaterialSwitch haptics = PdUi.toggle(c, Haptics.enabled(c));
        haptics.setOnCheckedChangeListener((b, on) -> {
            prefs.setHapticFeedback(on);
            is.setHapticFeedback(on);
        });
        LinearLayout hr = PdUi.row(c, c.getString(R.string.pd_set_haptics), c.getString(R.string.pd_set_haptics_sub), haptics);
        hr.setOnClickListener(v -> haptics.toggle());
        PdUi.addRow(g, hr);

        PdUi.addRow(g, smallPictures(c, is));

        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_st_title), null,
                v -> host.showPage(PremiumActivity.PAGE_STORAGE)));
        addSection(col, R.string.pd_set_game, g);
    }

    /**
     * The game's pictures at their smallest: for phones with little memory (LowMemory turns it on), or many
     * mods. Also on the card after a game the phone closed for memory.
     */
    static LinearLayout smallPictures(Context c, InstanceSettings is) {
        MaterialSwitch small = PdUi.toggle(c, is.getTexTier() == InstanceSettings.TEX_ULTRA);
        small.setOnCheckedChangeListener((b, on) -> is.setTexTier(on ? InstanceSettings.TEX_ULTRA : InstanceSettings.TEX_LOW));
        LinearLayout row = PdUi.row(c, c.getString(R.string.pd_set_small_pics), c.getString(R.string.pd_set_small_pics_meta), small);
        row.setOnClickListener(v -> small.toggle());
        return row;
    }

    /** Website, Discord, YouTube, TikTok and Ko-fi, from links.json; a link without a URL is not shown. */
    private void addCommunity(LinearLayout col) {
        java.util.Map<String, String> links = CommunityLinks.load(c);
        if (links.isEmpty()) return;
        LinearLayout g = PdUi.group(c);
        for (java.util.Map.Entry<String, String> e : links.entrySet()) {
            int icon, label;
            switch (e.getKey()) {
                case "website": icon = R.drawable.ic_pd_link_website; label = R.string.pd_link_website; break;
                case "discord": icon = R.drawable.ic_pd_link_discord; label = R.string.pd_link_discord; break;
                case "youtube": icon = R.drawable.ic_pd_link_youtube; label = R.string.pd_link_youtube; break;
                case "tiktok": icon = R.drawable.ic_pd_link_tiktok; label = R.string.pd_link_tiktok; break;
                case "kofi": icon = R.drawable.ic_pd_link_kofi; label = R.string.pd_link_kofi; break;
                default: continue;
            }
            String url = e.getValue();
            boolean discord = "discord".equals(e.getKey());
            // On betas the Discord row is also the way to the beta chat: links.json's betaChat if set,
            // else the server invite (#beta-feedback is a default channel, so both reach it).
            String chat = links.get("betaChat");
            LinearLayout row = PdUi.iconLinkRow(c, icon, c.getString(label),
                    discord ? c.getString(R.string.pd_link_discord_beta) : null, v -> {
                String to = discord && AppUpdate.beta() && chat != null && !chat.isEmpty() ? chat : url;
                try {
                    host.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(to)));
                } catch (android.content.ActivityNotFoundException ignored) {
                    host.say(c.getString(R.string.pd_s_no_browser), Haptics.ERROR);
                }
            });
            if (discord) {
                discordLine = row.findViewWithTag("subtitle");
                showDiscordLine();
            }
            PdUi.addRow(g, row);
        }
        if (g.getChildCount() > 0) addSection(col, R.string.pd_set_community, g);
    }

    /** The Discord row's "Beta chat and news" line, shown while beta updates are on. */
    private View discordLine;

    private void showDiscordLine() {
        if (discordLine != null) discordLine.setVisibility(AppUpdate.beta() ? View.VISIBLE : View.GONE);
    }

    /** What the app shares: the results switch and the privacy policy (Lanney, Dec 16). */
    private void addPrivacy(LinearLayout col) {
        LinearLayout g = PdUi.group(c);
        // One switch for everything the app shares: game results (D2), loading times and setup steps.
        MaterialSwitch share = PdUi.toggle(c, DeviceResults.switchedOn());
        share.setOnCheckedChangeListener((b, on) -> DeviceResults.setSwitchedOn(on));
        LinearLayout shr = PdUi.row(c, c.getString(R.string.pd_set_share_results),
                c.getString(R.string.pd_set_share_results_meta), share);
        shr.setOnClickListener(v -> share.toggle());
        PdUi.addRow(g, shr);
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_set_privacy_policy), null, v -> {
            try {
                host.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(c.getString(R.string.pd_privacy_url))));
            } catch (android.content.ActivityNotFoundException ignored) {
                host.say(c.getString(R.string.pd_s_no_browser), Haptics.ERROR);
            }
        }));
        addSection(col, R.string.pd_set_privacy_title, g);
    }

    private void addAccount(LinearLayout col) {
        SteamPlay.dropRefused(c);
        LinearLayout g = PdUi.group(c);
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_set_steam), steamLabel(), v -> {
            if (!SteamAccount.isSignedIn(c)) {
                host.openSteamSignIn();
                return;
            }
            String name = SteamAccount.accountName(c);
            new Sheet(host, c.getString(R.string.pd_set_sign_out_title)).icon(R.drawable.ic_pd_s_logout, Sheet.TINT_WARN)
                    .message(name == null ? null : c.getString(R.string.pd_set_sign_out_meta, name))
                    .confirm(c.getString(R.string.pd_set_sign_out), true, () -> {
                        SteamAccount.signOut(c);
                        SteamPlay.setSwitchedOn(c, false);
                        host.showPageKeepingScroll();
                    })
                    .show();
        }));
        // Only for those who came with GOG: it keeps the download going and brings expansions bought later.
        // It also stays when GOG ended the sign-in while saves were kept in sync: this is where to sign in again.
        if (GogAuth.isSignedIn() || CloudSync.gogSwitchedOn()) {
            LinearLayout[] gog = new LinearLayout[1];
            // Its own switch, off at first: the PC's saves come down before Play, this phone's go up after the game.
            MaterialSwitch gs = PdUi.toggle(c, CloudSync.gogSwitchedOn());
            gs.setOnCheckedChangeListener((b, on) -> CloudSync.setGogSwitchedOn(on));
            LinearLayout gsr = PdUi.row(c, c.getString(R.string.pd_set_gog_sync), null, gs);
            gsr.setOnClickListener(v -> gs.toggle());
            gog[0] = PdUi.linkRow(c, c.getString(R.string.pd_set_gog),
                    c.getString(GogAuth.isSignedIn() ? R.string.pd_set_signed_in : R.string.pd_set_signed_out), v -> {
                if (!GogAuth.isSignedIn()) { host.openGogSignIn(); return; }
                new Sheet(host, c.getString(R.string.pd_set_gog_out_title)).icon(R.drawable.ic_pd_s_logout, Sheet.TINT_WARN)
                        .message(c.getString(R.string.pd_set_gog_out_meta))
                        .confirm(c.getString(R.string.pd_set_sign_out), true, () -> {
                            GogAuth.signOut();
                            PdUi.setValue(gog[0], c.getString(R.string.pd_set_signed_out));
                            gs.setChecked(false);
                            gsr.setVisibility(View.GONE);
                        })
                        .show();
            });
            PdUi.addRow(g, gog[0]);
            PdUi.addRow(g, gsr);
        }
        // Before Play the cloud's newer saves come down; after the game this phone's go up.
        MaterialSwitch cloud = PdUi.toggle(c, CloudSync.switchedOn());
        cloud.setOnCheckedChangeListener((b, on) -> CloudSync.setSwitchedOn(on));
        LinearLayout cr = PdUi.row(c, c.getString(R.string.pd_set_cloud_sync), null, cloud);
        cr.setOnClickListener(v -> cloud.toggle());
        PdUi.addRow(g, cr);
        // Hours in Steam, like on the PC (SteamPlay). Off at first: friends see the player online and in RimWorld too.
        // Only with a Steam sign-in, or while it is on: then this is where to sign in again.
        if (SteamAccount.isSignedIn(c) || SteamPlay.switchedOn(c)) {
            MaterialSwitch hours = PdUi.toggle(c, SteamPlay.switchedOn(c));
            LinearLayout hr = PdUi.row(c, c.getString(R.string.pd_set_play_time), playTimeLine(), hours);
            hours.setOnCheckedChangeListener((b, on) -> {
                SteamPlay.setSwitchedOn(c, on);
                TextView sub = hr.findViewWithTag("subtitle");
                if (sub != null) sub.setText(playTimeLine());
                if (on && SteamPlay.needsSignIn(c)) host.openSteamSignIn();
            });
            hr.setOnClickListener(v -> hours.toggle());
            PdUi.addRow(g, hr);
        }
        // The phone's own backup (Google account, and moving to a new phone): saves and settings only.
        MaterialSwitch backup = PdUi.toggle(c, BackupSwitch.switchedOn(c));
        LinearLayout bkr = PdUi.row(c, c.getString(R.string.pd_set_backup), BackupSwitch.line(c), backup);
        backup.setOnCheckedChangeListener((b, on) -> BackupSwitch.setSwitchedOn(c, on));
        bkr.setOnClickListener(v -> backup.toggle());
        PdUi.addRow(g, bkr);
        addSection(col, R.string.pd_set_account, g);
    }

    /** The app, the game, a way to report, and the licenses (Ludeon's notice is inside them). */
    private void addAbout(LinearLayout col) {
        LinearLayout g = PdUi.group(c);
        // Rimverse Mobile: the number on the right, where it stands below ("Up to date", "0.4.1 ready").
        // Tapping it seven times turns Developer mode on.
        LinearLayout ver = PdUi.linkRow(c, c.getString(R.string.app_name), " ", versionNumber(), null);
        ver.findViewWithTag("chevron").setVisibility(View.GONE);
        ver.setOnClickListener(v -> tapVersion(ver, versionNumber()));
        Runnable fillVer = () -> {
            String state = versionState();
            TextView sub = ver.findViewWithTag("subtitle");
            if (sub != null) {
                sub.setText(state == null ? "" : state);
                sub.setVisibility(state == null ? View.GONE : View.VISIBLE);
            }
        };
        fillVer.run();
        PdUi.addRow(g, ver);
        // Keeps "0.4.1 ready" true when a switch changes it or a check comes back.
        AppUpdate.watchFromSettings(fillVer);
        // Get beta updates: pre-releases too. A beta build always takes them, so it has no switch.
        MaterialSwitch beta = PdUi.toggle(c, AppUpdate.beta());
        LinearLayout br = PdUi.row(c, c.getString(R.string.pd_set_beta), c.getString(R.string.pd_set_beta_meta), beta);
        br.setOnClickListener(v -> beta.toggle());
        if (!AppUpdate.onBetaBuild()) PdUi.addRow(g, br);
        Runnable gameChanged = addGameVersion(g);
        beta.setOnCheckedChangeListener((b, on) -> {
            AppUpdate.setBeta(c, on);
            showDiscordLine();
            gameChanged.run();
        });
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_set_report), null, v -> host.openReportForm(null)));
        if (PhoneTest.possible(host.instance()))
            PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_pt_title), c.getString(R.string.pd_pt_row), null,
                    v -> PhoneTest.open(host, host.instance())));
        // The reports sent from this phone in the last 60 days: their codes, where they stand and our answers.
        if (!ReportBook.entries(c).isEmpty())
            PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_rb_title), c.getString(R.string.pd_rb_meta), null,
                    v -> ReportSheets.list(host)));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_set_licenses),
                c.getString(R.string.pd_set_licenses_meta), null, v -> showLicenses()));
        addSection(col, R.string.pd_set_about, g);
    }

    /**
     * RimWorld: the installed version on the right, and below it where it stands ("Up to date · tested
     * with Rimverse", "1.7.5030 ready · tested with Rimverse"). On betas a second line appears only when
     * other testers reported problems with this build (D8); then a tap opens the report form. A tap
     * opens the update when one is ready. Returns what refreshes the row (beta switched).
     */
    private Runnable addGameVersion(LinearLayout g) {
        TextView value = PdUi.text(c, "", 14, 400, PdUi.MUTED);
        LinearLayout row = PdUi.row(c, c.getString(R.string.pd_set_rimworld), " ", value);
        TextView meta = row.findViewWithTag("subtitle");
        String[] build = new String[1];
        Runnable fill = () -> {
            com.rimdroid.game.GameInstance gi = host.homeInstance();
            String installed = gi != null ? com.rimdroid.GameBuilds.installedVersion(new java.io.File(gi.getGamePath())) : null;
            build[0] = installed;
            com.rimdroid.GameBuilds.Build newer = GameUpdate.offered(c, gi);
            value.setText(installed != null ? installed : "");
            // Not asked yet on a new install (or for a new build): no reports to show until the answer comes.
            BuildHealth.Health bh = AppUpdate.beta() ? BuildHealth.cached(c, installed) : null;
            int reports = bh != null ? bh.reports : 0;
            CharSequence state = GameBuildText.settingsState(c, com.rimdroid.GameBuilds.cached(c), installed, newer,
                    GameUpdate.fromGog(c, host.homeInstance()));
            if (meta != null) meta.setText(reports > 0
                    ? state + "\n" + c.getResources().getQuantityString(R.plurals.pd_bh_problems, reports, reports)
                    : state);
            boolean update = newer != null || GameUpdate.get().running();
            row.setTag(update ? "update" : reports > 0 ? "report" : null);
            boolean tappable = row.getTag() != null;
            row.setClickable(tappable);
            row.setBackground(tappable ? PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 0) : null);
        };
        row.setOnClickListener(v -> {
            if ("update".equals(row.getTag())) host.openGameUpdate();
            else if ("report".equals(row.getTag()))
                host.openReportForm("rimworld-build", c.getString(R.string.pd_bh_report_what, build[0]));
        });
        fill.run();
        PdUi.addRow(g, row);
        GameUpdate.get().listenFromSettings(fill);
        // Fresh words when the list was read long ago (at most every 6 hours).
        com.rimdroid.GameBuilds.refreshIfDue(c, false, fill);
        Runnable health = () -> {
            fill.run();
            if (AppUpdate.beta() && build[0] != null) BuildHealth.refreshIfDue(c, build[0], fill);
        };
        health.run();
        return health;
    }

    private String versionNumber() {
        return BuildConfig.VERSION_NAME.replace("-mobile", "");
    }

    /** "0.4.1 ready", "Up to date", or null when the update check is off or hasn't answered. */
    private String versionState() {
        AppUpdate.Release newer = AppUpdate.switchedOn() ? AppUpdate.known() : null;
        return newer != null ? c.getString(R.string.pd_set_app_new, newer.version())
                : AppUpdate.switchedOn() && AppUpdate.upToDate() ? c.getString(R.string.pd_set_app_current) : null;
    }

    /** The launcher's languages, each in its own words; Android reopens the app's screens in the new one. */
    private void showLanguagePicker() {
        int cur = Language.current(c);
        Sheet sh = new Sheet(host, c.getString(R.string.pd_set_lang)).icon(R.drawable.ic_pd_s_globe, Sheet.TINT_AMBER);
        for (int i = 0; i < Language.TAGS.length; i++) {
            final int pick = i;
            sh.option(Language.label(c, i), i == cur, () -> {
                if (pick != cur) Language.set(c, pick);
            });
        }
        sh.show();
    }

    /** The home-screen icon's colours as a grid of the real icons; the current one is ringed. */
    private void showIconPicker(LinearLayout row) {
        String current = AppIcon.current(c);
        Sheet sheet = new Sheet(host, c.getString(R.string.pd_set_icon)).icon(R.drawable.ic_pd_s_image, Sheet.TINT_AMBER);
        android.widget.GridLayout grid = new android.widget.GridLayout(c);
        int cols = 4;
        grid.setColumnCount(cols);
        grid.setPadding(PdUi.dp(c, 12), 0, PdUi.dp(c, 12), PdUi.dp(c, 8));
        for (int i = 0; i < AppIcon.IDS.length; i++) {
            String id = AppIcon.IDS[i];
            LinearLayout tile = new LinearLayout(c);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            tile.setPadding(0, PdUi.dp(c, 8), 0, PdUi.dp(c, 8));
            android.widget.ImageView img = new android.widget.ImageView(c);
            int res = AppIcon.mipmap(c, id);
            if (res != 0) img.setImageDrawable(c.getDrawable(res));   // the adaptive icon, in the phone's own shape
            int pad = PdUi.dp(c, 3);
            img.setPadding(pad, pad, pad, pad);
            if (id.equals(current)) {
                android.graphics.drawable.GradientDrawable ring = PdUi.rounded(0, 0, c, 22);
                ring.setStroke(PdUi.dp(c, 2), PdUi.AMBER);
                img.setBackground(ring);
            }
            tile.addView(img, new LinearLayout.LayoutParams(PdUi.dp(c, 62), PdUi.dp(c, 62)));
            android.widget.TextView name = PdUi.oneLine(PdUi.text(c, AppIcon.label(c, i), 12, id.equals(current) ? 700 : 500,
                    id.equals(current) ? PdUi.AMBER_TEXT : PdUi.MUTED));
            name.setGravity(android.view.Gravity.CENTER);
            name.setPadding(0, PdUi.dp(c, 6), 0, 0);
            tile.addView(name, new LinearLayout.LayoutParams(-1, -2));
            tile.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), PdUi.BUTTON_RADIUS));
            tile.setClickable(true);
            tile.setContentDescription(AppIcon.label(c, i));
            tile.setOnClickListener(v -> {
                sheet.dismiss();
                if (id.equals(current)) return;
                AppIcon.set(host, id);   // reopens the app from the new icon, on Settings
            });
            android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams(
                    android.widget.GridLayout.spec(i / cols), android.widget.GridLayout.spec(i % cols, 1f));
            lp.width = 0;
            grid.addView(tile, lp);
        }
        sheet.content(grid).show();
    }

    /** The notices the app's parts ask to travel with it (assets/licenses, copied from NOTICE and
     *  LICENSES/ at build time). */
    private void showLicenses() {
        String[][] items = {
                {c.getString(R.string.pd_lic_all), "NOTICE.txt"},
                {"Keyline Icons", "Keyline-Icons-MIT.txt"},
                {"Inter", "Inter-OFL-1.1.txt"},
                {"Apache License 2.0", "Apache-2.0.txt"},
                {"Apache 2.0 LLVM Exception", "Apache-2.0-LLVM-exception.txt"},
                {"MIT License", "MIT.txt"},
                {"BSD 2-Clause License", "BSD-2-Clause.txt"},
                {"BSD 3-Clause License", "BSD-3-Clause.txt"},
                {"zlib License", "Zlib.txt"},
                {"0BSD License", "0BSD.txt"},
                {"Bouncy Castle License", "BouncyCastle-MIT.txt"},
                {"LGPL 2.1", "LGPL-2.1.txt"},
                {"Use This Instead", "Use-This-Instead-MIT.txt"},
        };
        // Ludeon's disclaimer heads the sheet, word for word as the RimWorld EULA asks, in full.
        Sheet list = new Sheet(host, c.getString(R.string.pd_set_licenses)).icon(R.drawable.ic_pd_s_doc, Sheet.TINT_INFO)
                .message(c.getString(R.string.pd_set_ludeon));
        for (String[] it : items) {
            list.item(R.drawable.ic_pd_s_doc, it[0], () -> new Sheet(host, it[0]).message(readLicense(it[1]))
                    .ok(c.getString(R.string.pd_done), null).show());
        }
        list.show();
    }

    /** License files are wrapped at 80 columns for a terminal: join each paragraph's lines so the
     *  phone wraps them itself. Table-like lines (column gaps, rules, list items) stay as they are. */
    static String unwrap(String text) {
        StringBuilder sb = new StringBuilder();
        String prev = null;
        for (String line : text.replace("\r", "").split("\n", -1)) {
            boolean keep = line.isEmpty() || line.contains("  ") || line.startsWith("-") || line.startsWith("=")
                    || line.startsWith("*") || line.startsWith("\t");
            if (prev != null) {
                boolean prevKeep = prev.isEmpty() || prev.contains("  ") || prev.startsWith("-") || prev.startsWith("=");
                sb.append(!keep && !prevKeep ? " " : "\n");
            }
            sb.append(keep ? line : line.trim());
            prev = line;
        }
        return sb.toString();
    }

    private String readLicense(String name) {
        try (java.io.InputStream in = c.getAssets().open("licenses/" + name)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return unwrap(out.toString("UTF-8").trim());
        } catch (java.io.IOException e) {
            return name;
        }
    }

    /**
     * Switches players never need (Lanney, Dec 12): they show only in Developer mode, for testing,
     * and outside it each one acts at its default (Lanney, Dec 13), whatever was set while testing.
     */
    private void addDevSwitches(LinearLayout g) {
        LauncherPreferences prefs = LauncherPreferences.requireSingleton();
        LinearLayout[] hud = new LinearLayout[1];
        hud[0] = PdUi.linkRow(c, c.getString(R.string.pd_set_hud), hudLabel(prefs.getHudMode()), v -> {
            Sheet sh = new Sheet(host, c.getString(R.string.pd_set_hud)).icon(R.drawable.ic_pd_s_gauge, Sheet.TINT_AMBER);
            for (int mode : new int[]{LauncherPreferences.HUD_OFF, LauncherPreferences.HUD_FPS, LauncherPreferences.HUD_FULL}) {
                sh.option(mode == LauncherPreferences.HUD_OFF ? R.drawable.ic_pd_s_off : mode == LauncherPreferences.HUD_FPS ? R.drawable.ic_pd_s_pulse : R.drawable.ic_pd_s_bars,
                        hudLabel(mode), prefs.getHudMode() == mode, () -> {
                    prefs.setHudMode(mode);
                    PdUi.setValue(hud[0], hudLabel(mode));
                });
            }
            sh.show();
        });
        PdUi.addRow(g, hud[0]);
        MaterialSwitch recovery = PdUi.toggle(c, CrashWatch.switchedOn());
        recovery.setOnCheckedChangeListener((b, on) -> CrashWatch.setSwitchedOn(on));
        LinearLayout rr = PdUi.row(c, c.getString(R.string.pd_set_crash_recovery), null, recovery);
        rr.setOnClickListener(v -> recovery.toggle());
        PdUi.addRow(g, rr);

        MaterialSwitch seamless = PdUi.toggle(c, SeamlessStart.switchedOn());
        seamless.setOnCheckedChangeListener((b, on) -> SeamlessStart.setSwitchedOn(on));
        LinearLayout sr = PdUi.row(c, c.getString(R.string.pd_set_seamless), null, seamless);
        sr.setOnClickListener(v -> seamless.toggle());
        PdUi.addRow(g, sr);

        MaterialSwitch lib = PdUi.toggle(c, SaveMods.switchedOn());
        lib.setOnCheckedChangeListener((b, on) -> SaveMods.setSwitchedOn(on));
        LinearLayout lr = PdUi.row(c, c.getString(R.string.pd_set_save_library), null, lib);
        lr.setOnClickListener(v -> lib.toggle());
        PdUi.addRow(g, lr);

        MaterialSwitch wn = PdUi.toggle(c, WhatsNew.switchedOn());
        wn.setOnCheckedChangeListener((b, on) -> WhatsNew.setSwitchedOn(on));
        LinearLayout wr = PdUi.row(c, c.getString(R.string.pd_set_whats_new), null, wn);
        wr.setOnClickListener(v -> wn.toggle());
        PdUi.addRow(g, wr);
        MaterialSwitch votes = PdUi.toggle(c, PhoneVotes.switchedOn());
        votes.setOnCheckedChangeListener((b, on) -> PhoneVotes.setSwitchedOn(on));
        LinearLayout vr = PdUi.row(c, c.getString(R.string.pd_votes_works_checked), null, votes);
        vr.setOnClickListener(v -> votes.toggle());
        PdUi.addRow(g, vr);
        MaterialSwitch shelf = PdUi.toggle(c, PhoneVotes.shelfOn());
        shelf.setOnCheckedChangeListener((b, on) -> PhoneVotes.setShelfOn(on));
        LinearLayout shr2 = PdUi.row(c, c.getString(R.string.pd_set_phone_shelf), null, shelf);
        shr2.setOnClickListener(v -> shelf.toggle());
        PdUi.addRow(g, shr2);
        MaterialSwitch sc = PdUi.toggle(c, AppShortcuts.switchedOn());
        sc.setOnCheckedChangeListener((b, on) -> AppShortcuts.setSwitchedOn(c, on));
        LinearLayout scr = PdUi.row(c, c.getString(R.string.pd_set_app_shortcuts), null, sc);
        scr.setOnClickListener(v -> sc.toggle());
        PdUi.addRow(g, scr);
        MaterialSwitch nw = PdUi.toggle(c, nativeWorkshop());
        nw.setOnCheckedChangeListener((b, on) -> LauncherPreferences.requireSingleton().getSharedPrefs()
                .edit().putBoolean(KEY_NATIVE_WORKSHOP, on).apply());
        LinearLayout nwr = PdUi.row(c, c.getString(R.string.pd_set_native_workshop),
                c.getString(R.string.pd_set_native_workshop_meta), nw);
        nwr.setOnClickListener(v -> nw.toggle());
        PdUi.addRow(g, nwr);
        MaterialSwitch rd = PdUi.toggle(c, readyNotices());
        rd.setOnCheckedChangeListener((b, on) -> LauncherPreferences.requireSingleton().getSharedPrefs()
                .edit().putBoolean(KEY_READY_NOTICES, on).apply());
        LinearLayout rdr = PdUi.row(c, c.getString(R.string.pd_set_ready_notices), null, rd);
        rdr.setOnClickListener(v -> rd.toggle());
        PdUi.addRow(g, rdr);
        MaterialSwitch upd = PdUi.toggle(c, AppUpdate.switchedOn());
        upd.setOnCheckedChangeListener((b, on) -> AppUpdate.setSwitchedOn(on));
        LinearLayout ur = PdUi.row(c, c.getString(R.string.pd_set_updates), c.getString(R.string.pd_set_updates_meta), upd);
        ur.setOnClickListener(v -> upd.toggle());
        PdUi.addRow(g, ur);
        MaterialSwitch ours = PdUi.toggle(c, OurPhone.own());
        ours.setOnCheckedChangeListener((b, on) -> OurPhone.setOwn(on));
        LinearLayout or = PdUi.row(c, c.getString(R.string.pd_set_our_phone), c.getString(R.string.pd_set_our_phone_meta), ours);
        or.setOnClickListener(v -> ours.toggle());
        PdUi.addRow(g, or);
    }

    private void addDeveloper(LinearLayout col) {
        LinearLayout g = PdUi.group(c);
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_classic), null, v -> host.openClassic(null)));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_add_copy), null, v -> host.openClassic("new_instance")));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_download), null, v -> host.openClassic("download")));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_gog), null, v -> host.openGogSignIn()));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_cloud), null, v -> host.openClassic("cloud_saves")));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_mods), null, v -> host.openClassic("mods")));
        PdUi.addRow(g, PdUi.linkRow(c, c.getString(R.string.pd_dev_welcome), null, v -> host.openWelcomePreview()));
        // A custom frame-rate cap on top of the performance preset (the old Settings row).
        LinearLayout[] fps = new LinearLayout[1];
        fps[0] = PdUi.linkRow(c, c.getString(R.string.pd_dev_fps), fpsLabel(PerfPreset.fpsOverride()), v -> {
            Sheet sh = new Sheet(host, c.getString(R.string.pd_dev_fps)).icon(R.drawable.ic_pd_s_gauge, Sheet.TINT_AMBER);
            for (int cap : new int[]{-1, 0, 120, 90, 60, 45, 30}) {
                sh.option(fpsLabel(cap), PerfPreset.fpsOverride() == cap, () -> {
                    PerfPreset.setFpsOverride(cap);
                    PdUi.setValue(fps[0], fpsLabel(cap));
                });
            }
            sh.show();
        });
        PdUi.addRow(g, fps[0]);
        addDevSwitches(g);
        MaterialSwitch on = PdUi.toggle(c, true);
        on.setOnCheckedChangeListener((b, checked) -> {
            if (checked) return;
            setDevMode(false);
            host.say(c.getString(R.string.pd_dev_off));
            host.showPage(PremiumActivity.PAGE_SETTINGS);
        });
        PdUi.addRow(g, PdUi.row(c, c.getString(R.string.pd_dev_mode), null, on));
        addSection(col, R.string.pd_dev_title, g);
    }

    /** Seven taps on the version, as on Android itself; the last few count down in the row. */
    private void tapVersion(LinearLayout row, String version) {
        if (devMode()) {
            host.say(c.getString(R.string.pd_dev_already));
            return;
        }
        versionTaps++;
        int left = TAPS - versionTaps;
        if (left <= 0) {
            setDevMode(true);
            host.say(c.getString(R.string.pd_dev_on), Haptics.SUCCESS);
            host.showPage(PremiumActivity.PAGE_SETTINGS);
        } else if (left <= 4) {
            PdUi.setValue(row, c.getResources().getQuantityString(R.plurals.pd_dev_taps, left, left));
            row.removeCallbacks(resetVersion);
            resetVersion = () -> { versionTaps = 0; PdUi.setValue(row, version); };
            row.postDelayed(resetVersion, 3000);
        }
    }

    private String fpsLabel(int cap) {
        if (cap < 0) return c.getString(R.string.pd_dev_fps_preset);
        return cap > 0 ? c.getString(R.string.pd_set_fps_n, cap) : c.getString(R.string.pd_set_fps_max);
    }

    private String hudLabel(int mode) {
        switch (mode) {
            case LauncherPreferences.HUD_FPS: return c.getString(R.string.pd_set_hud_fps);
            case LauncherPreferences.HUD_FULL: return c.getString(R.string.pd_set_hud_full);
            default: return c.getString(R.string.pd_set_hud_off);
        }
    }

    /** What the switch for hours in Steam says below its name: what is missing, or who may see it. */
    private String playTimeLine() {
        return c.getString(SteamPlay.needsSignIn(c) ? R.string.pd_set_play_time_sign_in : R.string.pd_set_play_time_meta);
    }

    private String steamLabel() {
        return c.getString(SteamAccount.isSignedIn(c) ? R.string.pd_set_signed_in : R.string.pd_set_signed_out);
    }
}
