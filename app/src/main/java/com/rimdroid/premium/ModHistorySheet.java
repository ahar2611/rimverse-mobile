package com.rimdroid.premium;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.format.DateUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * "Mod history" in the Mods page's "…": which mods came, went, got a new version or were switched, day by day.
 * A mod from the Workshop opens its page there, so one that was removed is two taps from being back. Many of
 * one kind on one day (a collection, another save's mods) are one row that opens.
 */
final class ModHistorySheet {
    /** So many of one kind on one day stand each on their own; more are one row. */
    private static final int EACH = 4, NAMED = 3;

    private ModHistorySheet() {}

    static void open(PremiumActivity host, GameInstance gi) {
        new Thread(() -> {
            ModHistory.look(gi);
            List<ModHistory.Day> days = ModHistory.days(gi);
            host.runOnUiThread(() -> { if (!host.isFinishing()) show(host, days); });
        }, "rd-mod-history").start();
    }

    private static void show(PremiumActivity c, List<ModHistory.Day> days) {
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView meta = PdUi.text(c, c.getString(days.isEmpty() ? R.string.pd_mh_empty : R.string.pd_mh_meta), 13.5f, 400, PdUi.MUTED);
        meta.setLineSpacing(PdUi.dp(c, 3), 1f);
        meta.setPadding(PdUi.dp(c, 6), 0, PdUi.dp(c, 6), 0);
        body.addView(meta);
        LocalDate today = LocalDate.now();
        for (ModHistory.Day d : days) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = PdUi.dp(c, 18);
            body.addView(PdUi.section(c, day(c, d.date, today)), lp);
            LinearLayout group = PdUi.group(c);
            for (Map.Entry<ModHistory.Did, List<ModHistory.Line>> e : d.did.entrySet()) {
                List<ModHistory.Line> all = e.getValue();
                if (all.size() > EACH) PdUi.addRow(group, many(c, e.getKey(), all));
                else for (ModHistory.Line l : all) PdUi.addRow(group, one(c, e.getKey(), l));
            }
            body.addView(group);
        }
        new Sheet(c, c.getString(R.string.pd_mh_title)).icon(R.drawable.ic_pd_s_restore, Sheet.TINT_AMBER)
                .content(body).ok(c.getString(R.string.pd_done), null).show();
    }

    private static View one(PremiumActivity c, ModHistory.Did did, ModHistory.Line l) {
        String said = c.getString(word(did, false));
        LinearLayout row = l.workshop.isEmpty() ? PdUi.row(c, l.name, said, null)
                : PdUi.linkRow(c, l.name, said, null, v ->
                        c.openWorkshop("https://steamcommunity.com/sharedfiles/filedetails/?id=" + l.workshop));
        return marked(c, row, did, l.name + ". " + said);
    }

    /** "Concord, HugsLib, IsoRim and 12 more"; a tap puts each on its own row. */
    private static View many(PremiumActivity c, ModHistory.Did did, List<ModHistory.Line> all) {
        List<String> names = new ArrayList<>();
        for (ModHistory.Line l : all.subList(0, NAMED)) names.add(l.name);
        String title = c.getString(R.string.pd_mm_more, String.join(", ", names), all.size() - NAMED);
        String said = c.getString(word(did, true));
        LinearLayout fold = new LinearLayout(c);
        fold.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = PdUi.linkRow(c, title, said, null, v -> {
            fold.removeAllViews();
            for (ModHistory.Line l : all) PdUi.addRow(fold, one(c, did, l));
        });
        // It opens here and not on another page: the arrow of the Mods page's folders, pointing down.
        View chevron = row.findViewWithTag("chevron");
        ViewGroup end = (ViewGroup) chevron.getParent();
        end.removeView(chevron);
        ImageView down = new ImageView(c);
        down.setImageResource(R.drawable.ic_pd_s_chevron);
        down.setColorFilter(PdUi.FAINT);
        end.addView(down, new LinearLayout.LayoutParams(PdUi.dp(c, 20), PdUi.dp(c, 20)));
        fold.addView(marked(c, row, did, title + ". " + said));
        return fold;
    }

    private static View marked(Context c, LinearLayout row, ModHistory.Did did, String said) {
        ImageView i = new ImageView(c);
        i.setImageResource(did == ModHistory.Did.ADDED ? R.drawable.ic_pd_plus : did == ModHistory.Did.REMOVED ? R.drawable.ic_pd_s_trash
                : did == ModHistory.Did.UPDATED ? R.drawable.ic_pd_s_download : did == ModHistory.Did.ON ? R.drawable.ic_pd_s_on
                : R.drawable.ic_pd_s_off);
        i.setImageTintList(ColorStateList.valueOf(PdUi.MUTED));
        i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(PdUi.dp(c, 20), PdUi.dp(c, 20));
        lp.setMarginEnd(PdUi.dp(c, 12));
        row.addView(i, 0, lp);
        row.setContentDescription(said);
        return row;
    }

    /** What a report takes along, for its "What gets sent": "Today: Added Concord" and so on, a line for each. */
    static String lines(Context c, JsonArray sent) {
        StringBuilder sb = new StringBuilder();
        LocalDate today = LocalDate.now();
        for (JsonElement e : sent) {
            JsonObject o = e.getAsJsonObject();
            ModHistory.Did did = ModHistory.Did.valueOf(o.get("did").getAsString().toUpperCase(java.util.Locale.ROOT));
            if (sb.length() > 0) sb.append('\n');
            sb.append(day(c, today.minusDays(o.get("daysAgo").getAsLong()), today)).append(": ")
                    .append(o.get("name").getAsString()).append(" (").append(c.getString(word(did, false))).append(')');
        }
        return sb.toString();
    }

    /** "Today", "Yesterday", then "December 23". */
    private static String day(Context c, LocalDate d, LocalDate today) {
        if (d.equals(today)) return c.getString(R.string.pd_wb_day);
        if (d.equals(today.minusDays(1))) return c.getString(R.string.pd_ago_yesterday);
        return DateUtils.formatDateTime(c, d.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                DateUtils.FORMAT_SHOW_DATE);
    }

    private static int word(ModHistory.Did did, boolean many) {
        switch (did) {
            case ADDED: return many ? R.string.pd_mh_added_n : R.string.pd_mh_added;
            case REMOVED: return many ? R.string.pd_mh_removed_n : R.string.pd_mh_removed;
            case UPDATED: return many ? R.string.pd_mh_updated_n : R.string.pd_mh_updated;
            case ON: return many ? R.string.pd_mh_on_n : R.string.pd_mh_on;
            default: return many ? R.string.pd_mh_off_n : R.string.pd_mh_off;
        }
    }
}
