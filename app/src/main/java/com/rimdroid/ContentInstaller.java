package com.rimdroid;

import android.app.Activity;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.rimdroid.game.GameInstance;
import com.rimdroid.game.GameInstanceManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Installs picked files (mods or DLC) into a chosen instance. One unified flow: the user picks
 * one or multiple files from anywhere on the phone (SAF — no storage permission needed, works
 * for the /Download/RimDroid zips too), then picks the target instance and Mod/DLC.
 *   • Mod zip → instance/Mods/&lt;folder&gt;
 *   • DLC zip → instance/Data/&lt;folder&gt;   (where RimWorld expects official expansions)
 * Both reuse {@link ModImporter} (finds the About/About.xml root and strips wrappers like the depot's
 * {@code Data/} folder).
 *   • GOG DLC installer (a {@code .sh}, as it is or inside a zip) → extracted by
 *     {@link GogInstallerExtractor} into the instance root, since its payload is already
 *     game-relative (carries a ready-made {@code Data/<Expansion>}). It has no About/About.xml, so
 *     the ModImporter path can't handle it.
 */
public final class ContentInstaller {
    private static final String TAG = "RimDroid/Content";

    private ContentInstaller() {}

    /** After the user has picked a zip (SAF), choose target instance + Mod/DLC, then install. */
    public static void showTargetDialog(Activity act, Uri zipUri) {
        showTargetDialog(act, Collections.singletonList(zipUri));
    }

    /** After the user has picked zip file(s) (SAF), choose target instance + Mod/DLC, then install. */
    public static void showTargetDialog(Activity act, List<Uri> zipUris) {
        if (zipUris == null || zipUris.isEmpty()) return;
        final List<GameInstance> instances = GameInstanceManager.requireSingleton().getInstances();
        if (instances.isEmpty()) {
            Toast.makeText(act, "No instances yet — download or install the game first.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        float dp = act.getResources().getDisplayMetrics().density;
        int pad = (int) (16 * dp);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, 0);

        box.addView(label(act, zipUris.size() > 1 ? "Files" : "File"));
        TextView fileTv = new TextView(act);
        fileTv.setText(displayNames(act, zipUris));
        box.addView(fileTv);

        box.addView(label(act, "Install into instance"));
        final Spinner spInst = new Spinner(act);
        List<String> names = new ArrayList<>();
        for (GameInstance gi : instances) names.add(gi.getName());
        spInst.setAdapter(adapter(act, names));
        box.addView(spInst);

        box.addView(label(act, "Type"));
        final RadioGroup rg = new RadioGroup(act);

        final RadioButton rbMod = new RadioButton(act);
        rbMod.setId(View.generateViewId());
        rbMod.setText("Mod → Mods/");

        final RadioButton rbDlc = new RadioButton(act);
        rbDlc.setId(View.generateViewId());
        rbDlc.setText("DLC → Data/");

        rg.addView(rbMod);
        rg.addView(rbDlc);
        rg.check(rbMod.getId());

        box.addView(rg);

        // A zipped GOG installer places its own content (Data/<Expansion>), so the choice above is
        // ignored for it — say so rather than let the picked radio look meaningful.
        TextView hint = new TextView(act);
        hint.setText("A zipped GOG DLC installer (.sh inside a .zip) is detected automatically "
                + "and installs itself into Data/.");
        hint.setPadding(0, (int) (8 * dp), 0, 0);
        box.addView(hint);

        new MaterialAlertDialogBuilder(act)
                .setTitle("Install mod / DLC")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Install", (d, w) -> {
                    GameInstance inst = instances.get(spInst.getSelectedItemPosition());
                    boolean intoData = rg.getCheckedRadioButtonId() == rbDlc.getId();
                    install(act, zipUris, inst, intoData);
                })
                .show();
    }

    /** Copy the picked zip to cache, then import it into the instance's Mods or Data folder. */
    public static void install(Activity act, Uri zipUri, GameInstance instance, boolean intoData) {
        install(act, Collections.singletonList(zipUri), instance, intoData);
    }

    /** Copy the picked zip file(s) to cache, then import them into the instance's Mods or Data folder. */
    public static void install(Activity act, List<Uri> zipUris, GameInstance instance, boolean intoData) {
        install(act, zipUris, instance, intoData, null);
    }

    /** Hooks for a caller that installs on the player's behalf ("Install missing" in the mod sorter). */
    public interface Extras {
        /** Worker thread, once something got installed; the text returned goes into the result dialog. */
        default String afterInstall() { return null; }
        /** Main thread, just before the result dialog shows (e.g. to go back to another screen). */
        default void beforeReport() {}
        /** The last paragraph of the result dialog, or null. */
        default String note() { return null; }
    }

    /** What one install did: the folders that went in, the errors, the copies it replaced. */
    public static final class Outcome {
        public final List<String> imported = new ArrayList<>();
        public final List<String> errors = new ArrayList<>();
        /** Folders that were already there and were replaced (a mod updated from a zip). */
        public final List<String> updated = new ArrayList<>();
        /** What was added as an expansion but is a mod: these of {@link #imported} are in Mods, the others in Data. */
        public final List<String> toMods = new ArrayList<>();
        /** Older copies of the same mod (other folder names, same packageId) taken away. */
        public int copiesRemoved;
        /** What {@link Extras#afterInstall()} returned, or null. */
        public String afterText;
    }

    /**
     * Copy the picked file(s) to cache and import them into the instance's Mods or Data folder. Into Data goes only
     * what is Ludeon's own: a mod goes into Mods whatever was asked for.
     * Runs on the caller's thread (never the main one); shows nothing. Used by the new-look
     * install sheet (premium ZipInstall) and by {@link #install} below.
     */
    public static Outcome installNow(Context ctx, List<Uri> zipUris, GameInstance instance, boolean intoData,
                                     Extras extras) {
        Outcome o = new Outcome();
        final File destDir = new File(instance.getGamePath(), intoData ? "Data" : "Mods");
        final int totalFiles = zipUris.size();
        // An expansion that goes in (a DLC zip, a GOG installer) is marked with the game's
        // version, for the Store's "made for 1.7" line after a game update (Dec 19).
        final File gameRoot = new File(instance.getGamePath());
        final File dataDir = new File(gameRoot, "Data");
        final java.util.Map<String, String> expansionsBefore = com.rimdroid.premium.ExpansionVersions.snapshot(dataDir);

        int index = 0;
        for (Uri zipUri : zipUris) {
            String fileName = displayName(ctx, zipUri);
            String fallback = stripExt(fileName);
            File cache = new File(ctx.getCacheDir(), "import_content_" + (index++) + ".zip");
            try (InputStream in = ctx.getContentResolver().openInputStream(zipUri);
                 FileOutputStream out = new FileOutputStream(cache)) {
                if (in == null) throw new java.io.IOException("Unable to open input stream");
                byte[] b = new byte[65536];
                int n;
                // Stop only on EOF (-1) — read() may return 0 without EOF, and ">0" would truncate
                // the cached copy of a large pack (caused a patch file to land as 0 bytes).
                while ((n = in.read(b)) != -1) out.write(b, 0, n);
            } catch (Exception e) {
                o.errors.add(fileName + ": Read failed - " + e.getMessage());
                //noinspection ResultOfMethodCallIgnored
                cache.delete();
                continue;
            }

            if (GogInstallerExtractor.looksLikeGogBundle(cache)) {
                installGogInstaller(ctx, cache, instance, fileName, o.imported, o.errors);
                continue;
            }

            ModImporter.Result r = intoData ? ModImporter.importExpansions(cache, gameRoot, fallback)
                    : ModImporter.importZip(cache, destDir, fallback, true);
            o.toMods.addAll(r.toMods);
            o.copiesRemoved += r.copiesRemoved;
            o.updated.addAll(r.updated);
            //noinspection ResultOfMethodCallIgnored
            cache.delete();

            o.imported.addAll(r.imported);
            if (!r.ok())
                for (String err : r.errors) o.errors.add(totalFiles > 1 ? fileName + ": " + err : err);
        }

        com.rimdroid.premium.ExpansionVersions.markChanged(dataDir, expansionsBefore,
                GameBuilds.installedVersion(gameRoot));
        o.afterText = extras == null || o.imported.isEmpty() ? null : extras.afterInstall();
        return o;
    }

    /** As above; {@code extras} (may be null) adds the steps of {@link Extras}. */
    public static void install(Activity act, List<Uri> zipUris, GameInstance instance, boolean intoData,
                               Extras extras) {
        if (zipUris == null || zipUris.isEmpty()) return;
        final Handler main = new Handler(Looper.getMainLooper());
        final int totalFiles = zipUris.size();
        Toast.makeText(act, totalFiles > 1 ? "Installing " + totalFiles + " files…" : "Installing…", Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            final Outcome o = installNow(act, zipUris, instance, intoData, extras);
            final List<String> allImported = o.imported, allErrors = o.errors, allUpdated = o.updated;
            final int[] copiesRemoved = { o.copiesRemoved };
            final String afterText = o.afterText;
            main.post(() -> {
                String msg;
                if (allErrors.isEmpty() && !allImported.isEmpty()) {
                    msg = "Installed into " + (!intoData || o.toMods.size() == allImported.size() ? "Mods"
                            : o.toMods.isEmpty() ? "Data" : "Data and Mods") + " of " + instance.getName()
                            + ":" + bullets(allImported);
                } else if (!allImported.isEmpty()) {
                    msg = "Installed:" + bullets(allImported)
                            + "\n\nErrors:\n" + String.join("\n", allErrors);
                } else {
                    msg = "Install failed:\n" + String.join("\n", allErrors.isEmpty() ? Collections.singletonList("Unknown error") : allErrors);
                }
                // A mod that was already there: say it was replaced, not added beside it.
                if (!allUpdated.isEmpty())
                    msg += "\n\n" + (allUpdated.size() == 1 && allImported.size() == 1
                            ? "It replaced the copy that was already installed."
                            : "Replaced the copy already installed:" + bullets(allUpdated));
                if (copiesRemoved[0] > 0)
                    msg += "\n\nRemoved " + copiesRemoved[0] + (copiesRemoved[0] == 1 ? " older copy" : " older copies")
                            + " of the same mod.";
                if (afterText != null && !afterText.isEmpty()) msg += "\n\n" + afterText;
                String note = extras == null ? null : extras.note();
                if (note != null && !note.isEmpty()) msg += "\n\n" + note;
                if (extras != null) extras.beforeReport();
                MaterialAlertDialogBuilder report = new MaterialAlertDialogBuilder(act, R.style.ThemeOverlay_RimDroid_ButtonDialog)
                        .setTitle(totalFiles > 1 ? "Installation Complete" : "Install mod / DLC")
                        .setMessage(msg)
                        .setPositiveButton("OK", null);
                // Something went in: "Mods" opens this instance's mod list, unless it is already open
                // (a download started from the Mods screen goes back there before this report).
                androidx.navigation.NavController nav = launcherNav(act);
                if (!allImported.isEmpty() && nav != null && nav.getCurrentDestination() != null
                        && nav.getCurrentDestination().getId() != R.id.mods_fragment) {
                    String name = instance.getName();
                    report.setNeutralButton(R.string.nav_mods, (d, w) -> {
                        android.os.Bundle args = new android.os.Bundle();
                        args.putString(com.rimdroid.fragments.ModsFragment.ARG_INSTANCE, name);
                        try { nav.navigate(R.id.mods_fragment, args); }
                        catch (RuntimeException ignored) { /* the launcher went away meanwhile */ }
                    });
                }
                report.show();
            });
        }, "rd-content-install").start();
    }

    /** The launcher's navigation, or null outside it (the report then has only OK). */
    private static androidx.navigation.NavController launcherNav(Activity act) {
        if (!(act instanceof LauncherActivity) || act.isFinishing()) return null;
        try { return androidx.navigation.Navigation.findNavController(act, R.id.nav_host_fragment); }
        catch (RuntimeException e) { return null; }
    }

    /** One "\n• item" line per item. */
    private static String bullets(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String s : items) sb.append("\n• ").append(s);
        return sb.toString();
    }

    /** Install a GOG installer (a single {@code .sh}, or a zip bundling installers) into
     *  {@code instance}: extract into the game root — its payload is game-relative, so a DLC's
     *  Data/&lt;Expansion&gt; lands where RimWorld expects it — and report the folders that appeared.
     *  Runs on the caller's worker thread. */
    private static void installGogInstaller(Context act, File src, GameInstance instance,
                                           String fileName, List<String> allImported, List<String> allErrors) {
        File gameRoot = new File(instance.getGamePath());
        File dataDir  = new File(gameRoot, "Data");
        try {
            java.util.Set<String> before = listNames(dataDir);
            GogInstallerExtractor.extract(src, gameRoot, act.getCacheDir(), m -> Log.i(TAG, m));
            java.util.Set<String> added = listNames(dataDir);
            added.removeAll(before);
            if (added.isEmpty()) {
                allImported.add(fileName + " (updated files)");
            } else {
                allImported.addAll(added);
            }
        } catch (Exception e) {
            Log.e(TAG, "GOG install failed", e);
            allErrors.add(fileName + ": GOG install failed - " + e.getMessage());
        } finally {
            //noinspection ResultOfMethodCallIgnored
            src.delete();
        }
    }

    /** Names directly inside {@code dir} (empty if absent) — used to diff what an installer added. */
    private static java.util.Set<String> listNames(File dir) {
        java.util.Set<String> names = new java.util.TreeSet<>();
        String[] list = dir.list();
        if (list != null) java.util.Collections.addAll(names, list);
        return names;
    }

    public static String displayName(Context context, Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Exception ignored) {}
        String seg = uri.getLastPathSegment();
        return seg != null ? seg : "mod.zip";
    }

    private static String displayNames(Context context, List<Uri> zipUris) {
        if (zipUris.size() == 1) return displayName(context, zipUris.get(0));
        StringBuilder sb = new StringBuilder();
        sb.append(zipUris.size()).append(" files selected:\n");
        for (Uri uri : zipUris) {
            sb.append("• ").append(displayName(context, uri)).append("\n");
        }
        return sb.toString().trim();
    }

    private static TextView label(Activity act, String text) {
        TextView t = new TextView(act);
        t.setText(text);
        t.setPadding(0, (int) (12 * act.getResources().getDisplayMetrics().density), 0, 0);
        return t;
    }

    private static ArrayAdapter<String> adapter(Activity act, List<String> items) {
        ArrayAdapter<String> a = new ArrayAdapter<>(act, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return a;
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
