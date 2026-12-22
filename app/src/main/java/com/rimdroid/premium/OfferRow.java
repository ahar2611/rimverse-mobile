package com.rimdroid.premium;

import android.content.Context;
import android.text.StaticLayout;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A line and its button side by side ("3 mod updates · Update all"). Where the line would be cut (long
 * German words in the narrow column of a phone held wide), the button goes under it instead.
 */
final class OfferRow extends LinearLayout {
    private final TextView line, button;
    private final int height, gap;
    private boolean under;

    OfferRow(Context c, TextView line, TextView button, int height, int gap) {
        super(c);
        this.line = line;
        this.button = button;
        this.height = height;
        this.gap = gap;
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
        // The card is narrower at the end, where the button sits: under the line it gets the same room on both sides.
        int even = under ? PdUi.dp(getContext(), 8) : 0;
        setPaddingRelative(0, even / 2, even, even);
    }

    @Override protected void onMeasure(int w, int h) {
        button.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        int room = MeasureSpec.getSize(w) - button.getMeasuredWidth() - gap;
        boolean now = MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED && !fits(line, room);
        if (now != under) {
            under = now;
            place();
        }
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
