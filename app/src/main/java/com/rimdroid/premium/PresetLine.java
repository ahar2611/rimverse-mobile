package com.rimdroid.premium;

import android.graphics.drawable.ColorDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModPresets;
import com.rimdroid.mods.ModPresets.Change;
import com.rimdroid.mods.ModPresets.Preset;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The line at the very top of the Mods page: which mod preset is on, "changed" with a Save button once a switch
 * was flipped, and on a tap all of them. It isn't there before the first one is saved (the page's "…" does that).
 * Folders below it stay as they are, whichever preset is on ({@link ModPresets}).
 */
final class PresetLine {
    private static final int PICKED = 0x14F3EFE6, TILE = (PdUi.INFO & 0x00FFFFFF) | 0x29000000;

    /** The presets beside the list as it is now. Reads a file: off the main thread. */
    static final class Read {
        private final ModPresets all;
        private final Preset on;
        private final Change change;
        private final List<String> now;
        private final Map<String, ModList.Mod> installed;
        private final boolean editable;

        /** {@code now}: the player's own list, also while a test game has some of it switched off. */
        Read(File dir, List<String> now, Map<String, ModList.Mod> installed, boolean editable) {
            all = ModPresets.load(dir);
            on = all.on(now);
            change = on == null ? Change.NONE : ModPresets.change(on, now);
            this.now = now;
            this.installed = installed;
            this.editable = editable;
        }

        boolean any() { return !all.isEmpty() && !now.isEmpty(); }

        /** Whether the preset that is on has this mod, which isn't on the phone. */
        boolean brought(String packageId) { return on != null && on.order().contains(packageId); }

        /** The mods that aren't here, with the names and Workshop numbers from when a preset was saved. */
        List<MissingMods.Entry> named(List<MissingMods.Entry> missing) {
            List<MissingMods.Entry> out = new ArrayList<>(), rest = new ArrayList<>();
            for (MissingMods.Entry e : missing) {
                String name = all.nameOf(e.packageId);
                if (name != null)
                    e = new MissingMods.Entry(e.packageId, name, e.workshopId > 0 ? e.workshopId : all.workshopOf(e.packageId), e.dlc);
                (e.workshopId > 0 ? out : rest).add(e);
            }
            out.addAll(rest);
            return out;
        }
    }

    private final PremiumActivity host;
    private final ModsPage page;
    private final LinearLayout card;
    private Read read;

    PresetLine(PremiumActivity host, ModsPage page) {
        this.host = host;
        this.page = page;
        card = PdUi.group(host);
        card.setVisibility(View.GONE);
    }

    View view() { return card; }

    /** A search is about the mods: the line steps out of the way meanwhile. */
    void searching(boolean on) { card.setVisibility(!on && read != null && read.any() ? View.VISIBLE : View.GONE); }

    void show(Read r) {
        read = r;
        card.removeAllViews();
        if (!r.any()) { card.setVisibility(View.GONE); return; }
        if (r.on != null && r.on != r.all.current()) page.later(PresetLine::settle);
        boolean save = r.editable && (r.on == null || r.change != Change.NONE);
        View end;
        if (save) {
            TextView b = PdUi.capScale(PdUi.primaryButton(host, host.getString(R.string.pd_mf_save), v -> save()), 15, 1.3f);
            b.setPadding(PdUi.dp(host, 18), 0, PdUi.dp(host, 18), 0);
            b.setLayoutParams(new LinearLayout.LayoutParams(-2, PdUi.dp(host, 44)));
            end = b;
        } else {
            ImageView arrows = new ImageView(host);
            arrows.setImageResource(R.drawable.ic_pd_s_updown);
            arrows.setColorFilter(PdUi.FAINT);
            arrows.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            arrows.setLayoutParams(new LinearLayout.LayoutParams(PdUi.dp(host, 22), PdUi.dp(host, 22)));
            end = arrows;
        }
        String name = r.on == null ? host.getString(R.string.pd_mp_unsaved) : r.on.name;
        String state = r.change == Change.NONE ? host.getString(R.string.pd_m_on, ModPresets.count(r.now, r.installed)) : changed(r);
        CharSequence sub = tinted(host.getString(R.string.pd_mf_head_sub, host.getString(R.string.pd_mp_one), state),
                r.change == Change.NONE ? null : state);
        LinearLayout row = PdUi.row(host, name, sub, end);
        TextView title = title(row);
        if (title != null) { title.setTypeface(PdUi.inter(host, 600)); title.setMaxLines(2); }
        ImageView tile = new ImageView(host);
        tile.setImageResource(R.drawable.ic_pd_s_list);
        tile.setColorFilter(PdUi.INFO);
        tile.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        tile.setPadding(PdUi.dp(host, 9), PdUi.dp(host, 9), PdUi.dp(host, 9), PdUi.dp(host, 9));
        tile.setBackground(PdUi.rounded(TILE, 0, host, 12));
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(PdUi.dp(host, 38), PdUi.dp(host, 38));
        tl.setMarginEnd(PdUi.dp(host, 12));
        row.addView(tile, 0, tl);
        row.setBackground(PdUi.pressable(host, new ColorDrawable(0), 0));
        row.setContentDescription(name + ". " + sub);
        row.setOnClickListener(v -> open());
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        card.setVisibility(View.VISIBLE);
    }

    /** The list became another preset's by itself (a save's own mods, say): from now on that one is the one that is on. */
    private static void settle(GameInstance gi) {
        File dir = new File(gi.getGamePath());
        ModPresets all = ModPresets.load(dir);
        Preset p = all.on(CrashWatch.ownOrder(gi));
        if (p == null || p == all.current()) return;
        all.use(p);
        all.save(dir);
    }

    private static TextView title(LinearLayout row) {
        View words = row.getChildAt(0);
        View t = words instanceof LinearLayout ? ((LinearLayout) words).getChildAt(0) : null;
        return t instanceof TextView ? (TextView) t : null;
    }

    private String changed(Read r) {
        return host.getString(r.change == Change.ORDER ? R.string.pd_mp_order : R.string.pd_mp_changed);
    }

    /** The end of the line in the theme's colour, when something waits to be saved. */
    private static CharSequence tinted(String all, String part) {
        int at = part == null ? -1 : all.lastIndexOf(part);
        if (at < 0) return all;
        SpannableString s = new SpannableString(all);
        s.setSpan(new ForegroundColorSpan(PdUi.AMBER_TEXT), at, at + part.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    // ---- All of them ----

    private void open() {
        Read r = read;
        if (!r.editable) { host.say(host.getString(R.string.pd_m_running), Haptics.WARNING); return; }
        LinearLayout rows = PdUi.group(host);
        Sheet[] sheet = new Sheet[1];
        for (Preset p : r.all.presets()) {
            boolean on = p == r.on;
            ImageView more = PdUi.iconButton(host, R.drawable.ic_pd_more, host.getString(R.string.pd_more) + ": " + p.name, v -> {
                sheet[0].dismiss();
                menu(p);
            });
            more.setBackground(PdUi.pressable(host, new ColorDrawable(0), PdUi.BUTTON_RADIUS));
            more.setColorFilter(PdUi.MUTED);
            more.setLayoutParams(new LinearLayout.LayoutParams(PdUi.dp(host, 44), PdUi.dp(host, 44)));
            LinearLayout row = PdUi.row(host, p.name, about(r, p), more);
            View mark = Sheet.radio(host, on);
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(PdUi.dp(host, 24), PdUi.dp(host, 24));
            ml.setMarginEnd(PdUi.dp(host, 14));
            row.addView(mark, 0, ml);
            row.setBackground(PdUi.pressable(host, new ColorDrawable(on ? PICKED : 0), 0));
            row.setSelected(on);
            TouchHaptics.kind(row, TouchHaptics.NONE);
            row.setOnClickListener(v -> {
                Haptics.play(v, Haptics.SELECT);
                sheet[0].dismiss();
                pick(r, p);
            });
            PdUi.addRow(rows, row);
        }
        TextView add = PdUi.fitOneLine(PdUi.ghostButton(host, host.getString(R.string.pd_mp_save_new), v -> {
            sheet[0].dismiss();
            saveNew();
        }));
        add.setMinHeight(PdUi.dp(host, 52));   // the sheet gives its last line only the height it asks for
        sheet[0] = sheet(R.string.pd_mp_title).message(host.getString(R.string.pd_mp_meta)).content(rows).footer(add);
        sheet[0].show();
    }

    /** "9 on · 2 mods missing · changed". */
    private CharSequence about(Read r, Preset p) {
        List<String> parts = new ArrayList<>();
        parts.add(host.getString(R.string.pd_m_on, ModPresets.count(p.order(), r.installed)));
        int gone = ModPresets.missing(p, r.installed);
        if (gone > 0) parts.add(host.getResources().getQuantityString(R.plurals.pd_mf_missing, gone, gone));
        boolean waits = p == r.on && r.change != Change.NONE;
        if (waits) parts.add(changed(r));
        return tinted(TextUtils.join(" · ", parts), waits ? changed(r) : null);
    }

    private void pick(Read r, Preset p) {
        if (r.on == null || r.change == Change.NONE) {
            if (p != r.on) use(p, false);
            return;
        }
        // Also for the one that is on: "Don't save" brings back how it was.
        new Sheet(host, host.getString(R.string.pd_mp_ask, r.on.name)).icon(R.drawable.ic_pd_s_list, Sheet.TINT_INFO)
                .message(host.getString(R.string.pd_mp_ask_meta))
                .other(host.getString(R.string.pd_mp_dont_save), () -> use(p, false))
                .confirm(host.getString(R.string.pd_mf_save), false, () -> { if (p == r.on) save(); else use(p, true); })
                .show();
    }

    private Sheet sheet(int title) { return new Sheet(host, host.getString(title)).icon(R.drawable.ic_pd_s_list, Sheet.TINT_INFO); }

    private void menu(Preset p) {
        new Sheet(host, p.name)
                .item(R.drawable.ic_pd_s_edit, host.getString(R.string.pd_mf_rename), () -> page.nameSheet(
                        sheet(R.string.pd_mp_rename), R.string.pd_mp_name_hint, p.name, R.string.pd_mf_save,
                        name -> page.write(dir -> edit(dir, p.id, (all, q) -> all.rename(q, name)), null)))
                .item(R.drawable.ic_pd_s_share, host.getString(R.string.pd_ml_share), () -> share(p))
                .danger(R.drawable.ic_pd_s_trash, host.getString(R.string.pd_mp_delete), () ->
                        new Sheet(host, host.getString(R.string.pd_mp_delete_title, p.name))
                                .icon(R.drawable.ic_pd_s_trash, Sheet.TINT_WARN)
                                .message(host.getString(R.string.pd_mp_delete_meta))
                                .confirm(host.getString(R.string.pd_mf_delete), true,
                                        () -> page.write(dir -> edit(dir, p.id, ModPresets::remove), null))
                                .show())
                .show();
    }

    // ---- What they do. The page runs each after every earlier change, off the main thread. ----

    private interface Edit { void on(ModPresets all, Preset p); }

    /** Reads the file again rather than keep what the page showed: a switch may have been saved since. */
    private static boolean edit(File dir, String id, Edit e) {
        ModPresets all = ModPresets.load(dir);
        Preset p = all.find(id);
        if (p == null) return false;
        e.on(all, p);
        return all.save(dir);
    }

    private static Map<String, ModList.Mod> installed(File dir) { return ModList.byId(ModList.installed(dir)); }

    /** The Save button: into the preset that is on, or as a first name for a list that has none. */
    private void save() {
        if (read.on == null) { saveNew(); return; }
        String id = read.on.id;
        page.write(dir -> {
            List<String> now = ModList.activeOrder(dir);
            return now != null && edit(dir, id, (all, p) -> all.store(p, now, installed(dir), ModListLink::workshopId));
        }, () -> Haptics.play(host, Haptics.SUCCESS));
    }

    void saveNew() {
        int n = read == null ? 1 : read.all.presets().size() + 1;
        page.nameSheet(sheet(R.string.pd_mp_new).message(host.getString(R.string.pd_mp_name_meta)), R.string.pd_mp_name_hint,
                host.getString(R.string.pd_mp_default, n), R.string.pd_mf_save, name -> page.write(dir -> {
                    List<String> now = ModList.activeOrder(dir);
                    if (now == null) return false;
                    ModPresets all = ModPresets.load(dir);
                    all.add(name, now, installed(dir), ModListLink::workshopId);
                    return all.save(dir);
                }, () -> Haptics.play(host, Haptics.SUCCESS))).setSelectAllOnFocus(true);
    }

    /** Switches to a preset, with a way back; {@code save}: first what changed into the one that was on. */
    private void use(Preset to, boolean save) {
        List<String> before = new ArrayList<>();
        String[] was = new String[1];
        page.write(dir -> {
            List<String> now = ModList.activeOrder(dir);
            ModPresets all = ModPresets.load(dir);
            Preset p = all.find(to.id), from = now == null ? null : all.on(now);
            if (now == null || p == null) return false;
            if (save && from != null) all.store(from, now, installed(dir), ModListLink::workshopId);
            before.addAll(now);
            was[0] = from == null ? null : from.id;
            all.use(p);
            return ModList.writeOrder(dir, ModPresets.order(p, now)) && all.save(dir);
        }, () -> {
            Haptics.play(host, Haptics.SUCCESS);
            page.showUndo(host.getString(R.string.pd_mp_switched, to.name), () -> page.write(dir -> {
                ModPresets all = ModPresets.load(dir);
                all.use(all.find(was[0]));
                return ModList.writeOrder(dir, before) && all.save(dir);
            }, null), null);
        });
    }

    private void share(Preset p) {
        ModPresets all = read.all;
        page.shareList((dir, byId) -> {
            List<ModListLink.Entry> out = new ArrayList<>();
            for (String id : p.order()) {
                if (byId.containsKey(id)) out.addAll(ModListLink.fromLoaded(Collections.singletonList(id), byId));
                else if (all.nameOf(id) != null) out.add(new ModListLink.Entry(all.workshopOf(id), all.nameOf(id)));
            }
            return out;
        });
    }
}
