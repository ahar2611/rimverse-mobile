package com.rimdroid.premium;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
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
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView cloud = PdUi.ghostButton(c, c.getString(R.string.pd_c_cloud), v -> host.openClassic("cloud_saves"));
        cloud.setTextSize(13);
        cloud.setBackground(PdUi.pressable(c, PdUi.rounded(PdUi.GLASS, PdUi.GLASS_STROKE, c, 100), 100));
        header.addView(cloud, new LinearLayout.LayoutParams(-2, PdUi.dp(c, 38)));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout body = new FrameLayout(c);
        list = new LinearLayout(c);
        if (port) {
            list.setOrientation(LinearLayout.VERTICAL);
            ScrollView sv = new ScrollView(c);
            sv.setVerticalScrollBarEnabled(false);
            sv.setClipToPadding(false);
            sv.addView(list, new FrameLayout.LayoutParams(-1, -2));
            body.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            list.setOrientation(LinearLayout.HORIZONTAL);
            HorizontalScrollView hs = new HorizontalScrollView(c);
            hs.setHorizontalScrollBarEnabled(false);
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

        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(PdUi.ghostButton(c, c.getString(R.string.pd_c_import), v -> host.pickSaveToImport()),
                new LinearLayout.LayoutParams(-2, PdUi.dp(c, 44)));
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-2, PdUi.dp(c, 44));
        gap.setMarginStart(PdUi.dp(c, 8));
        bar.addView(PdUi.ghostButton(c, c.getString(R.string.pd_c_backups), this::showBackups), gap);
        bar.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                port ? PdUi.dp(c, 140) : c.getResources().getDimensionPixelSize(R.dimen.pd_play_width),
                c.getResources().getDimensionPixelSize(R.dimen.pd_play_height));
        plp.setMarginStart(PdUi.dp(c, 10));
        bar.addView(PdUi.primaryButton(c, c.getString(R.string.pd_play), v -> host.play()), plp);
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
            host.runOnUiThread(() -> fill(saves));
        }, "rd-colonies").start();
    }

    private void fill(List<SaveFiles.Save> saves) {
        if (host.isFinishing()) return;
        list.removeAllViews();
        count.setText(saves.isEmpty() ? "" : c.getResources().getQuantityString(R.plurals.pd_c_count, saves.size(), saves.size()));
        empty.setVisibility(saves.isEmpty() ? View.VISIBLE : View.GONE);
        boolean port = PdUi.portrait(c);
        long now = System.currentTimeMillis();
        for (int i = 0; i < saves.size(); i++) {
            View card = card(saves.get(i), i == 0, now, port);
            LinearLayout.LayoutParams lp = port
                    ? new LinearLayout.LayoutParams(-1, PdUi.dp(c, 104))
                    : new LinearLayout.LayoutParams(PdUi.dp(c, 232), -1, 1f);
            if (i > 0) {
                if (port) lp.topMargin = PdUi.dp(c, 10);
                else lp.setMarginStart(PdUi.dp(c, 14));
            }
            list.addView(card, lp);
        }
    }

    private View card(SaveFiles.Save s, boolean latest, long now, boolean port) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(port ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        card.setBackground(PdUi.pressable(c, PdUi.rounded(PdUi.GLASS, 0, c, 20), 20));
        // Drawn over the art too: the edge (amber for the save Home continues) frames the whole card.
        android.graphics.drawable.GradientDrawable edge = PdUi.rounded(0, 0, c, 20);
        edge.setStroke(PdUi.dp(c, latest ? 2 : 1), latest ? PdUi.AMBER : PdUi.GLASS_STROKE);
        card.setForeground(edge);
        card.setClipToOutline(true);
        card.setClickable(true);
        card.setOnClickListener(v -> showActions(v, s));

        ImageView art = new ImageView(c);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap snap = latest ? host.heroArt() : null;
        if (snap != null) art.setImageBitmap(snap);
        else art.setImageDrawable(PdUi.colonyArt(c, s.colony));
        card.addView(art, port ? new LinearLayout.LayoutParams(PdUi.dp(c, 104), -1)
                : new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(port ? Gravity.CENTER_VERTICAL : Gravity.TOP);
        texts.setPadding(PdUi.dp(c, 14), PdUi.dp(c, 12), PdUi.dp(c, 14), PdUi.dp(c, 14));
        texts.addView(PdUi.oneLine(PdUi.text(c, s.colony, 16, 700, PdUi.TEXT)));
        StringBuilder meta = new StringBuilder();
        if (s.day > 0) meta.append(c.getString(R.string.pd_c_day, s.day)).append("  ·  ");
        meta.append(HomeModel.ago(s.savedAt, now));
        TextView m = PdUi.oneLine(PdUi.text(c, meta, 12.5f, 400, PdUi.MUTED));
        m.setPadding(0, PdUi.dp(c, 5), 0, 0);
        texts.addView(m);
        TextView f = PdUi.oneLine(PdUi.text(c, latest ? c.getString(R.string.pd_c_latest, s.fileLabel()) : s.fileLabel(),
                12, 600, latest ? PdUi.AMBER_TEXT : PdUi.FAINT));
        f.setPadding(0, PdUi.dp(c, 6), 0, 0);
        texts.addView(f);
        card.addView(texts, port ? new LinearLayout.LayoutParams(0, -1, 1f) : new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private void showActions(View anchor, SaveFiles.Save s) {
        PopupMenu menu = new PopupMenu(c, anchor, Gravity.END);
        menu.getMenu().add(0, 1, 0, R.string.pd_c_back_up);
        menu.getMenu().add(0, 2, 1, R.string.pd_c_export);
        menu.getMenu().add(0, 3, 2, R.string.pd_c_delete);
        menu.setOnMenuItemClickListener(item -> {
            GameInstance gi = host.instance();
            if (gi == null) return true;
            switch (item.getItemId()) {
                case 1:
                    new Thread(() -> {
                        File copy = SaveFiles.backUp(gi, s.file);
                        host.runOnUiThread(() -> toast(copy != null ? R.string.pd_c_backed_up : R.string.pd_c_failed));
                    }, "rd-backup").start();
                    break;
                case 2:
                    host.exportSave(s.file);
                    break;
                default:
                    new MaterialAlertDialogBuilder(c)
                            .setTitle(c.getString(R.string.pd_c_delete_title, s.colony))
                            .setMessage(R.string.pd_c_delete_meta)
                            .setPositiveButton(R.string.pd_c_delete, (d, w) -> new Thread(() -> {
                                boolean ok = SaveFiles.remove(gi, s.file);
                                host.runOnUiThread(() -> {
                                    toast(ok ? R.string.pd_c_deleted : R.string.pd_c_failed);
                                    refresh();
                                    host.refreshHome();
                                });
                            }, "rd-delete").start())
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
            }
            return true;
        });
        menu.show();
    }

    private void showBackups(View anchor) {
        GameInstance gi = host.instance();
        if (gi == null) return;
        new Thread(() -> {
            List<File> backups = SaveFiles.backups(gi);
            host.runOnUiThread(() -> {
                if (backups.isEmpty()) { toast(R.string.pd_c_no_backups); return; }
                PopupMenu menu = new PopupMenu(c, anchor, Gravity.START);
                DateFormat df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
                for (int i = 0; i < backups.size(); i++) {
                    File b = backups.get(i);
                    String n = b.getName();
                    int dot = n.indexOf(" · ");
                    String name = dot > 0 ? n.substring(0, dot) : n.replace(".rws", "");
                    menu.getMenu().add(0, i, i, name + "  ·  " + df.format(new Date(b.lastModified())));
                }
                menu.setOnMenuItemClickListener(item -> {
                    File b = backups.get(item.getItemId());
                    new Thread(() -> {
                        File back = SaveFiles.restore(gi, b);
                        host.runOnUiThread(() -> {
                            if (back == null) toast(R.string.pd_c_failed);
                            else Toast.makeText(c, c.getString(R.string.pd_c_restored,
                                    back.getName().replace(".rws", "")), Toast.LENGTH_SHORT).show();
                            refresh();
                            host.refreshHome();
                        });
                    }, "rd-restore").start();
                    return true;
                });
                menu.show();
            });
        }, "rd-backups").start();
    }

    private void toast(int res) {
        Toast.makeText(c, res, Toast.LENGTH_SHORT).show();
    }
}
