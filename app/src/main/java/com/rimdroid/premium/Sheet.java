package com.rimdroid.premium;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.rimdroid.Haptics;
import com.rimdroid.R;

import java.util.ArrayList;
import java.util.List;

/**
 * The premium screens' one menu and question, in the launcher's own look: a frosted card that
 * floats a little off the screen's edges, a grab handle (portrait), an icon chip beside the title,
 * the choices grouped on an inner card with a round check for the current one, a separate group
 * for anything destructive, and 52 dp buttons. Replaces Android's popup menus and alert dialogs,
 * which look like a different app. In portrait it sits low, where the thumb is, and a pull down
 * on its top puts it away.
 */
final class Sheet {

    // Header icon tints, by what the sheet is about.
    static final int TINT_AMBER = 0x00ACCE57 /* the theme's accent, read when shown */, TINT_WARN = PdUi.WARN, TINT_OK = PdUi.OK, TINT_INFO = PdUi.INFO;

    private static final int GROUP_FILL = 0x0DFFFFFF, GROUP_EDGE = 0x17FFFFFF, ROW_DIVIDER = 0x12FFFFFF,
            PICKED = 0x14F3EFE6, CREAM = 0xFFF3EFE6, RING = 0x59F4F1EA, MESSAGE = 0xADF4F1EA,
            GHOST_FILL = 0x14FFFFFF, GHOST_EDGE = 0x1FFFFFFF, ON_WARN = 0xFF2A140A;

    private final Activity a;
    private final CharSequence title;
    private CharSequence message;
    private int headIcon, headTint = TINT_AMBER;
    private final List<CharSequence> labels = new ArrayList<>();
    private final List<Runnable> actions = new ArrayList<>();
    private final List<Boolean> danger = new ArrayList<>();
    private final List<Boolean> checked = new ArrayList<>();
    private final List<Integer> icons = new ArrayList<>();
    private CharSequence confirm;
    private CharSequence cancelLabel;
    private boolean confirmDanger;
    private Runnable onConfirm;
    private boolean single;
    private View content;
    private boolean wide;
    private Dialog shown;

    Sheet(Activity a, CharSequence title) {
        this.a = a;
        this.title = title;
    }

    Sheet message(CharSequence m) { this.message = m; return this; }

    /** The message once shown, so a sheet can correct it when what it counts changes (null before). */
    TextView messageView() { return messageView; }
    private TextView titleView, messageView;
    private ImageView chip;

    /** Title, message and the chip's colour of a sheet that is open: what it is about has turned (an update that stopped). */
    void turn(CharSequence title, CharSequence message, int tint) {
        if (titleView != null) titleView.setText(title);
        if (messageView != null) messageView.setText(message);
        if (chip != null) paintChip(tint);
    }

    private void paintChip(int tint) {
        int c = tint == TINT_AMBER ? PdUi.AMBER : tint;
        GradientDrawable g = PdUi.rounded(withAlpha(c, 0.14f), 0, a, 12);
        g.setStroke(dp(1), withAlpha(c, 0.30f));
        chip.setBackground(g);
        chip.setColorFilter(c);
    }

    /** The chip beside the title: what the sheet is about, in one of the TINT_ colours. */
    Sheet icon(int res, int tint) { this.headIcon = res; this.headTint = tint; return this; }

    /** The question's way out, when "Cancel" isn't the right word ("Not now"). */
    Sheet cancelLabel(CharSequence l) { this.cancelLabel = l; return this; }

    /** The left button does something of its own (not just close): "Use mobile data". */
    Sheet other(CharSequence l, Runnable action) { this.cancelLabel = l; this.onOther = action; return this; }
    private Runnable onOther;

    /** Own content under the title (the app icon grid), scrolling like the rows do. */
    Sheet content(View v) { this.content = v; return this; }

    /** Own content under the rows instead: a list that can get long never pushes them out of sight. */
    Sheet contentBelow(View v) { this.content = v; this.below = true; return this; }
    private boolean below;

    /** Own content under what scrolls, where a question has its buttons: it stays in sight. */
    Sheet footer(View v) { this.footer = v; return this; }
    private View footer;

    /** Runs once when the sheet goes away, however it was closed (after any button's own action). */
    Sheet onClose(Runnable r) { this.onClose = r; return this; }
    private Runnable onClose;

    /** Landscape: up to 640 dp wide instead of 380, for content in two columns. */
    Sheet wide() { this.wide = true; return this; }

    /** A sheet with a text field: it rises above the keyboard while the keyboard is up. */
    Sheet typing() { this.typing = true; return this; }
    private boolean typing;

    /** Told when a phone held wide has the keyboard up (and when it's down again): what can wait hides then. */
    Sheet whenTight(java.util.function.Consumer<Boolean> r) { this.onTight = r; return this; }
    private java.util.function.Consumer<Boolean> onTight;

    /** The confirm button works only while {@code ok} says so; {@link #check} asks it again. */
    Sheet when(java.util.function.BooleanSupplier ok) { this.ok = ok; return this; }
    private java.util.function.BooleanSupplier ok;
    private View okButton;

    /** What the confirm button depends on may have changed (a letter typed). */
    void check() {
        if (okButton == null || ok == null) return;
        boolean can = ok.getAsBoolean();
        okButton.setEnabled(can);
        okButton.setAlpha(can ? 1f : 0.45f);
    }

    /** Most of the screen, for a welcome with a picture: its content may take 0.8 of the height. */
    Sheet tall() { this.tall = true; return this; }

    /** How wide a sheet is on an upright phone. */
    static int portraitWidth(android.content.Context c) {
        return Math.min(c.getResources().getDisplayMetrics().widthPixels - PdUi.dp(c, 24), PdUi.dp(c, 600));
    }

    /** How high what scrolls in a sheet may get. */
    static int room(android.content.Context c, boolean tall) {
        boolean port = PdUi.portrait(c);
        return Math.round(c.getResources().getDisplayMetrics().heightPixels * (tall ? port ? 0.8f : 0.7f : port ? 0.55f : 0.6f));
    }

    private boolean tall;

    void dismiss() { if (shown != null) shown.dismiss(); }

    Sheet item(CharSequence label, Runnable action) { return add(0, label, action, false, false); }

    Sheet item(int icon, CharSequence label, Runnable action) { return add(icon, label, action, false, false); }

    Sheet danger(CharSequence label, Runnable action) { return add(R.drawable.ic_pd_s_trash, label, action, true, false); }

    Sheet danger(int icon, CharSequence label, Runnable action) { return add(icon, label, action, true, false); }

    /** A choice among several (frame rate): the current one carries a check. */
    Sheet option(CharSequence label, boolean current, Runnable action) { return add(0, label, action, false, current); }

    Sheet option(int icon, CharSequence label, boolean current, Runnable action) { return add(icon, label, action, false, current); }

    /** A question: Cancel and this one action, side by side. */
    Sheet confirm(CharSequence label, boolean isDanger, Runnable action) {
        confirm = label;
        confirmDanger = isDanger;
        onConfirm = action;
        return this;
    }

    /** A notice: one full-width button, no Cancel. */
    Sheet ok(CharSequence label, Runnable action) {
        confirm(label, false, action);
        single = true;
        return this;
    }

    private Sheet add(int icon, CharSequence label, Runnable action, boolean isDanger, boolean isChecked) {
        icons.add(icon);
        labels.add(label);
        actions.add(action);
        danger.add(isDanger);
        checked.add(isChecked);
        return this;
    }

    private int dp(float v) { return PdUi.dp(a, v); }

    void show() {
        SheetDialog d = new SheetDialog();
        shown = d;
        boolean choice = checked.contains(true);
        // An action menu or a choice list gets a full-width Cancel; a question has its own.
        boolean menu = confirm == null && !labels.isEmpty();
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        boolean port = PdUi.portrait(a);

        Glass card = new Glass(a, PdUi.CARD_RADIUS);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(port ? 8 : 18), dp(14), dp(14));

        // The top of the card: the handle, and in portrait the place a pull down starts from.
        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.VERTICAL);
        if (port) {
            View handle = new View(a);
            handle.setBackground(PdUi.rounded(0x47FFFFFF, 0, a, 2));
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(36), dp(4));
            hl.gravity = Gravity.CENTER_HORIZONTAL;
            hl.bottomMargin = dp(12);
            top.addView(handle, hl);
        }

        // A long message (a license, a list of mods) scrolls with the rows; a short one sits
        // under the title.
        boolean longMessage = message != null && (length(message) > 220 || lines(message) > 4);
        int icon = headIcon != 0 ? headIcon : confirmDanger ? R.drawable.ic_pd_s_alert : 0;
        if (title != null || (message != null && !longMessage)) {
            LinearLayout head = new LinearLayout(a);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(dp(4), 0, dp(4), 0);
            if (icon != 0) {
                chip = new ImageView(a);
                paintChip(headIcon != 0 ? headTint : TINT_WARN);
                chip.setImageResource(icon);
                chip.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                chip.setPadding(dp(10), dp(10), dp(10), dp(10));
                chip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(dp(40), dp(40));
                cl.setMarginEnd(dp(12));
                head.addView(chip, cl);
            }
            LinearLayout words = new LinearLayout(a);
            words.setOrientation(LinearLayout.VERTICAL);
            if (title != null) {
                TextView t = PdUi.text(a, title, 18, 700, PdUi.TEXT);
                t.setMaxLines(3);
                t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                titleView = t;
                words.addView(t);
            }
            if (message != null && !longMessage) {
                TextView m = PdUi.text(a, message, 13.5f, 400, MESSAGE);
                messageView = m;
                m.setLineSpacing(dp(3), 1f);
                if (title != null) m.setPadding(0, dp(3), 0, 0);
                words.addView(m);
            }
            head.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
            top.addView(head, new LinearLayout.LayoutParams(-1, -2));
        }
        card.addView(top, new LinearLayout.LayoutParams(-1, -2));

        // What scrolls: a long message, own content, then the groups of rows.
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        boolean headed = top.getChildCount() > (port ? 1 : 0);
        if (longMessage) {
            TextView m = PdUi.text(a, message, 13.5f, 400, MESSAGE);
            messageView = m;
            m.setLineSpacing(dp(3), 1f);
            m.setPadding(dp(4), headed ? dp(10) : 0, dp(4), 0);
            body.addView(m);
        }
        if (content != null && !below) {
            LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, -2);
            ol.topMargin = headed || longMessage ? dp(12) : 0;
            body.addView(content, ol);
        }
        LinearLayout plain = group(), risky = group();
        for (int i = 0; i < labels.size(); i++) {
            int index = i;
            boolean bad = danger.get(i);
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(port ? 54 : 46));
            row.setPadding(dp(14), dp(6), dp(14), dp(6));
            int ink = bad ? PdUi.WARN : PdUi.TEXT;
            if (icons.get(i) != 0) {
                ImageView ic = new ImageView(a);
                ic.setImageResource(icons.get(i));
                ic.setColorFilter(bad ? PdUi.WARN : PdUi.MUTED);
                ic.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(20), dp(20));
                il.setMarginEnd(dp(12));
                row.addView(ic, il);
            }
            TextView l = PdUi.text(a, labels.get(i), 15, 500, ink);
            l.setMaxLines(2);
            l.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(l, new LinearLayout.LayoutParams(0, -2, 1f));
            if (choice) {
                View mark = radio(a, checked.get(i));
                LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(dp(24), dp(24));
                ml.setMarginStart(dp(12));
                row.addView(mark, ml);
                row.setSelected(checked.get(i));
                row.setContentDescription(labels.get(i));
            }
            LinearLayout target = bad ? risky : plain;
            boolean first = target.getChildCount() == 0;
            int fill = choice && checked.get(i) ? PICKED : 0;
            row.setBackground(PdUi.pressable(a, new ColorDrawable(fill), 0));
            row.setClickable(true);
            // A choice list plays Select when the pick changes, not a Tap on touch.
            if (choice) TouchHaptics.kind(row, TouchHaptics.NONE);
            row.setOnClickListener(v -> {
                if (choice && !checked.get(index)) Haptics.play(v, Haptics.SELECT);
                d.dismiss();
                Runnable r = actions.get(index);
                if (r != null) r.run();
            });
            if (!first) {
                View line = new View(a);
                line.setBackgroundColor(ROW_DIVIDER);
                target.addView(line, new LinearLayout.LayoutParams(-1, 1));
            }
            target.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        boolean anyAbove = longMessage || content != null && !below;
        if (plain.getChildCount() > 0) {
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2);
            gl.topMargin = headed || anyAbove ? dp(14) : 0;
            body.addView(plain, gl);
        }
        if (risky.getChildCount() > 0) {
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2);
            gl.topMargin = plain.getChildCount() > 0 ? dp(10) : headed || anyAbove ? dp(14) : 0;
            body.addView(risky, gl);
        }
        if (content != null && below) {
            LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, -2);
            ol.topMargin = dp(12);
            body.addView(content, ol);
        }
        if (body.getChildCount() > 0) {
            ScrollView sv = scroll = typing ? new TypingScroll(a) : new ScrollView(a);
            sv.setVerticalScrollBarEnabled(false);
            PdUi.fadeV(sv);   // the full fade (Lanney: rows fade out under the header, never cut)
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            sv.addView(body);
            int max = room(a, tall);
            // Weighted: with little room (the keyboard is up) this part gives way, never the buttons.
            card.addView(new MaxHeight(a, sv, max), new LinearLayout.LayoutParams(-1, -2, 1f));
        }

        if (footer != null) {
            LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
            fl.topMargin = card.getChildCount() > 1 || headed ? dp(14) : 0;
            card.addView(footer, fl);
        }

        int screen = a.getResources().getDisplayMetrics().widthPixels;
        int width = port ? portraitWidth(a)
                : Math.min(dp(wide ? 640 : 380), screen - dp(40));
        if (confirm != null || menu) {
            LinearLayout bar = new LinearLayout(a);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setBaselineAligned(false);
            if (!single) {
                TextView cancel = button(cancelLabel != null ? cancelLabel : a.getString(android.R.string.cancel), 0);
                cancel.setOnClickListener(v -> {
                    d.dismiss();
                    if (onOther != null) onOther.run();
                });
                bar.addView(cancel, new LinearLayout.LayoutParams(0, dp(52), 1f));
            }
            if (confirm != null) {
                TextView go = button(confirm, confirmDanger ? 2 : 1);
                // A destructive yes lands with weight when it happens, not on touch.
                if (confirmDanger) TouchHaptics.kind(go, TouchHaptics.NONE);
                go.setOnClickListener(v -> {
                    if (confirmDanger) Haptics.play(v, Haptics.HEAVY);
                    d.dismiss();
                    if (onConfirm != null) onConfirm.run();
                });
                LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(0, dp(52), 1f);
                int half = (width - card.getPaddingLeft() - card.getPaddingRight() - dp(10)) / 2;
                TextView cancel = (TextView) bar.getChildAt(0);
                if (cancel != null && !typing && (cut(cancel, half) || cut(go, half))) {
                    // A label too long for half the width: one button above the other, the yes on top.
                    bar.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(52));
                    clp.topMargin = dp(10);
                    cancel.setLayoutParams(clp);
                    bar.addView(go, 0, new LinearLayout.LayoutParams(-1, dp(52)));
                } else {
                    if (cancel != null) glp.setMarginStart(dp(10));
                    bar.addView(go, glp);
                }
                okButton = go;
                check();
            }
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
            bl.topMargin = card.getChildCount() > 1 || headed ? dp(14) : 0;
            card.addView(bar, bl);
            buttons = bar;
        }

        // The window is the whole screen, so the card can rise from the bottom edge without being
        // cut off; its margins keep it off the edges.
        FrameLayout root = !typing || port ? new FrameLayout(a) : new FrameLayout(a) {
            // Asked of the room that is left, not of the keyboard: where the window itself gets smaller,
            // Android reports no keyboard, and the title stayed (seen in the emulator check).
            @Override protected void onMeasure(int w, int h) {
                if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED)
                    tight(MeasureSpec.getSize(h) - getPaddingTop() - getPaddingBottom()
                            < 0.75f * a.getResources().getDisplayMetrics().heightPixels, top, card);
                super.onMeasure(w, h);
            }
        };
        root.setClipChildren(false);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(width, -2,
                port ? Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL : Gravity.CENTER);
        if (port) cl.bottomMargin = dp(12);
        root.addView(card, cl);
        card.setClickable(true);   // a tap on the card itself is not a tap outside
        TouchHaptics.kind(card, TouchHaptics.NONE);
        Motion.noPress(card);
        root.setOnClickListener(v -> d.dismiss());
        TouchHaptics.kind(root, TouchHaptics.NONE);
        Motion.noPress(root);
        d.card = card;
        d.port = port;
        if (port) pullToClose(top, card, d);

        d.setContentView(root);
        d.setCanceledOnTouchOutside(true);
        Window w = d.getWindow();
        if (w != null && typing) {
            // Where the keyboard's height comes in as an inset, the card's room shrinks by it: it sits above the keys.
            w.setDecorFitsSystemWindows(false);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                int ime = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
                v.setPadding(0, 0, 0, ime);
                return insets;
            });
        }
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            w.setGravity(Gravity.FILL);
            WindowManager.LayoutParams lp = w.getAttributes();
            // Android 12+: our own page behind is blurred (in the app, so it works on every phone,
            // Samsung's too, which turns cross-window blur off) under a lighter dim, and the card
            // turns to frosted glass over it. Older Android: the dim and the card's frosted picture.
            boolean blur = android.os.Build.VERSION.SDK_INT >= 31;
            // iPhone-style, the page behind tucks back a little while the sheet is up (Motion).
            boolean tuck = tucks();
            lp.dimAmount = tuck ? 0.45f : blur ? 0.30f : 0.55f;
            lp.windowAnimations = R.style.PdSheetDim;
            if (blur || tuck) {
                // Counted, so a sheet opened from another sheet keeps the blur when the first one closes.
                holdBlur(1);
                d.held = true;
                d.setOnDismissListener(x -> d.letGoOfPage());
            }
            if (onClose != null) {
                Runnable closed = onClose;
                boolean held = d.held;
                d.setOnDismissListener(x -> { if (held) d.letGoOfPage(); closed.run(); });
            }
            card.overBlur(blur);
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            // Keep the game's full screen: the bars must not pop up because a menu opened.
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            enter(card, port);
            d.show();
            List<SheetDialog> open = openSheets(a);
            if (open != null) {
                open.add(d);
                blurCovered(open);
                tellPage();
            }
            // A question that can't be undone gets a heads-up.
            if (confirmDanger) Haptics.play(a, Haptics.WARNING);
            WindowInsetsControllerCompat c = WindowCompat.getInsetsController(w, w.getDecorView());
            c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsetsCompat.Type.systemBars());
            w.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            // Android 11 forgets the behaviour above when a window's flags change: the first tap in a
            // sheet then only brought the bars back and never reached the button. The old flags stay.
            if (android.os.Build.VERSION.SDK_INT < 31)
                w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } else {
            d.show();
        }
        TextFitAudit.sheet(d);   // test builds only: the language tour checks open sheets too
        WordPicker.sheetShown(a, d);
    }

    private ScrollView scroll;
    private LinearLayout buttons;
    private int restTop = -1, restBar;

    /**
     * Wide with the keyboard up there is only room for the text field and the buttons (some 160 dp in all):
     * the title waits, and the gaps and buttons are smaller.
     */
    private void tight(boolean on, View top, View card) {
        if (on == (top.getVisibility() == View.GONE)) return;
        top.setVisibility(on ? View.GONE : View.VISIBLE);
        card.setPadding(dp(14), dp(on ? 8 : 18), dp(14), dp(on ? 8 : 14));
        if (content != null) {
            LinearLayout.LayoutParams l = (LinearLayout.LayoutParams) content.getLayoutParams();
            if (restTop < 0) restTop = l.topMargin;
            l.topMargin = on ? 0 : restTop;
            content.setLayoutParams(l);
        }
        if (buttons != null) {
            LinearLayout.LayoutParams l = (LinearLayout.LayoutParams) buttons.getLayoutParams();
            if (on) restBar = l.topMargin;
            l.topMargin = on ? dp(8) : restBar;
            buttons.setLayoutParams(l);
            for (int i = 0; i < buttons.getChildCount(); i++) {
                View b = buttons.getChildAt(i);
                b.getLayoutParams().height = dp(on ? 48 : 52);
                b.requestLayout();
            }
        }
        if (onTight != null) onTight.accept(on);
        if (scroll == null) return;
        scroll.setFadingEdgeLength(dp(on ? 8 : PdUi.FADE));
        View typed = scroll.findFocus();
        if (on && typed != null) scroll.postDelayed(() -> typed.requestRectangleOnScreen(whole(typed), true), 80);
    }

    private static android.graphics.Rect whole(View v) {
        return new android.graphics.Rect(v.getScrollX(), v.getScrollY(), v.getScrollX() + v.getWidth(), v.getScrollY() + v.getHeight());
    }

    /** Typing asks only for the line with the cursor to be in sight: this shows the whole field, as long as it fits. */
    private static final class TypingScroll extends ScrollView {
        TypingScroll(Activity a) { super(a); }

        @Override protected int computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect r) {
            View typed = findFocus();
            if (typed instanceof android.widget.EditText) {
                android.graphics.Rect field = whole(typed);
                offsetDescendantRectToMyCoords(typed, field);
                boolean asks = r.top < field.bottom && r.bottom > field.top;
                if (asks && field.height() <= getHeight() - 2 * getVerticalFadingEdgeLength()) r.set(field);
            }
            return super.computeScrollDeltaToGetChildRectOnScreen(r);
        }
    }

    /** One more (or one fewer) open sheet over our page: blurred and tucked back while any is open. */
    private void holdBlur(int delta) {
        View page = a.findViewById(android.R.id.content);
        if (page == null) return;
        Object n = page.getTag(R.id.pd_sheet_blur_count);
        int open = Math.max(0, (n instanceof Integer ? (Integer) n : 0) + delta);
        page.setTag(R.id.pd_sheet_blur_count, open);
        blurPage(open > 0 ? dp(40) : 0);   // the strongest blur, like the game's Strong
        tuckPage(page, open > 0);
    }

    /** This page's sheets that are on the screen, the lowest first (one that slides away is still in). */
    @SuppressWarnings("unchecked")
    private static List<SheetDialog> openSheets(Activity a) {
        View page = a.findViewById(android.R.id.content);
        if (page == null) return null;
        Object l = page.getTag(R.id.pd_sheets_open);
        if (l == null) page.setTag(R.id.pd_sheets_open, l = new ArrayList<SheetDialog>());
        return (List<SheetDialog>) l;
    }

    /** The card of the sheet in front, laid straight into its window's root; null when only the page is there. */
    static View frontCard(Activity a) {
        List<SheetDialog> open = openSheets(a);
        for (int i = open == null ? -1 : open.size() - 1; i >= 0; i--)
            if (!open.get(i).closing && open.get(i).card != null) return open.get(i).card;
        return null;
    }

    private void tellPage() {
        if (a instanceof PremiumActivity) ((PremiumActivity) a).sheetsChanged();
    }

    /**
     * A sheet under another one is blurred as the page is, so its text never shows through the upper
     * card; also while it slides away under the next sheet, then sooner. The top one is sharp again.
     */
    private void blurCovered(List<SheetDialog> open) {
        boolean covered = false;
        for (int i = open.size() - 1; i >= 0; i--) {
            SheetDialog s = open.get(i);
            Window w = s.getWindow();
            if (w != null && covered != s.blurred) {
                s.blurred = covered;
                blur(w.getDecorView(), covered ? dp(40) : 0, s.closing ? 80 : covered ? 220 : 160);
            }
            if (!s.closing) covered = true;
        }
    }

    /** Our own launcher pages tuck back (not the game's screen), with motion on and not easing off. */
    private boolean tucks() {
        return a.getClass().getName().startsWith("com.rimdroid.premium.") && Motion.extras(a);
    }

    /**
     * The page behind a sheet: back to 0.92 with its corners rounding to 34 dp on Smooth, like an
     * iPhone; forward again on Quick when the last sheet closes. Starts from wherever it is.
     */
    private void tuckPage(View page, boolean back) {
        Object running = page.getTag(R.id.pd_sheet_tuck);
        if (running instanceof ValueAnimator) ((ValueAnimator) running).cancel();
        Object now = page.getTag(R.id.pd_sheet_tuck_value);
        float from = now instanceof Float ? (Float) now : 0f;
        float to = back && tucks() ? 1f : 0f;
        if (from == to) return;
        float corner = dp(34);
        if (from == 0f) {
            page.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) {
                    Object t = v.getTag(R.id.pd_sheet_tuck_value);
                    float k = t instanceof Float ? (Float) t : 0f;
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), corner * k);
                }
            });
            page.setClipToOutline(true);
        }
        ValueAnimator va = Motion.value(a, to > from ? Motion.SMOOTH : Motion.QUICK, from, to);
        va.addUpdateListener(an -> {
            float k = (Float) an.getAnimatedValue();
            page.setTag(R.id.pd_sheet_tuck_value, k);
            float sc = 1f - 0.08f * k;
            page.setScaleX(sc);
            page.setScaleY(sc);
            page.invalidateOutline();
        });
        Motion.after(va, () -> {
            if (to == 0f) {
                page.setClipToOutline(false);
                page.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
            }
        });
        page.setTag(R.id.pd_sheet_tuck, va);
        va.start();
    }

    /**
     * The sheet's window: plays the launcher's tap on touch, and closes on Quick (portrait: down off
     * the screen; landscape: a touch smaller as it fades) before the window goes. The page behind
     * starts coming forward the moment it starts to close.
     */
    private final class SheetDialog extends Dialog {
        private TouchHaptics touch;
        View card;
        boolean port, closing, held, blurred;

        SheetDialog() { super(a); }

        @Override protected void onStop() {
            super.onStop();
            List<SheetDialog> open = openSheets(a);
            if (open != null && open.remove(this)) {
                blurCovered(open);
                tellPage();
            }
            WordPicker.sheetGone(this);
        }

        @Override public void onBackPressed() {
            if (!WordPicker.backInSheet()) super.onBackPressed();   // picking a text: Back stops the picking
        }

        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            Window win = getWindow();
            if (touch == null && win != null) touch = new TouchHaptics(win.getDecorView());
            if (touch != null) touch.onTouch(e);
            return super.dispatchTouchEvent(e);
        }

        /** The page behind may come forward (once, however the sheet closed). */
        void letGoOfPage() {
            if (!held) return;
            held = false;
            holdBlur(-1);
        }

        @Override public void dismiss() {
            if (closing || card == null || !isShowing() || !Motion.on(a) || card.getHeight() == 0
                    || a.isFinishing() || a.isDestroyed()) {
                close();
                return;
            }
            closing = true;
            letGoOfPage();
            List<SheetDialog> open = openSheets(a);
            if (open != null) blurCovered(open);
            tellPage();
            View c = card;
            if (port) {
                float off = c.getHeight() + dp(24);
                Motion.spring(c, Motion.QUICK).translationY(off)
                        .setUpdateListener(an -> { if (c.getTranslationY() >= off - 1) close(); })
                        .withEndAction(this::close).start();
            } else {
                Motion.spring(c, Motion.QUICK).scaleX(0.96f).scaleY(0.96f).start();
                android.animation.Animator f = Motion.fadeAlong(c, 0f, 0);
                if (f != null) Motion.after(f, this::close);
                else close();
            }
        }

        /** The window goes now (once; never over a page that has gone itself). */
        private void close() {
            if (!isShowing()) return;
            try {
                super.dismiss();
            } catch (IllegalArgumentException gone) {
                // The page closed under the sheet: its window went with it.
            }
        }
    }

    /** Eases the blur on our page (the activity's content) to {@code radius} px; 0 takes it off. */
    private void blurPage(int radius) {
        View page = a.findViewById(android.R.id.content);
        if (page != null) blur(page, radius, radius > 0 ? 220 : 160);
    }

    /** Eases the blur on a view from where it is now. */
    private void blur(View v, int radius, int ms) {
        if (android.os.Build.VERSION.SDK_INT < 31) return;
        Object running = v.getTag(R.id.pd_sheet_blur);
        if (running instanceof ValueAnimator) ((ValueAnimator) running).cancel();
        Object now = v.getTag(R.id.pd_sheet_blur_radius);
        float from = now instanceof Float ? (Float) now : 0f;
        ValueAnimator va = ValueAnimator.ofFloat(from, radius);
        va.setDuration(Motion.ms(a, ms));
        va.setInterpolator(new android.view.animation.DecelerateInterpolator());
        va.addUpdateListener(an -> {
            float r = (Float) an.getAnimatedValue();
            v.setTag(R.id.pd_sheet_blur_radius, r);
            v.setRenderEffect(r < 0.5f ? null : android.graphics.RenderEffect.createBlurEffect(
                    r, r, android.graphics.Shader.TileMode.CLAMP));
        });
        v.setTag(R.id.pd_sheet_blur, va);
        va.start();
    }

    private static int lines(CharSequence s) {
        int n = 1;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') n++;
        return n;
    }

    /** How long a text reads on the screen: Chinese, Japanese and Korean letters are about two others wide. */
    static int length(CharSequence s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) n += s.charAt(i) >= 0x2E80 ? 2 : 1;
        return n;
    }

    private static int withAlpha(int color, float alpha) {
        return (Math.round(alpha * 255) << 24) | (color & 0x00FFFFFF);
    }

    /** The inner card the rows sit on. */
    private LinearLayout group() {
        LinearLayout g = new LinearLayout(a);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(PdUi.rounded(GROUP_FILL, GROUP_EDGE, a, 16));
        g.setClipToOutline(true);
        return g;
    }

    /** The round check of a choice: filled cream with a dark tick when picked, an empty ring when not. */
    static View radio(Activity a, boolean on) {
        ImageView v = new ImageView(a);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        if (on) {
            g.setColor(CREAM);
            v.setImageResource(R.drawable.ic_pd_s_check);
            v.setColorFilter(PdUi.ON_PRIMARY);
            v.setPadding(PdUi.dp(a, 5), PdUi.dp(a, 5), PdUi.dp(a, 5), PdUi.dp(a, 5));
        } else {
            g.setColor(0);
            g.setStroke(Math.max(2, PdUi.dp(a, 1.5f)), RING);
        }
        v.setBackground(g);
        return v;
    }

    /** kind 0 = ghost (Cancel), 1 = cream primary, 2 = destructive. */
    private TextView button(CharSequence label, int kind) {
        int fill = kind == 1 ? CREAM : kind == 2 ? PdUi.WARN : GHOST_FILL;
        int ink = kind == 1 ? PdUi.ON_PRIMARY : kind == 2 ? ON_WARN : PdUi.TEXT;
        // One line that shrinks to fit: with a large system font "Get these mods" stays whole.
        TextView b = PdUi.fitOneLine(PdUi.text(a, label, 15, kind == 0 ? 600 : 700, ink));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setBackground(PdUi.pressable(a, PdUi.rounded(fill, kind == 0 ? GHOST_EDGE : 0, a, PdUi.BUTTON_RADIUS),
                PdUi.BUTTON_RADIUS));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    /** Whether a button this wide would cut its label even at the smallest size it shrinks to. */
    private static boolean cut(TextView b, int width) {
        android.text.TextPaint small = new android.text.TextPaint(b.getPaint());
        small.setTextSize(b.getAutoSizeMinTextSize());
        return small.measureText(b.getText().toString()) > width - b.getPaddingLeft() - b.getPaddingRight();
    }

    /** Portrait: rises from below on Smooth; landscape: grows in from a touch smaller, fading in. */
    private void enter(View card, boolean port) {
        if (!Motion.on(a)) return;
        if (port) {
            card.setTranslationY(dp(400));
            card.post(() -> {
                card.setTranslationY(card.getHeight() + dp(24));
                Motion.spring(card, Motion.SMOOTH).translationY(0).start();
            });
        } else {
            card.setAlpha(0f);
            card.setScaleX(0.96f);
            card.setScaleY(0.96f);
            Motion.spring(card, Motion.SMOOTH).scaleX(1f).scaleY(1f).start();
            Motion.fadeAlong(card, 1f, 0);
        }
    }

    /** A pull down on the top of the sheet follows the finger; far or fast enough, it closes. */
    private void pullToClose(View grip, View card, Dialog d) {
        int slop = ViewConfiguration.get(a).getScaledTouchSlop();
        float[] start = new float[1];
        boolean[] pulling = new boolean[1];
        VelocityTracker[] vt = new VelocityTracker[1];
        grip.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = e.getRawY();
                    pulling[0] = false;
                    vt[0] = VelocityTracker.obtain();
                    vt[0].addMovement(e);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (vt[0] != null) vt[0].addMovement(e);
                    float dy = e.getRawY() - start[0];
                    if (!pulling[0] && dy > slop) pulling[0] = true;
                    // Up resists: the sheet gives a little and no more.
                    if (pulling[0]) card.setTranslationY(dy > 0 ? dy - slop : dy / 6f);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    float vy = 0;
                    if (vt[0] != null) {
                        vt[0].addMovement(e);
                        vt[0].computeCurrentVelocity(1000);
                        vy = vt[0].getYVelocity();
                        vt[0].recycle();
                        vt[0] = null;
                    }
                    float moved = card.getTranslationY();
                    boolean close = e.getActionMasked() == MotionEvent.ACTION_UP
                            && (moved > card.getHeight() * 0.3f || moved > dp(120) || (pulling[0] && vy > dp(900)));
                    if (close) {
                        Haptics.play(card, Haptics.SOFT);
                        d.dismiss();   // on down from where the finger left it (Quick)
                    } else if (moved != 0) {
                        Motion.spring(card, Motion.BOUNCY).translationY(0).start();
                    }
                    pulling[0] = false;
                    return true;
                }
            }
            return false;
        });
    }

    /** Lets a long list scroll inside the sheet instead of running off the screen. */
    private static final class MaxHeight extends FrameLayout {
        private final int max;
        MaxHeight(Activity a, View child, int max) {
            super(a);
            this.max = max;
            addView(child);
        }
        @Override protected void onMeasure(int w, int h) {
            int room = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? max : Math.min(max, MeasureSpec.getSize(h));
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST));
        }
    }
}
