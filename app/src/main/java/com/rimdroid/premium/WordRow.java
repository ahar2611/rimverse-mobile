package com.rimdroid.premium;

import android.content.Context;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A row with words on the left and one view on the right. A button or a word there that leaves the words
 * too little (they would lose their end or break in the middle of a word) goes under them instead: "Reinstall" is
 * twice as long in Greek, Dutch and Finnish, and on a small phone it left the title beside it ten letters a line.
 */
final class WordRow extends LinearLayout {
    private View words, end;
    private boolean below;

    WordRow(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
    }

    /** The two views, once both are in the row. */
    void share(View words, View end) {
        this.words = words;
        this.end = end;
    }

    @Override protected void onMeasure(int w, int h) {
        super.onMeasure(w, h);
        below = getChildCount() == 2 && end instanceof TextView && !(end instanceof CompoundButton) && end.getVisibility() != GONE
                && MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED && cramped(words);
        if (!below) return;
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        int room = Math.max(0, getMeasuredWidth() - getPaddingLeft() - getPaddingRight());
        words.measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.EXACTLY), free);
        end.measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST), getChildMeasureSpec(free, 0, end.getLayoutParams().height));
        int tall = getPaddingTop() + words.getMeasuredHeight() + gap() + end.getMeasuredHeight() + getPaddingBottom();
        setMeasuredDimension(getMeasuredWidth(), resolveSize(Math.max(tall, getSuggestedMinimumHeight()), h));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (!below) return;
        int top = getPaddingTop();
        words.layout(getPaddingLeft(), top, getPaddingLeft() + words.getMeasuredWidth(), top + words.getMeasuredHeight());
        top += words.getMeasuredHeight() + gap();
        // A button stays on the thumb's side, a word starts where the words above it do.
        int left = end.hasOnClickListeners() ? getWidth() - getPaddingRight() - end.getMeasuredWidth() : getPaddingLeft();
        end.layout(left, top, left + end.getMeasuredWidth(), top + end.getMeasuredHeight());
    }

    private int gap() { return PdUi.dp(getContext(), end.hasOnClickListeners() ? 8 : 3); }

    /** A line of these words ends in dots, or in the middle of a word. */
    private static boolean cramped(View v) {
        if (v instanceof TextView) {
            Layout l = ((TextView) v).getLayout();
            return l != null && (cut(l) || splitWord(l) != null);
        }
        if (v instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (cramped(((ViewGroup) v).getChildAt(i))) return true;
        return false;
    }

    private static boolean cut(Layout l) {
        for (int i = 0; i < l.getLineCount(); i++) if (l.getEllipsisCount(i) > 0) return true;
        return false;
    }

    /** The first word that goes on in the next line without a hyphen, or null. */
    static String splitWord(Layout l) {
        CharSequence s = l.getText();
        for (int i = 0; i + 1 < l.getLineCount(); i++) {
            int at = l.getLineEnd(i);
            if (splits(s, at) && l.getEllipsisCount(i) == 0) {
                int from = at, to = at;
                while (from > 0 && Character.isLetter(s.charAt(from - 1))) from--;
                while (to < s.length() && Character.isLetter(s.charAt(to))) to++;
                return s.subSequence(from, at) + "|" + s.subSequence(at, to);
            }
        }
        return null;
    }

    /** A line may not end here: between two letters. Chinese, Japanese and Korean may break anywhere. */
    static boolean splits(CharSequence s, int at) {
        if (at <= 0 || at >= s.length()) return false;
        char a = s.charAt(at - 1), b = s.charAt(at);
        return Character.isLetter(a) && Character.isLetter(b) && !anywhere(a) && !anywhere(b);
    }

    private static boolean anywhere(char c) {
        if (Character.isIdeographic(c)) return true;
        Character.UnicodeScript s = Character.UnicodeScript.of(c);
        return s == Character.UnicodeScript.HIRAGANA || s == Character.UnicodeScript.KATAKANA
                || s == Character.UnicodeScript.HANGUL || s == Character.UnicodeScript.THAI || c == '\u30FC';
    }
}
