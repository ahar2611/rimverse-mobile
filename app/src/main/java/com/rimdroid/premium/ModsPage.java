package com.rimdroid.premium;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.CommunityRules;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModSorter;
import com.rimdroid.mods.ModUpdates;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mods: one switch per mod. The load order sorts itself after every change, and a mod's own
 * requirements are switched on with it, so there is nothing to arrange by hand.
 */
final class ModsPage {

    static final String MOBILE_UI = "ahar2611.rimworldmobileui";
    static final String HARMONY = "brrainz.harmony";
    private static final Pattern WORKSHOP_ID = Pattern.compile("(?:filedetails/\\?(?:[^#\\s]*&)?id=|CommunityFilePage/)(\\d{6,})");

    private final PremiumActivity host;
    private final Context c;
    private LinearLayout group;
    private TextView count;
    private LinearLayout status;
    private TextView empty;

    ModsPage(PremiumActivity host) {
        this.host = host;
        this.c = host;
    }

    View build() {
        boolean port = PdUi.portrait(c);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout title = PdUi.titleRow(c, c.getString(R.string.pd_m_title), "");
        count = (TextView) title.getChildAt(1);
        root.addView(title);

        LinearLayout main = new LinearLayout(c);
        main.setOrientation(port ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, 0, 1f);
        mlp.topMargin = PdUi.dp(c, port ? 16 : 18);
        root.addView(main, mlp);

        // The list, with the load-order status under it.
        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        FrameLayout listBox = new FrameLayout(c);
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setVerticalFadingEdgeEnabled(true);
        sv.setFadingEdgeLength(PdUi.dp(c, 28));
        group = PdUi.group(c);
        sv.addView(group, new FrameLayout.LayoutParams(-1, -2));
        listBox.addView(sv, new FrameLayout.LayoutParams(-1, -2));
        empty = PdUi.text(c, c.getString(R.string.pd_m_empty), 15, 400, PdUi.MUTED);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        listBox.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        left.addView(listBox, new LinearLayout.LayoutParams(-1, 0, 1f));
        status = PdUi.status(c, "", true);
        status.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = PdUi.dp(c, 12);
        slp.setMarginStart(PdUi.dp(c, 6));
        left.addView(status, slp);
        main.addView(left, port ? new LinearLayout.LayoutParams(-1, 0, 1f) : new LinearLayout.LayoutParams(0, -1, 1.25f));

        // Getting more mods.
        TextView browse = PdUi.ghostButton(c, c.getString(R.string.pd_m_browse), v -> host.openClassic("workshop"));
        TextView paste = PdUi.primaryButton(c, c.getString(R.string.pd_m_paste), v -> pasteLink());
        int h = c.getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        if (port) {
            TextView hint = PdUi.text(c, c.getString(R.string.pd_m_add_meta), 13, 400, PdUi.MUTED);
            hint.setLineSpacing(PdUi.dp(c, 2), 1f);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
            hlp.topMargin = PdUi.dp(c, 18);
            hlp.setMarginStart(PdUi.dp(c, 6));
            main.addView(hint, hlp);
            LinearLayout bar = new LinearLayout(c);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.addView(browse, new LinearLayout.LayoutParams(0, h, 1f));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, h, 1f);
            plp.setMarginStart(PdUi.dp(c, 10));
            bar.addView(paste, plp);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
            blp.topMargin = PdUi.dp(c, 12);
            main.addView(bar, blp);
        } else {
            LinearLayout right = new LinearLayout(c);
            right.setOrientation(LinearLayout.VERTICAL);
            LinearLayout info = new LinearLayout(c);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setBackground(PdUi.card(c));
            info.setPadding(PdUi.dp(c, 18), PdUi.dp(c, 16), PdUi.dp(c, 18), PdUi.dp(c, 18));
            info.addView(PdUi.text(c, c.getString(R.string.pd_m_add_title), 16, 700, PdUi.TEXT));
            TextView meta = PdUi.text(c, c.getString(R.string.pd_m_add_meta), 13, 400, PdUi.MUTED);
            meta.setPadding(0, PdUi.dp(c, 6), 0, 0);
            meta.setLineSpacing(PdUi.dp(c, 2), 1f);
            info.addView(meta);
            right.addView(info, new LinearLayout.LayoutParams(-1, -2));
            right.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1f));
            LinearLayout bar = new LinearLayout(c);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.addView(browse, new LinearLayout.LayoutParams(0, h, 1f));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, h, 1f);
            plp.setMarginStart(PdUi.dp(c, 10));
            bar.addView(paste, plp);
            right.addView(bar, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -1, 1f);
            rlp.setMarginStart(PdUi.dp(c, 40));
            main.addView(right, rlp);
        }

        refresh();
        return root;
    }

    private static final class State {
        File dir;
        boolean running;
        boolean editable;
        List<ModList.Mod> mods = new ArrayList<>();
        Set<String> active = new HashSet<>();
        List<String> order;
        ModSorter.Result sorted;
        Map<String, ModList.Mod> byId;
    }

    void refresh() {
        GameInstance gi = host.instance();
        if (gi == null) return;
        Context app = c.getApplicationContext();
        new Thread(() -> {
            State s = load(app, gi);
            host.runOnUiThread(() -> fill(s));
        }, "rd-mods").start();
    }

    private static State load(Context app, GameInstance gi) {
        State s = new State();
        s.dir = new File(gi.getGamePath());
        s.running = InstanceShortcuts.isGameRunning(app);
        // A new game copy has no ModsConfig.xml until the game's first start: write the one it would.
        if (!s.running) ModList.ensureConfig(s.dir);
        List<ModList.Mod> all = ModList.installed(s.dir);
        s.byId = ModList.byId(all);
        s.order = ModList.activeOrder(s.dir);
        s.editable = !s.running && s.order != null;
        if (s.order != null) {
            s.active.addAll(s.order);
            s.sorted = ModSorter.sort(s.order, s.byId, CommunityRules.load(app));
        }
        // A fixed order (the built-in mod, then A to Z): a row never moves under the finger.
        for (ModList.Mod m : all) {
            if (m.official || ModList.BUILTIN.equals(m.packageId)) continue;
            s.mods.add(m);
        }
        Collections.sort(s.mods, (a, b) -> {
            boolean ab = MOBILE_UI.equalsIgnoreCase(a.packageId), bb = MOBILE_UI.equalsIgnoreCase(b.packageId);
            if (ab != bb) return ab ? -1 : 1;
            return a.name.compareToIgnoreCase(b.name);
        });
        return s;
    }

    private void fill(State s) {
        if (host.isFinishing()) return;
        group.removeAllViews();
        int on = 0;
        for (ModList.Mod m : s.mods) {
            boolean active = s.active.contains(m.packageId);
            if (active) on++;
            PdUi.addRow(group, row(s, m, active));
        }
        count.setText(on > 0 ? c.getString(R.string.pd_m_on, on) : "");
        empty.setVisibility(s.mods.isEmpty() ? View.VISIBLE : View.GONE);
        group.setVisibility(s.mods.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        setStatus(s);
    }

    private View row(State s, ModList.Mod m, boolean active) {
        boolean builtIn = MOBILE_UI.equalsIgnoreCase(m.packageId);
        // One rule for every row: who made it. On or off is the switch's job.
        String sub = m.author.isEmpty() ? null : c.getString(R.string.pd_m_by, m.author);

        LinearLayout end = new LinearLayout(c);
        end.setOrientation(LinearLayout.HORIZONTAL);
        end.setGravity(Gravity.CENTER_VERTICAL);
        if (builtIn) {
            TextView b = PdUi.badge(c, c.getString(R.string.pd_m_built_in), PdUi.AMBER_TEXT);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginEnd(PdUi.dp(c, 10));
            end.addView(b, lp);
        }
        MaterialSwitch sw = PdUi.toggle(c, active);
        sw.setEnabled(s.editable);
        end.addView(sw);
        LinearLayout row = PdUi.row(c, m.name, sub, end);
        sw.setOnCheckedChangeListener((b, checked) -> toggle(s, m, checked));
        row.setOnLongClickListener(v -> { showActions(v, s, m); return true; });
        row.setOnClickListener(v -> { if (s.editable) sw.toggle(); });
        row.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
        return row;
    }

    /** Switch one mod; one switched on brings what it needs, then the order sorts itself. */
    private void toggle(State s, ModList.Mod m, boolean on) {
        if (!s.editable) return;
        Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean ok = true;
            List<String> order = ModList.activeOrder(s.dir);
            if (order != null) {
                order.remove(m.packageId);
                if (on) {
                    order.add(m.packageId);
                    for (String dep : requirements(m, s.byId)) if (!order.contains(dep)) order.add(dep);
                }
                ModSorter.Result r = ModSorter.sort(order, s.byId, CommunityRules.load(app));
                ok = ModList.writeOrder(s.dir, r.order);
            } else ok = false;
            boolean done = ok;
            GameInstance gi = host.instance();
            State next = gi == null ? s : load(app, gi);
            host.runOnUiThread(() -> {
                if (!done) Toast.makeText(c, R.string.pd_m_failed, Toast.LENGTH_SHORT).show();
                fill(next);
            });
        }, "rd-mod-toggle").start();
    }

    /** The installed mods this one needs, and what they need in turn. */
    private static List<String> requirements(ModList.Mod m, Map<String, ModList.Mod> byId) {
        List<String> out = new ArrayList<>();
        List<ModList.Mod> todo = new ArrayList<>();
        todo.add(m);
        while (!todo.isEmpty()) {
            ModList.Mod cur = todo.remove(0);
            for (ModList.Dependency d : cur.dependencies) {
                String id = d.packageId.toLowerCase(Locale.ROOT);
                ModList.Mod dep = byId.get(id);
                if (dep == null || out.contains(id) || dep.official) continue;
                out.add(id);
                todo.add(dep);
            }
        }
        return out;
    }

    private void setStatus(State s) {
        String text;
        boolean good;
        int on = 0;
        for (ModList.Mod m : s.mods) if (s.active.contains(m.packageId)) on++;
        if (s.running) {
            text = c.getString(R.string.pd_m_running);
            good = false;
        } else if (on == 0) {
            text = c.getString(R.string.pd_m_none_on);
            good = false;
        } else if (s.sorted != null && !s.sorted.missing.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (ModList.Dependency d : s.sorted.missing) names.add(d.displayName.isEmpty() ? d.packageId : d.displayName);
            text = c.getString(R.string.pd_m_missing, String.join(", ", names));
            good = false;
        } else if (s.sorted != null && !s.sorted.incompatible.isEmpty()) {
            text = c.getString(R.string.pd_m_incompatible, s.sorted.incompatible.get(0));
            good = false;
        } else {
            text = c.getResources().getQuantityString(R.plurals.pd_m_sorted_n, on, on);
            good = true;
        }
        // Rebuilt rather than edited: the leading mark changes between a check and a dot.
        LinearLayout fresh = PdUi.status(c, text, good);
        status.removeAllViews();
        while (fresh.getChildCount() > 0) {
            View v = fresh.getChildAt(0);
            fresh.removeViewAt(0);
            status.addView(v);
        }
        status.setVisibility(View.VISIBLE);
    }

    private void showActions(View anchor, State s, ModList.Mod m) {
        PopupMenu menu = new PopupMenu(c, anchor, Gravity.END);
        long wid = ModUpdates.workshopId(m.folder);
        if (wid > 0) menu.getMenu().add(0, 1, 0, R.string.pd_m_workshop_page);
        if (m.canDelete() && s.editable) menu.getMenu().add(0, 2, 1, R.string.pd_m_remove);
        if (menu.getMenu().size() == 0) return;
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                host.openWorkshop("https://steamcommunity.com/sharedfiles/filedetails/?id=" + wid);
            } else {
                new MaterialAlertDialogBuilder(c)
                        .setTitle(c.getString(R.string.pd_m_remove_title, m.name))
                        .setMessage(R.string.pd_m_remove_meta)
                        .setPositiveButton(R.string.pd_m_remove, (d, w) -> new Thread(() -> {
                            boolean ok = ModList.delete(s.dir, m);
                            host.runOnUiThread(() -> {
                                if (!ok) Toast.makeText(c, R.string.pd_m_failed, Toast.LENGTH_SHORT).show();
                                refresh();
                            });
                        }, "rd-mod-remove").start())
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            }
            return true;
        });
        menu.show();
    }

    /** A Workshop link copied in Steam opens straight on that mod, ready to download. */
    private void pasteLink() {
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        String text = null;
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence t = clip.getItemAt(0).coerceToText(c);
                if (t != null) text = t.toString();
            }
        }
        Matcher mt = text == null ? null : WORKSHOP_ID.matcher(text);
        if (mt == null || !mt.find()) {
            Toast.makeText(c, R.string.pd_m_paste_none, Toast.LENGTH_LONG).show();
            return;
        }
        host.openWorkshop("https://steamcommunity.com/sharedfiles/filedetails/?id=" + mt.group(1));
    }
}
