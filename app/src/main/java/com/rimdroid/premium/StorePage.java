package com.rimdroid.premium;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rimdroid.GogAuth;
import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;

import java.io.File;
import java.util.Collections;
import java.util.Set;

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
        gameVersion = gi == null ? null : com.rimdroid.GameBuilds.installedVersion(new File(gi.getGamePath()));
        ExpansionVersions.baseline(data, gameVersion);
        this.data = data;

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int have = 0;
        for (Object[] e : EXPANSIONS) if (ModList.expansionInstalled(data, (String) e[0])) have++;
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
        // Owned on Steam or GOG but not in the game: Download puts just that expansion in (ExpansionDownload).
        ExpansionDownload dl = ExpansionDownload.get();
        owned = ExpansionDownload.owned(c);
        for (Object[] e : EXPANSIONS) {
            String name = (String) e[0];
            boolean installed = ModList.expansionInstalled(data, name);
            PdUi.addRow(group, expansionRow(name, (Integer) e[1], c.getString((Integer) e[2]), installed));
        }
        // An expansion copied from a PC comes in as a ZIP: the install page.
        // Always there (Lanney, Dec 19): after a game update an expansion from a ZIP goes in again.
        boolean missing = have < EXPANSIONS.length;
        if (missing && !TestApp.ON && !GogAuth.isSignedIn() && !SteamAccount.isSignedIn(c))
            PdUi.addRow(group, markedRow(R.drawable.ic_pd_s_download, c.getString(R.string.pd_menu_gog),
                    c.getString(R.string.pd_s_gog_meta), v -> host.openGogSignIn()));
        PdUi.addRow(group, markedRow(R.drawable.ic_pd_s_archive, c.getString(missing ? R.string.pd_s_add_file : R.string.pd_s_update_file),
                null, v -> host.pickZips(true)));
        dl.listen(() -> {
            if (!host.onPage(PremiumActivity.PAGE_STORE) || !root.isAttachedToWindow()) return;
            ExpansionDownload.State st = dl.state();
            if (st == ExpansionDownload.State.DOWNLOADING && progressLabel != null) {
                progressLabel.setText(c.getString(R.string.pd_s_downloading, dl.percent()));
                return;
            }
            if (st == ExpansionDownload.State.FAILED) {
                host.say(c.getString(R.string.pd_s_dl_failed, ExpansionDownload.name(dl.appId())), Haptics.ERROR);
                dl.reset();
            } else if (st == ExpansionDownload.State.DONE) {
                host.say(c.getString(R.string.pd_s_dl_done, ExpansionDownload.name(dl.appId())), Haptics.SUCCESS);
                dl.reset();
            } else if (ExpansionDownload.owned(c).equals(owned)) {
                return;   // nothing this page shows has changed
            }
            host.showPage(PremiumActivity.PAGE_STORE);
        });
        if (missing) dl.checkIfDue(c);
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        PdUi.fadeV(sv);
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

    private Set<Integer> owned = Collections.emptySet();
    private TextView progressLabel;
    private File data;
    private String gameVersion;

    /** "Add an expansion from a ZIP" and the like, with a mark in the same round tile as the expansions' glyphs (Lanney, Dec 18). */
    private View markedRow(int icon, String title, String line, View.OnClickListener go) {
        LinearLayout row = PdUi.linkRow(c, title, line, null, go);
        ImageView mark = new ImageView(c);
        int pad = PdUi.dp(c, 8);
        mark.setPadding(pad, pad, pad, pad);
        mark.setImageResource(icon);
        mark.setImageTintList(android.content.res.ColorStateList.valueOf(PdUi.MUTED));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bg.setColor(0x14FFFFFF);
        bg.setStroke(Math.max(1, PdUi.dp(c, 1)), 0x1AFFFFFF);
        mark.setBackground(bg);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(PdUi.dp(c, 34), PdUi.dp(c, 34));
        lp.setMarginEnd(PdUi.dp(c, 12));
        lp.gravity = Gravity.CENTER_VERTICAL;
        row.addView(mark, 0, lp);
        row.setMinimumHeight(PdUi.dp(c, 64));
        return row;
    }

    private View expansionRow(String name, int appId, String about, boolean installed) {
        // A large system font: "Installed" / "On Steam" go under the name (beside it, the button
        // squeezed "Royalty" into "Roy alty"); the whole row still opens the store page.
        boolean below = PdUi.bigText(c);
        ExpansionDownload dl = ExpansionDownload.get();
        boolean downloading = !installed && dl.running() && dl.appId() == appId;
        boolean canDownload = !installed && !downloading && owned.contains(appId);
        View end;
        if (downloading) {
            progressLabel = PdUi.badge(c, c.getString(R.string.pd_s_downloading, dl.percent()), PdUi.AMBER_TEXT);
            end = below ? null : progressLabel;
        } else if (installed) {
            end = expansionSwitch(name);
        } else if (below) {
            end = null;
        } else if (canDownload) {
            TextView get = PdUi.ghostButton(c, c.getString(R.string.pd_s_download), v -> download(appId, name));
            get.setTextSize(13);
            get.setPadding(PdUi.dp(c, 12), 0, PdUi.dp(c, 12), 0);
            get.setMinHeight(PdUi.dp(c, 44));
            get.setContentDescription(c.getString(R.string.pd_s_download_desc, name));
            end = get;
        } else {
            TextView get = PdUi.ghostButton(c, c.getString(shop()), v -> openStore(appId));
            // A small button inside the row: the row's name keeps the room.
            get.setTextSize(13);
            get.setPadding(PdUi.dp(c, 12), 0, PdUi.dp(c, 12), 0);
            get.setMinHeight(PdUi.dp(c, 44));
            end = get;
        }
        LinearLayout row = PdUi.row(c, name, about, end);
        row.setMinimumHeight(PdUi.dp(c, 64));
        if (below && row.getChildAt(0) instanceof LinearLayout) {
            TextView state = downloading ? progressLabel
                    : installed ? PdUi.badge(c, c.getString(R.string.pd_s_installed), OWNED)
                    : PdUi.text(c, c.getString(canDownload ? R.string.pd_s_download : shop()),
                            13, 700, PdUi.AMBER_TEXT);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
            slp.topMargin = PdUi.dp(c, 6);
            ((LinearLayout) row.getChildAt(0)).addView(state, slp);
        }
        // Which game version it went in for (Lanney, Dec 19); amber when the game has moved on (1.7 under 1.8).
        if (installed && row.getChildAt(0) instanceof LinearLayout) {
            String v = ExpansionVersions.get(data, name);
            if (v != null) {
                boolean old = ExpansionVersions.outOfDate(v, gameVersion);
                TextView ver = PdUi.text(c, old
                                ? c.getString(R.string.pd_s_version_old, ExpansionVersions.minor(v), ExpansionVersions.minor(gameVersion))
                                : c.getString(R.string.pd_s_version, v),
                        12, old ? 700 : 400, old ? PdUi.AMBER_TEXT : PdUi.MUTED);
                LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-2, -2);
                vlp.topMargin = PdUi.dp(c, 4);
                ((LinearLayout) row.getChildAt(0)).addView(ver, vlp);
            }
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
            row.setOnClickListener(v -> {
                if (canDownload) download(appId, name);
                else if (!downloading) openStore(appId);
            });
        }
        return row;
    }

    /**
     * An installed expansion's on/off switch (Lanney, Dec 18). It writes the game's mod list
     * (ModsConfig.xml), so it takes effect the next time the game starts; while the game runs it is
     * locked, since the game rewrites that list when it closes.
     */
    private View expansionSwitch(String name) {
        GameInstance gi = host.instance();
        String id = ModList.expansionId(name);
        File dir = gi == null ? null : new File(gi.getGamePath());
        boolean on = dir == null || id == null || ModList.expansionOn(dir, id);
        com.google.android.material.materialswitch.MaterialSwitch sw = PdUi.toggle(c, on);
        sw.setContentDescription(c.getString(R.string.pd_s_switch_desc, name));
        if (dir == null || id == null) {
            sw.setEnabled(false);
            return sw;
        }
        // While the game runs a tap flips it back and says why (a dark switch would not say anything).
        sw.setOnCheckedChangeListener((b, checked) -> {
            if (com.rimdroid.InstanceShortcuts.isGameRunning(c)) {
                b.setChecked(!checked);
                host.say(c.getString(R.string.pd_s_switch_running));
                return;
            }
            if (!ModList.setExpansionActive(dir, id, checked)) {
                b.setChecked(!checked);
                host.say(c.getString(R.string.pd_s_switch_failed, name), Haptics.ERROR);
                return;
            }
            host.say(c.getString(checked ? R.string.pd_s_switch_on : R.string.pd_s_switch_off, name));
        });
        return sw;
    }

    /** An owned expansion into the game on Home: a few hundred MB, so over mobile data it asks first (L11). */
    private void download(int appId, String name) {
        ExpansionDownload dl = ExpansionDownload.get();
        if (dl.running() || GameUpdate.get().running()) {
            host.say(c.getString(R.string.pd_s_dl_busy), Haptics.WARNING);
            return;
        }
        GameInstance gi = host.instance();
        if (gi == null) return;
        long free = new File(gi.getGamePath()).getUsableSpace();
        if (free >= 0 && free < 1_500_000_000L) {
            host.say(c.getString(R.string.pd_s_dl_no_room, name,
                    android.text.format.Formatter.formatShortFileSize(c, free)), Haptics.WARNING);
            return;
        }
        Haptics.play(host, Haptics.TAP);
        DataGuard.check(host, 600_000_000L, () -> {
            if (!dl.start(host, host.instance(), appId, name)) {
                host.say(c.getString(SteamAccount.isSignedIn(c) || GogAuth.isSignedIn() ? R.string.pd_s_dl_busy : R.string.pd_gu_signed_out),
                        Haptics.WARNING);
                return;
            }
            host.showPage(PremiumActivity.PAGE_STORE);
        });
    }

    /** Signed in to GOG alone: an expansion from Steam would be no use to their game. */
    private boolean gogShop() { return GogAuth.isSignedIn() && !SteamAccount.isSignedIn(c); }

    private int shop() { return gogShop() ? R.string.pd_s_get_gog : R.string.pd_s_get; }

    private void openStore(int appId) {
        ExpansionDownload.shopOpened(c);
        try {
            host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(gogShop()
                    ? "https://www.gog.com/game/rimworld_" + ExpansionDownload.name(appId).toLowerCase(java.util.Locale.ROOT)
                    : "https://store.steampowered.com/app/" + appId + "/")));
        } catch (ActivityNotFoundException e) {
            host.say(c.getString(R.string.pd_s_no_browser), Haptics.ERROR);
        }
    }
}
