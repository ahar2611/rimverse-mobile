package com.rimdroid.game;

import android.app.LocaleManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.Handler;
import android.os.LocaleList;
import android.os.Looper;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

/**
 * The language picked for the app. From Android 13 on Android keeps it (and shows it in its own
 * Settings); before that the app keeps it, and AppCompat reopens the screens in it.
 */
public final class AppLanguage {
    private static final String KEY = "pd_app_language";

    private AppLanguage() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("app-language", Context.MODE_PRIVATE);
    }

    /** Empty when the app follows the phone. */
    public static LocaleList picked(Context c) {
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleManager lm = c.getSystemService(LocaleManager.class);
            return lm != null ? lm.getApplicationLocales() : LocaleList.getEmptyLocaleList();
        }
        return LocaleList.forLanguageTags(prefs(c).getString(KEY, ""));
    }

    public static LocaleList phone(Context c) {
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleManager lm = c.getSystemService(LocaleManager.class);
            return lm != null ? lm.getSystemLocales() : LocaleList.getDefault();
        }
        return Resources.getSystem().getConfiguration().getLocales();
    }

    public static void set(Context c, LocaleList l) {
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleManager lm = c.getSystemService(LocaleManager.class);
            if (lm != null) lm.setApplicationLocales(l);
            return;
        }
        prefs(c).edit().putString(KEY, l.toLanguageTags()).commit();   // the game's process reads it from the file
        // AppCompat opens the screens again, which only the main thread may do; the sync with the game runs on another.
        Runnable show = () -> AppCompatDelegate.setApplicationLocales(LocaleListCompat.wrap(l));
        if (Looper.myLooper() == Looper.getMainLooper()) show.run();
        else new Handler(Looper.getMainLooper()).post(show);
    }

    /**
     * The picked language for what AppCompat doesn't look after: the app itself (notifications, the widget), the game's
     * screen, the plain page. Null where Android does it or the app follows the phone.
     */
    public static Configuration over(Context base) {
        if (Build.VERSION.SDK_INT >= 33) return null;
        LocaleList l = picked(base);
        if (l.isEmpty()) return null;
        Configuration o = new Configuration();   // nothing but the language: the rest stays the phone's, also after a turn
        o.setLocales(l);
        return o;
    }

    /** Before the first screen, where Android doesn't do it by itself. */
    public static void start(Context c) {
        if (Build.VERSION.SDK_INT < 33 && !picked(c).isEmpty())
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.wrap(picked(c)));
    }
}
