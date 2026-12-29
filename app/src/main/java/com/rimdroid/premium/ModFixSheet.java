package com.rimdroid.premium;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.InstanceShortcuts;
import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The save card's mod warning (L5): what is missing (with Download where the Workshop has it),
 * what is on but not in the save, how many mods change place, and "Fix and play", which downloads
 * the missing ones, turns on what the save used and opens it. Two columns on a phone on its side,
 * one in portrait.
 */
final class ModFixSheet {
    private final Handler ui = new Handler(Looper.getMainLooper());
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
    private final List<DownloadIcon> icons = new ArrayList<>();
    private Sheet sheet;
    private UpdateFooter footer;
    private boolean closed, following;

    ModFixSheet(PremiumActivity host, SaveFiles.Save save, SaveMods.Check check, Runnable afterFix) {
        this.host = host;
        this.c = host;
        this.save = save;
        this.check = check;
        this.afterFix = afterFix;
    }

    void show() {
        known = known(c);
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
                right.addView(row(e.name, c.getString(R.string.pd_mf_off) + "  ·  " + c.getString(R.string.pd_mf_installed), null));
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

        footer = new UpdateFooter(c);
        choose();
        sheet = new Sheet(host, c.getString(R.string.pd_mf_title, save.colony))
                .icon(R.drawable.ic_pd_s_puzzle, Sheet.TINT_AMBER)
                .message(c.getString(check.notInstalled() > 0 ? R.string.pd_mf_meta_get : R.string.pd_mf_meta))
                .content(body)
                .footer(footer)
                .wide()
                .onClose(this::closed);
        sheet.show();
        shown = new java.lang.ref.WeakReference<>(this);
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
                found(found);
            });
        }, "rd-modfix-lookup").start();
    }

    /** Rows whose Workshop id turned up: Download takes the place of Find. */
    private void found(java.util.Map<String, Long> ids) {
        for (java.util.Iterator<java.util.Map.Entry<SaveMods.Entry, android.widget.FrameLayout>> it = unresolved.entrySet().iterator(); it.hasNext(); ) {
            java.util.Map.Entry<SaveMods.Entry, android.widget.FrameLayout> u = it.next();
            Long ws = ids.get(SaveMods.norm(u.getKey().packageId));
            if (ws == null) continue;
            it.remove();
            u.getValue().removeAllViews();
            u.getValue().addView(actions(u.getKey(), ws));
        }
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
            long ws = workshopId(e, known);
            slot = new android.widget.FrameLayout(c);
            if (ws > 0) {
                slot.addView(actions(e, ws));
            } else if (!SaveMods.official(e.packageId)) {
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
            icons.add(this);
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
            if (!Motion.on(c)) { arrow.setAlpha(0.55f); return; }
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
            // Nothing beside it: a long language takes a second line.
            TextView s = PdUi.text(c, sub, 12, 400, PdUi.MUTED);
            if (end != null) PdUi.oneLine(s);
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
        follow();
    }

    private void follow() {
        if (following) return;
        following = true;
        ui.post(this::look);
    }

    /** Looks at the downloads twice a second while the sheet is open, also after a visit to the Workshop. */
    private void look() {
        following = false;
        if (closed || host.isFinishing() || host.isDestroyed()) return;
        WorkshopDownload d = WorkshopDownload.get();
        List<DownloadIcon> over = new ArrayList<>();
        for (DownloadIcon i : waiting.keySet()) if (!d.busyWithAny(Collections.singleton(i.ws))) over.add(i);
        for (DownloadIcon i : over) waiting.remove(i);
        if (!over.isEmpty()) settle(over);
        if (step == Step.GETTING && going != null) {
            going.seen = SystemClock.elapsedRealtime();
            if (d.busyWithAny(going.ids)) showProgress(d);
            else { step = Step.CHECKING; arrived(); }
        } else if (step == Step.READY && inFront()) {
            open(Collections.emptySet());
        }
        if (step != Step.IDLE || !waiting.isEmpty()) follow(500);
    }

    private void follow(long ms) {
        if (following) return;
        following = true;
        ui.postDelayed(this::look, ms);
    }

    private boolean inFront() {
        return host.getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED);
    }

    /** Marks the rows of downloads that are over. */
    private void settle(List<DownloadIcon> over) {
        GameInstance gi = host.instance();
        if (gi == null) return;
        File dir = new File(gi.getGamePath());
        new Thread(() -> {
            java.util.Set<String> have = new java.util.HashSet<>();
            for (com.rimdroid.mods.ModList.Mod m : com.rimdroid.mods.ModList.installed(dir)) have.add(SaveMods.norm(m.packageId));
            host.runOnUiThread(() -> {
                if (closed || host.isDestroyed()) return;
                boolean any = false;
                for (DownloadIcon d : over) {
                    boolean got = have.contains(d.e.packageId);
                    if (got) any = true;
                    d.setState(got ? DownloadIcon.DONE : DownloadIcon.IDLE);
                }
                if (any && step == Step.IDLE) Haptics.play(host, Haptics.SUCCESS);
            });
        }, "rd-modfix-check").start();
    }

    // ---- Fix and play ----

    /** What "Fix and play" is doing: nothing, asking Steam, downloading, looking at what came, waiting to be in front, opening. */
    private enum Step { IDLE, ASKING, GETTING, CHECKING, READY, OPENING }

    private Step step = Step.IDLE;

    /** Where a "Fix and play" on its way is: asking Steam (or the player about mobile data), waiting for Wi-Fi, downloading, or some are left. */
    private enum At { ASKING, WAITING, GETTING, LEFT }

    /** A "Fix and play" on its way; kept apart from the sheet, which is built anew when the phone turns. */
    private static final class Going {
        final At at;
        final String save;
        List<Long> ids = Collections.emptyList();
        /** LEFT: the mods that can't be had, and whether another try can help. */
        List<SaveMods.Entry> left = Collections.emptyList();
        boolean offline, retry;
        java.lang.ref.WeakReference<PremiumActivity> host;
        /** When the download was last looked at, or the phone turned; 0 = neither yet. */
        long seen;
        Going(PremiumActivity host, At at, String save) {
            this.host = new java.lang.ref.WeakReference<>(host);
            this.at = at;
            this.save = save;
        }
    }

    private static Going going;

    /** The sheet that is open now: a wait for Wi-Fi that ends goes on in it, not in the one from before the phone was turned. */
    private static java.lang.ref.WeakReference<ModFixSheet> shown = new java.lang.ref.WeakReference<>(null);

    /** Brought back by {@link #goOn}: the phone doesn't buzz once more. */
    private boolean back;

    private ModFixSheet openSheet() {
        ModFixSheet s = shown.get();
        return s != null && !s.closed && s.save.file.equals(save.file) ? s : this;
    }

    /** The phone was turned, the page is built anew: what the sheet was at comes back with it. */
    static void turned(PremiumActivity host) {
        if (going != null && going.host.get() == host) going.seen = SystemClock.elapsedRealtime();
    }

    /** The page was built anew (the phone was turned) in the middle of it: the sheet comes back and goes on. */
    static void goOn(PremiumActivity host, List<SaveFiles.Save> saves, java.util.Map<File, SaveMods.Check> checks, Runnable afterFix) {
        Going g = going;
        if (g == null || g.host.get() == host || host.isFinishing() || host.isDestroyed()) return;
        going = null;
        // Left long ago, not turned: a colony must not open by itself out of nowhere.
        boolean busy = g.at == At.GETTING && WorkshopDownload.get().busyWithAny(g.ids);
        if (!busy && (g.seen == 0 || SystemClock.elapsedRealtime() - g.seen > 60_000)) return;
        for (SaveFiles.Save s : saves) {
            if (!s.file.getPath().equals(g.save)) continue;
            SaveMods.Check check = checks.get(s.file);
            ModFixSheet sheet = new ModFixSheet(host, s, check != null ? check : new SaveMods.Check(), afterFix);
            sheet.show();
            sheet.back = true;
            switch (g.at) {
                case ASKING: sheet.fixAndPlay(); break;
                case WAITING: sheet.waits(); break;
                case LEFT: sheet.stillMissing(g.left, g.offline, g.retry); break;
                default:
                    g.host = new java.lang.ref.WeakReference<>(host);
                    going = g;
                    sheet.getting();
            }
            sheet.back = false;
            return;
        }
    }

    /** What the Workshop has of the mods that are not on the phone. */
    static final class Plan {
        /** Workshop id to name, in the save's order (what others need comes first). */
        final java.util.Map<Long, String> get = new java.util.LinkedHashMap<>();
        final java.util.Map<String, Long> byPackage = new java.util.HashMap<>();
        /** Bytes in all, -1 when Steam didn't say. */
        long bytes;
        /** Steam didn't answer. */
        boolean offline;
    }

    /** {@code items}: what Steam says about these ids; null when it didn't answer. */
    static Plan plan(List<SaveMods.Entry> absent, java.util.Map<String, String> known, List<WorkshopApi.Item> items) {
        Plan p = new Plan();
        p.offline = items == null;
        p.bytes = items == null ? -1 : 0;
        for (SaveMods.Entry e : absent) {
            long ws = workshopId(e, known);
            if (ws <= 0) continue;
            if (items != null) {
                WorkshopApi.Item it = null;
                for (WorkshopApi.Item i : items) if (i.id == ws) it = i;
                if (it == null || it.banned) continue;   // gone from the Workshop
                p.bytes += Math.max(0, it.fileSize);
            }
            p.get.put(ws, e.name);
            p.byPackage.put(e.packageId, ws);
        }
        return p;
    }

    /** 0 when nobody knows one. The game's own expansions are never looked for: a mod may carry the same name. */
    private static long workshopId(SaveMods.Entry e, java.util.Map<String, String> known) {
        if (SaveMods.official(e.packageId)) return 0;
        return e.workshopId > 0 ? e.workshopId : WorkshopLookup.known(known, e.packageId);
    }

    /** Gets the mods that are missing, turns on what the save used (checked again now) and opens it. */
    private void fixAndPlay() {
        GameInstance gi = host.instance();
        if (gi == null || step != Step.IDLE) return;
        if (InstanceShortcuts.isGameRunning(c)) { host.say(c.getString(R.string.pd_ml_game_running), Haptics.WARNING); return; }
        if (!back) Haptics.play(host, Haptics.TAP);
        step = Step.ASKING;
        going = new Going(host, At.ASKING, save.file.getPath());
        footer.bar();
        footer.progress(c.getString(R.string.pd_dl_starting), 0f, false);
        Context app = c.getApplicationContext();
        File dir = new File(gi.getGamePath());
        new Thread(() -> {
            SaveMods.Check fresh = SaveMods.check(dir, save);
            List<SaveMods.Entry> absent = fresh == null ? Collections.emptyList() : fresh.absent();
            Plan p = absent.isEmpty() ? new Plan() : askSteam(app, absent);
            long free = dir.getUsableSpace();
            host.runOnUiThread(() -> {
                if (closed || host.isFinishing() || host.isDestroyed()) return;
                if (absent.isEmpty()) { open(Collections.emptySet()); return; }
                if (p.get.isEmpty()) { stillMissing(absent, p.offline, false); return; }
                // The download and the mod in its place sit side by side for a moment.
                if (p.bytes > 0 && free < p.bytes * 2 + 100_000_000L) {
                    choose();
                    going = null;
                    host.say(c.getString(R.string.pd_wb_no_room, android.text.format.Formatter.formatShortFileSize(c, free)), Haptics.WARNING);
                    return;
                }
                choose();   // the question about mobile data can be closed
                // "Always wait for Wi-Fi" asks nothing.
                if (!DataGuard.check(host, waitName(), p.bytes, () -> openSheet().get(app, gi, p), this::waits)) waits();
            });
        }, "rd-modfix").start();
    }

    /** Off the UI thread, on the network. */
    private static Plan askSteam(Context app, List<SaveMods.Entry> absent) {
        java.util.Map<String, String> known = known(app);
        java.util.Map<String, String> names = new java.util.LinkedHashMap<>();
        for (SaveMods.Entry e : absent)
            if (!SaveMods.official(e.packageId) && workshopId(e, known) <= 0) names.put(e.packageId, e.name);
        if (!names.isEmpty() && !WorkshopLookup.search(app, names).isEmpty()) known = known(app);
        List<Long> ids = new ArrayList<>();
        for (SaveMods.Entry e : absent) if (workshopId(e, known) > 0) ids.add(workshopId(e, known));
        List<WorkshopApi.Item> items = null;
        try { items = WorkshopApi.get().details(ids); }
        catch (Exception e) { android.util.Log.w("RimDroid/ModFix", "Steam didn't say how big the mods are: " + e); }
        Plan p = plan(absent, known, items);
        android.net.ConnectivityManager cm = app.getSystemService(android.net.ConnectivityManager.class);
        if (cm != null && cm.getActiveNetwork() == null) p.offline = true;
        return p;
    }

    /** Workshop ids known without the network. */
    private static java.util.Map<String, String> known(Context app) {
        ModNotes.Notes notes = ModNotes.load(app);
        return WorkshopLookup.known(app, notes == null ? null : notes.workshopByPackage);
    }

    private void get(Context app, GameInstance gi, Plan p) {
        // "Wait for Wi-Fi" may get here long after the sheet was closed: then they only download.
        boolean here = !closed && !host.isFinishing() && !host.isDestroyed();
        if (here) PdUi.askNotificationsOnce(host);
        if (!WorkshopDownload.get().add(here ? host : app, gi, p.get) || !here || step != Step.IDLE) return;
        for (DownloadIcon d : icons) if (p.get.containsKey(d.ws)) { d.setState(DownloadIcon.BUSY); waiting.put(d, d.e); }
        found(p.byPackage);
        going = new Going(host, At.GETTING, save.file.getPath());
        going.ids = new ArrayList<>(p.get.keySet());
        going.offline = p.offline;
        going.seen = SystemClock.elapsedRealtime();
        getting();
    }

    /** This colony's wait for Wi-Fi. */
    private String waitName() { return "fix:" + save.file.getPath(); }

    /** Says that the download waits for Wi-Fi, with the way out of it; nothing when it doesn't wait. */
    private void waits() {
        if (closed || step != Step.IDLE || host.isDestroyed()) return;
        going = null;
        if (!DataGuard.waits(waitName())) return;
        going = new Going(host, At.WAITING, save.file.getPath());
        sheet.turn(c.getString(R.string.pd_mf_title, save.colony), c.getString(R.string.pd_dg_waiting), Sheet.TINT_AMBER);
        footer.choose(PdUi.ghostButton(c, c.getString(R.string.pd_mf_not_now), v -> { DataGuard.take(waitName()); sheet.dismiss(); }),
                PdUi.primaryButton(c, c.getString(R.string.pd_dg_use_mobile), v -> {
                    Runnable go = DataGuard.take(waitName());
                    if (go != null) go.run();   // null: Wi-Fi came back this very moment
                }));
    }

    private void getting() {
        step = Step.GETTING;
        sheet.turn(c.getString(R.string.pd_mf_title, save.colony), c.getString(R.string.pd_mf_getting), Sheet.TINT_AMBER);
        footer.bar();
        showProgress(WorkshopDownload.get());
        host.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        follow();
    }

    private void showProgress(WorkshopDownload d) {
        int i = Math.max(1, d.index());
        footer.progress(d.installing() ? c.getString(R.string.pd_ws_installing) : c.getString(R.string.pd_ws_downloading, i, Math.max(i, d.total())),
                d.installing() ? 1f : d.percent() / 100f, true);
    }

    /** The downloads are over: everything there, or the player decides. */
    private void arrived() {
        GameInstance gi = host.instance();
        Going g = going;
        if (gi == null || g == null) return;
        Context app = c.getApplicationContext();
        File dir = new File(gi.getGamePath());
        new Thread(() -> {
            SaveMods.Check fresh = SaveMods.check(dir, save);
            List<SaveMods.Entry> absent = fresh == null ? Collections.emptyList() : fresh.absent();
            boolean again = false;   // one that Steam has, so another try can help
            if (!absent.isEmpty()) {
                java.util.Map<String, String> ids = known(app);
                for (SaveMods.Entry e : absent) again |= g.ids.contains(workshopId(e, ids));
            }
            boolean retry = again;
            host.runOnUiThread(() -> {
                if (closed || host.isFinishing() || host.isDestroyed()) return;
                if (absent.isEmpty()) { step = Step.READY; follow(); }
                else stillMissing(absent, retry && g.offline, retry);
            });
        }, "rd-modfix-arrived").start();
    }

    /** Some can't be had: said before the game starts, and the player picks. */
    private void stillMissing(List<SaveMods.Entry> absent, boolean offline, boolean retry) {
        going = new Going(host, At.LEFT, save.file.getPath());
        going.left = absent;
        going.offline = offline;
        going.retry = retry;
        step = Step.IDLE;
        host.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!back) Haptics.play(host, Haptics.WARNING);
        sheet.turn(c.getString(offline ? R.string.pd_ws_offline : R.string.pd_mf_left_title),
                offline ? c.getString(R.string.pd_ws_offline_meta) : c.getString(R.string.pd_mf_left_meta, names(absent)), Sheet.TINT_WARN);
        java.util.Set<String> told = new java.util.HashSet<>();
        for (SaveMods.Entry e : absent) told.add(e.packageId);
        TextView without = PdUi.ghostButton(c, c.getString(R.string.pd_mf_play_without), v -> open(told));
        if (offline || retry) footer.choose(without, PdUi.primaryButton(c, c.getString(R.string.pd_ws_retry), v -> fixAndPlay()));
        else footer.choose(PdUi.ghostButton(c, c.getString(R.string.pd_mf_not_now), v -> sheet.dismiss()),
                PdUi.primaryButton(c, c.getString(R.string.pd_mf_play_without), v -> open(told)));
    }

    /** The first few by name; the rows show them all. */
    static String names(List<SaveMods.Entry> mods) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(3, mods.size()); i++) b.append(i > 0 ? ", " : "").append(mods.get(i).name);
        if (mods.size() > 3) b.append(" +").append(mods.size() - 3);
        return b.toString();
    }

    private void choose() {
        step = Step.IDLE;
        footer.choose(PdUi.ghostButton(c, c.getString(R.string.pd_mf_not_now), v -> sheet.dismiss()),
                PdUi.primaryButton(c, c.getString(R.string.pd_mf_fix), v -> fixAndPlay()));
    }

    /** Writes the save's mod list and starts the game on that save, without the mods the player was told about. */
    private void open(java.util.Set<String> without) {
        GameInstance gi = host.instance();
        if (gi == null || step == Step.OPENING) return;
        if (InstanceShortcuts.isGameRunning(c)) { choose(); host.say(c.getString(R.string.pd_ml_game_running), Haptics.WARNING); return; }
        step = Step.OPENING;
        going = null;
        File dir = new File(gi.getGamePath());
        String label = save.fileLabel();
        new Thread(() -> {
            SaveMods.Check fresh = SaveMods.check(dir, save);
            boolean ok = fresh == null || !fresh.differs() || SaveMods.fix(dir, fresh);
            host.runOnUiThread(() -> {
                if (closed || host.isFinishing() || host.isDestroyed()) return;
                if (!ok) { choose(); host.say(c.getString(R.string.pd_mf_failed), Haptics.ERROR); return; }
                sheet.dismiss();
                if (afterFix != null) afterFix.run();
                host.play(label, CrashWatch.Run.OWN, without);
            });
        }, "rd-modfix-open").start();
    }

    private void closed() {
        closed = true;
        if (going != null && going.host.get() == host) going = null;   // the mods still come in, the colony doesn't open by itself
        for (DownloadIcon d : icons) if (d.drop != null) d.drop.cancel();
        host.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
