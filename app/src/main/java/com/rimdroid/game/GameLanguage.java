package com.rimdroid.game;

import android.app.LocaleManager;
import android.content.Context;
import android.os.LocaleList;
import android.util.Log;

import com.rimdroid.InstanceSettings;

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

    private static void writeState(GameInstance gi, String game, String launcher) throws IOException {
        Properties p = new Properties();
        p.setProperty("game", game == null ? "" : game);
        p.setProperty("launcher", launcher);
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
            {"pt-BR", "PortugueseBrazilian"}, {"pt-BR", "Portuguese"}, {"zh-CN", "ChineseSimplified"}, {"de", "German"}, {"fr", "French"}, {"ja", "Japanese"}, {"ko", "Korean"}, {"pl", "Polish"}, {"it", "Italian"}, {"tr", "Turkish"}, {"uk", "Ukrainian"}, {"cs", "Czech"}, {"zh-TW", "ChineseTraditional"}, {"sk", "Slovak"}, {"hu", "Hungarian"}, {"nl", "Dutch"}, {"sv", "Swedish"}, {"nb", "Norwegian"}, {"da", "Danish"}, {"fi", "Finnish"}, {"el", "Greek"}, {"ro", "Romanian"}, {"ca", "Catalan"}, {"et", "Estonian"}};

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
            String synced = readState(gi).getProperty("launcher");
            if (synced == null && game != null) {   // in step from here on, the player's pick stands
                writeState(gi, game, key);
                is.setLanguageDefaulted();
                return;
            }
            if (key.equals(synced)) return;
            List<String> installed = installed(new File(gi.getGamePath(), "Data/Core/Languages"));
            LocaleList app = appLocales(c);
            String folder = pick(toList(app.isEmpty() ? systemLocales(c) : app), installed);
            if (folder == null) folder = game == null ? null : english(installed);
            if (folder != null && !folder.equals(game)) {
                File dir = prefs.getParentFile();
                if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
                writeSynced(prefs, withLanguage(xml, folder).getBytes(StandardCharsets.UTF_8));
                Log.i(TAG, "game language follows the launcher: " + folder);
            }
            writeState(gi, folder != null ? folder : game, key);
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
            writeState(gi, game, key);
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
     * A locale as the launcher tells its languages apart: the language, except Chinese, which is
     * zh-CN or zh-TW by its script or region. Comparing bare languages made Simplified and Traditional
     * "the same", so switching between them in the game never reached the launcher (Dec 21 check).
     */
    static String launcherLanguage(Locale l) {
        String lang = l.getLanguage();
        if (!"zh".equals(lang)) return lang;
        String script = l.getScript(), country = l.getCountry();
        boolean traditional = !script.isEmpty() ? "Hant".equals(script)
                : "TW".equals(country) || "HK".equals(country) || "MO".equals(country);
        return traditional ? "zh-TW" : "zh-CN";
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

    /** RimWorld's language keys for a phone locale, best first. */
    static String[] keys(Locale l) {
        String lang = l.getLanguage(), country = l.getCountry(), script = l.getScript();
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
            default: return new String[0];
        }
    }
}
