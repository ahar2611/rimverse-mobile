package com.rimdroid.game;

import android.util.Log;

import com.rimdroid.InstanceSettings;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * B11 (Arsen, Dec 20): the first game of an install starts in the phone's language. Once per
 * instance, and only while the game has no language of its own yet (no Prefs.xml, or one without
 * langFolderName), the first of the phone's languages that RimWorld ships goes into Prefs.xml.
 * After that the main menu's language list is the control (the mod saves a pick at once).
 */
public final class GameLanguage {
    private static final String TAG = "RimDroid/GameLanguage";

    private GameLanguage() {}

    /** Call before the game starts, with the instance's Config/Prefs.xml. */
    public static void defaultToPhone(GameInstance gi, InstanceSettings is) {
        if (is.isLanguageDefaulted()) return;
        File prefs = new File(new File(gi.getConfigDataDir(), "Config"), "Prefs.xml");
        try {
            String xml = prefs.isFile() ? new String(Files.readAllBytes(prefs.toPath()), StandardCharsets.UTF_8) : null;
            if (xml == null || !hasLanguage(xml)) {
                List<String> installed = installed(new File(gi.getGamePath(), "Data/Core/Languages"));
                String folder = pick(phoneLocales(), installed);
                if (folder != null) {
                    File dir = prefs.getParentFile();
                    if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
                    writeSynced(prefs, withLanguage(xml, folder).getBytes(StandardCharsets.UTF_8));
                    Log.i(TAG, "first game in the phone's language: " + folder);
                }
            }
            is.setLanguageDefaulted();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "cannot set the game language in " + prefs, e);
        }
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

    private static List<Locale> phoneLocales() {
        List<Locale> out = new ArrayList<>();
        android.os.LocaleList list = android.os.LocaleList.getDefault();
        for (int i = 0; i < list.size(); i++) out.add(list.get(i));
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
