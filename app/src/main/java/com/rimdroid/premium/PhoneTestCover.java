package com.rimdroid.premium;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.R;

/**
 * The start picture stays over the game for as long as a phone test runs: a game that taps and scrolls by itself is unpleasant to
 * watch (Lanney, Jan 1). It says what is tested, how long it still takes, and has a Stop button. The game plays on under it and draws
 * as always: the test's look at the picture reads the game's own surface. New text once a second is all it costs.
 */
@SuppressLint("ViewConstructor")
public final class PhoneTestCover extends FrameLayout {
    private final TextView part, time, stop;
    private final StartCover.Line line = new StartCover.Line();
    private boolean own;

    public PhoneTestCover(Context c, Runnable stop) {
        super(c);
        float d = getResources().getDisplayMetrics().density;
        setBackgroundColor(0xFF000000);
        LinearLayout card = StartCover.card(c);
        part = StartCover.text(c, StartCover.inter(c), c.getString(R.string.pd_pt_load), 15, 600, StartCover.CREAM);
        card.addView(part, new LinearLayout.LayoutParams(-1, -2));
        time = StartCover.text(c, StartCover.inter(c), "", 13, 400, 0xC7F3EFE6);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.topMargin = Math.round(4 * d);
        card.addView(time, tl);
        View bar = new View(c);
        bar.setBackground(line);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Math.max(2, Math.round(3 * d)));
        bl.topMargin = Math.round(12 * d);
        card.addView(bar, bl);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, Math.round(44 * d));
        sl.topMargin = Math.round(14 * d);
        this.stop = PdUi.ghostButton(c, c.getString(R.string.pd_ws_stop), v -> stop.run());
        card.addView(this.stop, sl);
        StartCover.fill(c, this, card, null, c.getString(R.string.pd_pt_run), c.getString(R.string.pd_pt_cover), true);
    }

    /** Once a second in the colony. */
    public void tell(TestRun run) { tell(run.part(), run.left(), run.length()); }

    void tell(String now, int left, int of) {
        part.setText(PhoneTest.place(getContext(), now));
        time.setText(getContext().getString(R.string.pd_pt_left, left / 60 + ":" + (left % 60 < 10 ? "0" : "") + left % 60));
        line.set(1f - left / (float) Math.max(1, of));
    }

    /** The middle of the Stop button in the window, for a test that presses it as a player would. */
    public float[] stopAt() {
        int[] at = new int[2];
        stop.getLocationInWindow(at);
        return new float[] { at[0] + stop.getWidth() / 2f, at[1] + stop.getHeight() / 2f };
    }

    /** The player's finger. The test's own fingers come the usual way and go through to the game. */
    public void touch(MotionEvent e) {
        own = true;
        try { dispatchTouchEvent(e); } finally { own = false; }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) { return own && super.dispatchTouchEvent(e); }
}
