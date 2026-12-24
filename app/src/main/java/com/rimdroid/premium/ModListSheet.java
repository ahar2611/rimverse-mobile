package com.rimdroid.premium;

import android.content.Context;
import android.graphics.Outline;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.Haptics;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A shared mod list, opened (L13): each mod with its picture, its phone badge and whether it is
 * here already, will download, stays off (clashes with the touch UI) or isn't on the Workshop.
 * Nothing changes until "Get these mods": then the missing ones download (they switch on as they
 * arrive) and the list's load order is set ({@link ModListLink#settle}). The player's other mods stay on.
 */
final class ModListSheet {
    private final PremiumActivity host;
    private final Context c;
    private final List<ModListLink.Entry> list;
    private final Runnable after;

    private static final int HERE_ON = 0, HERE_OFF = 1, DOWNLOAD = 2, STAYS_OFF = 3, NOT_WORKSHOP = 4, GONE = 5;
    private Sheet sheet;

    /** What one line is on this phone. */
    private static final class Line {
        final ModListLink.Entry entry;
        int state;
        String name;
        ModList.Mod mod;
        ModNotes.Note note;
        TextView title, end;
        ImageView picture;
        View open;   // the open-on-Workshop button, null when the mod has no Workshop page
        Line(ModListLink.Entry e) { entry = e; }
    }

    ModListSheet(PremiumActivity host, List<ModListLink.Entry> list, Runnable after) {
        this.host = host;
        this.c = host;
        this.list = list;
        this.after = after;
    }

    void show() {
        GameInstance gi = host.instance();
        if (gi == null) return;
        File dir = new File(gi.getGamePath());
        Context app = c.getApplicationContext();
        new Thread(() -> {
            List<ModList.Mod> installed = ModList.installed(dir);
            List<String> loaded = ModList.loadedOrder(dir);
            ModNotes.Notes notes = ModNotes.load(app);
            Map<String, PhoneVotes.Vote> votes = PhoneVotes.switchedOn() ? PhoneVotes.cached(app) : new HashMap<>();
            List<Line> lines = new ArrayList<>();
            for (ModListLink.Entry e : list) {
                Line l = new Line(e);
                l.mod = ModListLink.find(e, installed);
                String ws = e.workshop() ? String.valueOf(e.workshopId)
                        : l.mod != null && ModListLink.workshopId(l.mod) > 0 ? String.valueOf(ModListLink.workshopId(l.mod)) : null;
                l.note = notes == null ? null : notes.find(ws, l.mod != null ? l.mod.packageId : null);
                l.name = l.mod != null ? l.mod.name : !e.name.isEmpty() ? e.name : c.getString(R.string.pd_ml_workshop_mod, e.workshopId);
                if (l.note != null && l.note.conflict()) l.state = STAYS_OFF;
                else if (l.mod != null) l.state = loaded != null && loaded.contains(l.mod.packageId.toLowerCase(java.util.Locale.ROOT)) ? HERE_ON : HERE_OFF;
                else l.state = e.workshop() ? DOWNLOAD : NOT_WORKSHOP;
                lines.add(l);
            }
            host.runOnUiThread(() -> { if (!host.isFinishing()) show(lines, notes, votes); });
            fillFromWorkshop(lines);
        }, "rd-mod-list").start();
    }

    private void show(List<Line> lines, ModNotes.Notes notes, Map<String, PhoneVotes.Vote> votes) {
        LinearLayout rows = new LinearLayout(c);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(PdUi.dp(c, 20), 0, PdUi.dp(c, 20), PdUi.dp(c, 6));
        for (Line l : lines) rows.addView(row(l, notes, votes));

        String meta = meta(lines);
        sheet = new Sheet(host, c.getResources().getQuantityString(R.plurals.pd_ml_title, lines.size(), lines.size()))
                .icon(R.drawable.ic_pd_s_share, Sheet.TINT_AMBER)
                .message(meta)
                .content(rows)
                .cancelLabel(c.getString(R.string.pd_ms_not_now))
                .confirm(c.getString(R.string.pd_ml_get), false, () -> getThem(lines));
        sheet.show();
    }

    private String meta(List<Line> lines) {
        int here = 0, get = 0;
        for (Line l : lines) {
            if (l.state == HERE_ON || l.state == HERE_OFF) here++;
            if (l.state == DOWNLOAD) get++;
        }
        return c.getString(R.string.pd_ml_meta, here, get);
    }

    private View row(Line l, ModNotes.Notes notes, Map<String, PhoneVotes.Vote> votes) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(PdUi.dp(c, 60));
        r.setPadding(0, PdUi.dp(c, 6), 0, PdUi.dp(c, 6));

        // The Workshop picture, its corners rounded like the tiles around it.
        ImageView pic = new ImageView(c);
        pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pic.setBackground(PdUi.rounded(0x14FFFFFF, 0, c, 10));
        pic.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), PdUi.dp(c, 10));
            }
        });
        pic.setClipToOutline(true);
        pic.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        l.picture = pic;
        r.addView(pic, new LinearLayout.LayoutParams(PdUi.dp(c, 44), PdUi.dp(c, 44)));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = PdUi.text(c, l.name, 14.5f, 500, l.state == NOT_WORKSHOP || l.state == STAYS_OFF ? PdUi.MUTED : PdUi.TEXT);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        l.title = t;
        texts.addView(t);
        // One line of small labels: how it does on phones, then what Rimverse covers.
        String ws = l.entry.workshop() ? String.valueOf(l.entry.workshopId) : null;
        boolean ours = notes != null && notes.tested(ws);
        PhoneVotes.Vote vote = ws == null ? null : votes.get(ws);
        String voteText = ws == null ? null : PhoneVotes.badge(c, vote, ours);
        String noteText = ModNotes.badge(c, l.note);
        if (voteText != null || noteText != null) {
            // Each badge stays on one line; the second moves under the first when they don't fit side by side.
            FlowRow badges = new FlowRow(c, PdUi.dp(c, 6), PdUi.dp(c, 4));
            if (voteText != null) badges.addView(PdUi.oneLine(PdUi.badge(c, voteText, PhoneVotes.color(vote, ours))));
            if (noteText != null) badges.addView(PdUi.oneLine(PdUi.badge(c, noteText, ModNotes.color(l.note))));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.topMargin = PdUi.dp(c, 5);
            texts.addView(badges, blp);
        }
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.setMarginStart(PdUi.dp(c, 12));
        r.addView(texts, tlp);

        int label, color;
        switch (l.state) {
            case HERE_ON: label = R.string.pd_ml_on; color = PdUi.OK; break;
            case HERE_OFF: label = R.string.pd_mf_turns_on; color = PdUi.OK; break;
            case DOWNLOAD: label = R.string.pd_ml_downloads; color = PdUi.TEXT; break;
            case STAYS_OFF: label = R.string.pd_ml_stays_off; color = PdUi.WARN; break;
            default: label = R.string.pd_ml_not_workshop; color = PdUi.MUTED; break;
        }
        TextView end = PdUi.text(c, c.getString(label), 12.5f, 600, color);
        // At the largest system fonts a label beside the name leaves it too little room (a name broken
        // inside a word, "Works…" on a badge): there it stands under the name.
        boolean under = c.getResources().getConfiguration().fontScale >= 1.5f;
        end.setGravity(under ? Gravity.START : Gravity.END);
        if (!under) end.setMaxWidth(PdUi.dp(c, 110));
        // Short labels: never split inside a word ("Downloa ds") at a large system font.
        PdUi.capScale(end, 12.5f, 1.3f);
        end.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        l.end = end;
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-2, -2);
        if (under) {
            elp.topMargin = PdUi.dp(c, 2);
            texts.addView(end, 1, elp);
        } else {
            elp.setMarginStart(PdUi.dp(c, 10));
            r.addView(end, elp);
        }

        // Open this mod on the Workshop (our own page, or Steam's when Settings says so). Rows with no
        // Workshop page keep the same gap, so the state labels stay in one column.
        long wsId = l.entry.workshop() ? l.entry.workshopId : l.mod != null ? ModListLink.workshopId(l.mod) : 0;
        View open;
        if (wsId > 0) {
            open = PdUi.iconButton(c, R.drawable.ic_pd_s_open, c.getString(R.string.pd_mf_open_desc, l.name),
                    v -> host.openWorkshop("https://steamcommunity.com/sharedfiles/filedetails/?id=" + wsId));
            l.open = open;
        } else {
            open = new View(c);
            open.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(PdUi.dp(c, 40), PdUi.dp(c, 40));
        olp.setMarginStart(PdUi.dp(c, 10));
        r.addView(open, olp);
        return r;
    }

    /** Names and pictures from the Workshop (anonymous); a line keeps its placeholder if Steam doesn't answer. */
    private void fillFromWorkshop(List<Line> lines) {
        List<Long> ids = new ArrayList<>();
        for (Line l : lines) if (l.entry.workshop()) ids.add(l.entry.workshopId);
        if (ids.isEmpty()) return;
        List<WorkshopApi.Item> items;
        try {
            items = WorkshopApi.get().details(ids);
        } catch (Exception e) {
            return;
        }
        Map<Long, WorkshopApi.Item> byId = new HashMap<>();
        for (WorkshopApi.Item it : items) byId.put(it.id, it);
        host.runOnUiThread(() -> {
            if (host.isFinishing()) return;
            int px = PdUi.dp(c, 88);
            boolean changed = false;
            for (Line l : lines) {
                WorkshopApi.Item it = byId.get(l.entry.workshopId);
                if (it == null || it.banned) {
                    // Steam answered but not for this one: removed or hidden, so there is nothing to download.
                    if (l.state == DOWNLOAD) {
                        l.state = GONE;
                        changed = true;
                        if (l.end != null) { l.end.setText(R.string.pd_ml_gone); l.end.setTextColor(PdUi.MUTED); }
                        if (l.title != null) l.title.setTextColor(PdUi.MUTED);
                        if (l.open != null) { l.open.setVisibility(View.INVISIBLE); l.open = null; }   // no page left to open
                    }
                    continue;
                }
                if (l.mod == null && it.title != null && !it.title.isEmpty()) {
                    l.name = it.title;
                    if (l.title != null) l.title.setText(it.title);
                    if (l.open != null) l.open.setContentDescription(c.getString(R.string.pd_mf_open_desc, it.title));
                }
                if (l.picture != null && it.preview != null) WorkshopImages.load(l.picture, it.preview, px);
            }
            if (changed && sheet != null && sheet.messageView() != null) sheet.messageView().setText(meta(lines));
        });
    }

    /** Downloads the missing ones (queued behind any running download), then sets the list's order. */
    private void getThem(List<Line> lines) {
        GameInstance gi = host.instance();
        if (gi == null) return;
        if (InstanceShortcuts.isGameRunning(c)) { host.say(c.getString(R.string.pd_ml_game_running), Haptics.WARNING); return; }
        Context app = c.getApplicationContext();
        File dir = new File(gi.getGamePath());
        Map<Long, String> wanted = new LinkedHashMap<>();
        for (Line l : lines) if (l.state == DOWNLOAD) wanted.put(l.entry.workshopId, l.name);
        ModListLink.plan(app, list);
        if (!wanted.isEmpty()) {
            PdUi.askNotificationsOnce(host);
            WorkshopDownload.get().add(host, gi, wanted);
        }
        int n = wanted.size();
        new Thread(() -> {
            boolean ok = ModListLink.settle(app, dir);
            host.runOnUiThread(() -> {
                if (host.isFinishing()) return;
                if (n > 0) host.say(c.getResources().getQuantityString(R.plurals.pd_ml_getting, n, n), Haptics.SUCCESS);
                else if (ok) host.say(c.getString(R.string.pd_ml_done), Haptics.SUCCESS);
                else host.say(c.getString(R.string.pd_mm_failed), Haptics.ERROR);
                if (after != null) after.run();
            });
        }, "rd-mod-list-get").start();
    }
}
