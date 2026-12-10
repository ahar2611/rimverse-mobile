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
    static final int AMBER = 0xFFEDB24C;
    static final int AMBER_TEXT = 0xFFF2C46A;
    static final int ON_AMBER = 0xFF1D1406;
    static final int OK = 0xFF8FD28A;
    static final int INFO = 0xFF7CC4E8;
    static final int WARN = 0xFFE8A07A;
    static final int GLASS = 0xC7121417;
    static final int GLASS_STROKE = 0x17FFFFFF;
    /** Sheets and notes: opaque, they sit on top of everything. */
    static final int SHEET = 0xFF16181C;
    static final int GHOST = 0x14FFFFFF;
    static final int GHOST_STROKE = 0x1AFFFFFF;
    static final int DIVIDER = 0x12FFFFFF;

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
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
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            t.setTypeface(android.graphics.Typeface.create(t.getTypeface(), weight, false));
        }
        return t;
    }

    static TextView oneLine(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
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
        return rounded(GLASS, GLASS_STROKE, c, 20);
    }

    static Drawable pressable(Context c, Drawable content, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(0x26FFFFFF), content,
                rounded(0xFFFFFFFF, 0, c, radiusDp));
    }

    /** A 44 dp ghost button: secondary actions in an action bar. */
    static TextView ghostButton(Context c, CharSequence label, View.OnClickListener onClick) {
        TextView b = text(c, label, 14, 600, TEXT);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        b.setMinWidth(dp(c, 44));
        b.setBackground(pressable(c, rounded(GLASS, GLASS_STROKE, c, 14), 14));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        return b;
    }

    /** The one amber action of a page. */
    static TextView primaryButton(Context c, CharSequence label, View.OnClickListener onClick) {
        TextView b = text(c, label, 16, 700, ON_AMBER);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 22), 0, dp(c, 22), 0);
        b.setBackground(c.getDrawable(R.drawable.pd_play));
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
        b.setBackground(c.getDrawable(R.drawable.pd_glass_button));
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
        t.setBackground(rounded((color & 0x00FFFFFF) | 0x26000000, 0, c, 100));
        return t;
    }

    /** Page title with an optional small count beside it. */
    static LinearLayout titleRow(Context c, CharSequence title, CharSequence count) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);
        TextView t = text(c, R.style.PdText_Title, title);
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
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(c, subtitle == null ? 52 : 60));
        row.setPadding(dp(c, 16), dp(c, 8), dp(c, 12), dp(c, 8));
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(oneLine(text(c, title, 15, 500, TEXT)));
        if (subtitle != null) {
            TextView s = oneLine(text(c, subtitle, 12, 400, MUTED));
            s.setPadding(0, dp(c, 3), 0, 0);
            s.setTag("subtitle");
            texts.addView(s);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        if (end != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginStart(dp(c, 10));
            row.addView(end, lp);
        }
        return row;
    }

    static void setSubtitle(LinearLayout row, CharSequence s) {
        View v = row.findViewWithTag("subtitle");
        if (v instanceof TextView) ((TextView) v).setText(s);
    }

    /** A row that opens something: its value and a chevron at the end. */
    static LinearLayout linkRow(Context c, CharSequence title, CharSequence value, View.OnClickListener onClick) {
        LinearLayout end = new LinearLayout(c);
        end.setOrientation(LinearLayout.HORIZONTAL);
        end.setGravity(Gravity.CENTER_VERTICAL);
        TextView v = text(c, value == null ? "" : value, 14, 400, MUTED);
        v.setTag("value");
        end.addView(v);
        TextView chev = text(c, "›", 20, 400, FAINT);
        chev.setTag("chevron");
        chev.setPadding(dp(c, 8), 0, dp(c, 4), dp(c, 2));
        end.addView(chev);
        LinearLayout row = row(c, title, null, end);
        row.setBackground(pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
        row.setClickable(true);
        row.setOnClickListener(onClick);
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
        MaterialSwitch s = new MaterialSwitch(c);
        int[][] states = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(states, new int[]{0xFFFFFFFF, 0xFFE9E6DF}));
        s.setTrackTintList(new ColorStateList(states, new int[]{AMBER, 0x33FFFFFF}));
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
        TextView t = oneLine(text(c, s, 13, 400, MUTED));
        t.setTag("status");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMarginStart(dp(c, 8));
        row.addView(t, lp);
        return row;
    }
}
