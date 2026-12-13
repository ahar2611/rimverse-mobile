package com.rimdroid.premium;

import android.content.Context;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rimdroid.InstanceShortcuts;
import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.game.TextureCache;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Settings › Storage (L7): what RimWorld takes on the phone, split by part, and two safe ways to
 * free space (caches; backups past the newest two of each colony). Saves, mods and the game itself
 * are never removed from here.
 */
final class StoragePage {
    private static final String[] PARTS = {StorageScan.GAME, StorageScan.EXPANSIONS, StorageScan.MODS,
            StorageScan.SAVES, StorageScan.BACKUPS, StorageScan.LOGS, StorageScan.CACHES, StorageScan.APP};
    private static final int[] COLORS = {0xFFF3EFE6, 0xFFE8C95A, 0xFF5FB3B8, 0xFF8FD28A, 0xFF9B7FD1, 0xFF7CC4E8, 0xFFE8A07A, 0xFFA8A196};
    private static final int[] LABELS = {R.string.pd_st_game, R.string.pd_st_expansions, R.string.pd_st_mods,
            R.string.pd_st_saves, R.string.pd_st_backups, R.string.pd_st_logs, R.string.pd_st_caches, R.string.pd_st_app};

    private final PremiumActivity host;
    private final Context c;
    private FrameLayout usage;
    private LinearLayout actions;
    private StorageScan.Result result;

    StoragePage(PremiumActivity host) {
        this.host = host;
        this.c = host;
    }

    View build() {
        boolean port = PdUi.portrait(c);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(header());

        usage = new FrameLayout(c);
        usage.setBackground(PdUi.card(c));
        usage.setPadding(PdUi.dp(c, 16), PdUi.dp(c, 14), PdUi.dp(c, 16), PdUi.dp(c, 12));
        TextView wait = PdUi.text(c, c.getString(R.string.pd_st_measuring), 13, 400, PdUi.MUTED);
        usage.addView(wait);

        actions = new LinearLayout(c);
        actions.setOrientation(LinearLayout.VERTICAL);

        LinearLayout body = new LinearLayout(c);
        body.setOrientation(port ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        body.setBaselineAligned(false);
        if (port) {
            body.addView(usage, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
            alp.topMargin = PdUi.dp(c, 22);
            body.addView(actions, alp);
        } else {
            body.addView(usage, new LinearLayout.LayoutParams(0, -2, 1.1f));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, -2, 1f);
            alp.setMarginStart(PdUi.dp(c, 18));
            body.addView(actions, alp);
        }
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setVerticalFadingEdgeEnabled(true);
        sv.setFadingEdgeLength(PdUi.dp(c, 24));
        sv.addView(body, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
        slp.topMargin = PdUi.dp(c, port ? 16 : 18);
        root.addView(sv, slp);

        fillActions();
        rescan();
        return root;
    }

    /** "Settings ›" (back) beside the page title. */
    private View header() {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = PdUi.text(c, c.getString(R.string.pd_st_back), 14, 500, PdUi.MUTED);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setMinHeight(PdUi.dp(c, 44));
        back.setPadding(0, 0, PdUi.dp(c, 8), 0);
        back.setContentDescription(c.getString(R.string.pd_st_back_a11y));
        back.setOnClickListener(v -> host.showPage(PremiumActivity.PAGE_SETTINGS));
        row.addView(back);
        TextView t = PdUi.text(c, R.style.PdText_Title, c.getString(R.string.pd_st_title));
        t.setAccessibilityHeading(true);
        row.addView(t);
        return row;
    }

    private void rescan() {
        GameInstance gi = host.instance();
        if (gi == null) return;
        Context app = c.getApplicationContext();
        new Thread(() -> {
            StorageScan.Result r = StorageScan.scan(app, gi);
            host.runOnUiThread(() -> {
                if (host.isFinishing() || !usage.isAttachedToWindow()) return;
                result = r;
                fillUsage();
                fillActions();
            });
        }, "rd-storage").start();
    }

    private String size(long bytes) { return Formatter.formatShortFileSize(c, bytes); }

    private void fillUsage() {
        usage.removeAllViews();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);

        // The total, with "used by RimWorld · 209 GB free on phone" under it (beside it, the line
        // wrapped on phones and its second line was cut).
        col.addView(PdUi.text(c, size(result.total), 22, 800, PdUi.TEXT));
        TextView meta = PdUi.text(c, c.getString(R.string.pd_st_used, size(result.freeOnDevice)), 12, 400, PdUi.MUTED);
        meta.setMaxLines(2);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
        mlp.topMargin = PdUi.dp(c, 2);
        col.addView(meta, mlp);

        // The split as one bar: a thin gap between parts, rounded ends.
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(PdUi.rounded(0x14FFFFFF, 0, c, 5));
        bar.setClipToOutline(true);
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, PdUi.dp(c, 10));
        blp.topMargin = PdUi.dp(c, 10);
        blp.bottomMargin = PdUi.dp(c, 6);
        long total = Math.max(1, result.total);
        boolean first = true;
        for (int i = 0; i < PARTS.length; i++) {
            long v = part(PARTS[i]);
            if (v <= 0) continue;
            View seg = new View(c);
            seg.setBackgroundColor(COLORS[i]);
            // A part too small to see still shows as a sliver.
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, Math.max(0.006f, v / (float) total));
            if (!first) lp.setMarginStart(PdUi.dp(c, 2));
            first = false;
            bar.addView(seg, lp);
        }
        col.addView(bar, blp);

        for (int i = 0; i < PARTS.length; i++) {
            LinearLayout r = new LinearLayout(c);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(PdUi.dp(c, 28));
            View dot = new View(c);
            dot.setBackground(PdUi.rounded(COLORS[i], 0, c, 4));
            r.addView(dot, new LinearLayout.LayoutParams(PdUi.dp(c, 8), PdUi.dp(c, 8)));
            TextView name = PdUi.text(c, c.getString(LABELS[i]), 13, 500, PdUi.TEXT);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, -2, 1f);
            nlp.setMarginStart(PdUi.dp(c, 10));
            r.addView(name, nlp);
            r.addView(PdUi.text(c, size(part(PARTS[i])), 12.5f, 400, PdUi.MUTED));
            col.addView(r);
        }
        usage.addView(col);
    }

    private long part(String key) {
        Long v = result == null ? null : result.parts.get(key);
        return v == null ? 0 : v;
    }

    private void fillActions() {
        actions.removeAllViews();
        actions.addView(PdUi.section(c, c.getString(R.string.pd_st_free_up)));
        LinearLayout g = PdUi.group(c);

        String cacheSub = result == null ? null : result.cacheBytes > 0
                ? c.getString(R.string.pd_st_cache_meta, size(result.cacheBytes)) : c.getString(R.string.pd_st_nothing);
        TextView clear = button(R.string.pd_st_clear, v -> askCaches());
        clear.setEnabled(result != null && result.cacheBytes > 0);
        clear.setAlpha(clear.isEnabled() ? 1f : 0.45f);
        PdUi.addRow(g, PdUi.row(c, c.getString(R.string.pd_st_cache), cacheSub, clear));

        int n = result == null ? 0 : result.oldBackups.size();
        String backupSub = result == null ? null : n > 0
                ? c.getResources().getQuantityString(R.plurals.pd_st_backups_meta, n, n, size(result.oldBackupBytes), StorageScan.KEEP_PER_SAVE)
                : c.getString(R.string.pd_st_nothing);
        TextView review = button(R.string.pd_st_review, v -> askBackups());
        review.setEnabled(n > 0);
        review.setAlpha(n > 0 ? 1f : 0.45f);
        PdUi.addRow(g, PdUi.row(c, c.getString(R.string.pd_st_backups_old), backupSub, review));
        actions.addView(g, new LinearLayout.LayoutParams(-1, -2));

        TextView note = PdUi.text(c, c.getString(R.string.pd_st_safe), 11.5f, 400, 0x80F4F1EA);
        note.setPadding(PdUi.dp(c, 8), PdUi.dp(c, 8), PdUi.dp(c, 8), 0);
        actions.addView(note);

        // For everyone (Lanney, Dec 13): broken game files get the tested build back, saves and mods kept.
        if (host.instance() != null) {
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
            slp.topMargin = PdUi.dp(c, 14);
            actions.addView(PdUi.section(c, c.getString(R.string.pd_st_fix)), slp);
            LinearLayout fg = PdUi.group(c);
            String build = GameBuildText.name(c, com.rimdroid.GameBuilds.cached(c).tested);
            TextView reinstall = button(R.string.pd_st_reinstall, v -> askReinstall(build));
            PdUi.addRow(fg, PdUi.row(c, c.getString(R.string.pd_dev_repair), c.getString(R.string.pd_dev_repair_meta, build), reinstall));
            actions.addView(fg, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private void askReinstall(String build) {
        new Sheet(host, c.getString(R.string.pd_st_reinstall_title)).icon(R.drawable.ic_pd_s_restore, Sheet.TINT_INFO)
                .message(c.getString(R.string.pd_st_reinstall_meta, build))
                .confirm(c.getString(R.string.pd_st_reinstall), false, host::repairGame)
                .show();
    }

    private TextView button(int label, View.OnClickListener l) {
        TextView b = PdUi.ghostButton(c, c.getString(label), l);
        b.setTextSize(13);
        b.setLayoutParams(new LinearLayout.LayoutParams(-2, PdUi.dp(c, 38)));
        return b;
    }

    private void askCaches() {
        GameInstance gi = host.instance();
        if (gi == null || result == null) return;
        if (InstanceShortcuts.isGameRunning(c)) { host.say(c.getString(R.string.pd_st_close_game), Haptics.WARNING); return; }
        if (com.rimdroid.DownloadKeepAliveService.running()) { host.say(c.getString(R.string.pd_st_wait_download), Haptics.WARNING); return; }
        List<String[]> rows = new ArrayList<>();
        long tex = StorageScan.size(TextureCache.dir(gi));
        long other = Math.max(0, result.cacheBytes - tex);
        if (tex > 0) rows.add(new String[]{c.getString(R.string.pd_st_cache_textures), size(tex)});
        if (other > 0) rows.add(new String[]{c.getString(R.string.pd_st_cache_app), size(other)});
        new Sheet(host, c.getString(R.string.pd_st_cache_q, size(result.cacheBytes)))
                .icon(R.drawable.ic_pd_s_sparkle, Sheet.TINT_AMBER)
                .message(c.getString(R.string.pd_st_cache_q_meta))
                .content(list(rows))
                .confirm(c.getString(R.string.pd_st_clear), true, () -> {
                    Context app = c.getApplicationContext();
                    new Thread(() -> {
                        long freed = InstanceShortcuts.isGameRunning(app) ? 0 : StorageScan.clearCaches(app, gi);
                        host.runOnUiThread(() -> done(freed));
                    }, "rd-storage-clear").start();
                })
                .show();
    }

    private void askBackups() {
        GameInstance gi = host.instance();
        if (gi == null || result == null || result.oldBackups.isEmpty()) return;
        List<File> files = new ArrayList<>(result.oldBackups);
        List<String[]> rows = new ArrayList<>();
        SimpleDateFormat day = new SimpleDateFormat("MMM d", Locale.getDefault());
        for (File f : files) {
            String n = f.getName();
            int dot = n.indexOf(" · ");
            String base = dot > 0 ? n.substring(0, dot) : n.replaceFirst("\\.rws$", "");
            rows.add(new String[]{c.getString(R.string.pd_st_backup_row, base, day.format(new Date(f.lastModified()))),
                    size(f.length())});
        }
        int n = files.size();
        new Sheet(host, c.getResources().getQuantityString(R.plurals.pd_st_backups_q, n, n))
                .icon(R.drawable.ic_pd_s_archive, Sheet.TINT_WARN)
                .message(c.getResources().getQuantityString(R.plurals.pd_st_backups_q_meta,
                        StorageScan.KEEP_PER_SAVE, StorageScan.KEEP_PER_SAVE))
                .content(list(rows))
                .confirm(c.getString(R.string.pd_st_delete), true, () -> new Thread(() -> {
                    long freed = StorageScan.deleteBackups(gi, files);
                    host.runOnUiThread(() -> done(freed));
                }, "rd-storage-backups").start())
                .show();
    }

    private void done(long freed) {
        if (host.isFinishing()) return;
        host.say(freed > 0 ? c.getString(R.string.pd_st_freed, size(freed)) : c.getString(R.string.pd_st_freed_none),
                freed > 0 ? Haptics.SUCCESS : -1);
        if (usage.isAttachedToWindow()) rescan();
    }

    /** Name and size rows for a question sheet. */
    private View list(List<String[]> rows) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(PdUi.dp(c, 20), 0, PdUi.dp(c, 20), PdUi.dp(c, 6));
        for (String[] r : rows) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(PdUi.dp(c, 36));
            TextView name = PdUi.oneLine(PdUi.text(c, r[0], 14, 400, PdUi.TEXT));
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView sz = PdUi.text(c, r[1], 12.5f, 400, PdUi.MUTED);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginStart(PdUi.dp(c, 10));
            row.addView(sz, lp);
            col.addView(row);
        }
        return col;
    }
}
