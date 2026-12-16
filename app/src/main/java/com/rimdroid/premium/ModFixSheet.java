package com.rimdroid.premium;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.InstanceShortcuts;
import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.util.Collections;
import java.util.List;

/**
 * The save card's mod warning (L5): what is missing (with Download where the Workshop has it),
 * what is on but not in the save, how many mods change place, and "Fix and play". Two columns on
 * a phone on its side, one in portrait.
 */
final class ModFixSheet implements WorkshopDownload.Watcher {
    private final PremiumActivity host;
    private final Context c;
    private final SaveFiles.Save save;
    private final SaveMods.Check check;
    private final Runnable afterFix;
    /** The download icons of the mods being fetched (or waiting their turn), and their mods. */
    private static final String SUB = "rd-sub";
    private final java.util.Map<DownloadIcon, SaveMods.Entry> waiting = new java.util.LinkedHashMap<>();
    /** Workshop ids known without the network: mod-notes.json and ids found before. */
    private java.util.Map<String, String> known = java.util.Collections.emptyMap();
    /** Rows whose Workshop id is still unknown: their end slot, to swap Find for Download once found. */
    private final java.util.Map<SaveMods.Entry, android.widget.FrameLayout> unresolved = new java.util.LinkedHashMap<>();
    /** Each missing row's "Not on this phone" line, which follows its download. */
    private final java.util.Map<SaveMods.Entry, TextView> subs = new java.util.HashMap<>();

    ModFixSheet(PremiumActivity host, SaveFiles.Save save, SaveMods.Check check, Runnable afterFix) {
        this.host = host;
        this.c = host;
        this.save = save;
        this.check = check;
        this.afterFix = afterFix;
    }

    void show() {
        ModNotes.Notes notes = ModNotes.load(c);
        known = WorkshopLookup.known(c, notes == null ? null : notes.workshopByPackage);
        boolean port = PdUi.portrait(c);
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(port ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        body.setBaselineAligned(false);
        body.setPadding(PdUi.dp(c, 20), 0, PdUi.dp(c, 20), PdUi.dp(c, 6));

        LinearLayout left = column(), right = port ? left : column();
        if (!check.missing.isEmpty()) {
            left.addView(heading(c.getString(R.string.pd_mf_missing_h, check.missing.size()), false));
            for (SaveMods.Entry e : check.missing) left.addView(missingRow(e));
        }
        if (!check.extra.isEmpty()) {
            right.addView(heading(c.getString(R.string.pd_mf_extra_h, check.extra.size()), right.getChildCount() > 0));
            for (SaveMods.Entry e : check.extra)
                right.addView(row(e.name, c.getString(R.string.pd_mf_installed),
                        PdUi.text(c, c.getString(R.string.pd_mf_off), 12.5f, 600, PdUi.MUTED)));
        }
        if (check.moved > 0) {
            right.addView(heading(c.getString(R.string.pd_mf_order_h), right.getChildCount() > 0));
            TextView t = PdUi.text(c, c.getResources().getQuantityString(R.plurals.pd_mf_order_n, check.moved, check.moved),
                    13.5f, 400, PdUi.TEXT);
            t.setPadding(0, PdUi.dp(c, 2), 0, PdUi.dp(c, 8));
            right.addView(t);
        }
        if (port) {
            body.addView(left, new LinearLayout.LayoutParams(-1, -2));
        } else {
            // A side with nothing in it gives its room to the other.
            if (left.getChildCount() > 0) body.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
            if (right.getChildCount() > 0) {
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (left.getChildCount() > 0) rlp.setMarginStart(PdUi.dp(c, 20));
                body.addView(right, rlp);
            }
        }

        new Sheet(host, c.getString(R.string.pd_mf_title, save.colony))
                .icon(R.drawable.ic_pd_s_puzzle, Sheet.TINT_AMBER)
                .message(c.getString(R.string.pd_mf_meta))
                .content(body)
                .wide()
                .cancelLabel(c.getString(R.string.pd_mf_not_now))
                .confirm(c.getString(R.string.pd_mf_fix), false, this::fixAndPlay)
                .show();
        lookUp();
    }

    /** Searches the Workshop for the rows that only have Find; a match becomes a Download button. */
    private void lookUp() {
        if (unresolved.isEmpty()) return;
        java.util.Map<String, String> names = new java.util.LinkedHashMap<>();
        for (SaveMods.Entry e : unresolved.keySet()) names.put(e.packageId, e.name);
        Context app = c.getApplicationContext();
        new Thread(() -> {
            java.util.Map<String, Long> found = WorkshopLookup.search(app, names);
            if (found.isEmpty()) return;
            host.runOnUiThread(() -> {
                if (host.isFinishing()) return;
                for (java.util.Map.Entry<SaveMods.Entry, android.widget.FrameLayout> u : unresolved.entrySet()) {
                    Long ws = found.get(SaveMods.norm(u.getKey().packageId));
                    if (ws == null) continue;
                    u.getValue().removeAllViews();
                    u.getValue().addView(actions(u.getKey(), ws));
                }
            });
        }, "rd-modfix-lookup").start();
    }

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }

    private TextView heading(String s, boolean gap) {
        TextView t = PdUi.text(c, R.style.PdText_Label, s);
        t.setPadding(0, PdUi.dp(c, gap ? 14 : 4), 0, PdUi.dp(c, 4));
        return t;
    }

    private View missingRow(SaveMods.Entry e) {
        View end;
        android.widget.FrameLayout slot = null;
        if (e.installed) {
            end = PdUi.text(c, c.getString(R.string.pd_mf_turns_on), 12.5f, 600, PdUi.OK);
        } else {
            long ws = e.workshopId > 0 ? e.workshopId : WorkshopLookup.known(known, e.packageId);
            slot = new android.widget.FrameLayout(c);
            if (ws > 0) {
                slot.addView(actions(e, ws));
            } else {
                // Not known yet: the search icon opens the Workshop search; a search runs meanwhile and swaps in Download.
                slot.addView(square(PdUi.iconButton(c, R.drawable.ic_pd_search,
                        c.getString(R.string.pd_mf_find_desc, e.name), v -> find(e))));
                unresolved.put(e, slot);
            }
            end = slot;
        }
        LinearLayout r = row(e.name, e.installed ? null : c.getString(R.string.pd_mf_not_here), end);
        View sub = r.findViewWithTag(SUB);
        if (sub instanceof TextView) subs.put(e, (TextView) sub);
        // A download that started before this sheet opened shows its state right away.
        if (slot != null && slot.getChildCount() > 0 && slot.getChildAt(0).getTag() instanceof DownloadIcon) {
            DownloadIcon d = (DownloadIcon) slot.getChildAt(0).getTag();
            if (WorkshopDownload.get().busyWith(d.ws)) { d.setState(DownloadIcon.BUSY); watch(e, d); }
        }
        return r;
    }

    /** Download and Open on the Workshop: two icon buttons of one size, 8 dp apart. */
    private LinearLayout actions(SaveMods.Entry e, long ws) {
        LinearLayout a = new LinearLayout(c);
        a.setOrientation(LinearLayout.HORIZONTAL);
        DownloadIcon d = new DownloadIcon(e, ws);
        a.setTag(d);
        a.addView(d.root, new LinearLayout.LayoutParams(PdUi.dp(c, 40), PdUi.dp(c, 40)));
        android.widget.ImageView open = PdUi.iconButton(c, R.drawable.ic_pd_s_open,
                c.getString(R.string.pd_mf_open_desc, e.name),
                v -> host.openWorkshop("https://steamcommunity.com/sharedfiles/filedetails/?id=" + ws));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(PdUi.dp(c, 40), PdUi.dp(c, 40));
        olp.setMarginStart(PdUi.dp(c, 8));
        a.addView(open, olp);
        if (subs.containsKey(e) && WorkshopDownload.get().busyWith(ws)) { d.setState(DownloadIcon.BUSY); watch(e, d); }
        return a;
    }

    private View square(View v) {
        v.setLayoutParams(new android.widget.FrameLayout.LayoutParams(PdUi.dp(c, 40), PdUi.dp(c, 40)));
        return v;
    }

    /**
     * The download icon button: the arrow drops into the tray on a loop while the mod downloads
     * (or waits its turn), then a green check once it is on the phone.
     */
    private final class DownloadIcon {
        static final int IDLE = 0, BUSY = 1, DONE = 2;
        final SaveMods.Entry e;
        final long ws;
        final android.widget.FrameLayout root;
        final android.widget.ImageView arrow, tray, check;
        android.animation.ValueAnimator drop;

        DownloadIcon(SaveMods.Entry e, long ws) {
            this.e = e;
            this.ws = ws;
            root = new android.widget.FrameLayout(c);
            root.setBackground(GlassLook.pressable(c, PdUi.BUTTON_RADIUS));
            root.setClickable(true);
            root.setFocusable(true);
            root.setClipChildren(true);
            root.setContentDescription(c.getString(R.string.pd_mf_download_desc, e.name));
            root.setOnClickListener(v -> download(this));
            tray = icon(R.drawable.ic_pd_s_download_tray);
            arrow = icon(R.drawable.ic_pd_s_download_arrow);
            check = icon(R.drawable.ic_pd_s_check);
            check.setImageTintList(android.content.res.ColorStateList.valueOf(PdUi.OK));
            check.setVisibility(View.GONE);
        }

        private android.widget.ImageView icon(int res) {
            android.widget.ImageView i = new android.widget.ImageView(c);
            i.setImageResource(res);
            i.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            root.addView(i, new android.widget.FrameLayout.LayoutParams(-1, -1));
            return i;
        }

        void setState(int state) {
            if (drop != null) { drop.cancel(); drop = null; }
            arrow.setTranslationY(0);
            arrow.setAlpha(1f);
            boolean done = state == DONE;
            arrow.setVisibility(done ? View.GONE : View.VISIBLE);
            tray.setVisibility(done ? View.GONE : View.VISIBLE);
            check.setVisibility(done ? View.VISIBLE : View.GONE);
            root.setEnabled(state == IDLE);
            TextView sub = subs.get(e);
            if (sub != null) {
                sub.setText(state == DONE ? R.string.pd_mf_added : state == BUSY ? R.string.pd_mf_downloading : R.string.pd_mf_not_here);
                sub.setTextColor(state == DONE ? PdUi.OK : PdUi.MUTED);
            }
            root.setContentDescription(c.getString(state == DONE ? R.string.pd_mf_added_desc
                    : state == BUSY ? R.string.pd_mf_downloading_desc : R.string.pd_mf_download_desc, e.name));
            if (state != BUSY) return;
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) { arrow.setAlpha(0.55f); return; }
            float from = -PdUi.dp(c, 6), to = PdUi.dp(c, 5);
            drop = android.animation.ValueAnimator.ofFloat(0f, 1f);
            drop.setDuration(1000);
            drop.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            drop.setInterpolator(new android.view.animation.AccelerateInterpolator(1.4f));
            drop.addUpdateListener(a -> {
                float t = (float) a.getAnimatedValue();
                arrow.setTranslationY(from + (to - from) * t);
                // In from the top, out as it lands in the tray.
                arrow.setAlpha(t < 0.2f ? t / 0.2f : t > 0.7f ? Math.max(0f, (1f - t) / 0.3f) : 1f);
            });
            drop.start();
        }
    }

    private void find(SaveMods.Entry e) {
        GameInstance gi = host.instance();
        if (gi != null) WorkshopBrowser.openSearch(host, gi, e.name);
    }

    private LinearLayout row(String title, String sub, View end) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(PdUi.dp(c, 52));
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = PdUi.text(c, title, 14.5f, 500, PdUi.TEXT);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        if (sub != null) {
            TextView s = PdUi.oneLine(PdUi.text(c, sub, 12, 400, PdUi.MUTED));
            s.setPadding(0, PdUi.dp(c, 2), 0, 0);
            s.setTag(SUB);
            texts.addView(s);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        if (end != null) {
            LinearLayout.LayoutParams lp = end.getLayoutParams() instanceof LinearLayout.LayoutParams
                    ? (LinearLayout.LayoutParams) end.getLayoutParams() : new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginStart(PdUi.dp(c, 10));
            r.addView(end, lp);
        }
        return r;
    }

    /** One mod, through the same background download as the Workshop (it switches it on when done); queues behind one running. */
    private void download(DownloadIcon d) {
        GameInstance gi = host.instance();
        if (gi == null) return;
        PdUi.askNotificationsOnce(host);
        if (WorkshopDownload.get().add(host, gi, Collections.singletonMap(d.ws, d.e.name))) {
            Haptics.play(host, Haptics.TAP);
            d.setState(DownloadIcon.BUSY);
            watch(d.e, d);
        }
    }

    /** Follows the download, so each row says how it went even if the app was away meanwhile. */
    private void watch(SaveMods.Entry e, DownloadIcon d) {
        waiting.put(d, e);
        WorkshopDownload.get().setView(this);
    }

    @Override public void onDownloadChanged() {
        if (WorkshopDownload.get().isRunning() || waiting.isEmpty()) return;
        WorkshopDownload.get().clearView(this);
        java.util.Map<DownloadIcon, SaveMods.Entry> done = new java.util.LinkedHashMap<>(waiting);
        waiting.clear();
        GameInstance gi = host.instance();
        if (gi == null) return;
        File dir = new File(gi.getGamePath());
        new Thread(() -> {
            java.util.Set<String> have = new java.util.HashSet<>();
            for (com.rimdroid.mods.ModList.Mod m : com.rimdroid.mods.ModList.installed(dir)) have.add(SaveMods.norm(m.packageId));
            host.runOnUiThread(() -> {
                if (host.isFinishing()) return;
                boolean any = false;
                for (java.util.Map.Entry<DownloadIcon, SaveMods.Entry> d : done.entrySet()) {
                    boolean got = have.contains(d.getValue().packageId);
                    if (got) any = true;
                    d.getKey().setState(got ? DownloadIcon.DONE : DownloadIcon.IDLE);
                }
                if (any) Haptics.play(host, Haptics.SUCCESS);
            });
        }, "rd-modfix-check").start();
    }

    /**
     * Writes the save's mod list (checked again now: a download may have added a mod since) and
     * starts the game on that save.
     */
    private void fixAndPlay() {
        GameInstance gi = host.instance();
        if (gi == null) return;
        if (InstanceShortcuts.isGameRunning(c)) { host.play(); return; }
        File dir = new File(gi.getGamePath());
        String label = save.fileLabel();
        new Thread(() -> {
            SaveMods.Check fresh = SaveMods.check(dir, save);
            boolean ok = fresh == null || !fresh.differs() || SaveMods.fix(dir, fresh);
            host.runOnUiThread(() -> {
                if (host.isFinishing()) return;
                if (!ok) { host.say(c.getString(R.string.pd_mf_failed), Haptics.ERROR); return; }
                if (afterFix != null) afterFix.run();
                host.play(label, false);
            });
        }, "rd-modfix").start();
    }
}
