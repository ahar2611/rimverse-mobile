package com.rimdroid.premium;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;
import android.view.View;
import android.widget.RemoteViews;

import com.rimdroid.R;

import java.io.File;

/**
 * Home screen widget (B6), small (2x2) and wide (4x2): the last colony's picture, name and day,
 * and Continue. Brought up to date whenever the launcher comes back to the front, which is when
 * the player leaves the game. With no save yet it offers "Start a colony".
 */
public class ColonyWidget extends AppWidgetProvider {
    private static final String TAG = "RimDroid/Widget";
    /** Longest side of the picture handed to the home screen: small enough for any launcher. */
    private static final int ART_PX = 720;

    /** The small one. */
    public static class Small extends ColonyWidget {
        @Override int layout() { return R.layout.pd_widget_small; }
    }

    /** The wide one. */
    public static class Wide extends ColonyWidget {
        @Override int layout() { return R.layout.pd_widget_wide; }
        @Override boolean wide() { return true; }
    }

    int layout() { return R.layout.pd_widget_small; }
    boolean wide() { return false; }

    @Override
    public void onUpdate(Context c, AppWidgetManager mgr, int[] ids) {
        PendingResult pending = goAsync();
        Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                // Every placed widget, both sizes, from one read: a new one never shows another colony
                // than the ones already on the home screen.
                HomeModel m = HomeModel.load();
                updateAll(app, m);
                push(app, mgr, ids, m, art(m), this);   // the asked-for ids, even if not yet listed
            } catch (Throwable t) {
                Log.w(TAG, "update failed", t);
            } finally {
                pending.finish();
            }
        }, "rd-widget").start();
    }

    /** Every placed widget, both sizes. Call off the UI thread (reads the snapshot). Cheap when none are placed. */
    static void updateAll(Context c, HomeModel m) {
        try {
            Context app = c.getApplicationContext();
            AppWidgetManager mgr = AppWidgetManager.getInstance(app);
            int[] small = mgr.getAppWidgetIds(new ComponentName(app, Small.class));
            int[] wide = mgr.getAppWidgetIds(new ComponentName(app, Wide.class));
            if (small.length == 0 && wide.length == 0) return;
            Bitmap art = art(m);
            if (small.length > 0) push(app, mgr, small, m, art, new Small());
            if (wide.length > 0) push(app, mgr, wide, m, art, new Wide());
        } catch (Throwable t) {
            Log.w(TAG, "update failed", t);
        }
    }

    /** One widget failing (a home screen refusing the picture) never leaves the others showing old text. */
    private static void push(Context c, AppWidgetManager mgr, int[] ids, HomeModel m, Bitmap art, ColonyWidget kind) {
        for (int id : ids) {
            try {
                mgr.updateAppWidget(id, views(c, m, art, kind));
            } catch (Throwable t) {
                Log.w(TAG, "widget " + id + " (" + (kind.wide() ? "wide" : "small") + ") failed, text only", t);
                try { mgr.updateAppWidget(id, views(c, m, null, kind)); } catch (Throwable ignored) { }
            }
        }
    }

    private static RemoteViews views(Context c, HomeModel m, Bitmap art, ColonyWidget kind) {
        RemoteViews v = new RemoteViews(c.getPackageName(), kind.layout());
        boolean hasSave = m != null && m.instance != null && m.saveName != null;
        if (art != null) v.setImageViewBitmap(R.id.pd_w_art, art);
        else v.setImageViewResource(R.id.pd_w_art, HomeBackground.widgetArt(c));

        String name, meta;
        if (m == null || m.instance == null) {
            name = c.getString(R.string.pd_brand);
            meta = c.getString(R.string.pd_wg_no_game);
        } else if (!hasSave) {
            name = c.getString(R.string.pd_new_colony_title);
            meta = c.getString(R.string.pd_wg_no_save);
        } else {
            name = m.colonyName != null ? m.colonyName : c.getString(R.string.pd_sc_continue);
            meta = meta(c, m, kind.wide());
        }
        v.setTextViewText(R.id.pd_w_name, name);
        v.setTextViewText(R.id.pd_w_meta, meta);
        v.setViewVisibility(R.id.pd_w_meta, meta.isEmpty() ? View.GONE : View.VISIBLE);
        v.setTextViewText(R.id.pd_w_button, c.getString(hasSave ? R.string.pd_wg_continue
                : m != null && m.instance != null ? R.string.pd_wg_start : R.string.pd_wg_open));
        if (kind.wide()) {
            v.setTextViewText(R.id.pd_w_label, c.getString(hasSave ? R.string.pd_wg_label : R.string.pd_wg_label_new));
            boolean saved = hasSave && m.savedAt > 0;
            v.setViewVisibility(R.id.pd_w_saved, saved ? View.VISIBLE : View.GONE);
            if (saved) v.setTextViewText(R.id.pd_w_saved, c.getString(R.string.pd_wg_saved,
                    HomeModel.ago(m.savedAt, System.currentTimeMillis())));
        }

        // The card opens Home; the button continues (or, with no save, opens Home to start one).
        v.setOnClickPendingIntent(R.id.pd_w_root, pending(c, 0, new Intent(c, PremiumActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        Intent go = hasSave
                ? new Intent(c, PremiumActivity.class).setAction(AppShortcuts.ACTION_CONTINUE)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK)
                : new Intent(c, PremiumActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.pd_w_button, pending(c, 1, go));
        return v;
    }

    /** "Day 3" on the small one; "Day 3 · 4 colonists" on the wide one; else when it was saved. */
    private static String meta(Context c, HomeModel m, boolean wide) {
        StringBuilder sb = new StringBuilder();
        String day = m.dayText(c);
        if (day != null) sb.append(day);
        if (wide && m.colonists != null) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(HomeModel.colonistsText(c, m.colonists));
        }
        if (sb.length() == 0 && !wide && m.savedAt > 0) sb.append(HomeModel.ago(m.savedAt, System.currentTimeMillis()));
        return sb.toString();
    }

    private static PendingIntent pending(Context c, int code, Intent i) {
        return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** The colony snapshot, scaled down; null without one (the layout's own art then shows). */
    private static Bitmap art(HomeModel m) {
        File f = m == null ? null : m.snapshot;
        if (f == null || !f.isFile()) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= ART_PX) sample *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
            if (b == null) return null;
            int big = Math.max(b.getWidth(), b.getHeight());
            if (big <= ART_PX) return b;
            float s = ART_PX / (float) big;
            Bitmap scaled = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * s), Math.round(b.getHeight() * s), true);
            if (scaled != b) b.recycle();
            return scaled;
        } catch (Throwable t) {
            return null;
        }
    }
}
