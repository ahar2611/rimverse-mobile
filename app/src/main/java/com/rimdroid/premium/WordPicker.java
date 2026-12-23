package com.rimdroid.premium;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.Layout;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;

import com.rimdroid.Haptics;
import com.rimdroid.R;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * "Suggest a better word" (L15, Dec 21): a small pill floats over the launcher while it works as usual.
 * "Pick a text" outlines the launcher's own texts and dims the rest; the next tap picks one (never
 * pressing what is under it) and a sheet takes the better wording. The pill's ×, Back or leaving the app
 * ends it. Main thread only.
 */
final class WordPicker {
    private static WordPicker on;

    /** Only a translation can be bettered this way: hidden while the launcher shows English. */
    static boolean possible(Context c) { return Language.indexOf(locale(c)) > 1; }

    private static Locale locale(Context c) { return c.getResources().getConfiguration().getLocales().get(0); }

    static void start(Activity a) {
        if (on == null) on = new WordPicker(a);
        on.page = a;
        on.attach();
    }

    static void sheetShown(Activity a, Dialog d) {
        if (on == null) return;
        on.sheets.add(new Sheeted(a, d, on.asking));
        on.asking = false;
        on.attach();
    }

    static void sheetGone(Dialog d) {
        if (on == null || !on.sheets.removeIf(s -> s.dialog == d)) return;
        on.attach();
    }

    /** Back on an open sheet: true when it only stopped the picking. */
    static boolean backInSheet() {
        if (on == null || !on.picking) return false;
        on.pick(false);
        return true;
    }

    private static final class Sheeted {
        final Activity a;
        final Dialog dialog;
        final boolean own;   // our own sheet with the wording: no pill over it

        Sheeted(Activity a, Dialog dialog, boolean own) {
            this.a = a;
            this.dialog = dialog;
            this.own = own;
        }
    }

    private final Application app;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Set<Activity> started = new HashSet<>();
    private final List<Sheeted> sheets = new ArrayList<>();
    private Activity page;
    private WordMatch words;
    private String wordsTag;
    private boolean picking, asking;
    private Pill pill;
    private Veil veil;
    private OnBackPressedCallback back;
    /** How the last sending went, on the pill for a moment (it may be back only after the sheet has closed). */
    private int note;
    private long noteUntil;
    /** Where the pill sits, as a part of the free height: on a page and on a sheet, upright and wide. */
    private final float[] place = {0.70f, 0.97f, 0.07f, 0.02f};

    private WordPicker(Activity a) {
        app = a.getApplication();
        started.add(a);
        app.registerActivityLifecycleCallbacks(life);
    }

    private void stop() {
        if (on == this) on = null;
        app.unregisterActivityLifecycleCallbacks(life);
        ui.removeCallbacksAndMessages(null);
        detach();
    }

    private static boolean ours(Activity a) { return a.getClass().getName().startsWith("com.rimdroid.premium."); }

    private final Application.ActivityLifecycleCallbacks life = new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityStarted(Activity a) { if (ours(a)) started.add(a); }

        @Override public void onActivityResumed(Activity a) {
            page = ours(a) ? a : null;
            attach();
            if (draft != null) ui.post(WordPicker.this::again);
        }

        @Override public void onActivityStopped(Activity a) {
            started.remove(a);
            // Turning the phone closes and opens the page: only a longer gap means the player left.
            if (started.isEmpty()) ui.postDelayed(() -> { if (started.isEmpty()) stop(); }, 700);
        }

        @Override public void onActivityDestroyed(Activity a) {
            if (field != null && a.isChangingConfigurations())
                for (Sheeted s : sheets) if (s.a == a && s.own) {
                    draft = field.getText().toString();
                    draftTag = locale(a).toLanguageTag();
                }
            if (draft != null) field = null;
            sheets.removeIf(s -> s.a == a);
            if (page == a) { page = null; detach(); }
        }

        @Override public void onActivityCreated(Activity a, Bundle b) {}
        @Override public void onActivityPaused(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    };

    // ---------------------------------------------------------------- where the pill is

    /** Puts the pill (and the outlines, while picking) on the window in front. */
    private void attach() {
        if (page == null || page.isFinishing()) { detach(); return; }
        if (!possible(page)) { stop(); return; }   // switched to English meanwhile
        learn();
        Sheeted top = null;
        for (Sheeted s : sheets) if (s.a == page && s.dialog.isShowing()) top = s;
        if (top != null && (top.own || top.dialog.getWindow() == null)) { detach(); return; }
        ViewGroup window = (ViewGroup) (top != null ? top.dialog.getWindow() : page.getWindow()).getDecorView();
        if (pill == null || pill.getParent() != window) {
            detach();
            veil = new Veil(page);
            veil.setVisibility(picking ? View.VISIBLE : View.GONE);
            window.addView(veil, new FrameLayout.LayoutParams(-1, -1));
            pill = new Pill(page, top != null);
            window.addView(pill, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
            if (page instanceof ComponentActivity) {
                back = new OnBackPressedCallback(true) {
                    @Override public void handleOnBackPressed() {
                        if (picking) pick(false); else stop();
                    }
                };
                ((ComponentActivity) page).getOnBackPressedDispatcher().addCallback(back);
            }
        }
        pill.show();
        backs();
        if (picking) veil.look();
    }

    /** On the main pages Back closes the pill; on a page opened over them it goes back as always. */
    private void backs() { if (back != null) back.setEnabled(picking || page instanceof PremiumActivity); }

    private void detach() {
        for (View v : new View[]{veil, pill})
            if (v != null && v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        if (back != null) back.remove();
        veil = null;
        pill = null;
        back = null;
    }

    private void pick(boolean yes) {
        picking = yes;
        if (veil == null || pill == null) return;
        veil.setVisibility(yes ? View.VISIBLE : View.GONE);
        if (yes) veil.look();
        pill.show();
        backs();
    }

    // ---------------------------------------------------------------- the launcher's lines

    /** Reads every line of the launcher in this language and in English, once per language. */
    private void learn() {
        Locale l = locale(page);
        String tag = l.toLanguageTag();
        if (tag.equals(wordsTag)) return;
        wordsTag = tag;
        words = null;
        Resources here = page.getResources();
        Configuration en = new Configuration(here.getConfiguration());
        en.setLocale(Locale.ENGLISH);
        Resources english = page.createConfigurationContext(en).getResources();
        new Thread(() -> {
            WordMatch m = new WordMatch(l);
            read(m, here, english);
            ui.post(() -> {
                if (!tag.equals(wordsTag)) return;
                words = m;
                if (picking && veil != null) veil.look();
            });
        }, "rd-word-lines").start();
    }

    private static void read(WordMatch m, Resources here, Resources english) {
        each(R.string.class, (name, id) -> m.add(name, here.getString(id), english.getString(id)));
        // Every form a number can ask for ("1 mod", "3 mods", and two or three more in Slavic languages). Many
        // first: Japanese has one form for all of them, and its English is then "3 colonists", not "3 colonist".
        each(R.plurals.class, (name, id) -> {
            for (int n : new int[]{5, 2, 3, 1, 0, 11, 21, 100, 1_000_000})
                m.add(name, here.getQuantityText(id, n).toString(), english.getQuantityText(id, n).toString());
        });
        each(R.array.class, (name, id) -> {
            String[] now = here.getStringArray(id), en = english.getStringArray(id);
            for (int i = 0; i < Math.min(now.length, en.length); i++) m.add(name, now[i], en[i]);
        });
    }

    private interface Named { void with(String name, int id); }

    private static void each(Class<?> names, Named then) {
        for (Field f : names.getFields()) {
            try {
                then.with(f.getName(), f.getInt(null));
            } catch (IllegalAccessException | RuntimeException ignored) { }   // not text: skipped
        }
    }

    // ---------------------------------------------------------------- the pill

    private final class Pill extends Glass {
        private final TextView label;
        private final boolean upright, sheet;
        private final int slop;
        private float downY, fromY;
        private boolean dragging;
        private final Runnable calm = this::show;

        Pill(Activity a, boolean sheet) {
            super(a, 24);
            this.sheet = sheet;
            upright = PdUi.portrait(a);
            slop = ViewConfiguration.get(a).getScaledTouchSlop();
            // Over a sheet there is no picture to frost: the one solid colour, so the sheet's text can't mix in.
            if (sheet) setBackground(PdUi.rounded(GlassLook.SOLID_POPUP, 0x2EFFFFFF, a, 24));
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(PdUi.dp(a, 48));
            setElevation(PdUi.dp(a, 12));
            setClickable(true);
            TouchHaptics.kind(this, TouchHaptics.NONE);
            Motion.noPress(this);

            LinearLayout go = new LinearLayout(a);
            go.setGravity(Gravity.CENTER_VERTICAL);
            go.setPadding(PdUi.dp(a, 16), PdUi.dp(a, 6), PdUi.dp(a, 12), PdUi.dp(a, 6));
            go.setMinimumHeight(PdUi.dp(a, 48));
            go.setBackground(PdUi.pressable(a, null, 0));
            go.setOnClickListener(v -> pick(!picking));
            ImageView icon = new ImageView(a);
            icon.setImageResource(R.drawable.ic_pd_s_edit);
            icon.setColorFilter(PdUi.AMBER);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams il = new LayoutParams(PdUi.dp(a, 18), PdUi.dp(a, 18));
            il.setMarginEnd(PdUi.dp(a, 10));
            go.addView(icon, il);
            label = PdUi.text(a, "", 15, 600, PdUi.TEXT);
            label.setMaxLines(2);
            label.setMaxWidth(Math.min(PdUi.dp(a, 320), a.getResources().getDisplayMetrics().widthPixels - PdUi.dp(a, 140)));
            label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            go.addView(label);
            addView(go, new LayoutParams(-2, -2));

            View line = new View(a);
            line.setBackgroundColor(0x24FFFFFF);
            addView(line, new LayoutParams(Math.max(1, PdUi.dp(a, 1)), PdUi.dp(a, 22)));

            ImageView x = new ImageView(a);
            x.setImageResource(R.drawable.ic_pd_close);
            x.setColorFilter(PdUi.MUTED);
            x.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            x.setPadding(PdUi.dp(a, 14), PdUi.dp(a, 14), PdUi.dp(a, 14), PdUi.dp(a, 14));
            x.setContentDescription(a.getString(R.string.pd_x_close));
            x.setBackground(PdUi.pressable(a, null, 0));
            x.setOnClickListener(v -> stop());
            addView(x, new LayoutParams(PdUi.dp(a, 48), PdUi.dp(a, 48)));

            addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> settle());
        }

        /** The note while there is one (how a sending went), else what a tap does now. */
        void show() {
            removeCallbacks(calm);
            long left = noteUntil - SystemClock.uptimeMillis();
            boolean noted = left > 0 && !picking;
            label.setText(noted ? getContext().getString(note) : getContext().getString(picking ? R.string.pd_wd_tap : R.string.pd_wd_pick));
            if (noted) postDelayed(calm, left + 20);
        }

        private int slot() { return (sheet ? 2 : 0) + (upright ? 0 : 1); }

        private float room() {
            View p = (View) getParent();
            return p == null ? 0 : Math.max(0, p.getHeight() - getHeight() - 2 * margin());
        }

        private float margin() { return PdUi.dp(getContext(), upright ? 28 : 10); }

        private void settle() { if (!dragging) setTranslationY(margin() + place[slot()] * room()); }

        /** A drag up or down moves the pill out of the way; a tap still goes to its buttons. */
        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downY = e.getRawY();
                fromY = getTranslationY();
                dragging = false;
            } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && Math.abs(e.getRawY() - downY) > slop) {
                return dragging = true;
            }
            return false;
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    if (!dragging && Math.abs(e.getRawY() - downY) > slop) dragging = true;
                    if (dragging) {
                        float min = margin(), y = Math.max(min, Math.min(min + room(), fromY + e.getRawY() - downY));
                        setTranslationY(y);
                        if (room() > 0) place[slot()] = (y - min) / room();
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    break;
                default:
            }
            return true;
        }
    }

    // ---------------------------------------------------------------- picking

    private static final class Spot {
        final WordMatch.Line line;
        final RectF box;

        Spot(WordMatch.Line line, RectF box) {
            this.line = line;
            this.box = box;
        }
    }

    /** Dims the window except the launcher's own texts, takes every touch, and finds the text under it. */
    private final class Veil extends View {
        private final List<Spot> spots = new ArrayList<>();
        private final List<RectF> names = new ArrayList<>();   // texts that aren't the launcher's: a tap there picks nothing
        private final Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float dp, slop;
        private float downX, downY;
        private boolean tap;
        private final Runnable again = this::look;

        Veil(Activity a) {
            super(a);
            dp = a.getResources().getDisplayMetrics().density;
            slop = ViewConfiguration.get(a).getScaledTouchSlop();
            hole.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(1.5f * dp);
            line.setColor(PdUi.AMBER);
            setElevation(PdUi.dp(a, 11));   // over the page's own raised buttons, under the pill
            setOutlineProvider(null);
            setClickable(true);
            TouchHaptics.kind(this, TouchHaptics.NONE);
            Motion.noPress(this);
        }

        /** Finds the texts again: the page may still move, load or change behind the outlines. */
        void look() {
            removeCallbacks(again);
            if (getVisibility() != VISIBLE || !(getParent() instanceof ViewGroup)) return;
            spots.clear();
            names.clear();
            if (words != null) collect((ViewGroup) getParent());
            invalidate();
            postDelayed(again, 300);
        }

        private void collect(View v) {
            if (v == this || v == pill || v.getVisibility() != VISIBLE || v.getAlpha() < 0.3f) return;
            // A page or popup over all of the window hides what came before it.
            if (v.isClickable() && v.getWidth() >= getWidth() * 0.9f && v.getHeight() >= getHeight() * 0.9f) {
                spots.clear();
                names.clear();
            }
            if (v instanceof TextView) {
                look((TextView) v);
            } else if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i));
            }
        }

        /** The launcher's lines in a text, each where its own words show (not the whole row). */
        private void look(TextView t) {
            boolean hint = t.length() == 0;
            CharSequence text = hint ? t.getHint() : t.getText();
            if (text == null || text.length() == 0) return;
            Rect seen = new Rect();
            Point at = new Point();
            if (!t.getGlobalVisibleRect(seen, at)) return;
            Layout l = hint ? null : t.getLayout();
            // The place already counts the text's own scrolling (a centred single line is scrolled a long way).
            float x = at.x + t.getTotalPaddingLeft(), y = at.y + t.getTotalPaddingTop();
            RectF all = words(l, 0, text.length(), x, y, seen);
            if (all == null) return;
            // What the player typed is theirs.
            List<WordMatch.Piece> pieces = t instanceof EditText && !hint ? java.util.Collections.emptyList() : words.pieces(text);
            boolean own = pieces.size() == 1 && pieces.get(0).start == 0 && pieces.get(0).end == text.length();
            // In capitals a text can be longer than it was written (ß is SS): then its pieces have no sure place.
            if (!own && l != null && l.getText().length() != text.length()) {
                if (pieces.size() > 1) pieces = pieces.subList(0, 1);
                own = !pieces.isEmpty();
            }
            if (!own) names.add(all);
            for (WordMatch.Piece p : pieces) {
                RectF box = own ? all : words(l, p.start, p.end, x, y, seen);
                if (box == null || box.width() < 6 * dp || box.height() < 6 * dp) continue;
                box = new RectF(box);
                box.inset(-5 * dp, -3 * dp);
                spots.add(new Spot(p.line, box));
            }
        }

        /** Where the letters from {@code start} to {@code end} show, cut to what is {@code seen}; null when out of sight. */
        private RectF words(Layout l, int start, int end, float x, float y, Rect seen) {
            RectF box = new RectF(seen);
            if (l == null || l.getLineCount() == 0) return box;
            int length = l.getText().length();
            boolean all = start == 0 && end >= length;
            int first = all ? 0 : l.getLineForOffset(Math.min(start, length));
            int last = all ? l.getLineCount() - 1 : l.getLineForOffset(Math.min(end, length));
            float left = Float.MAX_VALUE, right = 0;
            for (int i = first; i <= last; i++) {
                float a = all || i > first ? l.getLineLeft(i) : l.getPrimaryHorizontal(Math.min(start, length));
                float b = all || i < last ? l.getLineRight(i) : l.getPrimaryHorizontal(Math.min(end, length));
                left = Math.min(left, Math.min(a, b));
                right = Math.max(right, Math.max(a, b));
            }
            return box.intersect(x + left, y + l.getLineTop(first), x + right, y + l.getLineBottom(last)) ? box : null;
        }

        @Override protected void onDraw(Canvas canvas) {
            int layer = canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
            canvas.drawColor(0xA6000000);
            float r = 7 * dp;
            for (Spot s : spots) canvas.drawRoundRect(s.box, r, r, hole);
            canvas.restoreToCount(layer);
            for (Spot s : spots) canvas.drawRoundRect(s.box, r, r, line);
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    tap = true;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (Math.hypot(e.getX() - downX, e.getY() - downY) > slop) tap = false;
                    break;
                case MotionEvent.ACTION_UP:
                    if (tap) take(e.getX(), e.getY());
                    break;
                default:
            }
            return true;
        }

        private void take(float x, float y) {
            Spot best = null;
            float near = 12 * dp;
            for (Spot s : spots) {
                float dx = Math.max(0, Math.max(s.box.left - x, x - s.box.right));
                float dy = Math.max(0, Math.max(s.box.top - y, y - s.box.bottom));
                float d = (float) Math.hypot(dx, dy);
                if (d < near || (d == near && best != null && size(s) <= size(best))) { near = d; best = s; }
            }
            // Right on a name (a mod, a colony): not the line beside it.
            if (best != null && near > 0) for (RectF n : names) if (n.contains(x, y)) best = null;
            if (best == null) { Motion.pop(pill); return; }
            Haptics.play(this, Haptics.SELECT);
            pick(false);
            ask(best.line, null);
        }

        private float size(Spot s) { return s.box.width() * s.box.height(); }
    }

    // ---------------------------------------------------------------- the wording

    /** What is being written now, so turning the phone (Android builds the page anew) keeps it. */
    private WordMatch.Line about;
    private EditText field;
    private String draft, draftTag;

    /** The page has been turned: the sheet comes back with the text as it was. */
    private void again() {
        if (draft == null || page == null || page.isFinishing()) return;
        String text = draft;
        draft = null;
        if (about != null && locale(page).toLanguageTag().equals(draftTag)) ask(about, text);
    }

    /** {@code written}: what the player had typed before a turn, else null. */
    private void ask(WordMatch.Line line, String written) {
        Activity a = page;
        if (a == null) return;
        String shown = WordMatch.show(line.now), holes = WordMatch.holesOf(line.now);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(PdUi.dp(a, 4), 0, PdUi.dp(a, 4), 0);
        // Beside each other on a phone held wide: with big text there is hardly room above the buttons.
        LinearLayout two = new LinearLayout(a);
        two.setOrientation(PdUi.portrait(a) ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        two.addView(pair(a, a.getString(R.string.pd_wd_english), WordMatch.show(line.english)));
        two.addView(pair(a, a.getString(R.string.pd_wd_now), shown));
        LinearLayout.LayoutParams second = (LinearLayout.LayoutParams) two.getChildAt(1).getLayoutParams();
        if (PdUi.portrait(a)) second.topMargin = PdUi.dp(a, 12); else second.setMarginStart(PdUi.dp(a, 16));
        box.addView(two, new LinearLayout.LayoutParams(-1, -2));
        TextView head = PdUi.text(a, a.getString(R.string.pd_wd_better), 12, 600, PdUi.MUTED);
        head.setPadding(0, PdUi.dp(a, 12), 0, PdUi.dp(a, 6));
        box.addView(head);

        EditText field = this.field = new EditText(a);
        about = line;
        field.setTypeface(PdUi.inter(a, 500));
        field.setTextColor(PdUi.TEXT);
        field.setTextSize(16);
        field.setBackgroundResource(R.drawable.pd_field);
        field.setPaddingRelative(PdUi.dp(a, 16), PdUi.dp(a, 12), PdUi.dp(a, 16), PdUi.dp(a, 12));
        field.setMinHeight(PdUi.dp(a, 52));
        field.setTextCursorDrawable(null);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(WordMatch.BETTER_MAX)});
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN);
        field.setMaxLines(4);
        field.setContentDescription(a.getString(R.string.pd_wd_better));
        field.setText(written != null ? written : shown);
        field.setSelection(field.length());
        box.addView(field, new LinearLayout.LayoutParams(-1, -2));

        TextView keep = PdUi.text(a, holes.isEmpty() ? "" : a.getString(R.string.pd_wd_keep, holes), 13, 500, PdUi.MUTED);
        keep.setPadding(0, PdUi.dp(a, 8), 0, 0);
        keep.setVisibility(holes.isEmpty() ? View.GONE : View.VISIBLE);
        box.addView(keep);
        TextView only = PdUi.text(a, a.getString(R.string.pd_wd_only), 12.5f, 400, PdUi.MUTED);
        only.setPadding(0, PdUi.dp(a, 8), 0, 0);
        box.addView(only);

        String lang = tag(Language.TAGS[Language.indexOf(locale(a))]);
        Sheet sheet = new Sheet(a, a.getString(R.string.pd_wd_title))
                .icon(R.drawable.ic_pd_s_edit, Sheet.TINT_AMBER)
                .wide()
                .typing()
                .whenTight(on -> {
                    // Above the keyboard on a phone held wide: the English, the wording now and the field, no more.
                    head.setVisibility(on ? View.GONE : View.VISIBLE);
                    only.setVisibility(on ? View.GONE : View.VISIBLE);
                    two.setPadding(0, 0, 0, on ? PdUi.dp(a, 6) : 0);
                    field.setMaxLines(on ? 2 : 4);
                })
                .content(box)
                .when(() -> WordMatch.check(field.getText().toString(), line.now) == WordMatch.Check.OK)
                .confirm(a.getString(R.string.pd_rp_send), false,
                        () -> {
                            note(R.string.pd_rp_sending, 25_000);
                            WordOutbox.send(app, line, WordMatch.raw(field.getText().toString(), line.now), lang, WordPicker::told);
                        });
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                sheet.check();
                boolean lost = WordMatch.check(s.toString(), line.now) == WordMatch.Check.HOLES;
                keep.setTextColor(lost ? PdUi.WARN : PdUi.MUTED);
            }
        });
        asking = true;
        sheet.onClose(() -> { if (this.field == field) this.field = null; }).show();
        asking = false;
    }

    /** A small head over its text: the whole width upright, half of it wide. */
    private static LinearLayout pair(Activity a, String head, String text) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView h = PdUi.text(a, head, 12, 600, PdUi.MUTED);
        h.setPadding(0, 0, 0, PdUi.dp(a, 2));
        box.addView(h);
        TextView t = PdUi.text(a, text, 15, 500, PdUi.TEXT);
        t.setTextIsSelectable(false);
        box.addView(t);
        box.setLayoutParams(PdUi.portrait(a) ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1));
        return box;
    }

    /** The server's name for a language: Chinese by its script. */
    static String tag(String launcher) {
        return "zh-CN".equals(launcher) ? "zh-Hans" : "zh-TW".equals(launcher) ? "zh-Hant" : launcher;
    }

    private static void told(WordOutbox.Result r) {
        if (on == null) return;
        boolean good = r == WordOutbox.Result.SENT;
        Haptics.play(on.app, good ? Haptics.SUCCESS : Haptics.WARNING);
        on.note(good ? R.string.pd_rp_sent : r == WordOutbox.Result.LATER ? R.string.pd_perf_queued
                : r == WordOutbox.Result.ENOUGH ? R.string.pd_wd_enough : R.string.pd_wd_refused, 4000);
    }

    private void note(int text, long ms) {
        note = text;
        noteUntil = SystemClock.uptimeMillis() + ms;
        if (pill != null) pill.show();
    }
}
