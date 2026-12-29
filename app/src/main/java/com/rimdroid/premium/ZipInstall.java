package com.rimdroid.premium;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.FrameLayout;
import android.widget.ProgressBar;

import com.rimdroid.ContentInstaller;
import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.util.ArrayList;
import java.util.List;

/**
 * Adding a mod or an expansion from a ZIP, in the launcher's own look (Lanney, Dec 20: "why are
 * these old ui pages"). The file comes from Android's picker (or the GOG download); a sheet shows
 * while it goes in, then a sheet says what happened in plain words. The work itself is
 * {@link ContentInstaller#installNow}; the old RimDroid page stays only for the classic screens.
 */
final class ZipInstall {

    /** Below this the work is usually done before a "working" sheet could be read: show none. */
    static final long WAIT_SHEET_DELAY_MS = 450;

    private ZipInstall() {}

    /**
     * Install {@code uris} into {@code gi}: mods into Mods/, {@code dlc} into Data/ (a zipped GOG
     * installer places itself either way, and a mod goes into Mods/ also when it was added as an expansion).
     * {@code after} runs on the main thread once it's done.
     */
    static void run(Activity a, GameInstance gi, List<Uri> uris, boolean dlc, Runnable after) {
        if (uris == null || uris.isEmpty()) return;
        if (gi == null) {
            new Sheet(a, a.getString(R.string.pd_zi_no_game_title))
                    .icon(R.drawable.ic_pd_s_alert, Sheet.TINT_WARN)
                    .message(a.getString(R.string.pd_zi_no_game))
                    .ok(a.getString(R.string.pd_zi_done), null).show();
            return;
        }
        if (AtWork.closing(a)) return;
        String first = ContentInstaller.displayName(a, uris.get(0));
        Sheet wait = waiting(a, uris.size() == 1
                ? a.getString(R.string.pd_zi_adding_one, first)
                : a.getString(R.string.pd_zi_adding_many, uris.size()));
        Handler main = new Handler(Looper.getMainLooper());
        boolean[] done = { false };
        main.postDelayed(() -> { if (!done[0] && !a.isFinishing()) wait.show(); }, WAIT_SHEET_DELAY_MS);

        AtWork.files("rd-zip-install", () -> {
            ContentInstaller.Outcome o;
            try {
                o = ContentInstaller.installNow(a, uris, gi, dlc, null);
                // Say the mod's own name (as the Mods list does), not its folder's. An expansion isn't in Mods: its
                // folder has its name.
                java.io.File mods = new java.io.File(gi.getGamePath(), "Mods");
                if (dlc) o.imported.removeAll(o.toMods);   // the expansions first, then the mods
                named(mods, dlc ? o.toMods : o.imported);
                named(mods, o.updated);
                if (dlc) o.imported.addAll(o.toMods);
            } catch (RuntimeException e) {
                o = new ContentInstaller.Outcome();
                o.errors.add(e.getMessage() != null ? e.getMessage() : e.toString());
            }
            ContentInstaller.Outcome out = o;
            main.post(() -> {
                done[0] = true;
                wait.dismiss();
                if (a.isFinishing() || a.isDestroyed()) return;
                result(a, out, dlc, uris.size(), first);
                if (after != null) after.run();
            });
        });
    }

    /** What shows while something goes in; hiding it doesn't stop the work. */
    static Sheet waiting(Activity a, CharSequence title) {
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setIndeterminateTintList(ColorStateList.valueOf(PdUi.AMBER));
        FrameLayout barBox = new FrameLayout(a);
        int pad = PdUi.dp(a, 4);
        barBox.setPadding(pad, PdUi.dp(a, 6), pad, PdUi.dp(a, 4));
        barBox.addView(bar, new FrameLayout.LayoutParams(-1, PdUi.dp(a, 6)));
        return new Sheet(a, title)
                .icon(R.drawable.ic_pd_s_archive, Sheet.TINT_AMBER)
                .message(a.getString(R.string.pd_zi_wait))
                .content(barBox)
                .ok(a.getString(R.string.pd_zi_hide), null);
    }

    private static void result(Activity a, ContentInstaller.Outcome o, boolean asDlc, int files, String fileName) {
        // Mods that were added as an expansion are mods. Both in one zip: the expansions first, the mods below.
        boolean dlc = asDlc && o.toMods.size() < o.imported.size();
        List<String> went = dlc ? o.imported.subList(0, o.imported.size() - o.toMods.size()) : o.imported;
        boolean any = !o.imported.isEmpty();
        boolean clean = any && o.errors.isEmpty();
        String title;
        List<String> lines = new ArrayList<>();
        if (clean) {
            title = added(a, dlc, went);
            if (went.size() > 1) lines.add(String.join(", ", went));
            if (!o.updated.isEmpty()) {
                lines.add(o.updated.size() == 1 && o.imported.size() == 1
                        ? a.getString(R.string.pd_zi_replaced_one)
                        : a.getString(R.string.pd_zi_replaced_many, String.join(", ", o.updated)));
            } else {
                lines.add(a.getString(dlc ? R.string.pd_zi_dlc_ready
                        : went.size() == 1 ? R.string.pd_zi_mod_off_one : R.string.pd_zi_mod_off_many));
            }
            if (dlc && !o.toMods.isEmpty()) {
                lines.add(added(a, false, o.toMods) + (o.toMods.size() > 1 ? "\n" + String.join(", ", o.toMods) : ""));
                lines.add(a.getString(o.toMods.size() == 1 ? R.string.pd_zi_mod_off_one : R.string.pd_zi_mod_off_many));
            }
            if (o.copiesRemoved > 0)
                lines.add(a.getResources().getQuantityString(R.plurals.pd_zi_copies_removed, o.copiesRemoved, o.copiesRemoved));
        } else if (any) {
            title = a.getString(R.string.pd_zi_partly);
            lines.add(a.getString(R.string.pd_zi_went_in, String.join(", ", o.imported)));
            lines.add(a.getString(R.string.pd_zi_didnt, plain(a, o.errors)));
        } else {
            title = files == 1 ? a.getString(R.string.pd_zi_failed_one, fileName) : a.getString(R.string.pd_zi_failed_many);
            lines.add(o.errors.isEmpty() ? a.getString(R.string.pd_zi_err_unknown) : plain(a, o.errors));
        }
        new Sheet(a, title)
                .icon(clean ? R.drawable.ic_pd_s_check : R.drawable.ic_pd_s_alert, clean ? Sheet.TINT_OK : Sheet.TINT_WARN)
                .message(String.join("\n\n", lines))
                .ok(a.getString(R.string.pd_zi_done), null)
                .show();
        Haptics.play(a.getWindow().getDecorView(), clean ? Haptics.SUCCESS : Haptics.ERROR);
    }

    private static String added(Activity a, boolean dlc, List<String> names) {
        return names.size() == 1 ? a.getString(R.string.pd_zi_added_one, names.get(0))
                : a.getString(dlc ? R.string.pd_zi_added_dlcs : R.string.pd_zi_added_mods, names.size());
    }

    private static final java.util.regex.Pattern NAME =
            java.util.regex.Pattern.compile("<name>\\s*([^<]+?)\\s*</name>", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Folder names to the names in their About/About.xml, where there is one. */
    private static void named(java.io.File mods, List<String> folders) {
        for (int i = 0; i < folders.size(); i++) {
            java.io.File about = new java.io.File(new java.io.File(mods, folders.get(i)), "About/About.xml");
            if (!about.isFile() || about.length() > 512 * 1024) continue;
            try {
                String xml = new String(java.nio.file.Files.readAllBytes(about.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                java.util.regex.Matcher m = NAME.matcher(xml);
                if (m.find()) {
                    String n = android.text.Html.fromHtml(m.group(1), android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
                    if (!n.isEmpty()) folders.set(i, n);
                }
            } catch (Exception ignored) { }
        }
    }

    /** The importer's errors, the known ones in plain words. */
    private static String plain(Activity a, List<String> errors) {
        List<String> out = new ArrayList<>();
        for (String e : errors) {
            String low = e.toLowerCase(java.util.Locale.ROOT);
            if (low.contains("about/about.xml")) out.add(a.getString(R.string.pd_zi_err_no_mod));
            else if (low.contains("read failed")) out.add(a.getString(R.string.pd_zi_err_read));
            else if (low.contains("enospc") || low.contains("no space")) out.add(a.getString(R.string.pd_zi_err_space));
            else if (low.contains("zip") && (low.contains("invalid") || low.contains("end header") || low.contains("not a"))) out.add(a.getString(R.string.pd_zi_err_not_zip));
            else out.add(e);
        }
        // The same plain line for several files once is enough.
        return String.join("\n", new java.util.LinkedHashSet<>(out));
    }
}
