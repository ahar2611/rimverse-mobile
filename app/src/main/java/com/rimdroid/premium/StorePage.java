package com.rimdroid.premium;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.util.Collections;

/**
 * Store: the expansions (the ones in the game, and where to get the rest) and the Steam Workshop.
 * Landscape puts the Workshop's button at the bottom right, under the thumb; portrait at the bottom.
 */
final class StorePage {

    /** Name, Steam app id, and a few words on what it adds. */
    private static final Object[][] EXPANSIONS = {
            {"Royalty", 1149640, R.string.pd_s_royalty},
            {"Ideology", 1392840, R.string.pd_s_ideology},
            {"Biotech", 1826140, R.string.pd_s_biotech},
            {"Anomaly", 2380740, R.string.pd_s_anomaly},
            {"Odyssey", 3022790, R.string.pd_s_odyssey},
    };
    private static final int OWNED = 0xFF9FD3A8;

    private final PremiumActivity host;
    private final Context c;

    StorePage(PremiumActivity host) {
        this.host = host;
        this.c = host;
    }

    View build() {
        boolean port = PdUi.portrait(c);
        GameInstance gi = host.instance();
        File data = gi == null ? null : new File(gi.getGamePath(), "Data");

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int have = 0;
        for (Object[] e : EXPANSIONS) if (data != null && new File(data, (String) e[0]).isDirectory()) have++;
        root.addView(PdUi.titleRow(c, c.getString(R.string.pd_s_title),
                c.getString(R.string.pd_s_count, have, EXPANSIONS.length)));

        LinearLayout main = new LinearLayout(c);
        main.setOrientation(port ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, 0, 1f);
        mlp.topMargin = PdUi.dp(c, port ? 16 : 18);
        root.addView(main, mlp);

        // Expansions.
        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(PdUi.section(c, c.getString(R.string.pd_s_expansions)));
        LinearLayout group = PdUi.group(c);
        for (Object[] e : EXPANSIONS) {
            String name = (String) e[0];
            boolean installed = data != null && new File(data, name).isDirectory();
            PdUi.addRow(group, expansionRow(name, (Integer) e[1], c.getString((Integer) e[2]), installed));
        }
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setVerticalFadingEdgeEnabled(true);
        sv.setFadingEdgeLength(PdUi.dp(c, 28));
        sv.addView(group);
        left.addView(sv, new LinearLayout.LayoutParams(-1, port ? -2 : 0, port ? 0f : 1f));
        // A small phone on its side: the expansions get most of the width, so names stay whole.
        boolean small = c.getResources().getConfiguration().screenWidthDp < 720;
        main.addView(left, port ? new LinearLayout.LayoutParams(-1, 0, 1f)
                : new LinearLayout.LayoutParams(0, -1, small ? 1.6f : 1.25f));

        // The Workshop: a few words on top, the button at the bottom.
        int h = c.getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        // On a small phone on its side the Workshop card already says what the button opens.
        String browseLabel = c.getString(!port && small ? R.string.pd_m_browse : R.string.pd_s_browse);
        TextView browse = PdUi.fitOneLine(PdUi.primaryButton(c, browseLabel, v -> host.openWorkshop(null)));
        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setBackground(PdUi.card(c));
        info.setPadding(PdUi.dp(c, 18), PdUi.dp(c, 16), PdUi.dp(c, 18), PdUi.dp(c, 18));
        info.addView(PdUi.text(c, c.getString(R.string.pd_s_workshop), 16, 700, PdUi.TEXT));
        TextView meta = PdUi.text(c, c.getString(R.string.pd_s_workshop_meta), 13, 400, PdUi.MUTED);
        meta.setPadding(0, PdUi.dp(c, 6), 0, 0);
        meta.setLineSpacing(PdUi.dp(c, 2), 1f);
        info.addView(meta);
        // A large system font in portrait: the expansions keep the room; the button says where it goes.
        if (port && PdUi.bigText(c)) meta.setVisibility(View.GONE);
        if (port) {
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, -2);
            ilp.topMargin = PdUi.dp(c, 14);
            main.addView(info, ilp);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, h);
            blp.topMargin = PdUi.dp(c, 12);
            main.addView(browse, blp);
        } else {
            LinearLayout right = new LinearLayout(c);
            right.setOrientation(LinearLayout.VERTICAL);
            right.addView(PdUi.section(c, c.getString(R.string.pd_s_mods)));
            right.addView(info, new LinearLayout.LayoutParams(-1, -2));
            right.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1f));
            right.addView(browse, new LinearLayout.LayoutParams(-1, h));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -1, 1f);
            rlp.setMarginStart(PdUi.dp(c, small ? 20 : 40));
            main.addView(right, rlp);
        }
        return root;
    }

    private View expansionRow(String name, int appId, String about, boolean installed) {
        // A large system font: "Installed" / "On Steam" go under the name (beside it, the button
        // squeezed "Royalty" into "Roy alty"); the whole row still opens the store page.
        boolean below = PdUi.bigText(c);
        View end;
        if (below) {
            end = null;
        } else if (installed) {
            end = PdUi.badge(c, c.getString(R.string.pd_s_installed), OWNED);
        } else {
            TextView get = PdUi.ghostButton(c, c.getString(R.string.pd_s_get), v -> openStore(appId));
            // A small button inside the row: the row's name keeps the room.
            get.setTextSize(13);
            get.setPadding(PdUi.dp(c, 12), 0, PdUi.dp(c, 12), 0);
            get.setMinHeight(PdUi.dp(c, 44));
            end = get;
        }
        LinearLayout row = PdUi.row(c, name, about, end);
        row.setMinimumHeight(PdUi.dp(c, 64));
        if (below && row.getChildAt(0) instanceof LinearLayout) {
            TextView state = installed ? PdUi.badge(c, c.getString(R.string.pd_s_installed), OWNED)
                    : PdUi.text(c, c.getString(R.string.pd_s_get), 13, 700, PdUi.AMBER_TEXT);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
            slp.topMargin = PdUi.dp(c, 6);
            ((LinearLayout) row.getChildAt(0)).addView(state, slp);
        }
        // The expansion's own glyph, as on Home.
        LinearLayout glyphs = new LinearLayout(c);
        PremiumActivity.fillExpansions(glyphs, Collections.singletonList(name));
        if (glyphs.getChildCount() > 0) {
            View g = glyphs.getChildAt(0);
            glyphs.removeView(g);
            if (!installed) g.setAlpha(0.55f);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(PdUi.dp(c, 34), PdUi.dp(c, 34));
            glp.setMarginEnd(PdUi.dp(c, 12));
            glp.gravity = Gravity.CENTER_VERTICAL;
            row.addView(g, 0, glp);
        }
        if (!installed) {
            row.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
            row.setClickable(true);
            row.setOnClickListener(v -> openStore(appId));
        }
        return row;
    }

    private void openStore(int appId) {
        try {
            host.startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://store.steampowered.com/app/" + appId + "/")));
        } catch (ActivityNotFoundException e) {
            host.say(c.getString(R.string.pd_s_no_browser), Haptics.ERROR);
        }
    }
}
