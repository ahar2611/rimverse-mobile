package com.rimdroid.premium;

import android.content.Context;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Tiles side by side, one word each, all words in the same size. Equal tiles where every word fits; else a long
 * word gets the room the short ones can spare, and only when that isn't enough do all words shrink together.
 * Before, with large text on a small phone, "Gebalanceerd" stood tiny between two large words, and the longest
 * words touched the edge of their tile (Greek, Ukrainian).
 */
final class WordStrip extends LinearLayout {
    private final View[] tiles;
    private final TextView[] words;
    private final float[] full;
    private final int[] extras;
    private final int gap;

    /** {@code extras}: what each tile needs besides its word (icon, sides), in pixels. */
    WordStrip(Context c, int height, int gap, View[] tiles, TextView[] words, int[] extras) {
        super(c);
        this.tiles = tiles;
        this.words = words;
        this.extras = extras;
        this.gap = gap;
        full = new float[words.length];
        setBaselineAligned(false);
        for (int i = 0; i < tiles.length; i++) {
            full[i] = words[i].getTextSize();
            LayoutParams lp = new LayoutParams(0, height);
            if (i > 0) lp.setMarginStart(gap);
            addView(tiles[i], lp);
        }
    }

    @Override protected void onMeasure(int w, int h) {
        int n = tiles.length;
        int room = Math.max(0, MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight() - gap * (n - 1));
        float[] need = new float[n];
        for (int i = 0; i < n; i++) {
            TextPaint p = new TextPaint(words[i].getPaint());
            p.setTextSize(full[i]);
            need[i] = (float) Math.ceil(p.measureText(words[i].getText().toString())) + 1;
        }
        float scale = scale(room, need, extras);
        int[] widths = widths(room, need, extras, scale);
        for (int i = 0; i < n; i++) {
            float size = full[i] * scale;
            if (Math.abs(words[i].getTextSize() - size) > 0.1f) words[i].setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
            tiles[i].getLayoutParams().width = widths[i];
        }
        super.onMeasure(w, h);
    }

    /** How much all words shrink so that they fit beside each other: 1 where there is room. */
    static float scale(int room, float[] words, int[] extras) {
        float text = 0, other = 0;
        for (int i = 0; i < words.length; i++) {
            text += words[i];
            other += extras[i];
        }
        if (text + other <= room || text <= 0) return 1f;
        return Math.max(0.5f, (room - other) / text);
    }

    /** The tiles' widths: equal where every word fits, else what each needs and an equal part of what is left. */
    static int[] widths(int room, float[] words, int[] extras, float scale) {
        int n = words.length;
        float sum = 0;
        boolean even = true;
        for (int i = 0; i < n; i++) {
            float need = words[i] * scale + extras[i];
            sum += need;
            even &= need <= (float) room / n;
        }
        int[] out = new int[n];
        int used = 0;
        for (int i = 0; i < n; i++) {
            out[i] = i == n - 1 ? room - used
                    : even ? room / n : Math.round(words[i] * scale + extras[i] + (room - sum) / n);
            used += out[i];
        }
        return out;
    }
}
