package com.rimdroid.premium;

import android.content.Context;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.R;

/**
 * What the beta welcome shows (Dec 19, Lanney: "make it cover more of the screen and text more
 * appealing"): the Thrumbo on its planet, a big thank-you, one sentence, and three short rows for
 * what is shared and what never is. Landscape: the picture on the left, the words on the right.
 */
final class BetaWelcome {
    private BetaWelcome() {}

    static View view(Context c) {
        boolean port = PdUi.portrait(c);
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(PdUi.dp(c, 6), 0, PdUi.dp(c, 6), 0);

        TextView title = PdUi.text(c, c.getString(R.string.pd_bw_title), port ? 30 : 24, 800, PdUi.TEXT);
        title.setLetterSpacing(-0.02f);
        title.setAccessibilityHeading(true);
        words.addView(title);

        TextView lead = PdUi.text(c, c.getString(R.string.pd_bw_meta), port ? 16 : 14.5f, 400, 0xD9F4F1EA);
        lead.setLineSpacing(PdUi.dp(c, 4), 1f);
        lead.setPadding(0, PdUi.dp(c, 8), 0, PdUi.dp(c, port ? 18 : 12));
        words.addView(lead);

        row(words, R.drawable.ic_pd_s_gauge, PdUi.INFO, R.string.pd_bw_game, R.string.pd_bw_game_meta);
        row(words, R.drawable.ic_pd_s_info, PdUi.INFO, R.string.pd_bw_phone, R.string.pd_bw_phone_meta);
        row(words, R.drawable.ic_pd_s_off, PdUi.OK, R.string.pd_bw_never, R.string.pd_bw_never_meta);

        TextView later = PdUi.text(c, c.getString(R.string.pd_bw_later), 13, 400, PdUi.MUTED);
        later.setPadding(0, PdUi.dp(c, 4), 0, PdUi.dp(c, 4));
        words.addView(later);

        LinearLayout all = new LinearLayout(c);
        all.setOrientation(port ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (port) {
            // The words come first: the picture takes what they leave, so the last line isn't cut in any language.
            int width = Sheet.portraitWidth(c) - PdUi.dp(c, 28);
            words.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int gap = PdUi.dp(c, 20);
            int high = artHeight(Sheet.room(c, true) - gap - words.getMeasuredHeight(), PdUi.dp(c, 150), PdUi.dp(c, 300));
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, high);
            al.bottomMargin = gap;
            all.addView(art(c, Math.min(PdUi.dp(c, 190), high - PdUi.dp(c, 60))), al);
            all.addView(words, new LinearLayout.LayoutParams(-1, -2));
        } else {
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(PdUi.dp(c, 190), -1);
            al.setMarginEnd(PdUi.dp(c, 16));
            all.addView(art(c, PdUi.dp(c, 156)), al);
            all.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        return all;
    }

    /** Portrait: what the words leave of the sheet, up to a good third of the screen, never less than the Thrumbo needs. */
    static int artHeight(int left, int least, int most) {
        return Math.max(least, Math.min(most, left));
    }

    private static void row(LinearLayout to, int icon, int tint, int title, int meta) {
        Context c = to.getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView chip = new ImageView(c);
        chip.setBackground(PdUi.rounded((tint & 0x00FFFFFF) | 0x24000000, 0, c, 12));
        chip.setImageResource(icon);
        chip.setColorFilter(tint);
        int in = PdUi.dp(c, 10);
        chip.setPadding(in, in, in, in);
        chip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(PdUi.dp(c, 40), PdUi.dp(c, 40));
        cl.setMarginEnd(PdUi.dp(c, 14));
        row.addView(chip, cl);
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(PdUi.text(c, c.getString(title), 15, 600, PdUi.TEXT));
        words.addView(PdUi.text(c, c.getString(meta), 13, 400, PdUi.MUTED));
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.bottomMargin = PdUi.dp(c, 14);
        to.addView(row, rl);
    }

    /** The Thrumbo standing on the top of its planet, against a night sky. */
    private static View art(Context c, int petHeight) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0xFF15132B, 0xFF2A2350, 0xFF3C3A63 }));
        f.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), PdUi.dp(v.getContext(), 18));
            }
        });
        f.setClipToOutline(true);
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        // Stars, as parts of the panel: across, down, size in dp.
        float[][] stars = { {.08f,.16f,2}, {.17f,.46f,3}, {.27f,.10f,2}, {.33f,.30f,1.5f}, {.66f,.12f,2},
                {.74f,.36f,1.5f}, {.82f,.18f,3}, {.91f,.50f,2}, {.10f,.70f,1.5f}, {.87f,.72f,2} };
        f.addOnLayoutChangeListener((v, l, t, right, b, ol, ot, or, ob) -> {
            for (int i = 0; i < stars.length; i++) {
                f.getChildAt(i).setTranslationX(stars[i][0] * (right - l));
                f.getChildAt(i).setTranslationY(stars[i][1] * (b - t));
            }
        });
        for (float[] st : stars) {
            View dot = new View(c);
            dot.setBackground(PdUi.rounded(0xB3FFFFFF, 0, c, 4));
            int px = Math.max(2, PdUi.dp(c, st[2]));
            f.addView(dot, new FrameLayout.LayoutParams(px, px));
        }
        // Wider than the panel, with only its top in view.
        ImageView planet = new ImageView(c);
        planet.setImageResource(R.drawable.pd_pet_planet_ringed);
        planet.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int size = PdUi.dp(c, 420);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(size, size, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        planet.setTranslationY(PdUi.dp(c, 240));
        f.addView(planet, pl);
        ImageView pet = new ImageView(c);
        pet.setImageResource(R.drawable.pd_thrumbo_stand);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-1, petHeight, Gravity.BOTTOM);
        tl.bottomMargin = PdUi.dp(c, 36);
        pet.setScaleType(ImageView.ScaleType.FIT_CENTER);
        f.addView(pet, tl);
        return f;
    }
}
