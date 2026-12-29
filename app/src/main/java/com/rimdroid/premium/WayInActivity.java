package com.rimdroid.premium;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import com.rimdroid.InstanceShortcuts;
import com.rimdroid.R;

/**
 * The ways into the app beside its icon: the icon's long-press actions and the home-screen widget. Shows nothing itself.
 * The game's screen lies over Home in the same task, so opening Home from outside would close a running game: that one
 * comes to the front instead ({@link #runningGame}, also for the update's notification and a shared mod list).
 */
public final class WayInActivity extends Activity {
    /** To Home with this action; without one just to Home. */
    static Intent to(Context c, String action) {
        return new Intent(c, WayInActivity.class).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String action = getIntent().getAction();
        // Only a page can't be had now. The card and Continue lead to the colony that is open anyway.
        if (!runningGame(this, AppShortcuts.ACTION_OPEN_PAGE.equals(action))) {
            Intent home = new Intent(this, PremiumActivity.class).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | (action != null ? Intent.FLAG_ACTIVITY_CLEAR_TASK : Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            String page = getIntent().getStringExtra(AppShortcuts.EXTRA_PAGE);
            if (page != null) home.putExtra(AppShortcuts.EXTRA_PAGE, page);
            startActivity(home);
        }
        finish();
    }

    /** True: a game runs, and it is in front again. {@code say}: with "Close the game first." */
    static boolean runningGame(Activity a, boolean say) {
        if (!InstanceShortcuts.isGameRunning(a)) return false;
        if (say) Toast.makeText(a, R.string.update_game_running, Toast.LENGTH_LONG).show();
        InstanceShortcuts.bringRunningGameToFront(a);
        return true;
    }
}
