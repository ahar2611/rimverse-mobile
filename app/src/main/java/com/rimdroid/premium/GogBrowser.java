package com.rimdroid.premium;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.widget.RemoteViews;

import com.rimdroid.GogAuth;
import com.rimdroid.R;

import java.util.ArrayList;

/**
 * GOG's sign-in page in a tab of the phone's own browser, over this app: the way in for accounts linked to Google,
 * Discord, Steam or Apple. Google refuses to sign anybody in inside another app's page, and an app must not pretend
 * to be a browser. GOG ends the sign-in on its own address, which only the browser sees; the tab's "Back to
 * Rimverse" hands that address over. No library for it: these are the names of androidx.browser's CustomTabsIntent.
 */
final class GogBrowser {
    private static final String TABS = "android.support.customtabs.";

    private GogBrowser() {}

    /** The browser that can open a tab over this app: the default one, else any; null when there is none. */
    static String find(Context c) {
        PackageManager pm = c.getPackageManager();
        ResolveInfo view = pm.resolveActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.gog.com")), PackageManager.MATCH_DEFAULT_ONLY);
        Intent tabs = new Intent(TABS + "action.CustomTabsService");
        String any = null;
        for (ResolveInfo r : pm.queryIntentServices(tabs, 0)) {
            if (r.serviceInfo == null) continue;
            if (view != null && r.serviceInfo.packageName.equals(view.activityInfo.packageName)) return r.serviceInfo.packageName;
            if (any == null) any = r.serviceInfo.packageName;
        }
        return any;
    }

    static boolean open(Activity a) {
        String browser = find(a);
        if (browser == null) return false;
        String back = a.getString(R.string.pd_gog_tab_back);
        // Open to change by whoever sends it, for the browser puts the page's address in; only ever to this one screen.
        PendingIntent home = PendingIntent.getActivity(a, 0, new Intent(a, GogActivity.class).setPackage(a.getPackageName())
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);

        Bundle extras = new Bundle();
        extras.putBinder(TABS + "extra.SESSION", null);   // makes it a tab, not a page in the browser itself
        extras.putInt(TABS + "extra.TOOLBAR_COLOR", 0xFF0E0F11);
        // The bar at the bottom; an arrow at the top and a menu entry for browsers that don't draw one.
        extras.putParcelable(TABS + "extra.EXTRA_REMOTEVIEWS", new RemoteViews(a.getPackageName(), R.layout.gog_tab_bar));
        extras.putIntArray(TABS + "extra.EXTRA_REMOTEVIEWS_VIEW_IDS", new int[]{R.id.gog_tab_back});
        extras.putParcelable(TABS + "extra.EXTRA_REMOTEVIEWS_PENDINGINTENT", home);
        Bundle button = new Bundle();
        button.putParcelable(TABS + "customaction.ICON", icon(a));
        button.putString(TABS + "customaction.DESCRIPTION", back);
        button.putParcelable(TABS + "customaction.PENDING_INTENT", home);
        extras.putBundle(TABS + "extra.ACTION_BUTTON_BUNDLE", button);
        Bundle entry = new Bundle();
        entry.putString(TABS + "customaction.MENU_ITEM_TITLE", back);
        entry.putParcelable(TABS + "customaction.PENDING_INTENT", home);
        ArrayList<Bundle> menu = new ArrayList<>();
        menu.add(entry);
        extras.putParcelableArrayList(TABS + "extra.MENU_ITEMS", menu);
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(GogAuth.authUrl())).setPackage(browser).putExtras(extras));
            return true;
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    private static Bitmap icon(Context c) {
        int size = PdUi.dp(c, 24);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Drawable d = androidx.core.content.ContextCompat.getDrawable(c, R.drawable.ic_pd_s_check);
        if (d != null) {
            d.setBounds(0, 0, size, size);
            d.draw(new Canvas(b));
        }
        return b;
    }
}
