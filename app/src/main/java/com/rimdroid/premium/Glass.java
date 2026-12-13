package com.rimdroid.premium;

import android.app.Activity;
import android.widget.LinearLayout;

/**
 * A glass card for popups and notices: {@link GlassLook}'s glass as its background, clipped to its
 * corners. Over a page that is really blurred behind it (sheets on Android 12+) it shows only the tint
 * and grain, so the blurred page shows through.
 */
class Glass extends LinearLayout {
    private final GlassLook.Pane pane;

    void overBlur(boolean on) {
        pane.overBlur(on);
    }

    Glass(Activity host, float radiusDp) {
        super(host);
        pane = (GlassLook.Pane) GlassLook.of(host, radiusDp);
        // Painted as the background, which every view draws; the outline gives the clip and shadow.
        setBackground(pane);
        setClipToOutline(true);
    }
}
