package com.rimdroid.premium;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.rimdroid.R;

/**
 * Small builders for the premium screens, so every page shares one look: 20 dp glass cards,
 * 44 dp ghost buttons, one amber primary, Inter text in the same few sizes.
 */
final class PdUi {
    private PdUi() {}

    static final int TEXT = 0xFFF4F1EA;
    static final int MUTED = 0xA8F4F1EA;
    static final int FAINT = 0x73F4F1EA;
    // The accent: set by the picked Home background (HomeBackground.applyAccent), amber until then.
    static int AMBER = 0xFFEDB24C;
    static int AMBER_TEXT = 0xFFF2C46A;
    static int ON_AMBER = 0xFF1D1406;
    /** Text on the primary (cream) button. */
    static final int ON_PRIMARY = 0xFF15120E;
    static final int OK = 0xFF8FD28A;
    static final int INFO = 0xFF7CC4E8;
    static final int WARN = 0xFFE8A07A;
    static final int GLASS_STROKE = 0x21FFFFFF;
    static final int GHOST = 0x14FFFFFF;
    static final int GHOST_STROKE = 0x1AFFFFFF;
    static final int DIVIDER = 0x12FFFFFF;

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Rule (Lanney, Dec 14): nothing that scrolls is cut off at its edge; it fades out instead. */
    static final int FADE = 24;
    /** Sideways strips (shelves, chips, thumbnails): a longer edge, so the last peeking card fades out fully. */
    static final int FADE_SIDE = 32;

    /** A list or page that scrolls up and down: its top and bottom fade while there is more. */
    static <T extends View> T fadeV(T v) { return fadeV(v, FADE); }

    static <T extends View> T fadeV(T v, int dp) {
        v.setVerticalFadingEdgeEnabled(true);
        v.setFadingEdgeLength(dp(v.getContext(), dp));
        return v;
    }

    /** A strip that scrolls sideways: its left and right fade while there is more. */
    static <T extends View> T fadeH(T v) {
        v.setHorizontalFadingEdgeEnabled(true);
        v.setFadingEdgeLength(dp(v.getContext(), FADE_SIDE));
        return v;
    }

    static boolean portrait(Context c) {
        return c.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_PORTRAIT;
    }

    static TextView text(Context c, int styleRes, CharSequence s) {
        TextView t = new TextView(c, null, 0, styleRes);
        t.setText(s);
        return t;
    }

    static TextView text(Context c, CharSequence s, float sp, int weight, int color) {
        TextView t = new TextView(c, null, 0, R.style.PdText);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(inter(c, weight));
        return t;
    }

    private static final android.util.SparseArray<android.graphics.Typeface> INTER =
            new android.util.SparseArray<>();

    /** Inter at the nearest bundled weight. Loads the weight's own file: some phones
     *  (Samsung with a system font set) swap in their font for Typeface.create(family, weight). */
    static android.graphics.Typeface inter(Context c, int weight) {
        int res;
        if (weight < 350) res = R.font.inter_light;
        else if (weight < 450) res = R.font.inter_regular;
        else if (weight < 550) res = R.font.inter_medium;
        else if (weight < 650) res = R.font.inter_semibold;
        else if (weight < 750) res = R.font.inter_bold;
        else res = R.font.inter_extrabold;
        android.graphics.Typeface tf = INTER.get(res);
        if (tf == null) {
            try {
                tf = c.getResources().getFont(res);
            } catch (Exception e) {
                tf = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, weight, false);
            }
            INTER.put(res, tf);
        }
        return tf;
    }

    static TextView oneLine(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    /** Up to {@code n} lines, for words that are longer in some languages; the last one ends in dots. */
    static TextView lines(TextView t, int n) {
        t.setMaxLines(n);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    /** One corner for every button (Play, primary, ghost, icon, rail item, field), one for every
     *  card, sheet and the rail. Small labels (badges, chips, switches) are fully round. */
    static final float BUTTON_RADIUS = 16, CARD_RADIUS = 22;

    /**
     * A short phone held upright puts the title right on the planet's bright edge. There, a shade
     * rises from the bottom behind the text (above the art's own scrim, under everything else).
     * Taller screens keep the art as it is.
     */
    static void shadeShortPortrait(android.app.Activity a) {
        android.content.res.Configuration cfg = a.getResources().getConfiguration();
        if (!portrait(a) || cfg.screenHeightDp >= 800) return;
        android.widget.FrameLayout root = a.findViewById(R.id.pd_root);
        View hero = a.findViewById(R.id.pd_hero);
        if (root == null || hero == null) return;
        View shade = new View(a);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x000D0C0B, 0xB80D0C0B, 0xF20D0C0B}));
        shade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int at = Math.min(root.indexOfChild(hero) + 2, root.getChildCount());   // just above the scrim
        root.addView(shade, at, new android.widget.FrameLayout.LayoutParams(-1, dp(a, 500), Gravity.BOTTOM));
    }

    /** A tablet held upright: these views keep the same 680 dp column the pages use. */
    static void narrowOnTablet(android.app.Activity a, int... ids) {
        int wide = a.getResources().getConfiguration().screenWidthDp;
        if (!portrait(a) || wide <= 720) return;
        int side = dp(a, (wide - 680) / 2f);
        for (int id : ids) {
            View v = a.findViewById(id);
            if (v == null || !(v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) continue;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            lp.setMarginStart(side);
            lp.setMarginEnd(side);
            v.setLayoutParams(lp);
        }
    }

    /** A label that shrinks (down to 12 dp) rather than lose its end, for buttons of a set width.
     *  One line by maxLines, not singleLine: a single-line view scrolls sideways, and auto-size then
     *  thinks every label fits (the largest system font cut "Paste link" to "Paste..."). The floor is
     *  12 at the normal font size, so a large system font can still shrink a long label to fit. */
    static TextView fitOneLine(TextView t) {
        t.setSingleLine(false);
        t.setHorizontallyScrolling(false);
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return shrink(t, 12);
    }

    /** Lets a text shrink by itself, down to {@code floorDp} or, when the system font is set so small that the text
     *  starts there already, by one pixel. Android throws when the smallest size isn't below the largest, and that
     *  closed the app at its first page on phones with the smallest system font. */
    static TextView shrink(TextView t, float floorDp) {
        int max = Math.round(t.getTextSize());
        t.setAutoSizeTextTypeUniformWithConfiguration(floor(dp(t.getContext(), floorDp), max), Math.max(2, max), 1,
                TypedValue.COMPLEX_UNIT_PX);
        return t;
    }

    /** The smallest size for a text of {@code size} pixels: never {@code size} itself, never 0. */
    static int floor(int wanted, int size) {
        return Math.max(1, Math.min(wanted, size - 1));
    }

    /** The width a button's label needs on one line, its sides included, in pixels. */
    static float need(TextView button) {
        CharSequence shown = button.getText();
        // A section label is written small and shown in capitals.
        if (button.getTransformationMethod() != null) shown = button.getTransformationMethod().getTransformation(shown, button);
        return button.getPaddingLeft() + button.getPaddingRight() + 2 + button.getPaint().measureText(shown.toString());
    }

    /** The system font is set large (Settings > Display > Font size, about a third up or more). */
    static boolean bigText(Context c) {
        return c.getResources().getConfiguration().fontScale >= 1.3f;
    }

    /** Display text (page titles) follows the system font size only up to {@code max} times:
     *  past that, a word like "Colonies" no longer fits a phone's width and breaks in two. */
    static TextView capScale(TextView t, float sp, float max) {
        android.util.DisplayMetrics dm = t.getResources().getDisplayMetrics();
        float scaled = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm);
        float cap = sp * dm.density * max;
        if (scaled > cap) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, cap);
        return t;
    }

    static GradientDrawable rounded(int fill, int stroke, Context c, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    /** The glass card every list and group sits on. */
    static Drawable card(Context c) {
        return GlassLook.of(c, CARD_RADIUS);
    }

    static Drawable pressable(Context c, Drawable content, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(0x26FFFFFF), content,
                rounded(0xFFFFFFFF, 0, c, radiusDp));
    }

    /** A 44 dp ghost button: secondary actions in an action bar. */
    static TextView ghostButton(Context c, CharSequence label, View.OnClickListener onClick) {
        // Same type as the primary button: side by side, the two read as one pair.
        TextView b = oneLine(text(c, label, 15, 700, TEXT));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        b.setMinWidth(dp(c, 44));
        b.setBackground(GlassLook.pressable(c, BUTTON_RADIUS));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        return b;
    }

    /** The one amber action of a page. */
    static TextView primaryButton(Context c, CharSequence label, View.OnClickListener onClick) {
        TextView b = oneLine(text(c, label, 15, 700, ON_PRIMARY));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        b.setBackground(c.getDrawable(R.drawable.pd_play));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        return b;
    }

    /** Play, wherever it appears: the play mark beside the word, like Home's. */
    static LinearLayout playButton(Context c, CharSequence label, View.OnClickListener onClick) {
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        b.setBackground(c.getDrawable(R.drawable.pd_play));
        TouchHaptics.kind(b, com.rimdroid.Haptics.MEDIUM);   // the big button lands with weight
        ImageView icon = new ImageView(c);
        icon.setImageResource(R.drawable.ic_pd_play);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        b.addView(icon, new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20)));
        TextView t = oneLine(text(c, label, 15, 700, ON_PRIMARY));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.setMarginStart(dp(c, 10));
        b.addView(t, tlp);
        b.setContentDescription(label);
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        return b;
    }

    /** A square glass icon button ("…"). */
    static ImageView iconButton(Context c, int icon, CharSequence description, View.OnClickListener onClick) {
        ImageView b = new ImageView(c);
        b.setImageResource(icon);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setBackground(GlassLook.pressable(c, BUTTON_RADIUS));
        b.setContentDescription(description);
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        return b;
    }

    /** "Built in", "Update" and the like: a small tinted label inside a row. */
    static TextView badge(Context c, CharSequence s, int color) {
        TextView t = text(c, s, 11, 600, color);
        t.setPadding(dp(c, 9), dp(c, 4), dp(c, 9), dp(c, 4));
        badge(t, s, color);
        return t;
    }

    /** A label that already stands says something else. */
    static void badge(TextView t, CharSequence s, int color) {
        t.setText(s);
        t.setTextColor(color);
        t.setBackground(rounded((color & 0x00FFFFFF) | 0x26000000, 0, t.getContext(), 100));
    }

    /** Page title with an optional small count beside it. */
    static LinearLayout titleRow(Context c, CharSequence title, CharSequence count) {
        LinearLayout row = new LinearLayout(c) {
            @Override protected void onMeasure(int w, int h) {
                super.onMeasure(w, h);
                // Title and count stand on one line. A count of two lines (Greek, a small phone, large text) ends
                // at the bottom with the title instead.
                View n = getChildAt(1);
                boolean oneLine = !(n instanceof TextView && ((TextView) n).getLineCount() > 1);
                setBaselineAligned(oneLine);
                if (!oneLine) return;
                // Android forgets the height this takes, and the title loses its accents at the top.
                int above = 0, below = 0;
                for (int i = 0; i < getChildCount(); i++) {
                    View v = getChildAt(i);
                    int line = Math.max(0, v.getBaseline());
                    above = Math.max(above, line);
                    below = Math.max(below, v.getMeasuredHeight() - line + ((MarginLayoutParams) v.getLayoutParams()).bottomMargin);
                }
                if (above + below > getMeasuredHeight()) setMeasuredDimension(getMeasuredWidth(), above + below);
            }
        };
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);
        TextView t = capScale(text(c, R.style.PdText_Title, title), 28, 1.3f);
        row.addView(t);
        if (count != null) {
            TextView n = text(c, count, 14, 500, MUTED);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginStart(dp(c, 10));
            lp.bottomMargin = dp(c, 4);
            row.addView(n, lp);
        }
        return row;
    }

    /** Section label above a group ("GAME"). */
    static TextView section(Context c, CharSequence s) {
        TextView t = text(c, R.style.PdText_Label, s);
        t.setPadding(dp(c, 6), 0, 0, dp(c, 8));
        return t;
    }

    /** A vertical glass group; rows added with {@link #addRow} get hairline dividers. */
    static LinearLayout group(Context c) {
        LinearLayout g = new LinearLayout(c);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(card(c));
        g.setClipToOutline(true);
        return g;
    }

    static void addRow(LinearLayout group, View row) {
        Context c = group.getContext();
        if (group.getChildCount() > 0) {
            View d = new View(c);
            d.setBackgroundColor(DIVIDER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 1)));
            lp.setMarginStart(dp(c, 16));
            lp.setMarginEnd(dp(c, 16));
            group.addView(d, lp);
        }
        group.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    /** One row: title (and optional subtitle) on the left, any view on the right. */
    static LinearLayout row(Context c, CharSequence title, CharSequence subtitle, View end) {
        WordRow row = new WordRow(c);
        row.setMinimumHeight(dp(c, subtitle == null ? 52 : 60));
        row.setPadding(dp(c, 16), dp(c, 8), dp(c, 12), dp(c, 8));
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        // Lines enough for the longest languages before an ellipsis: a name like "Performance
        // overlay" wraps instead of losing its end, and so does a long translated one. A large
        // system font gets more, and so does the narrow column of a phone held sideways.
        boolean large = c.getResources().getConfiguration().fontScale > 1.15f || !portrait(c);
        TextView t = text(c, title, 15, 500, TEXT);
        t.setMaxLines(large ? 5 : 4);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        if (subtitle != null) {
            TextView s = text(c, subtitle, 12, 400, MUTED);
            s.setMaxLines(large ? 10 : 6);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            s.setPadding(0, dp(c, 3), 0, 0);
            s.setTag("subtitle");
            texts.addView(s);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        if (end != null) {
            // Keep a size the caller gave the end view (a button's 38dp height), else wrap.
            ViewGroup.LayoutParams given = end.getLayoutParams();
            LinearLayout.LayoutParams lp = given == null ? new LinearLayout.LayoutParams(-2, -2)
                    : new LinearLayout.LayoutParams(given.width, given.height);
            lp.setMarginStart(dp(c, 10));
            row.addView(end, lp);
            row.share(texts, end);
            // A switch row plays Select when the switch flips, not a Tap as well.
            if (end instanceof android.widget.CompoundButton) {
                TouchHaptics.kind(row, TouchHaptics.NONE);
                // TalkBack reads the switch on its own: it says what it switches, not just "Switch, on".
                if (end.getContentDescription() == null) end.setContentDescription(title);
            }
        }
        return row;
    }

    static void setSubtitle(LinearLayout row, CharSequence s) {
        View v = row.findViewWithTag("subtitle");
        if (v instanceof TextView) ((TextView) v).setText(s);
    }

    /** A row that opens something: its value and a chevron at the end. */
    static LinearLayout linkRow(Context c, CharSequence title, CharSequence value, View.OnClickListener onClick) {
        return linkRow(c, title, null, value, onClick);
    }

    /** A link row with a line under its title. */
    static LinearLayout linkRow(Context c, CharSequence title, CharSequence subtitle, CharSequence value,
                                View.OnClickListener onClick) {
        LinearLayout end = new LinearLayout(c);
        end.setOrientation(LinearLayout.HORIZONTAL);
        end.setGravity(Gravity.CENTER_VERTICAL);
        TextView v = text(c, value == null ? "" : value, 14, 400, MUTED);
        v.setTag("value");
        // A long value wraps at half the screen, so it can't squeeze the title down to nothing, and sooner
        // when the title's longest word needs the room ("Steam-Konto" broke in two with large text).
        // 40 for the page's margins, 28 for the row's, 38 for the gap and the chevron.
        float screen = c.getResources().getConfiguration().screenWidthDp;
        int rest = dp(c, screen - 106) - (int) Math.ceil(longestWord(text(c, title, 15, 500, TEXT)));
        v.setMaxWidth(Math.max(dp(c, 72), Math.min(dp(c, screen * 0.45f), rest)));
        v.setGravity(Gravity.END);
        end.addView(v);
        TextView chev = text(c, "›", 20, 400, FAINT);
        chev.setTag("chevron");
        chev.setPadding(dp(c, 8), 0, dp(c, 4), dp(c, 2));
        end.addView(chev);
        LinearLayout row = row(c, title, subtitle, end);
        row.setBackground(pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
        row.setClickable(true);
        row.setOnClickListener(onClick);
        return row;
    }

    /** How wide the longest word of a text is drawn. */
    static float longestWord(TextView t) {
        float most = 0;
        for (String word : t.getText().toString().split("\\s+")) most = Math.max(most, t.getPaint().measureText(word));
        return most;
    }

    /** Makes a text smaller, down to 9, until its longest word fits into this width: no word is broken in two. */
    static void keepWords(TextView t, int width) {
        CharSequence s = t.getText();
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) >= 0x2E80) return;   // Chinese and the like break anywhere
        float word = longestWord(t);
        if (width <= 0 || word <= width) return;
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                smaller(t.getTextSize(), width / word, dp(t.getContext(), 9)));
    }

    /** A text of {@code size} pixels, {@code part} (below 1) of it, but not under {@code floor}: never larger than it was. */
    static float smaller(float size, float part, float floor) {
        return Math.min(size, Math.max(floor, (float) Math.floor(size * part)));
    }

    /** A link row with a small icon before its title (Community links). */
    static LinearLayout iconLinkRow(Context c, int icon, CharSequence title, View.OnClickListener onClick) {
        return iconLinkRow(c, icon, title, null, onClick);
    }

    static LinearLayout iconLinkRow(Context c, int icon, CharSequence title, CharSequence subtitle,
                                    View.OnClickListener onClick) {
        LinearLayout row = linkRow(c, title, subtitle, null, onClick);
        android.widget.ImageView i = new android.widget.ImageView(c);
        i.setImageResource(icon);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20));
        lp.setMarginEnd(dp(c, 12));
        row.addView(i, 0, lp);
        return row;
    }

    /** A value row that opens nothing: same alignment as a link row, without the chevron. */
    static LinearLayout valueRow(Context c, CharSequence title, CharSequence value) {
        LinearLayout row = linkRow(c, title, value, null);
        row.findViewWithTag("chevron").setVisibility(View.INVISIBLE);
        row.setClickable(false);
        row.setBackground(null);
        return row;
    }

    static void setValue(LinearLayout row, CharSequence value) {
        View v = row.findViewWithTag("value");
        if (v instanceof TextView) ((TextView) v).setText(value);
    }

    static MaterialSwitch toggle(Context c, boolean on) {
        // Select when the value changes by the player's hand (not while the page is being built).
        MaterialSwitch s = new MaterialSwitch(c) {
            @Override public void setChecked(boolean checked) {
                boolean changed = checked != isChecked();
                super.setChecked(checked);
                if (changed && isAttachedToWindow() && isShown()) com.rimdroid.Haptics.play(this, com.rimdroid.Haptics.SELECT);
            }
        };
        // A switch that can't be changed (Rimverse Mobile and Harmony outside Developer mode) goes dark,
        // so it reads as fixed rather than as a live amber "on" (Lanney, Dec 12).
        int[][] states = {
                {-android.R.attr.state_enabled, android.R.attr.state_checked},
                {-android.R.attr.state_enabled},
                {android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(states, new int[]{0xFF6E6962, 0xFF4A4642, 0xFFFFFFFF, 0xFFE9E6DF}));
        s.setTrackTintList(new ColorStateList(states, new int[]{0xFF26231F, 0x14FFFFFF, AMBER, 0x33FFFFFF}));
        s.setTrackDecorationTintList(ColorStateList.valueOf(0x00000000));
        s.setChecked(on);
        return s;
    }

    /** Placeholder art for a colony without a snapshot: a warm glow tinted per colony. */
    static Drawable colonyArt(Context c, String key) {
        int[] tints = {0xFF5A3A22, 0xFF2E4A3C, 0xFF3E2E4A, 0xFF2A3E4E, 0xFF4E2E26, 0xFF46402A};
        int tint = tints[Math.floorMod(key == null ? 0 : key.hashCode(), tints.length)];
        GradientDrawable base = new GradientDrawable();
        base.setColor(0xFF14110E);
        GradientDrawable glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setColors(new int[]{tint, 0x0014110E});
        glow.setGradientCenter(0.72f, 0.25f);
        glow.setGradientRadius(dp(c, 220));
        GradientDrawable low = new GradientDrawable();
        low.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        low.setColors(new int[]{0xFF26302A, 0x0014110E});
        low.setGradientCenter(0.15f, 1f);
        low.setGradientRadius(dp(c, 160));
        return new LayerDrawable(new Drawable[]{base, glow, low});
    }

    static ViewGroup.MarginLayoutParams margins(ViewGroup.MarginLayoutParams lp, Context c,
                                                float start, float top, float end, float bottom) {
        lp.setMarginStart(dp(c, start));
        lp.topMargin = dp(c, top);
        lp.setMarginEnd(dp(c, end));
        lp.bottomMargin = dp(c, bottom);
        return lp;
    }

    /** Status line under a list: a small check or dot, then the text. */
    static LinearLayout status(Context c, CharSequence s, boolean good) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (good) {
            ImageView i = new ImageView(c);
            i.setImageResource(R.drawable.ic_pd_check);
            row.addView(i, new LinearLayout.LayoutParams(dp(c, 14), dp(c, 14)));
        } else {
            View dot = new View(c);
            dot.setBackground(rounded(WARN, 0, c, 100));
            row.addView(dot, new LinearLayout.LayoutParams(dp(c, 7), dp(c, 7)));
        }
        // More lines on a narrow screen ("… load order sorted, no conflicts" must not lose its end).
        TextView t = text(c, s, 13, 400, MUTED);
        t.setMaxLines(3);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setTag("status");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMarginStart(dp(c, 8));
        row.addView(t, lp);
        return row;
    }

    /**
     * Android 13+: ask once for notifications, right before the first download, so "Ready to play"
     * can reach the player. A no is kept; we never ask again. Returns true when the prompt is up:
     * a caller that starts work on the same tap waits for the answer (onRequestPermissionsResult).
     */
    static boolean askNotificationsOnce(android.app.Activity a) {
        if (android.os.Build.VERSION.SDK_INT < 33) return false;
        if (a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        android.content.SharedPreferences p = com.rimdroid.LauncherPreferences.requireSingleton().getSharedPrefs();
        if (p.getBoolean("pd_asked_notifications", false)) return false;
        p.edit().putBoolean("pd_asked_notifications", true).apply();
        a.requestPermissions(new String[] { android.Manifest.permission.POST_NOTIFICATIONS }, ASK_NOTIFICATIONS);
        return true;
    }

    /** The request code of {@link #askNotificationsOnce}: true when Android's prompt is now showing. */
    static final int ASK_NOTIFICATIONS = 0x5244;

    /** "about 3 min left", or null when unknown. */
    static String timeLeft(Context c, long ms) {
        if (ms < 0) return null;
        long min = Math.max(1, Math.round(ms / 60000.0));
        return min >= 60 ? c.getString(com.rimdroid.R.string.pd_dl_hours_left, (min + 30) / 60)
                : c.getString(com.rimdroid.R.string.pd_dl_min_left, min);
    }
}
