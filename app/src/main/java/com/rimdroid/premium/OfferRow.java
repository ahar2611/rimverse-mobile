package com.rimdroid.premium;

import android.content.Context;
import android.graphics.Paint;
import android.text.StaticLayout;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A line and its button side by side ("3 mod updates · Update all"). Where the line would be cut (long
 * German words in the narrow column of a phone held wide), the button goes under it instead, and with a
 * large system font its label is as much smaller as it takes to stay whole.
 */
final class OfferRow extends LinearLayout {
    private final TextView line, button;
    private final int height, gap, side;
    /** The button's label at its own size. */
    private final float full;
    private final Paint paint;
    private boolean under;

    OfferRow(Context c, TextView line, TextView button, int height, int gap) {
        super(c);
        this.line = line;
        this.button = button;
        this.height = height;
        this.gap = gap;
        side = button.getPaddingLeft();
        full = button.getTextSize();
        paint = new Paint(button.getPaint());
        setGravity(Gravity.CENTER_VERTICAL);
        setBaselineAligned(false);
        line.setMaxLines(2);
        line.setEllipsize(android.text.TextUtils.TruncateAt.END);
        addView(line);
        addView(button);
        place();
    }

    private void place() {
        setOrientation(under ? VERTICAL : HORIZONTAL);
        line.setMaxLines(under ? 3 : 2);
        line.setLayoutParams(under ? new LayoutParams(-1, -2) : new LayoutParams(0, -2, 1f));
        LayoutParams b = new LayoutParams(under ? -1 : -2, height);
        if (under) b.topMargin = gap; else b.setMarginStart(gap);
        button.setLayoutParams(b);
        int edge = under ? Math.min(side, PdUi.dp(getContext(), 10)) : side;
        button.setPadding(edge, 0, edge, 0);
        // The card is narrower at the end, where the button sits: under the line it gets the same room on both sides.
        int even = under ? PdUi.dp(getContext(), 8) : 0;
        setPaddingRelative(0, even / 2, even, even);
    }

    @Override protected void onMeasure(int w, int h) {
        float label = paint.measureText(button.getText().toString());
        int room = MeasureSpec.getSize(w) - (int) Math.ceil(label) - 2 * side - gap;
        boolean now = MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED && !fits(line, room);
        if (now != under) {
            under = now;
            place();
        }
        int inner = MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight() - 2 * button.getPaddingLeft() - PdUi.dp(getContext(), 2);
        float size = under && label > inner && inner > 0
                ? Math.max(Math.min(full, PdUi.dp(getContext(), 11)), (float) Math.floor(full * inner / label)) : full;
        if (size != button.getTextSize()) button.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        super.onMeasure(w, h);
    }

    /** Two lines are enough, and no word is broken. */
    private static boolean fits(TextView t, int room) {
        if (room <= 0) return false;
        CharSequence s = t.getText();
        if (StaticLayout.Builder.obtain(s, 0, s.length(), t.getPaint(), room).build().getLineCount() > 2) return false;
        for (String word : s.toString().split("[\\s\\-/]+"))
            if (!cjk(word) && t.getPaint().measureText(word) > room) return false;
        return true;
    }

    /** Chinese and Japanese break between any two signs: there is no word to keep whole. */
    private static boolean cjk(String word) {
        for (int i = 0; i < word.length(); i++) if (word.charAt(i) >= 0x2E80) return true;
        return false;
    }
}
