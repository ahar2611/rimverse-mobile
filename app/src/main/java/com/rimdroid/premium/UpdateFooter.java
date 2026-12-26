package com.rimdroid.premium;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * The bottom of an update's sheet (the app's and the game's), in sight however long the notes are: Later and
 * Update, then a bar while it downloads.
 */
final class UpdateFooter extends FrameLayout {
    private TextView text;
    private View fill;

    UpdateFooter(Context c) { super(c); }

    /** Two buttons. They share the line by what their words need, and shrink before they lose a letter. */
    void choose(TextView later, TextView go) {
        clear();
        float laterNeeds = PdUi.need(later), goNeeds = PdUi.need(go);
        addView(new PairBar(getContext(), dp(52), dp(10), 0.5f, PdUi.fitOneLine(later), () -> laterNeeds,
                PdUi.fitOneLine(cream(go)), () -> goNeeds), new LayoutParams(-1, -2));
    }

    /** Something else of the sheet's own. */
    void show(View v) {
        clear();
        addView(v, new LayoutParams(-1, -2));
    }

    /** The bar, empty until {@link #progress}. */
    void bar() {
        clear();
        FrameLayout bar = new FrameLayout(getContext());
        bar.setBackground(PdUi.rounded(0x14FFFFFF, 0x1FFFFFFF, getContext(), PdUi.BUTTON_RADIUS));
        text = PdUi.fitOneLine(PdUi.text(getContext(), "", 15, 600, PdUi.TEXT));
        text.setGravity(Gravity.CENTER);
        text.setPadding(dp(14), 0, dp(14), 0);
        bar.addView(text, new LayoutParams(-1, -1));
        LayoutParams tl = new LayoutParams(-1, dp(3), Gravity.BOTTOM);
        tl.setMargins(dp(20), 0, dp(20), dp(10));
        View track = new View(getContext());
        track.setBackground(PdUi.rounded(0x1FFFFFFF, 0, getContext(), 2));
        bar.addView(track, tl);
        fill = new View(getContext());
        fill.setBackground(PdUi.rounded(0xFFF3EFE6, 0, getContext(), 2));
        fill.setPivotX(0);
        fill.setScaleX(0f);
        bar.addView(fill, new LayoutParams(tl));
        addView(bar, new LayoutParams(-1, dp(52)));
    }

    /** {@code done}: 0 to 1. */
    void progress(CharSequence label, float done, boolean animate) {
        if (fill == null) return;
        text.setText(label);
        fill.animate().cancel();
        if (animate) Motion.spring(fill, Motion.SMOOTH).scaleX(done).start();
        else fill.setScaleX(done);
    }

    static TextView cream(TextView b) {
        Context c = b.getContext();
        b.setBackground(PdUi.pressable(c, PdUi.rounded(0xFFF3EFE6, 0, c, PdUi.BUTTON_RADIUS), PdUi.BUTTON_RADIUS));
        return b;
    }

    private void clear() {
        removeAllViews();
        text = null;
        fill = null;
    }

    private int dp(float v) { return PdUi.dp(getContext(), v); }
}
