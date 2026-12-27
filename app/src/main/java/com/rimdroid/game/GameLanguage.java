package com.rimdroid.game;

import android.app.LocaleManager;
import android.content.Context;
import android.os.LocaleList;
import android.util.Log;

import com.rimdroid.InstanceSettings;
import com.rimdroid.mods.ModList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The game's language (Prefs.xml langFolderName) and the launcher's stay the same (Lanney, Dec 21).
 * A launcher change reaches the game at its next start ({@link #syncToGame}); a pick in the game's
 * own language list (the mod saves it at once) reaches the launcher when it comes back to the front
 * ({@link #syncFromGame}). The first game of an install starts in the launcher's or phone's language
 * (B11, Dec 20).
 *
 * <p>RimWorld has no Indonesian of its own: a mod brings it (our Mobile UI its own texts, the
 * translators' language pack the game's). While none that is on does, the game can only speak
 * English. That English is nobody's pick: the launcher stays Indonesian, and the game gets its
 * language as soon as it can load it.
 */
public final class GameLanguage {
    private static final String TAG = "RimDroid/GameLanguage";

    private GameLanguage() {}

    /** The instance's Config/Prefs.xml. */
    private static File prefsFile(GameInstance gi) {
        return new File(new File(gi.getConfigDataDir(), "Config"), "Prefs.xml");
    }

    /** What the launcher and the game were last in step on: beside Prefs.xml, read fresh by both processes. */
    private static File stateFile(GameInstance gi) {
        return new File(new File(gi.getConfigDataDir(), "Config"), "rimverse-language.properties");
    }

    private static Properties readState(GameInstance gi) {
        Properties p = new Properties();
        File f = stateFile(gi);
        if (f.isFile()) {
            try (java.io.InputStream in = new java.io.FileInputStream(f)) { p.load(in); } catch (IOException ignored) {}
        }
        return p;
    }

    /** {@code lacks}: the game is in English only because it can't load the launcher's language. */
    private static void writeState(GameInstance gi, String game, String launcher, boolean lacks) throws IOException {
        Properties p = new Properties();
        p.setProperty("game", game == null ? "" : game);
        p.setProperty("launcher", launcher);
        p.setProperty("lacks", String.valueOf(lacks));
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        p.store(out, "Rimverse: launcher and game language last in step");
        File f = stateFile(gi);
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        writeSynced(f, out.toByteArray());
    }

    /** The game's language folder from Prefs.xml, or null when it names none (English then). */
    static String folderIn(String xml) {
        if (xml == null) return null;
        Matcher m = LANG.matcher(xml);
        return m.find() && !m.group(1).isEmpty() ? m.group(1) : null;
    }

    private static String readPrefs(File prefs) throws IOException {
        return prefs.isFile() ? new String(Files.readAllBytes(prefs.toPath()), StandardCharsets.UTF_8) : null;
    }

    /** The launcher's languages (premium/Language.java): RimWorld's key for each. */
    private static final String[][] LAUNCHER = {
            {"en", "English"}, {"ru", "Russian"}, {"es", "Spanish"}, {"es", "SpanishLatin"},
            {"pt-BR", "PortugueseBrazilian"}, {"pt-BR", "Portuguese"}, {"zh-CN", "ChineseSimplified"}, {"de", "German"}, {"fr", "French"}, {"ja", "Japanese"}, {"ko", "Korean"}, {"pl", "Polish"}, {"it", "Italian"}, {"tr", "Turkish"}, {"uk", "Ukrainian"}, {"cs", "Czech"}, {"zh-TW", "ChineseTraditional"}, {"sk", "Slovak"}, {"hu", "Hungarian"}, {"nl", "Dutch"}, {"sv", "Swedish"}, {"nb", "Norwegian"}, {"da", "Danish"}, {"fi", "Finnish"}, {"el", "Greek"}, {"ro", "Romanian"}, {"ca", "Catalan"}, {"et", "Estonian"}, {"id", "Indonesian"}};

    /** The launcher's language tag for a game language folder, or null for one the launcher doesn't have. */
    static String launcherTag(String folder) {
        String key = folder == null ? "English" : keyOf(folder);
        for (String[] l : LAUNCHER) if (l[1].equalsIgnoreCase(key)) return l[0];
        return null;
    }

    private static LocaleList appLocales(Context c) {
        LocaleManager lm = c.getSystemService(LocaleManager.class);
        return lm != null ? lm.getApplicationLocales() : LocaleList.getEmptyLocaleList();
    }

    private static LocaleList systemLocales(Context c) {
        LocaleManager lm = c.getSystemService(LocaleManager.class);
        return lm != null ? lm.getSystemLocales() : LocaleList.getDefault();
    }

    /** The launcher's language setting: the one picked in the app, or the phone's. */
    public static String launcherKey(Context c) {
        LocaleList app = appLocales(c);
        if (!app.isEmpty()) return "app:" + app.get(0).toLanguageTag();
        LocaleList sys = systemLocales(c);
        return "sys:" + (sys.isEmpty() ? "" : sys.get(0).toLanguageTag());
    }

    /**
     * Before the game starts (Lanney, Dec 21: the launcher and the game always speak the same language).
     * When the launcher's language changed since they were last in step, the game gets it too: the
     * first of its languages RimWorld ships, English when none. The first game of an install starts
     * in the launcher's (or the phone's) language, as B11 did; a language the player already picked
     * in the game before this existed stays.
     */
    public static void syncToGame(Context c, GameInstance gi, InstanceSettings is) {
        File prefs = prefsFile(gi);
        try {
            String xml = readPrefs(prefs);
            String game = folderIn(xml);
            String key = launcherKey(c);
            Properties st = readState(gi);
            String synced = st.getProperty("launcher");
            if (synced == null && game != null) {   // in step from here on, the player's pick stands
                writeState(gi, game, key, false);
                is.setLanguageDefaulted();
                return;
            }
            List<Locale> want = launcherLocales(c);
            boolean behind = key.equals(synced) && lacked(st, want) && same(game, st.getProperty("game"));
            if (key.equals(synced) && !behind) return;
            List<String> loadable = loadable(gi, want);
            String folder = pick(want, loadable);
            if (behind && folder == null) return;   // still can't load it
            boolean lacks = lacks(want, loadable);
            if (folder == null) folder = game == null ? null : english(loadable);
            if (folder != null && !folder.equals(game)) {
                File dir = prefs.getParentFile();
                if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
                writeSynced(prefs, withLanguage(xml, folder).getBytes(StandardCharsets.UTF_8));
                Log.i(TAG, "game language follows the launcher: " + folder);
            }
            // With nothing written, the game names its own English in Prefs.xml: no pick either.
            writeState(gi, folder != null ? folder : lacks ? english(loadable) : null, key, lacks);
            is.setLanguageDefaulted();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "cannot set the game language in " + prefs, e);
        }
    }

    /**
     * When the launcher comes back to the front: a language picked in the game since they were last
     * in step becomes the launcher's too (Android then reopens the launcher's screens in it). A game
     * language the launcher doesn't have leaves the launcher as it is. True when it changed the launcher.
     */
    public static boolean syncFromGame(Context c, GameInstance gi) {
        if (gi == null) return false;
        try {
            String game = folderIn(readPrefs(prefsFile(gi)));
            Properties st = readState(gi);
            String synced = st.getProperty("game");
            if (game == null || game.equals(synced)) return false;
            String tag = launcherTag(game);
            LocaleList app = appLocales(c), sys = systemLocales(c);
            String phone = sys.isEmpty() ? "en" : launcherLanguage(sys.get(0));
            String key = launcherKey(c);
            if (isEnglish(game)) {
                // The game falls back to English by itself when the mod that brought its language is off.
                List<Locale> want = launcherLocales(c);
                if (lacks(want, loadable(gi, want))) {
                    writeState(gi, game, key, true);
                    return false;
                }
            }
            boolean changed = false;
            if (tag != null) {
                String want = launcherLanguage(Locale.forLanguageTag(tag));
                String shown = shownLanguage(app.isEmpty() ? phone : launcherLanguage(app.get(0)));
                if (!want.equals(shown)) {
                    LocaleManager lm = c.getSystemService(LocaleManager.class);
                    if (lm != null) {
                        boolean followPhone = want.equals(phone);
                        lm.setApplicationLocales(followPhone ? LocaleList.getEmptyLocaleList() : LocaleList.forLanguageTags(tag));
                        key = followPhone ? "sys:" + sys.get(0).toLanguageTag() : "app:" + Locale.forLanguageTag(tag).toLanguageTag();
                        changed = true;
                        Log.i(TAG, "launcher language follows the game: " + game);
                    }
                }
            }
            writeState(gi, game, key, false);
            return changed;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "cannot read the game language", e);
            return false;
        }
    }

    /** The language the launcher shows for a locale's language: its own, or English. */
    private static String shownLanguage(String lang) {
        for (String[] l : LAUNCHER) if (launcherLanguage(Locale.forLanguageTag(l[0])).equals(lang)) return lang;
        return "en";
    }

    /**
     * The locale's language code. Indonesian is "in" to Java up to Android 14 and "id" from
     * Android 15 on, whatever tag the locale was made from: always "id" here.
     */
    public static String code(Locale l) {
        String lang = l.getLanguage();
        return "in".equals(lang) ? "id" : lang;
    }

    /**
     * A locale as the launcher tells its languages apart: the language, except Chinese, which is
     * zh-CN or zh-TW by its script or region. Comparing bare languages made Simplified and Traditional
     * "the same", so switching between them in the game never reached the launcher (Dec 21 check).
     */
    static String launcherLanguage(Locale l) {
        String lang = code(l);
        if (!"zh".equals(lang)) return lang;
        String script = l.getScript(), country = l.getCountry();
        boolean traditional = !script.isEmpty() ? "Hant".equals(script)
                : "TW".equals(country) || "HK".equals(country) || "MO".equals(country);
        return traditional ? "zh-TW" : "zh-CN";
    }

    private static List<Locale> launcherLocales(Context c) {
        LocaleList app = appLocales(c);
        return toList(app.isEmpty() ? systemLocales(c) : app);
    }

    /** No language named is English too. */
    private static boolean isEnglish(String folder) {
        return folder == null || folder.isEmpty() || "English".equalsIgnoreCase(keyOf(folder));
    }

    private static boolean same(String a, String b) {
        return isEnglish(a) ? isEnglish(b) : a.equals(b);
    }

    /**
     * When they were last in step the game couldn't load the launcher's language. A file from before
     * this was written down doesn't say: with Indonesian, new to the launcher, it couldn't.
     */
    static boolean lacked(Properties st, List<Locale> want) {
        String lacks = st.getProperty("lacks");
        return lacks != null ? Boolean.parseBoolean(lacks)
                : isEnglish(st.getProperty("game")) && !want.isEmpty() && "id".equals(launcherLanguage(want.get(0)));
    }

    /** The launcher shows a language that the game can't load ({@code loadable} empty: not known, so no). */
    static boolean lacks(List<Locale> want, List<String> loadable) {
        return !want.isEmpty() && !loadable.isEmpty() && !"en".equals(shownLanguage(launcherLanguage(want.get(0))))
                && pick(want.subList(0, 1), loadable) == null;
    }

    /** RimWorld itself comes without this language (false too when its languages can't be read). */
    public static boolean misses(GameInstance gi, Locale l) {
        List<String> own = installed(new File(gi.getGamePath(), "Data/Core/Languages"));
        return !own.isEmpty() && pick(java.util.Collections.singletonList(l), own) == null;
    }

    /**
     * The language folders the coming game can load. The game merges the Languages folders of every
     * mod that is on with its own; they are looked through only for a launcher language it doesn't ship.
     */
    private static List<String> loadable(GameInstance gi, List<Locale> want) {
        File game = new File(gi.getGamePath());
        List<String> own = installed(new File(game, "Data/Core/Languages"));
        if (!lacks(want, own)) return own;
        List<String> on = ModList.activeOrder(game);   // raw list: only the ids of folders that are there are looked up in it
        File[] mods = new File(game, "Mods").listFiles(File::isDirectory);
        if (on == null || mods == null) return own;
        List<String> out = new ArrayList<>(own);
        for (File mod : mods) {
            String folder = pick(want.subList(0, 1), inMod(mod));
            if (folder != null && !out.contains(folder) && on.contains(ModList.idOf(mod))) out.add(folder);
        }
        return out;
    }

    /** A mod's language folders: at its top or one folder down ("1.7/Languages", "Common/Languages"). */
    static List<String> inMod(File mod) {
        List<String> out = new ArrayList<>(installed(new File(mod, "Languages")));
        File[] subs = mod.listFiles(File::isDirectory);
        if (subs != null) for (File sub : subs)
            if (!"Languages".equals(sub.getName()))
                for (String f : installed(new File(sub, "Languages"))) if (!out.contains(f)) out.add(f);
        return out;
    }

    private static String english(List<String> installed) {
        for (String f : installed) if ("English".equalsIgnoreCase(keyOf(f))) return f;
        return "English";
    }

    private static List<Locale> toList(LocaleList list) {
        List<Locale> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) out.add(list.get(i));
        return out;
    }

    /**
     * Writes through a temp file that is synced to disk before it replaces Prefs.xml, so a crash
     * right after Play (the flag below is set once) never leaves an empty or half-written file.
     */
    private static void writeSynced(File target, byte[] data) throws IOException {
        File tmp = new File(target.getParentFile(), target.getName() + ".rdtmp");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IOException("cannot replace " + target);
        }
    }

    private static final Pattern LANG = Pattern.compile("<langFolderName>\\s*([^<]*?)\\s*</langFolderName>");

    /** Prefs.xml already names a language (any, English included). */
    static boolean hasLanguage(String xml) {
        Matcher m = LANG.matcher(xml);
        return m.find() && !m.group(1).isEmpty();
    }

    /** Prefs.xml with langFolderName set to {@code folder}; a new minimal file when {@code xml} is null. */
    static String withLanguage(String xml, String folder) {
        String tag = "<langFolderName>" + escape(folder) + "</langFolderName>";
        if (xml == null || !xml.contains("</PrefsData>"))
            return "\uFEFF<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<PrefsData>\n  " + tag + "\n</PrefsData>\n";
        Matcher m = Pattern.compile("<langFolderName\\s*/>|<langFolderName>[^<]*</langFolderName>").matcher(xml);
        if (m.find()) return xml.substring(0, m.start()) + tag + xml.substring(m.end());
        return xml.replace("</PrefsData>", "  " + tag + "\n</PrefsData>");
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The game's language folders ("Japanese (日本語)"), .tar packs named without ".tar". */
    static List<String> installed(File languagesDir) {
        List<String> out = new ArrayList<>();
        String[] names = languagesDir.list();
        if (names == null) return out;
        for (String n : names) {
            if (n.startsWith(".")) continue;
            out.add(n.toLowerCase(Locale.ROOT).endsWith(".tar") ? n.substring(0, n.length() - 4) : n);
        }
        java.util.Collections.sort(out);
        return out;
    }

    /**
     * The game folder for the first phone language the game has; null for English or no match.
     * A phone set to English first keeps English even when a later language matches.
     */
    static String pick(List<Locale> locales, List<String> installed) {
        for (Locale l : locales) {
            String lang = l.getLanguage();
            if ("en".equals(lang)) return null;
            for (String key : keys(l)) {
                for (String folder : installed)
                    if (key.equalsIgnoreCase(keyOf(folder))) return folder;
            }
        }
        return null;
    }

    /** "Japanese (日本語)" -> "Japanese", as the game's own list keys them. */
    static String keyOf(String folder) {
        int cut = folder.length();
        int sp = folder.indexOf(' '), par = folder.indexOf('(');
        if (sp >= 0) cut = Math.min(cut, sp);
        if (par >= 0) cut = Math.min(cut, par);
        return folder.substring(0, cut);
    }

    /** The best folder in {@code languages} (a mod's or the game's) for a locale, or null when it has none. */
    public static String folderFor(Locale l, File languages) {
        for (String k : keys(l)) if (new File(languages, k).isDirectory()) return k;
        return null;
    }

    /** RimWorld's language keys for a phone locale, best first. */
    static String[] keys(Locale l) {
        String lang = code(l), country = l.getCountry(), script = l.getScript();
        switch (lang) {
            case "ja": return new String[] { "Japanese" };
            case "ko": return new String[] { "Korean" };
            case "zh": {
                boolean traditional = "Hant".equals(script)
                        || (script.isEmpty() && ("TW".equals(country) || "HK".equals(country) || "MO".equals(country)));
                return traditional ? new String[] { "ChineseTraditional", "ChineseSimplified" }
                        : new String[] { "ChineseSimplified", "ChineseTraditional" };
            }
            case "de": return new String[] { "German" };
            case "fr": return new String[] { "French" };
            case "es": return "ES".equals(country) || country.isEmpty()
                    ? new String[] { "Spanish", "SpanishLatin" } : new String[] { "SpanishLatin", "Spanish" };
            case "pt": return "PT".equals(country)
                    ? new String[] { "Portuguese", "PortugueseBrazilian" } : new String[] { "PortugueseBrazilian", "Portuguese" };
            case "ru": return new String[] { "Russian" };
            case "pl": return new String[] { "Polish" };
            case "it": return new String[] { "Italian" };
            case "tr": return new String[] { "Turkish" };
            case "uk": return new String[] { "Ukrainian" };
            case "cs": return new String[] { "Czech" };
            case "sk": return new String[] { "Slovak" };
            case "hu": return new String[] { "Hungarian" };
            case "nl": return new String[] { "Dutch" };
            case "sv": return new String[] { "Swedish" };
            case "nb": case "no": case "nn": return new String[] { "Norwegian" };
            case "da": return new String[] { "Danish" };
            case "fi": return new String[] { "Finnish" };
            case "el": return new String[] { "Greek" };
            case "ro": return new String[] { "Romanian" };
            case "ca": return new String[] { "Catalan" };
            case "et": return new String[] { "Estonian" };
            case "vi": return new String[] { "Vietnamese" };
            case "id": return new String[] { "Indonesian" };
            default: return new String[0];
        }
    }
}
