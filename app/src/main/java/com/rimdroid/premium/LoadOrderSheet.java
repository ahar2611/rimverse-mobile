package com.rimdroid.premium;

import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.R;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModSorter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * "Load order": the mods that are on, from the first the game loads to the last, each with the rule
 * that puts it there ("After Harmony · needs it"). Where the list on the phone stands differently (the
 * game's own mod screen, a save's mods, newer rules), the mods that would move come first, with a
 * button to sort. At the end the rules that lost to one that says the opposite. The Mods page sorts by
 * itself at every change, and this is where it says why.
 */
final class LoadOrderSheet {
    private final PremiumActivity c;
    private final ModSorter.Result r;
    private final Map<String, ModList.Mod> byId;

    private LoadOrderSheet(PremiumActivity host, ModSorter.Result r, Map<String, ModList.Mod> byId) {
        this.c = host;
        this.r = r;
        this.byId = byId;
    }

    /** {@code sort}: writes the sorted order; null while the game runs, or when nothing can be written. */
    static void show(PremiumActivity host, ModSorter.Result r, Map<String, ModList.Mod> byId, Runnable sort) {
        new LoadOrderSheet(host, r, byId).open(sort);
    }

    private void open(Runnable sort) {
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        boolean out = !r.movers.isEmpty();
        if (out) {
            head(body, c.getResources().getQuantityString(R.plurals.pd_lo_out, r.movers.size(), r.movers.size()));
            LinearLayout moved = PdUi.group(c);
            for (String id : r.movers) PdUi.addRow(moved, row(0, name(id), reason(id)));
            body.addView(moved);
            head(body, c.getString(R.string.pd_lo_then));
        }
        LinearLayout all = PdUi.group(c);
        int n = 0;
        for (int i = 0; i < r.order.size(); i++) {
            ModList.Mod m = byId.get(r.order.get(i));
            if (m == null) continue;   // on in the list, but not on the phone: the game skips it
            if (m.official) {
                // Core and the expansions as one line; a mod may stand between them.
                List<String> names = new ArrayList<>();
                boolean core = false;
                for (; i < r.order.size(); i++) {
                    ModList.Mod o = byId.get(r.order.get(i));
                    if (o != null && !o.official) break;
                    if (o == null) continue;
                    if (ModList.CORE.equals(o.packageId)) core = true;
                    else names.add(o.name);
                }
                i--;
                String title = core ? c.getString(R.string.pd_lo_game) : String.join(", ", names);
                PdUi.addRow(all, row(++n, title, core && !names.isEmpty() ? String.join(", ", names) : null));
            } else PdUi.addRow(all, row(++n, m.name, reason(m.packageId)));
        }
        body.addView(all);
        List<View> lost = new ArrayList<>();
        for (ModSorter.Pair p : r.leftOut)
            if (byId.containsKey(p.first) && byId.containsKey(p.second))
                lost.add(row(0, c.getString(R.string.pd_lo_pair, name(p.first), name(p.second)), null));
        if (!lost.isEmpty()) {
            head(body, c.getString(R.string.pd_lo_left_out));
            LinearLayout g = PdUi.group(c);
            for (View v : lost) PdUi.addRow(g, v);
            body.addView(g);
        }
        Sheet sheet = new Sheet(c, c.getString(R.string.mods_sort_title)).icon(R.drawable.ic_pd_s_order, Sheet.TINT_AMBER)
                .message(c.getString(R.string.pd_lo_meta)).content(body);
        if (out && sort != null) sheet.confirm(c.getString(R.string.pd_lo_sort), false, sort);
        else sheet.ok(c.getString(R.string.pd_done), null);
        sheet.show();
    }

    private void head(LinearLayout body, String text) {
        TextView t = PdUi.section(c, text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = PdUi.dp(c, body.getChildCount() == 0 ? 2 : 18);
        body.addView(t, lp);
    }

    /** A mod with its place in front (0: none) and the reason under it. */
    private View row(int place, String title, String reason) {
        LinearLayout row = PdUi.row(c, title, reason, null);
        String said = reason == null ? title : title + ". " + reason;
        if (place > 0) {
            TextView t = PdUi.text(c, String.valueOf(place), 13, 500, PdUi.MUTED);
            t.setTypeface(Typeface.create(t.getTypeface(), Typeface.NORMAL));
            t.setFontFeatureSettings("tnum");
            t.setGravity(Gravity.START);
            t.setMinWidth(PdUi.dp(c, 28));
            t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(t, 0, new LinearLayout.LayoutParams(-2, -2));
            said = place + ". " + said;
        }
        row.setContentDescription(said);
        return row;
    }

    private String name(String id) {
        ModList.Mod m = byId.get(id);
        return m == null ? id : m.name;
    }

    /** "After Harmony · needs it"; for a mod that no rule names, that it keeps its place. */
    private String reason(String id) {
        ModList.Mod m = byId.get(id);
        ModSorter.Why w = r.why.get(id);
        if (w == null) return m != null && m.official ? null : c.getString(R.string.pd_lo_free);
        String place = w.other == null ? c.getString(w.after ? R.string.pd_lo_late : R.string.pd_lo_early)
                : c.getString(w.after ? R.string.pd_lo_after : R.string.pd_lo_before,
                        w.by == ModSorter.By.GAME ? "RimWorld" : name(w.other));
        int by;
        switch (w.by) {
            case NEEDS: by = w.after ? R.string.pd_lo_needs : R.string.pd_lo_needed; break;
            case AUTHOR: by = R.string.pd_lo_author; break;
            case OTHER_AUTHOR: by = R.string.pd_lo_other_author; break;
            case PLAYERS: by = R.string.pd_lo_players; break;
            default: return place;
        }
        return place + " · " + c.getString(by);
    }
}
