package com.rimdroid.premium;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * A tap on the update's notification. Shows nothing itself: Home comes to the front with the new version's sheet. The
 * game's screen lies over Home, so a running game is left alone and only comes to the front.
 */
public class UpdateNoteActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!WayInActivity.runningGame(this, true)) {
            PremiumActivity.openUpdateOnReturn(UpdateNote.ACTION_INSTALL.equals(getIntent().getAction()));
            startActivity(new Intent(this, PremiumActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }
        finish();
    }
}
