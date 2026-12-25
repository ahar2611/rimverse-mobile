package com.rimdroid.premium;

import android.app.LocaleManager;
import android.content.Context;
import android.os.LocaleList;

import com.rimdroid.R;
import com.rimdroid.game.GameLanguage;

import java.util.Locale;

/**
 * The launcher's language (Lanney, Dec 20): it follows the phone by default, and Settings > Language
 * picks one for this app only. Android keeps the choice (per-app language, Android 13+), so the
 * phone's own Settings > Apps > Rimverse > Language shows and changes the same thing. Android
 * reopens the open screens in the new language by itself.
 */
final class Language {
    private Language() {}

    /** "" is the phone's language; the rest match res/xml/locales_config.xml. */
    static final String[] TAGS = {"", "en", "de", "fr", "ru", "es", "pt-BR", "zh-CN", "ja", "ko", "pl", "it", "tr", "uk", "cs", "zh-TW", "sk", "hu", "nl", "sv", "nb", "da", "fi", "el", "ro", "ca", "et", "id"};

    /** Each language in its own words, so it can be found whatever the app is showing. */
    private static final String[] NATIVE = {null, "English", "Deutsch", "Français", "Русский", "Español", "Português", "简体中文", "日本語", "한국어", "Polski", "Italiano", "Türkçe", "Українська", "Čeština", "繁體中文", "Slovenčina", "Magyar", "Nederlands", "Svenska", "Norsk bokmål", "Dansk", "Suomi", "Ελληνικά", "Română", "Català", "Eesti", "Bahasa Indonesia"};

    static String label(Context c, int i) {
        return i == 0 ? c.getString(R.string.pd_set_lang_system) : NATIVE[i];
    }

    /** Index into {@link #TAGS} of the language picked in the app, 0 when it follows the phone. */
    static int current(Context c) {
        LocaleManager lm = c.getSystemService(LocaleManager.class);
        LocaleList list = lm != null ? lm.getApplicationLocales() : LocaleList.getEmptyLocaleList();
        if (list.isEmpty()) return 0;
        return indexOf(list.get(0));
    }

    /** The picker row for a locale: Chinese goes by script (Traditional for Hant, TW, HK, MO), the rest by language. */
    static int indexOf(Locale l) {
        String lang = GameLanguage.code(l);
        if ("zh".equals(lang)) lang = traditional(l) ? "zh-TW" : "zh-CN";
        for (int i = 1; i < TAGS.length; i++) {
            Locale t = Locale.forLanguageTag(TAGS[i]);
            String tag = "zh".equals(t.getLanguage()) ? TAGS[i] : GameLanguage.code(t);
            if (tag.equals(lang)) return i;
        }
        return 0;
    }

    private static boolean traditional(Locale l) {
        String s = l.getScript(), r = l.getCountry();
        if (!s.isEmpty()) return "Hant".equals(s);
        return "TW".equals(r) || "HK".equals(r) || "MO".equals(r);
    }

    static void set(Context c, int i) {
        LocaleManager lm = c.getSystemService(LocaleManager.class);
        if (lm == null) return;
        lm.setApplicationLocales(i <= 0 ? LocaleList.getEmptyLocaleList() : LocaleList.forLanguageTags(TAGS[i]));
    }
}
