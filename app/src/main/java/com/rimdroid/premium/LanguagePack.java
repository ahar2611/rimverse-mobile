package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.rimdroid.BuildConfig;
import com.rimdroid.Haptics;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.ModImporter;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.game.GameLanguage;
import com.rimdroid.mods.CommunityRules;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModSorter;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * RimWorld's own text in a language it doesn't ship (Lanney, Dec 25). That is Indonesian: its
 * translation, made by players in the game's own translation project (Ludeon/RimWorld-Indonesian),
 * is a mod that isn't on the Workshop. A player whose launcher is in that language is asked once
 * whether to add it, and Settings has a row for it as long as it's missing. A copy added here gets
 * the project's newer releases by itself: text only, checked before it goes in.
 */
final class LanguagePack {
    private static final String TAG = "RimDroid/LanguagePack";
    /** The language, as {@link Language#TAGS} has it. */
    private static final String LANG = "id";
    static final String MOD = "alkirhmdni.rimworld.indonesianlanguagepack";
    private static final String RELEASES = "https://github.com/Ludeon/RimWorld-Indonesian/releases/";
    private static final String NAME = "RimWorld-Indonesian-Language-Pack";
    private static final long MAX_ZIP = 30L * 1024 * 1024, MAX_TEXT = 200L * 1024 * 1024;
    private static final long CHECK_MS = 24L * 60 * 60 * 1000;
    private static final String PREFS = "rd_language_pack", KEY_ASKED = "asked", KEY_CHECKED = "checkedAt";
    /** In the mod's folder: the release it is. Only a copy added here has it. */
    private static final String STAMP = ".rd_release";

    enum State { FINE, OFF, MISSING }

    /** One at a time: a player's tap and the update check. */
    private static final Object LOCK = new Object();

    private LanguagePack() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The launcher shows the language this is for: nothing to look up for everybody else. */
    static boolean possible(Context c) {
        return LANG.equals(GameLanguage.code(c.getResources().getConfiguration().getLocales().get(0)));
    }

    /** Asked by itself once, never again after an answer. */
    static boolean askedBefore(Context c) { return prefs(c).getBoolean(KEY_ASKED, false); }

    static String language(Context c) {
        return Language.label(c, Language.indexOf(Locale.forLanguageTag(LANG)));
    }

    /** Whether the game copy needs it. Reads folders: not on the main thread. */
    static State state(GameInstance gi) {
        if (gi == null || !gi.isInstalled() || !GameLanguage.misses(gi, Locale.forLanguageTag(LANG))) return State.FINE;
        File dir = new File(gi.getGamePath());
        if (folder(dir) == null) return State.MISSING;
        List<String> on = ModList.activeOrder(dir);
        return on != null && on.contains(MOD) ? State.FINE : State.OFF;
    }

    /** The mod's folder in the game copy, or null. */
    private static File folder(File dir) {
        File[] mods = new File(dir, "Mods").listFiles(File::isDirectory);
        if (mods != null) for (File m : mods) if (MOD.equals(ModList.idOf(m))) return m;
        return null;
    }

    /** {@link #state} in the background, the answer on the main thread. */
    static void look(GameInstance gi, Consumer<State> then) {
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            State s = state(gi);
            main.post(() -> then.accept(s));
        }, "rd-language-pack").start();
    }

    /** The question. {@code after}: the mod list changed. */
    static void ask(PremiumActivity a, GameInstance gi, Runnable after) {
        new Sheet(a, a.getString(R.string.pd_lp_title, language(a)))
                .icon(R.drawable.ic_pd_s_globe, Sheet.TINT_AMBER)
                .message(a.getString(R.string.pd_lp_meta))
                .cancelLabel(a.getString(R.string.pd_crash_not_now))
                .confirm(a.getString(R.string.pd_lp_add), false, () -> add(a, gi, after))
                .onClose(() -> prefs(a).edit().putBoolean(KEY_ASKED, true).apply())
                .show();
    }

    private static void add(PremiumActivity a, GameInstance gi, Runnable after) {
        if (InstanceShortcuts.isGameRunning(a)) { a.say(a.getString(R.string.update_game_running), Haptics.WARNING); return; }
        if (AtWork.closing(a)) return;
        Sheet wait = ZipInstall.waiting(a, a.getString(R.string.pd_zi_adding_one, language(a)));
        Handler main = new Handler(Looper.getMainLooper());
        boolean[] done = { false };
        main.postDelayed(() -> { if (!done[0] && !a.isFinishing()) wait.show(); }, ZipInstall.WAIT_SHEET_DELAY_MS);
        Context app = a.getApplicationContext();
        AtWork.files("rd-language-pack", () -> {
            String error = null;
            try {
                synchronized (LOCK) {
                    File dir = new File(gi.getGamePath());
                    if (folder(dir) == null) install(app, dir, latest());
                    if (InstanceShortcuts.isGameRunning(app)) error = app.getString(R.string.update_game_running);
                    else if (!switchOn(app, dir)) error = "";
                }
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Not added", e);
                String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
                error = m.contains("enospc") || m.contains("no space") ? a.getString(R.string.pd_zi_err_space) : "";
            }
            String failed = error;
            main.post(() -> {
                done[0] = true;
                wait.dismiss();
                if (a.isFinishing() || a.isDestroyed()) return;
                if (failed == null) a.say(a.getString(R.string.pd_lp_done, language(a)), Haptics.SUCCESS);
                else a.say(failed.isEmpty() ? a.getString(R.string.pd_s_dl_failed, language(a)) : failed, Haptics.ERROR);
                if (after != null) after.run();
            });
        });
    }

    /** At most once a day: a newer release takes the place of the copy added here. Off the main thread. */
    static void updateInBackground(Context context, GameInstance gi) {
        Context app = context.getApplicationContext();
        if (TestApp.ON || gi == null || !possible(app)) return;
        SharedPreferences p = prefs(app);
        long now = System.currentTimeMillis(), at = p.getLong(KEY_CHECKED, 0);
        if (at > 0 && now >= at && now - at < CHECK_MS) return;
        synchronized (LOCK) {
            File dir = new File(gi.getGamePath());
            File mod = folder(dir);
            String have = mod == null ? null : stamp(mod);
            try {
                if (have != null && GameLanguage.misses(gi, Locale.forLanguageTag(LANG))) {
                    String latest = latest();
                    if (!latest.equals(have)) {
                        if (InstanceShortcuts.isGameRunning(app)) return;   // next time
                        install(app, dir, latest);
                    }
                }
                p.edit().putLong(KEY_CHECKED, now).apply();
            } catch (IOException | RuntimeException e) {
                Log.i(TAG, "Not checked for a newer release: " + e);
            }
        }
    }

    private static String stamp(File mod) {
        File f = new File(mod, STAMP);
        if (!f.isFile() || f.length() > 200) return null;
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return null;
        }
    }

    /** The newest release: GitHub's "latest" address leads to the file under its release's name. */
    private static String latest() throws IOException {
        HttpURLConnection h = open(RELEASES + "latest/download/" + NAME + ".zip");
        try {
            h.setInstanceFollowRedirects(false);
            h.setRequestMethod("HEAD");
            String to = h.getHeaderField("Location");
            String release = releaseIn(to);
            if (release == null) throw new IOException("HTTP " + h.getResponseCode() + ", leads to " + to);
            return release;
        } finally {
            h.disconnect();
        }
    }

    /** "v1.7.13" in ".../releases/download/v1.7.13/RimWorld-Indonesian-Language-Pack.zip"; null for any other address. */
    static String releaseIn(String address) {
        String start = RELEASES + "download/", end = "/" + NAME + ".zip";
        if (address == null || !address.startsWith(start) || !address.endsWith(end)
                || address.length() <= start.length() + end.length()) return null;
        String r = address.substring(start.length(), address.length() - end.length());
        return r.matches("[A-Za-z0-9._%+-]{1,100}") ? r : null;
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(30_000);
        h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
        return h;
    }

    /** Downloads the release, looks into it and puts it into Mods (built beside it, swapped in when whole). */
    private static void install(Context app, File dir, String release) throws IOException {
        File zip = new File(app.getCacheDir(), "language_pack.zip");
        try {
            HttpURLConnection h = open(RELEASES + "download/" + release + "/" + NAME + ".zip");
            try {
                int code = h.getResponseCode();
                if (code != 200) throw new IOException("HTTP " + code);
                try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(zip)) {
                    byte[] buf = new byte[64 * 1024];
                    long all = 0;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        if ((all += n) > MAX_ZIP) throw new IOException("Too large");
                    }
                }
            } finally {
                h.disconnect();
            }
            if (!textOnly(zip)) throw new IOException(release + " is not the translation we expect");
            ModImporter.Result r = ModImporter.importZip(zip, new File(dir, "Mods"), NAME, true);
            if (!r.ok()) throw new IOException(String.join(", ", r.errors));
            File mod = folder(dir);
            if (mod == null) throw new IOException("Not in Mods afterwards");
            Files.write(new File(mod, STAMP).toPath(), release.getBytes(StandardCharsets.UTF_8));
            Log.i(TAG, release + " is in " + mod.getName());
        } finally {
            //noinspection ResultOfMethodCallIgnored
            zip.delete();
        }
    }

    private static final Pattern ID = Pattern.compile("<packageId>\\s*([^<]*?)\\s*</packageId>", Pattern.CASE_INSENSITIVE);

    /** This mod and nothing but words: its About folder, its Languages folder, and text files beside them. */
    static boolean textOnly(File zip) {
        boolean ours = false;
        long size = 0;
        try (ZipFile z = new ZipFile(zip)) {
            for (Enumeration<? extends ZipEntry> e = z.entries(); e.hasMoreElements();) {
                ZipEntry f = e.nextElement();
                if (f.isDirectory()) continue;
                String name = f.getName().toLowerCase(Locale.ROOT).replace('\\', '/');
                int top = name.indexOf('/');
                if (top < 0) return false;
                String in = name.substring(top + 1);
                boolean text = name.endsWith(".xml") || name.endsWith(".txt") || name.endsWith(".md");
                if (!text && !name.endsWith(".png") && !name.endsWith("/license")) return false;
                if (in.contains("/") && !in.startsWith("about/") && !in.startsWith("languages/")) return false;
                if ((size += Math.max(0, f.getSize())) > MAX_TEXT) return false;
                if (in.equals("about/about.xml")) {
                    if (ours || f.getSize() > 512 * 1024) return false;
                    byte[] b = new byte[(int) Math.max(0, f.getSize())];
                    try (java.io.DataInputStream d = new java.io.DataInputStream(z.getInputStream(f))) { d.readFully(b); }
                    Matcher m = ID.matcher(new String(b, StandardCharsets.UTF_8));
                    if (!m.find() || !MOD.equals(m.group(1).toLowerCase(Locale.ROOT))) return false;
                    ours = true;
                }
            }
        } catch (IOException e) {
            return false;
        }
        return ours;
    }

    private static boolean switchOn(Context app, File dir) {
        ModList.ensureConfig(dir);
        // Harmony and the launcher's own mod as Play would set them up: this can be a new game copy's first
        // change, and a Harmony that is on without its folder says nothing about its place (before the game).
        BundledMobileUiMod.sync(app, dir);
        List<String> order = ModList.activeOrder(dir);
        if (order == null) return false;
        if (!order.contains(MOD)) order.add(MOD);
        return ModList.writeOrder(dir,
                ModSorter.sort(order, ModList.byId(ModList.installed(dir)), CommunityRules.load(app)).order);
    }
}
