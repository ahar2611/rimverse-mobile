package com.rimdroid.premium;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.rimdroid.BuildConfig;
import com.rimdroid.R;

/**
 * "Is this safe?" on the Steam sign-in: what happens to the password, what stays on the phone, and where anyone can
 * check it. Every line has to be true in the code (SteamDownloadSpike, SteamAccount) and match the privacy page.
 */
final class SafeSheet {
    private SafeSheet() {}

    static void show(Activity a) {
        // Side by side only where both have the width: a large system font would break long words there.
        boolean below = PdUi.portrait(a) || PdUi.bigText(a);
        LinearLayout points = new LinearLayout(a);
        points.setOrientation(LinearLayout.VERTICAL);
        points.setPadding(PdUi.dp(a, 3), PdUi.dp(a, below ? 10 : 2), 0, 0);   // under the title's icon, not beside it
        point(points, R.drawable.ic_pd_s_lock, PdUi.OK, R.string.pd_safe_pass_title, R.string.pd_safe_pass, true);
        point(points, R.drawable.ic_pd_s_phone, PdUi.INFO, R.string.pd_safe_kept_title, R.string.pd_safe_kept, true);
        point(points, R.drawable.ic_pd_s_code, PdUi.AMBER, R.string.pd_safe_code_title, R.string.pd_safe_code, false);

        LinearLayout links = PdUi.group(a);
        PdUi.addRow(links, link(a, R.drawable.ic_pd_s_shield, R.string.pd_safe_scan, "VirusTotal", scanUrl(BuildConfig.VERSION_NAME)));
        PdUi.addRow(links, link(a, R.drawable.ic_pd_s_code, R.string.pd_safe_source, "GitHub", a.getString(R.string.pd_source_url)));
        PdUi.addRow(links, link(a, R.drawable.ic_pd_s_doc, R.string.pd_set_privacy_policy, null, a.getString(R.string.pd_privacy_url)));

        LinearLayout all = new LinearLayout(a);
        all.setOrientation(below ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        all.addView(points, below ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1.2f));
        LinearLayout.LayoutParams ll = below ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1f);
        if (below) ll.topMargin = PdUi.dp(a, 18);
        else ll.setMarginStart(PdUi.dp(a, 18));
        all.addView(links, ll);

        new Sheet(a, a.getString(R.string.pd_safe_title)).icon(R.drawable.ic_pd_s_shield, Sheet.TINT_OK)
                .content(all).wide()
                .ok(a.getString(R.string.pd_x_close), null)
                .show();
    }

    /** VirusTotal's result of this version; a version without one leads to the download page. */
    static String scanUrl(String version) { return "https://rimverse.app/scan/" + version; }

    private static LinearLayout link(Activity a, int icon, int title, String at, String url) {
        return PdUi.iconLinkRow(a, icon, a.getString(title), at, v -> {
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (ActivityNotFoundException e) {
                Toast.makeText(a, url, Toast.LENGTH_LONG).show();   // no browser: the address itself
            }
        });
    }

    private static void point(LinearLayout to, int icon, int tint, int title, int text, boolean more) {
        Context c = to.getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        ImageView chip = new ImageView(c);
        chip.setBackground(PdUi.rounded((tint & 0x00FFFFFF) | 0x24000000, 0, c, 12));
        chip.setImageResource(icon);
        chip.setColorFilter(tint);
        int in = PdUi.dp(c, 9);
        chip.setPadding(in, in, in, in);
        chip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(PdUi.dp(c, 38), PdUi.dp(c, 38));
        cl.setMarginEnd(PdUi.dp(c, 14));
        row.addView(chip, cl);
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(PdUi.text(c, c.getString(title), 15, 600, PdUi.TEXT));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.topMargin = PdUi.dp(c, 3);
        words.addView(PdUi.text(c, c.getString(text), 13, 400, PdUi.MUTED), tl);
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        if (more) rl.bottomMargin = PdUi.dp(c, 16);
        to.addView(row, rl);
    }
}
