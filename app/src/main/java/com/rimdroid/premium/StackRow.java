package com.rimdroid.premium;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Two short texts in one line, the second under the first where one line can't hold both: with large text on a
 * small phone "Armazenamento" broke in the middle beside "Configurações ›", and so did "A MODJAID" beside its count.
 */
final class StackRow extends LinearLayout {
    private final TextView first, second;
    private final boolean push;
    private final int side;

    /** {@code push}: in one line the first takes all the room, so the second stands at the end. */
    StackRow(Context c, TextView first, TextView second, boolean push) {
        super(c);
        this.first = first;
        this.second = second;
        this.push = push;
        side = second.getPaddingLeft();
        addView(first, new LayoutParams(-2, -2));
        addView(second, new LayoutParams(-2, -2));
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
    }

    @Override protected void onMeasure(int w, int h) {
        int room = MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight();
        boolean under = MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED
                && second.getVisibility() != GONE && PdUi.need(first) + PdUi.need(second) > room;
        setOrientation(under ? VERTICAL : HORIZONTAL);
        setGravity(under ? Gravity.START : Gravity.CENTER_VERTICAL);
        LayoutParams lp = (LayoutParams) first.getLayoutParams();
        lp.width = push && !under ? 0 : -2;
        lp.weight = push && !under ? 1f : 0f;
        int left = under ? first.getPaddingLeft() : side;   // one under the other they start at the same place
        if (second.getPaddingLeft() != left)
            second.setPadding(left, second.getPaddingTop(), second.getPaddingRight(), second.getPaddingBottom());
        super.onMeasure(w, h);
    }
}
