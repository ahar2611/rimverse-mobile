package com.rimdroid.premium;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.Haptics;
import com.rimdroid.R;

import java.io.File;
import java.io.FileOutputStream;

/**
 * The game's start cover: one calm picture from the tap on Play until the main menu has drawn.
 * The world's art (never a colony picture), the colony's name and day, and a glass card with the step
 * ("Starting the game", "Loading game files", "Loading mods", "Almost there") and a thin bar that
 * only ever moves forward. With mod bridge 5+ the mod reports step and percent in its flags; older
 * mods get a bar paced by how long the last start took. Under the step stands how long it still takes ({@link StartTimes}),
 * for starts that take a while. It fades out over 220 ms with a light buzz.
 *
 * <p>It must cost the start nothing (Lanney, Dec 23: "optimize seamless start as much as possible"): the game loads on the
 * same few fast cores that would draw the picture again and again, so it is drawn {@link #FRAME_MS} apart, and it leaves
 * the moment the game is ready.
 */
public final class StartCover implements Choreographer.FrameCallback {
    public static final String EXTRA_META = "rimverse.start_meta";
    /** Where the Play button's bar ended (0..1), so the cover's bar carries on from there. */
    public static final String EXTRA_PROGRESS = "rimverse.start_progress";

    /** Reads the mod's state through the game screen's bridge. */
    public interface Source {
        int flags();
        int bridge();
        /** Saves are still coming down: the picture waits for them. */
        default boolean savesComing(Context c) { return SavesGate.pending(c); }
        /** The picture begins to fade. */
        default void leaving() {}
    }

    private static final int FLAG_INIT = 1, FLAG_START_COVER = 1 << 8, FLAG_START_DONE = 1 << 10;
    private static final long TIMEOUT_MS = 180_000;
    /** A phone that needed longer than that last time gets half as much again as it needed, but never more than this. */
    private static final long TIMEOUT_MAX_MS = 600_000;
    /** The bar creeps a few pixels a second: 20 pictures a second show that as well as 120. */
    private static final long FRAME_MS = 50;
    /** For tests, in the environment field: milliseconds between two pictures of the bar; 0 = the bar stands still until the end. */
    private static final String ENV_PICTURE_MS = "RIMVERSE_COVER_MS";
    private static final long FADE_MS = 220;
    /** Nothing new from the mod for this long: the bar goes on by itself, up to {@link #CREEP_END}. */
    private static final long SILENT_MS = 1_000;
    static final float CREEP_END = 0.97f, CREEP_MIN_MS = 30_000f;
    /** Where the bar stands when the mod first answers. The mod itself counts from 8 % ({@link #spread}). */
    static final float ANSWER = 0.16f;
    /** The most the bar moves in a second before the picture leaves: a step that ends early must not make it jump. */
    static final float MAX_SPEED = 0.30f;
    private static final long GATE_MAX_MS = 90_000;
    /** No word from the mod this long: it isn't loaded (RimWorld can switch mods off after a crash). */
    private static final long NO_MOD_MIN_MS = 25_000;
    /** A start that stands still this long is let through by a tap ({@link #tapLeaves}). */
    private static final long TAP_AWAY_MS = 8_000;
    /** At the last step the menu is a second or two away. Longer than this without a word, and no colony to open: it is there. */
    private static final long MENU_MAX_MS = 20_000;
    static final int CREAM = 0xFFF3EFE6;
    /** What the card can say as its step. */
    private static final int[] STEP_TEXTS = {R.string.pd_start_step_game, R.string.pd_start_step_files,
            R.string.pd_start_step_mods, R.string.pd_start_step_last, R.string.pd_start_saves};
    private static final int CARD_DP = 300, CARD_SIDE_DP = 18, DOT_DP = 6;
    private static final float SMALLEST_STEP = 0.8f;

    private final Activity a;
    private final Source src;
    private final FrameLayout cover;
    /** Black over the cover while the screen turns to landscape; lifts once it has turned. */
    private final View veil;
    private long wideSinceMs, fullSinceMs;
    private boolean veilLifting;
    private final TextView stepText, timeText;
    private final View[] dots = new View[4];
    private final Line line = new Line();
    private final long shownMs;
    private final long lastInitMs, lastDoneMs;   // the last start's timings, for older mods
    private StartTimes times;       // null until read, or when this start isn't the player's own game
    private final long[] stepAt = new long[StartTimes.STEPS];   // when each step began, after the picture came up
    private boolean gateSeen;       // it waited for the saves: how long that takes is up to the network
    private int timeShown = StartTimes.NOTHING;
    private long timeoutMs = TIMEOUT_MS;
    private long modUpMs, lastFrameNs, gateCheckedMs, lineDrawnMs;
    private long pictureMs = -1;    // -1: not read yet, the environment is set after the cover comes up
    private boolean gatePending, leaving, removed;
    private float shown, target;
    private final float startAt;    // where the bar stood when the picture came up
    private final Pauses pauses;
    private int bitsSeen = -1;      // the mod's step and percent, and since when they stand still
    private long bitsSinceMs;
    private float bitsAt;           // where the bar stood then
    private int stepShown = -1;
    private boolean gateShown;
    private boolean tapLeaves;
    private long lastStepSinceMs;
    private final boolean opensColony;   // the start goes on into a save: "almost there" can take a minute then
    private final boolean still;    // the phone's animations are off

    private StartCover(Activity a, FrameLayout root, Source src, com.rimdroid.game.GameInstance gi) {
        this.a = a;
        this.src = src;
        Intent in = a.getIntent();
        float d = a.getResources().getDisplayMetrics().density;
        long[] times = readTimes();
        lastInitMs = times[0];
        lastDoneMs = Math.max(times[1], times[0] + 2000);

        cover = new FrameLayout(a);
        cover.setBackgroundColor(0xFF000000);
        cover.setClickable(true);   // nothing reaches the game underneath
        Typeface inter = inter(a);
        LinearLayout card = card(a);
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        stepText = text(a, inter, "", 15, 600, CREAM);
        // Each dot has its own width before it, the first one too.
        fitSteps((CARD_DP - 2 * CARD_SIDE_DP - 2 * DOT_DP * dots.length) * d);
        head.addView(stepText, new LinearLayout.LayoutParams(0, -2, 1f));
        for (int i = 0; i < dots.length; i++) {
            View dot = new View(a);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(CREAM);
            dot.setBackground(g);
            dot.setAlpha(0.25f);
            int s = Math.round(DOT_DP * d);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(s, s);
            dl.setMarginStart(s);
            head.addView(dot, dl);
            dots[i] = dot;
        }
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));
        timeText = text(a, inter, "", 13, 400, 0xC7F3EFE6);
        timeText.setSingleLine(false);
        timeText.setMaxLines(4);
        timeText.setVisibility(View.GONE);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.topMargin = Math.round(4 * d);
        card.addView(timeText, tl);
        View bar = new View(a);
        bar.setBackground(line);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Math.max(2, Math.round(3 * d)));
        bl.topMargin = Math.round(12 * d);
        card.addView(bar, bl);
        fill(a, cover, card, in.getStringExtra(com.rimdroid.ClrActivity.EXTRA_START_IMAGE),
                in.getStringExtra(com.rimdroid.ClrActivity.EXTRA_START_TITLE), in.getStringExtra(EXTRA_META), PhoneTest.asked(in) != null);

        // Home dipped to black before the game opened; the cover comes up out of that black once
        // the screen has turned, so the turn itself is never seen.
        veil = new View(a);
        veil.setBackgroundColor(0xFF000000);
        cover.addView(veil, new FrameLayout.LayoutParams(-1, -1));

        root.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        shownMs = SystemClock.uptimeMillis();
        still = Motion.ms(a, 100) == 0;
        opensColony = in.getStringExtra(com.rimdroid.ClrActivity.EXTRA_LOAD_SAVE) != null;
        // The cover takes every touch (ClrActivity holds back the keys), but must never hold the player out of
        // a running game: when the start stands still, a tap lets the game through.
        cover.setOnClickListener(v -> {
            if (!leaving && tapLeaves) leave(false, false, SystemClock.uptimeMillis());
        });
        shown = target = startAt = Math.max(0f, Math.min(0.08f, in.getFloatExtra(EXTRA_PROGRESS, 0f)));
        line.set(shown);
        setStep(0);
        pauses = new Pauses(a);
        // Beside the start, and in time for the picture: it comes up out of black after this.
        new Thread(() -> {
            StartTimes t = StartTimes.read(a, gi, opensColony);
            boolean strong = DeviceClass.get(a) == DeviceClass.HIGH;
            if (t != null) cover.post(() -> timesRead(t, strong));
        }, "rd-start-times").start();
        Choreographer.getInstance().postFrameCallback(this);
    }

    static Typeface inter(Context c) {
        try { return c.getResources().getFont(R.font.inter); } catch (Throwable e) { return Typeface.DEFAULT; }
    }

    /** The glass card at the bottom right, still empty. */
    static LinearLayout card(Context c) {
        float d = c.getResources().getDisplayMetrics().density;
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Math.round(CARD_SIDE_DP * d), Math.round(14 * d), Math.round(CARD_SIDE_DP * d), Math.round(16 * d));
        card.setBackground(GlassLook.of(c, PdUi.BUTTON_RADIUS));
        card.setClipToOutline(true);
        return card;
    }

    /** The picture, the title with its line at the bottom left and the card beside them. {@code sentences}: the line may take three rows. */
    static void fill(Context c, FrameLayout cover, LinearLayout card, String path, String title, String meta, boolean sentences) {
        float d = c.getResources().getDisplayMetrics().density;
        ImageView pic = new ImageView(c);
        pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bmp = path != null ? BitmapFactory.decodeFile(path) : null;
        if (bmp != null) pic.setImageBitmap(bmp);
        else pic.setImageResource(HomeBackground.art(c));
        cover.addView(pic, new FrameLayout.LayoutParams(-1, -1));
        View shade = new View(c);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xB8000000, 0x40000000, 0x00000000}));
        cover.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);
        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        if (title != null) {
            TextView t = text(c, inter(c), title, 30, 800, CREAM);
            t.setLetterSpacing(-0.015f);
            left.addView(t);
        }
        if (meta != null && !meta.isEmpty()) {
            TextView m = text(c, inter(c), meta, 14, 400, 0xC7F3EFE6);
            if (sentences) {
                m.setSingleLine(false);
                m.setMaxLines(3);
            }
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
            ml.topMargin = Math.round(6 * d);
            left.addView(m, ml);
        }
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(Math.round(CARD_DP * d), -2);
        cl.setMarginStart(Math.round(24 * d));
        row.addView(card, cl);

        FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        rl.leftMargin = Math.round(64 * d);
        rl.rightMargin = Math.round(40 * d);
        rl.bottomMargin = Math.round(32 * d);
        cover.addView(row, rl);
        GlassLook.scene(cover, pic, shade);
    }

    /** Puts the cover up over the game screen, for a start from Play; null when it isn't one. */
    public static StartCover show(Activity a, FrameLayout root, Source src, com.rimdroid.game.GameInstance gi) {
        return new StartCover(a, root, src, gi);
    }

    /**
     * For {@link TextFitAudit} in test builds: the picture over a launcher screen, standing at one step with what it says there.
     *
     * @param what very-first, first, minutes, minute or saves
     */
    static StartCover sample(Activity a, String what) {
        int step = java.util.Arrays.asList("very-first", "first", "minutes", "minute", "saves").indexOf(what);
        boolean saves = step == 4;
        int flags = FLAG_INIT | Math.min(3, step) << 24 | (20 + 15 * step) << 16;
        StartCover c = new StartCover(a, a.findViewById(android.R.id.content), new Source() {
            @Override public int flags() { return flags; }
            @Override public int bridge() { return 5; }
            @Override public boolean savesComing(Context x) { return saves; }
        }, null);
        String past = "\nsave-again 0 2000 40000 190000 250000";
        c.timesRead(new StartTimes(step == 0 ? null : (step == 1 ? "before" : "now") + past, "now", 0, step > 1), false);
        return c;
    }

    /** Takes a {@link #sample} away. */
    void drop() {
        if (removed) return;
        removed = true;
        pauses.text();
        ((ViewGroup) cover.getParent()).removeView(cover);
    }

    View view() { return cover; }

    private void timesRead(StartTimes t, boolean strongPhone) {
        times = t;
        timeoutMs = timeoutMs(t.lastMs());
        // Its line is there from the start or never, so the card keeps its size.
        if (t.speaks(strongPhone) && !leaving) timeText.setVisibility(View.VISIBLE);
    }

    /** How long the picture may stay: what a phone needed last time has to fit. */
    static long timeoutMs(long lastMs) { return Math.max(TIMEOUT_MS, Math.min(TIMEOUT_MAX_MS, lastMs * 3 / 2)); }

    /** The game is at its menu or in the colony, also when the picture left before that: this start's times are kept for the next. */
    public void ready() {
        long end = SystemClock.uptimeMillis() - shownMs;
        if (times == null || gateSeen) return;
        String keep = times.finished(stepAt, end);
        android.util.Log.i("RimDroid/StartCover", "the start took " + end + " ms, " + (times.first ? "a first one" : "a repeated one")
                + "; expected from the last one " + times.lastMs() + " ms; steps at " + java.util.Arrays.toString(stepAt));
        Context app = a.getApplicationContext();
        new Thread(() -> StartTimes.keep(app, keep), "rd-start-times").start();
    }

    /** "About 2 minutes left" under the step. */
    private void sayTime(long now) {
        if (timeText.getVisibility() != View.VISIBLE) return;
        int say = gateShown ? StartTimes.NOTHING : times.line(stepShown, now - shownMs - stepAt[stepShown]);
        if (say == timeShown) return;
        boolean had = timeShown != StartTimes.NOTHING;
        timeShown = say;
        android.util.Log.i("RimDroid/StartCover", "time left: " + (say > 0 ? say + " min" : say == 0 ? "nothing to say" : "a sentence, no time")
                + ", step " + stepShown + ", " + (now - shownMs) + " ms after it came up");
        String s = say == StartTimes.NOTHING ? "" : say == StartTimes.FIRST ? a.getString(R.string.pd_start_first)
                : say == StartTimes.VERY_FIRST ? a.getString(R.string.pd_start_very_first)
                : say == 1 ? a.getString(R.string.pd_start_left_minute) : a.getString(R.string.pd_start_left_minutes, say);
        if (!had) { timeText.setAlpha(0f); timeText.setText(s); }
        if (had && !s.isEmpty()) { swapText(timeText, s); return; }
        // Nothing to say any more: it fades, and its place stays.
        timeText.animate().cancel();
        timeText.animate().alpha(s.isEmpty() ? 0f : 1f).setDuration(Motion.ms(a, 180)).start();
    }

    /** The picture still hides the game (or is fading): what the player taps or presses isn't meant for the game. */
    public boolean up() { return !removed; }

    /**
     * Whether a tap may take the picture away. While the game loads it may not: up to beta 4 one tap after 8 seconds did,
     * the taps that followed waited until the game could take them, and landed on its main menu. The Mods page then stood
     * open at the title, with mods switched off (a player on Discord, Dec 23).
     *
     * @param modUp      the mod has checked in
     * @param reports    it says how far the start is (bridge 5 and up)
     * @param lastStepMs how long it has been at the last step, 0 before that
     */
    static boolean tapLeaves(boolean modUp, boolean reports, long shownMs, long lastStepMs) {
        if (!modUp) return shownMs > NO_MOD_MIN_MS;
        return reports ? lastStepMs > TAP_AWAY_MS : shownMs > TAP_AWAY_MS;
    }

    static TextView text(Context c, Typeface face, String s, float sp, int weight, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(face, weight, false));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        t.setShadowLayer(14, 0, 0, 0x99000000);
        return t;
    }

    /**
     * One size for all the steps, so that the longest of them fits and the card doesn't change while they go by. With large
     * text in a language with long words that isn't enough: two lines then, always, for the same reason.
     */
    private void fitSteps(float room) {
        float size = stepText.getTextSize(), smallest = size * SMALLEST_STEP;
        // Step by step: letters are as wide as whole pixels, so a width doesn't shrink in proportion.
        while (widestStep() > room - 2 && size > smallest) stepText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size = Math.max(smallest, size - 0.5f));
        if (widestStep() <= room - 2) return;
        stepText.setSingleLine(false);
        stepText.setLines(2);
        stepText.setGravity(Gravity.CENTER_VERTICAL);
    }

    private float widestStep() {
        float widest = 0;
        for (int id : STEP_TEXTS) widest = Math.max(widest, stepText.getPaint().measureText(a.getString(id)));
        return widest;
    }

    @Override public void doFrame(long frameTimeNanos) {
        if (removed) return;
        if (a.isFinishing() || a.isDestroyed()) { removed = true; pauses.text(); return; }
        float dt = lastFrameNs == 0 ? 0.016f : Math.min(0.1f, (frameTimeNanos - lastFrameNs) / 1e9f);
        lastFrameNs = frameTimeNanos;
        long now = SystemClock.uptimeMillis();
        if (!leaving) pauses.picture(now, frameTimeNanos / 1_000_000L, now - shownMs);
        liftVeil(now);
        if (!leaving) tick(now);
        // The bar eases toward where the start is, never backwards.
        shown = move(shown, target, dt, leaving);
        if (pictureMs < 0 && now - shownMs > 1_500) pictureMs = pictureMs(System.getenv(ENV_PICTURE_MS));
        if (leaving || pictureMs < 0 || drawsLine(pictureMs, now - lineDrawnMs)) {
            lineDrawnMs = now;
            line.set(shown);
            if (!still) line.light(now - shownMs);
        }
        // Every frame while it leaves (the bar runs full), otherwise only as often as the bar needs.
        if (leaving) Choreographer.getInstance().postFrameCallback(this);
        else Choreographer.getInstance().postFrameCallbackDelayed(this, FRAME_MS);
    }

    /** Where the bar goes from {@code shown} in {@code dt} seconds: toward the target, never back, and never in a jump unless it leaves. */
    static float move(float shown, float target, float dt, boolean leaving) {
        float way = Math.max(0f, target - shown) * (1f - (float) Math.exp(-(leaving ? 14f : 3f) * dt));
        return shown + (leaving ? way : Math.min(way, MAX_SPEED * dt));
    }

    /**
     * The mod's 8 to 100 % on the part of the bar after {@link #ANSWER}. Before the mod answers, .NET and the game start (3.5 of 28
     * seconds on a Galaxy S25): the bar had nowhere to go for so long and stood still at 7 %.
     */
    static float spread(float t) {
        return t <= 0.08f ? t / 0.08f * ANSWER : ANSWER + (t - 0.08f) / 0.92f * (1f - ANSWER);
    }

    /** The bar until the mod answers, {@code x} = how much of the usual time for that has gone by. */
    static float opening(float startAt, float x) {
        return startAt + Math.max(0f, ANSWER - startAt) * ease(x / 1.2f);
    }

    /** What {@link #ENV_PICTURE_MS} asks for; anything unreadable is the normal pace. */
    static long pictureMs(String env) {
        if (env == null) return FRAME_MS;
        try {
            long v = Long.parseLong(env.trim());
            return v < 0 ? FRAME_MS : v;
        } catch (NumberFormatException e) {
            return FRAME_MS;
        }
    }

    /** Whether the bar is due for its next picture. A few milliseconds early counts, or every second frame would be missed. */
    static boolean drawsLine(long pictureMs, long sinceMs) {
        return pictureMs > 0 && sinceMs >= pictureMs - 10;
    }

    /** Two frames drawn wide (the turn is done), or 1.5 s at most: the black fades off the cover. */
    private void liftVeil(long now) {
        if (veilLifting) return;
        // Landscape layout comes before the screen has finished turning: the system's own rotation
        // animation still shows the cover sideways for a few frames. Stay black until it has settled.
        boolean wide = cover.getWidth() > cover.getHeight() && cover.getHeight() > 0;
        if (!wide) wideSinceMs = 0;
        else if (wideSinceMs == 0) wideSinceMs = now;
        if ((wideSinceMs == 0 || now - wideSinceMs < 300) && now - shownMs < 2000) return;
        veilLifting = true;
        veil.animate().alpha(0f).setDuration(Motion.ms(a, 260))
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f))
                .withEndAction(() -> veil.setVisibility(View.GONE)).start();
    }

    private void tick(long now) {
        int flags = src.flags();
        int bridge = src.bridge();
        boolean modUp = (flags & FLAG_INIT) != 0;
        if (modUp && modUpMs == 0) modUpMs = now;
        boolean settled = modUp && now - modUpMs >= 300;   // the mod sets its version just after INIT
        if (now - gateCheckedMs > 400) {
            gateCheckedMs = now;
            gatePending = src.savesComing(a) && now - shownMs < GATE_MAX_MS;
        }

        int step;
        float t;
        if (settled && bridge >= 5) {
            step = (flags >>> 24) & 3;
            t = spread(((flags >>> 16) & 0x7F) / 100f);
            int bits = flags >>> 16;
            if (bits != bitsSeen) {
                bitsSeen = bits;
                bitsSinceMs = now;
                bitsAt = Math.max(t, target);
            } else if (now - bitsSinceMs > SILENT_MS) {
                t = creep(bitsAt, now - bitsSinceMs - SILENT_MS, shownMs + lastDoneMs - bitsSinceMs);
            }
        } else if (!modUp) {
            step = 0;
            t = opening(startAt, (now - shownMs) / (float) Math.max(1500, lastInitMs));
        } else {
            float g = (now - modUpMs) / (float) Math.max(2000, lastDoneMs - lastInitMs);
            step = g < 0.55f ? 1 : g < 0.85f ? 2 : 3;
            t = ANSWER + (0.97f - ANSWER) * ease(g);
        }

        boolean done, quick = false, fallback = false;
        if (settled && bridge >= 4) {
            done = (flags & FLAG_START_DONE) != 0;
            // Never hold the picture over a game that is ready: if the mod says 100% but its
            // "done" doesn't come, or the start runs far past the usual time, go anyway.
            boolean full = bridge >= 5 && ((flags >>> 16) & 0x7F) >= 100;
            if (!full) fullSinceMs = 0;
            else if (fullSinceMs == 0) fullSinceMs = now;
            long usual = Math.max(0, lastDoneMs - lastInitMs);
            // A mod that says it is still loading files or mods is believed: with 60 mods that takes minutes on
            // a slow phone, also the first time (Dec 23). It has its own way out when nothing loads any more.
            long limit = bridge >= 5 && step < 3 ? timeoutMs : Math.max(45_000, usual * 3);
            boolean late = !opensColony && lastStepSinceMs != 0 && now - lastStepSinceMs > MENU_MAX_MS;
            if (!done && ((full && now - fullSinceMs > 2500) || late || now - modUpMs > limit)) done = fallback = true;
        } else if (modUp && !settled) {
            // The mod's version isn't known yet; its early START_COVER only means "leave" for old mods.
            done = false;
        } else {
            boolean modCovers = (flags & FLAG_START_COVER) != 0;
            boolean noModCover = settled && (bridge < 2 || now - modUpMs > 10_000);
            done = modCovers || noModCover;
            quick = modCovers;
        }
        // Saves still coming down when the game is ready for them: say so and wait.
        boolean waitingForSaves = gatePending && (done || step >= 3);
        if (waitingForSaves) { step = 3; t = Math.max(t, 0.97f); }
        gateSeen |= waitingForSaves;
        setGate(waitingForSaves);
        setStep(step);
        sayTime(now);
        if (step >= 3 && lastStepSinceMs == 0) lastStepSinceMs = now;
        tapLeaves = tapLeaves(modUp, bridge >= 5 || !settled, now - shownMs, lastStepSinceMs == 0 ? 0 : now - lastStepSinceMs);
        target = Math.max(target, Math.min(done ? 1f : 0.99f, t));

        // The mod never checked in: it isn't running, so nothing will ever say "done". The game's own
        // loading screen and menu are better than a picture over them.
        boolean noMod = !modUp && now - shownMs > Math.max(NO_MOD_MIN_MS, lastInitMs * 3);
        if (noMod) android.util.Log.w("RimDroid/StartCover", "the mod has not checked in: letting the game through");
        boolean timedOut = noMod || now - shownMs > timeoutMs;
        if ((done && !gatePending) || timedOut) leave(quick, done && !timedOut && !fallback, now);
    }

    /**
     * The bar while the mod can't say how far it is: the game's main thread does one long piece of work (44 to 49
     * seconds on a realme 10 with 67 mods, Dec 24), and a line that stood still for that long looked frozen.
     * It goes on more and more slowly from {@code from} and never reaches the end by itself.
     *
     * @param silentMs how long nothing came
     * @param leftMs   what the last start needed from there, may be negative
     */
    static float creep(float from, long silentMs, long leftMs) {
        if (from >= CREEP_END || silentMs <= 0) return from;
        float pace = Math.max(CREEP_MIN_MS, Math.min(90_000f, leftMs));
        return CREEP_END - (CREEP_END - from) * (float) Math.exp(-1.6f * silentMs / pace);
    }

    private static float ease(float x) {
        if (x <= 0) return 0;
        if (x >= 1) return 1;
        return 1f - (1f - x) * (1f - x);
    }

    private void setStep(int step) {
        if (step == stepShown && !gateShown) return;
        if (step < stepShown) step = stepShown;   // steps only go forward
        boolean changed = step != stepShown;
        for (int i = Math.max(1, stepShown + 1); i <= step; i++) stepAt[i] = Math.max(1, SystemClock.uptimeMillis() - shownMs);
        stepShown = step;
        for (int i = 0; i < dots.length; i++)
            dots[i].animate().alpha(i <= step ? 1f : 0.25f).setDuration(Motion.ms(a, 220)).start();
        if (changed && !gateShown) swapText(stepText, stepLabel(step));
    }

    private void setGate(boolean on) {
        if (on == gateShown) return;
        gateShown = on;
        swapText(stepText, on ? a.getString(R.string.pd_start_saves) : stepLabel(stepShown));
    }

    private String stepLabel(int step) {
        return a.getString(STEP_TEXTS[Math.max(0, Math.min(3, step))]);
    }

    private void swapText(TextView t, String s) {
        if (t.length() == 0) { t.setText(s); return; }
        t.animate().cancel();
        t.animate().alpha(0f).setDuration(Motion.ms(a, 120)).withEndAction(() -> {
            t.setText(s);
            t.animate().alpha(1f).setDuration(Motion.ms(a, 180)).start();
        }).start();
    }

    private void leave(boolean quick, boolean normal, long now) {
        leaving = true;
        src.leaving();
        if (pauses.watch != null) pauses.watch.stop();   // the bar's pauses are not counted while the picture fades
        target = 1f;
        if (normal && modUpMs > 0) writeTimes(modUpMs - shownMs, now - shownMs);
        // The game is ready: the bar fills while the picture already gives way to the menu.
        if (!quick) Haptics.play(a, Haptics.SOFT);
        cover.animate().alpha(0f).setDuration(quick ? 120 : FADE_MS).withLayer()
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(() -> {
                    removed = true;
                    if (cover.getParent() instanceof ViewGroup) ((ViewGroup) cover.getParent()).removeView(cover);
                    android.util.Log.i("RimDroid/StartCover", "gone " + (SystemClock.uptimeMillis() - shownMs)
                            + " ms after it came up" + (normal ? "" : " (the game never said it was ready)") + pauses.text());
                }).start();
    }

    // ---- the last start's timings (older mods only) ----

    private File timesFile() {
        return new File(a.getFilesDir(), "start-times.txt");
    }

    private long[] readTimes() {
        long[] t = {2500, 12_000};
        try {
            byte[] b = java.nio.file.Files.readAllBytes(timesFile().toPath());
            String[] p = new String(b).trim().split(",");
            t[0] = Math.max(500, Math.min(60_000, Long.parseLong(p[0])));
            t[1] = Math.max(2_000, Math.min(170_000, Long.parseLong(p[1])));
        } catch (Throwable ignored) {}
        return t;
    }

    private void writeTimes(long init, long done) {
        try (FileOutputStream out = new FileOutputStream(timesFile())) {
            out.write((init + "," + done).getBytes());
        } catch (Throwable e) { android.util.Log.w("RimDroid", "keeping the start's times: " + e.getClass().getSimpleName()); }
    }

    /**
     * The longest time the bar stood still between two pictures, for the log. A build for tests also says what the slowest frame
     * waited for: our main thread, the drawing, or the graphics chip, which the game keeps busy at the same time.
     */
    private static final class Pauses implements android.view.Window.OnFrameMetricsAvailableListener {
        private long lastMs, longestMs, longestAtMs, lateMs;
        private volatile String slowest = "";
        private long slowestNs;
        private final Activity a;
        private android.os.HandlerThread thread;
        private MainThreadWatch watch;

        Pauses(Activity a) {
            this.a = a;
            if ((a.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
            try {
                thread = new android.os.HandlerThread("start-cover-frames");
                thread.start();
                a.getWindow().addOnFrameMetricsAvailableListener(this, new android.os.Handler(thread.getLooper()));
                watch = new MainThreadWatch(new android.os.Handler(thread.getLooper()));
            } catch (Throwable t) {
                android.util.Log.w("RimDroid/StartCover", "no frame times: " + t);
            }
        }

        /** A picture is due now; {@code vsyncMs} is when the screen asked for it. */
        void picture(long now, long vsyncMs, long sinceUpMs) {
            if (lastMs != 0 && now - lastMs > longestMs) {
                longestMs = now - lastMs;
                longestAtMs = sinceUpMs;
                lateMs = now - vsyncMs;
            }
            lastMs = now;
            if (watch != null) watch.alive(now);
        }

        @Override public void onFrameMetricsAvailable(android.view.Window w, android.view.FrameMetrics m, int dropped) {
            long all = m.getMetric(android.view.FrameMetrics.TOTAL_DURATION);
            if (all <= slowestNs) return;
            slowestNs = all;
            slowest = "; slowest frame " + ms(all) + " (main thread late " + ms(m.getMetric(android.view.FrameMetrics.UNKNOWN_DELAY_DURATION))
                    + ", layout and draw " + ms(m.getMetric(android.view.FrameMetrics.LAYOUT_MEASURE_DURATION) + m.getMetric(android.view.FrameMetrics.DRAW_DURATION))
                    + ", sync " + ms(m.getMetric(android.view.FrameMetrics.SYNC_DURATION))
                    + ", commands " + ms(m.getMetric(android.view.FrameMetrics.COMMAND_ISSUE_DURATION))
                    + ", swap " + ms(m.getMetric(android.view.FrameMetrics.SWAP_BUFFERS_DURATION))
                    + ", GPU " + ms(m.getMetric(android.view.FrameMetrics.GPU_DURATION)) + ") at uptime " + SystemClock.uptimeMillis();
        }

        private static String ms(long ns) { return ns / 1_000_000L + " ms"; }

        /** Ends the watching. */
        String text() {
            if (thread != null) {
                try { a.getWindow().removeOnFrameMetricsAvailableListener(this); } catch (Throwable ignored) {}
                if (watch != null) watch.stop();
                thread.quitSafely();
                thread = null;
            }
            return ", longest pause of the bar " + longestMs + " ms, " + longestAtMs + " ms after it came up (" + lateMs + " ms late)" + slowest;
        }
    }

    /** The thin bar: a faint track and a cream fill with round ends, and a soft light that runs along it as long as it loads. */
    static final class Line extends Drawable {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private static final int LIGHT_MS = 1_800;
        private final RectF r = new RectF();
        private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Matrix move = new android.graphics.Matrix();
        private android.graphics.LinearGradient sweep;
        private float f, at = -1f;

        Line() {
            track.setColor(0x29F3EFE6);
            fill.setColor(0xCCF3EFE6);   // room for the light to show
        }

        void set(float v) {
            if (Math.abs(v - f) < 0.0005f) return;
            f = v;
            invalidateSelf();
        }

        void light(long ms) {
            at = ms % LIGHT_MS / (float) LIGHT_MS;
            invalidateSelf();
        }

        @Override protected void onBoundsChange(android.graphics.Rect b) { sweep = null; }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            float rad = b.height() / 2f;
            r.set(b);
            c.drawRoundRect(r, rad, rad, track);
            r.right = b.left + Math.max(b.height(), b.width() * Math.min(1f, f));
            c.drawRoundRect(r, rad, rad, fill);
            if (at < 0 || b.width() == 0) return;
            float w = b.width() * 0.28f;
            if (sweep == null) {
                sweep = new android.graphics.LinearGradient(0, 0, w, 0, new int[]{0x00FFFFFF, 0xFFFFFFFF, 0x00FFFFFF}, null,
                        android.graphics.Shader.TileMode.CLAMP);
                light.setShader(sweep);
            }
            float x = b.left - w + at * (b.width() + w);
            move.setTranslate(x, 0);
            sweep.setLocalMatrix(move);
            // Bright on the full part, faint on the empty one.
            float edge = r.right;
            lit(c, b, Math.max(b.left, x), Math.min(edge, x + w), 0xFF);
            lit(c, b, Math.max(edge, x), Math.min(b.right, x + w), 0x3C);
        }

        private void lit(Canvas c, android.graphics.Rect b, float from, float to, int alpha) {
            if (to <= from) return;
            light.setAlpha(alpha);
            c.drawRect(from, b.top, to, b.bottom, light);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
