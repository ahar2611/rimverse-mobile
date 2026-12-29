package com.rimdroid.premium;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/**
 * Colonies: every save as a card, newest first, the one Home continues ringed in amber. A tap
 * offers back up, save a copy to the phone and delete (which only moves it to Backups).
 */
final class ColoniesPage {

    private final PremiumActivity host;
    private final Context c;
    private LinearLayout list;
    private TextView count;
    private TextView empty;

    ColoniesPage(PremiumActivity host) {
        this.host = host;
        this.c = host;
    }

    View build() {
        boolean port = PdUi.portrait(c);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout title = PdUi.titleRow(c, c.getString(R.string.pd_c_title), "");
        count = (TextView) title.getChildAt(1);
        // "10 saves · synced 22 h ago": in portrait it sits on one line under the title (beside it,
        // two lines pushed the title up and cut its top); in landscape it stays beside the title.
        count.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) count.getLayoutParams();
        if (port) {
            title.setOrientation(LinearLayout.VERTICAL);
            title.setGravity(Gravity.START);
            count.setMaxLines(PdUi.bigText(c) ? 2 : 1);
            clp.setMarginStart(0);
            clp.bottomMargin = 0;
            clp.topMargin = PdUi.dp(c, 2);
            clp.width = -2;
        } else {
            count.setMaxLines(2);
            clp.width = 0;
            clp.weight = 1f;
        }
        count.setLayoutParams(clp);
        // By itself it runs before Play and after the game; this shows how it went, and syncs now.
        TextView cloud = PdUi.ghostButton(c, c.getString(R.string.pd_sync_ask_yes), v -> new SyncSheet(host, this::refresh).show());
        cloud.setTextSize(13);
        cloud.setVisibility(SyncSheet.offered(host) ? View.VISIBLE : View.GONE);
        if (port && PdUi.bigText(c)) {
            // A large system font: beside the title it broke "Colonies" in two; it goes under it.
            header.setOrientation(LinearLayout.VERTICAL);
            header.setGravity(Gravity.START);
            header.addView(title, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
            cl.topMargin = PdUi.dp(c, 8);
            cloud.setMinHeight(PdUi.dp(c, 38));
            header.addView(cloud, cl);
        } else {
            header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
            header.addView(cloud, new LinearLayout.LayoutParams(-2, PdUi.dp(c, 38)));
        }
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));
        if (port && !PdUi.bigText(c)) {
            // Upright the line has the whole width: beside the button "synced 22 h ago" lost its end.
            title.removeView(count);
            root.addView(count);
        }

        FrameLayout body = new FrameLayout(c);
        list = new LinearLayout(c);
        if (port) {
            list.setOrientation(LinearLayout.VERTICAL);
            ScrollView sv = new ScrollView(c);
            sv.setVerticalScrollBarEnabled(false);
            PdUi.fadeV(sv);
            sv.setClipToPadding(false);
            sv.addView(list, new FrameLayout.LayoutParams(-1, -2));
            body.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            list.setOrientation(LinearLayout.HORIZONTAL);
            HorizontalScrollView hs = new HorizontalScrollView(c);
            hs.setHorizontalScrollBarEnabled(false);
            PdUi.fadeH(hs);
            hs.setClipToPadding(false);
            // A few cards stretch to the full width, so they line up with the buttons below.
            hs.setFillViewport(true);
            hs.addView(list, new FrameLayout.LayoutParams(-2, -1));
            body.addView(hs, new FrameLayout.LayoutParams(-1, -1));
        }
        empty = PdUi.text(c, c.getString(R.string.pd_c_empty), 15, 400, PdUi.MUTED);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        body.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, 0, 1f);
        blp.topMargin = PdUi.dp(c, port ? 16 : 18);
        root.addView(body, blp);

        // One height for the whole bar, like every other pair of buttons in the launcher.
        int bh = c.getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        TextView importSave = PdUi.ghostButton(c, c.getString(R.string.pd_c_import), v -> host.pickSaveToImport());
        TextView backups = PdUi.ghostButton(c, c.getString(R.string.pd_c_backups), this::showBackups);
        View play = PdUi.playButton(c, c.getString(R.string.pd_play), v -> host.play());
        ViewGroup bar;
        if (port) {
            // Play takes whatever the two leave, or a line of its own when the labels are long.
            bar = new FitBar(c, bh, importSave, backups, play);
        } else {
            LinearLayout line = new LinearLayout(c);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setBaselineAligned(false);
            line.addView(importSave, new LinearLayout.LayoutParams(-2, bh));
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-2, bh);
            gap.setMarginStart(PdUi.dp(c, 8));
            line.addView(backups, gap);
            line.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    c.getResources().getDimensionPixelSize(R.dimen.pd_play_width), bh);
            plp.setMarginStart(PdUi.dp(c, 10));
            line.addView(play, plp);
            bar = line;
        }
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(-1, -2);
        barLp.topMargin = PdUi.dp(c, 16);
        root.addView(bar, barLp);

        refresh();
        return root;
    }

    void refresh() {
        GameInstance gi = host.instance();
        if (gi == null) return;
        new Thread(() -> {
            List<SaveFiles.Save> saves = SaveFiles.list(gi);
            host.runOnUiThread(() -> fill(saves, null));
            if (!SaveMods.switchedOn() || saves.isEmpty()) return;
            // Then each save's mods against the ones on now: the warnings come in a moment later.
            java.util.Map<File, SaveMods.Check> checks = new java.util.HashMap<>();
            try {
                SaveMods.Now now = new SaveMods.Now(new File(gi.getGamePath()));
                for (SaveFiles.Save s : saves) {
                    SaveMods.Check c = SaveMods.check(now, s);
                    if (c != null && c.differs()) checks.put(s.file, c);
                }
            } catch (Exception e) {
                android.util.Log.w("RimDroid/Colonies", "mod check failed: " + e);
            }
            host.runOnUiThread(() -> {
                if (!checks.isEmpty()) fill(saves, checks);
                ModFixSheet.goOn(host, saves, checks, this::refresh);
            });
        }, "rd-colonies").start();
    }

    private void fill(List<SaveFiles.Save> saves, java.util.Map<File, SaveMods.Check> checks) {
        if (host.isFinishing()) return;
        list.removeAllViews();
        String n = saves.isEmpty() ? "" : c.getResources().getQuantityString(R.plurals.pd_c_count, saves.size(), saves.size());
        // The clouds run by themselves; the only sign of it is when it last caught up.
        long synced = CloudSync.on(c) ? CloudSync.lastSync(host.instance()) : 0;
        if (synced > 0) {
            String when = HomeModel.ago(synced, System.currentTimeMillis()).toLowerCase(java.util.Locale.ROOT);
            n = n.isEmpty() ? c.getString(R.string.pd_c_synced, when) : n + "  ·  " + c.getString(R.string.pd_c_synced, when);
        }
        count.setText(n);
        empty.setVisibility(saves.isEmpty() ? View.VISIBLE : View.GONE);
        boolean port = PdUi.portrait(c);
        long now = System.currentTimeMillis();
        // A tablet on its side: cards keep a card's shape instead of growing to the full height.
        boolean tall = c.getResources().getConfiguration().screenHeightDp > 560;
        // A small phone on its side: narrower cards, so the next one peeks in and shows there's more.
        boolean narrow = c.getResources().getConfiguration().screenWidthDp < 720;
        for (int i = 0; i < saves.size(); i++) {
            View card = card(saves.get(i), i == 0, now, port, checks == null ? null : checks.get(saves.get(i).file));
            LinearLayout.LayoutParams lp = port
                    ? new LinearLayout.LayoutParams(-1, -2)
                    : new LinearLayout.LayoutParams(PdUi.dp(c, narrow ? 200 : 232), tall ? PdUi.dp(c, 340) : -1, 1f);
            if (i > 0) {
                if (port) lp.topMargin = PdUi.dp(c, 10);
                else lp.setMarginStart(PdUi.dp(c, 14));
            }
            list.addView(card, lp);
        }
    }

    private View card(SaveFiles.Save s, boolean latest, long now, boolean port, SaveMods.Check check) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(port ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        card.setBackground(PdUi.pressable(c, GlassLook.plain(c, PdUi.CARD_RADIUS), PdUi.CARD_RADIUS));
        // Drawn over the art too: the edge (amber for the save Home continues) frames the whole card.
        android.graphics.drawable.GradientDrawable edge = PdUi.rounded(0, 0, c, PdUi.CARD_RADIUS);
        edge.setStroke(PdUi.dp(c, latest ? 2 : 1), latest ? PdUi.AMBER : PdUi.GLASS_STROKE);
        card.setForeground(edge);
        card.setClipToOutline(true);
        card.setClickable(true);
        card.setOnClickListener(v -> showActions(v, s));
        // 104 dp tall upright, and taller when a large system font needs it (a set height cut the
        // name and the chip in half).
        if (port) card.setMinimumHeight(PdUi.dp(c, 104));
        boolean big = PdUi.bigText(c);

        ImageView art = new ImageView(c);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        // The save's own picture; the newest save falls back to Home's snapshot; else the tinted glow.
        Bitmap snap = s.art != null ? s.art : latest ? host.heroArt() : null;
        if (snap != null) art.setImageBitmap(snap);
        else art.setImageDrawable(PdUi.colonyArt(c, s.colony));
        card.addView(art, port ? new LinearLayout.LayoutParams(PdUi.dp(c, 104), -1)
                : new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(port ? Gravity.CENTER_VERTICAL : Gravity.TOP);
        texts.setPadding(PdUi.dp(c, 14), PdUi.dp(c, 12), PdUi.dp(c, 14), PdUi.dp(c, 14));
        // Upright a card may grow: a long name takes a second line there instead of losing its end.
        texts.addView(wrapIf(big || port, PdUi.oneLine(PdUi.text(c, s.colony, 16, 700, PdUi.TEXT))));
        // Day, colonists and storyteller (what each is known of); when none, how long ago.
        StringBuilder meta = new StringBuilder();
        if (s.day > 0) meta.append(c.getString(R.string.pd_c_day, s.day));
        if (s.colonists >= 0) sep(meta).append(c.getResources().getQuantityString(R.plurals.pd_c_colonists, s.colonists, s.colonists));
        String first = meta.toString();
        if (s.storyteller != null) sep(meta).append(s.storyteller);
        if (s.colonists < 0 && s.storyteller == null) sep(meta).append(HomeModel.ago(s.savedAt, now));
        TextView m = wrapIf(big || port, PdUi.oneLine(PdUi.text(c, meta, 12.5f, 400, PdUi.MUTED)));
        // Too long for one line: the storyteller gets the second one, without a dot left at a line's end.
        // At the largest system fonts the first part alone takes two: then there are three.
        if (port && s.storyteller != null && !first.isEmpty()
                && m.getPaint().measureText(meta.toString()) > textRoom(c)) {
            m.setText(first + "\n" + s.storyteller);
            m.setMaxLines(3);
        }
        m.setPadding(0, PdUi.dp(c, 5), 0, 0);
        texts.addView(m);
        boolean same = s.namedAfterColony();
        String fileLine = latest ? (same ? c.getString(R.string.pd_c_latest_only) : c.getString(R.string.pd_c_latest, s.fileLabel()))
                : s.fileLabel();
        TextView f = PdUi.oneLine(PdUi.text(c, fileLine, 12, 600, latest ? PdUi.AMBER_TEXT : PdUi.FAINT));
        f.setPadding(0, PdUi.dp(c, 6), 0, 0);
        // Kept (invisible) so every card stays the same height.
        if (same && !latest) f.setVisibility(View.INVISIBLE);
        if (check != null) {
            // The save's mods differ from the ones on now: a small amber chip in the file line's place.
            texts.addView(warning(s, check));
        } else {
            texts.addView(f);
        }
        card.addView(texts, port ? new LinearLayout.LayoutParams(0, -1, 1f) : new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    /** Upright: what the page's margins, the picture and the paddings leave for a card's words. */
    private static int textRoom(Context c) {
        return PdUi.dp(c, c.getResources().getConfiguration().screenWidthDp - 2 * 20 - 104 - 2 * 14);
    }

    /** Two lines before the ellipsis: a long name, or a large system font ("Day 606 · 5 colonists" stays readable). */
    private static TextView wrapIf(boolean big, TextView t) {
        if (big) {
            t.setSingleLine(false);
            t.setMaxLines(2);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        return t;
    }

    private static StringBuilder sep(StringBuilder sb) {
        if (sb.length() > 0) sb.append("  ·  ");
        return sb;
    }

    private View warning(SaveFiles.Save s, SaveMods.Check check) {
        String label;
        if (!check.missing.isEmpty())
            label = c.getResources().getQuantityString(R.plurals.pd_mf_missing, check.missing.size(), check.missing.size());
        else if (!check.extra.isEmpty())
            label = c.getResources().getQuantityString(R.plurals.pd_mf_extra, check.extra.size(), check.extra.size());
        else label = c.getString(R.string.pd_mf_order);
        LinearLayout chip = new LinearLayout(c);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(PdUi.dp(c, 10), 0, PdUi.dp(c, 12), 0);
        chip.setBackground(PdUi.pressable(c, PdUi.rounded((PdUi.AMBER & 0x00FFFFFF) | 0x29000000, 0, c, 100), 100));
        ImageView icon = new ImageView(c);
        icon.setImageResource(R.drawable.ic_pd_warning);
        icon.setColorFilter(PdUi.AMBER_TEXT);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        chip.addView(icon, new LinearLayout.LayoutParams(PdUi.dp(c, 14), PdUi.dp(c, 14)));
        TextView t = PdUi.lines(PdUi.text(c, label, 12, 600, PdUi.AMBER_TEXT), 2);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.setMarginStart(PdUi.dp(c, 6));
        chip.addView(t, tlp);
        chip.setContentDescription(label);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setOnClickListener(v -> new ModFixSheet(host, s, check, () -> refresh()).show());
        // The chip is 32 dp to look at; the space around it on the card still takes the tap.
        // At least 32 dp; taller when a large system font needs the room.
        chip.setMinimumHeight(PdUi.dp(c, 32));
        chip.setPadding(PdUi.dp(c, 10), PdUi.dp(c, 4), PdUi.dp(c, 12), PdUi.dp(c, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = PdUi.dp(c, 6);
        chip.setLayoutParams(lp);
        return chip;
    }

    private void showActions(View anchor, SaveFiles.Save s) {
        GameInstance gi = host.instance();
        if (gi == null) return;
        // The title names the save, so it's clear which card the menu is for.
        new Sheet(host, s.namedAfterColony() ? s.colony : s.colony + "  ·  " + s.fileLabel())
                .item(R.drawable.ic_pd_play, c.getString(R.string.pd_c_play_this),
                        () -> host.play(s.file.getName().replaceFirst("\\.rws$", ""), false))
                .item(R.drawable.ic_pd_s_archive, c.getString(R.string.pd_c_back_up), () -> new Thread(() -> {
                    File copy = SaveFiles.backUp(gi, s.file);
                    host.runOnUiThread(() -> toast(copy != null ? R.string.pd_c_backed_up : R.string.pd_c_failed));
                }, "rd-backup").start())
                .item(R.drawable.ic_pd_s_download, c.getString(R.string.pd_c_export), () -> host.exportSave(s.file))
                .danger(c.getString(R.string.pd_c_delete), () -> confirmDelete(gi, s))
                .show();
    }

    /**
     * Delete: the save moves to Backups. Signed in to Steam or GOG, it can also go from the cloud,
     * otherwise the next sync would bring it back (sync itself never deletes anything).
     */
    private void confirmDelete(GameInstance gi, SaveFiles.Save s) {
        // Several saves can share a colony name: the question names the file and the day too.
        String which = s.namedAfterColony() ? s.colony : s.colony + ", " + s.fileLabel();
        Sheet sheet = new Sheet(host, s.day > 0
                ? c.getString(R.string.pd_c_delete_title_day, which, s.day)
                : c.getString(R.string.pd_c_delete_title, which));
        sheet.icon(R.drawable.ic_pd_s_trash, Sheet.TINT_WARN);
        boolean gog = CloudSync.gog(c);
        if (!SteamAccount.isSignedIn(c) && !gog) {
            sheet.message(c.getString(R.string.pd_c_delete_meta))
                    .confirm(c.getString(R.string.pd_c_delete), true, () -> delete(gi, s, false))
                    .show();
            return;
        }
        String meta = c.getString(gog ? R.string.pd_c_delete_gog_meta : R.string.pd_c_delete_cloud_meta);
        // Signed in to both, it goes from both, and the question says so.
        if (gog && SteamAccount.isSignedIn(c)) meta = meta.replace("GOG", "Steam Cloud + GOG");
        sheet.message(meta)
                .item(R.drawable.ic_pd_s_trash, c.getString(R.string.pd_c_delete_here), () -> delete(gi, s, false))
                .danger(c.getString(R.string.pd_c_delete_everywhere), () -> delete(gi, s, true))
                .show();
    }

    private void delete(GameInstance gi, SaveFiles.Save s, boolean cloudToo) {
        String name = s.file.getName();
        boolean gog = CloudSync.gog(c);
        new Thread(() -> {
            boolean ok = SaveFiles.remove(gi, s.file);
            boolean cloud = ok && cloudToo && CloudSync.deleteFromCloud(host.getApplicationContext(), gi, name, 20_000, 120_000);
            host.runOnUiThread(() -> {
                toast(!ok ? R.string.pd_c_failed
                        : !cloudToo ? R.string.pd_c_deleted
                        : cloud ? (gog ? R.string.pd_c_deleted_gog : R.string.pd_c_deleted_everywhere)
                        : gog ? R.string.pd_c_gog_delete_failed : R.string.pd_c_cloud_delete_failed);
                refresh();
                host.refreshHome();
            });
        }, "rd-delete").start();
    }

    private void showBackups(View anchor) {
        GameInstance gi = host.instance();
        if (gi == null) return;
        new Thread(() -> {
            List<File> backups = SaveFiles.backups(gi);
            host.runOnUiThread(() -> {
                if (backups.isEmpty()) { toast(R.string.pd_c_no_backups); return; }
                Sheet sheet = new Sheet(host, c.getString(R.string.pd_c_backups)).icon(R.drawable.ic_pd_s_restore, Sheet.TINT_AMBER)
                        .message(c.getString(R.string.pd_c_backups_meta));
                DateFormat df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
                for (File b : backups) {
                    String n = b.getName();
                    int dot = n.indexOf(" · ");
                    String name = dot > 0 ? n.substring(0, dot) : n.replace(".rws", "");
                    String from = SaveFiles.keptFrom(b);
                    if (from != null) name = c.getString(SaveFiles.FROM_CLOUD.equals(from) ? R.string.pd_c_kept_cloud
                            : SaveFiles.FROM_GOG.equals(from) ? R.string.pd_c_kept_gog
                            : SaveFiles.FROM_MODS.equals(from) ? R.string.pd_c_kept_mods : R.string.pd_c_kept_phone, name);
                    sheet.item(R.drawable.ic_pd_s_save, name + "  ·  " + df.format(new Date(b.lastModified())), () -> {
                        if (AtWork.closing(host)) return;
                        AtWork.files("rd-restore", () -> {
                            File back = SaveFiles.restore(gi, b);
                            host.runOnUiThread(() -> {
                                if (back == null) toast(R.string.pd_c_failed);
                                else host.say(c.getString(R.string.pd_c_restored, back.getName().replace(".rws", "")), Haptics.SUCCESS);
                                refresh();
                                host.refreshHome();
                            });
                        });
                    });
                }
                sheet.show();
            });
        }, "rd-backups").start();
    }

    private void toast(int res) {
        host.say(c.getString(res), res == R.string.pd_c_failed || res == R.string.pd_c_cloud_delete_failed ? Haptics.ERROR
                : res == R.string.pd_c_no_backups ? -1 : Haptics.SUCCESS);
    }
}
