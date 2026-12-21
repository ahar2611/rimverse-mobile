package com.rimdroid.premium;

import android.app.LocaleManager;
import android.content.Context;
import android.os.LocaleList;

import com.rimdroid.R;

import java.util.Locale;

/**
 * The launcher's language (Arsen, Dec 20): it follows the phone by default, and Settings > Language
 * picks one for this app only. Android keeps the choice (per-app language, Android 13+), so the
 * phone's own Settings > Apps > Rimverse > Language shows and changes the same thing. Android
 * reopens the open screens in the new language by itself.
 */
final class Language {
    private Language() {}

    /** "" is the phone's language; the rest match res/xml/locales_config.xml. */
    static final String[] TAGS = {"", "en", "de", "fr", "ru", "es", "pt-BR", "zh-CN", "ja", "ko", "pl", "it", "tr", "uk", "cs"};

    /** Each language in its own words, so it can be found whatever the app is showing. */
    private static final String[] NATIVE = {null, "English", "Deutsch", "Français", "Русский", "Español", "Português", "简体中文", "日本語", "한국어", "Polski", "Italiano", "Türkçe", "Українська", "Čeština"};

    static String label(Context c, int i) {
        return i == 0 ? c.getString(R.string.pd_set_lang_system) : NATIVE[i];
    }

    /** Index into {@link #TAGS} of the language picked in the app, 0 when it follows the phone. */
    static int current(Context c) {
        LocaleManager lm = c.getSystemService(LocaleManager.class);
        LocaleList list = lm != null ? lm.getApplicationLocales() : LocaleList.getEmptyLocaleList();
        if (list.isEmpty()) return 0;
        Locale l = list.get(0);
        for (int i = 1; i < TAGS.length; i++)
            if (Locale.forLanguageTag(TAGS[i]).getLanguage().equals(l.getLanguage())) return i;
        return 0;
    }

    static void set(Context c, int i) {
        LocaleManager lm = c.getSystemService(LocaleManager.class);
        if (lm == null) return;
        lm.setApplicationLocales(i <= 0 ? LocaleList.getEmptyLocaleList() : LocaleList.forLanguageTags(TAGS[i]));
    }
}
