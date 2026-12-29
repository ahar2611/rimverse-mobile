package com.rimdroid.premium;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

/**
 * Keeps a list where it is while its rows change under the finger. A ScrollView slides up by itself when
 * its contents get shorter than where it stands, so a filter that leaves two rows would move the filter
 * buttons away from the finger that just tapped them. Here the column keeps empty room below instead,
 * and gives it back as soon as the list, scrolled by hand, no longer needs it.
 */
final class StayPut {
    private final ScrollView list;
    private final ViewGroup column;
    private final Runnable giveBack = this::giveBack;
    private int room;

    StayPut(ScrollView list, ViewGroup column) {
        this.list = list;
        this.column = column;
        list.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            // Not at once: a scroll can come out of the layout itself.
            if (room > 0) { list.removeCallbacks(giveBack); list.post(giveBack); }
        });
    }

    /** Call right before the rows change. */
    void hold() {
        room = roomFor(list.getScrollY(), list.getHeight());
        column.setMinimumHeight(room);
    }

    private void giveBack() {
        if (room == 0 || needed(list.getScrollY(), list.getHeight(), rowsEnd())) return;
        room = 0;
        column.setMinimumHeight(0);
    }

    /** Where the last visible row ends, without the empty room. */
    private int rowsEnd() {
        int end = 0;
        for (int i = 0; i < column.getChildCount(); i++) {
            View v = column.getChildAt(i);
            if (v.getVisibility() != View.GONE) end = Math.max(end, v.getBottom());
        }
        return end;
    }

    /** How high the column has to stay for the list to stand still at {@code at}; at the top it stands anyway. */
    static int roomFor(int at, int seen) { return at <= 0 ? 0 : at + seen; }

    /** Whether the list would slide if the room went away now. */
    static boolean needed(int at, int seen, int rowsEnd) { return at > 0 && at + seen > rowsEnd; }
}
