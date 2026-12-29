package com.rimdroid.premium;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/**
 * Opens a shared mod list link (L13: rimverse.app/m#1.… or /m?d=1.…; the old rimverse-mobile.vercel.app host too). Shows nothing
 * itself: the link waits in {@link ModListLink#stash} and the launcher opens on its Mods page, which
 * shows the list. Nothing is switched on until the player taps "Get these mods" there.
 * While a game runs, that one comes to the front, and the list shows once it is closed.
 */
public final class ModListLinkActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent in = getIntent();
        Uri data = in == null ? null : in.getData();
        if (data != null) {
            // A cut-off link too: the Mods page says it can't read it.
            ModListLink.stash(this, data.toString());
            if (WayInActivity.runningGame(this, true)) PremiumActivity.openPageOnReturn(PremiumActivity.PAGE_MODS);
            else startActivity(new Intent(this, PremiumActivity.class)
                    .setAction(AppShortcuts.ACTION_OPEN_PAGE)
                    .putExtra(AppShortcuts.EXTRA_PAGE, PremiumActivity.PAGE_MODS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }
        finish();
    }
}
