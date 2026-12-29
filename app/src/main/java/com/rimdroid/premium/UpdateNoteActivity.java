package com.rimdroid.premium;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import com.rimdroid.InstanceShortcuts;
import com.rimdroid.R;

/**
 * A tap on the update's notification. Shows nothing itself: Home comes to the front with the new version's sheet. The
 * game's screen lies over Home, so a running game is left alone and only comes to the front.
 */
public class UpdateNoteActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (InstanceShortcuts.isGameRunning(this)) {
            Toast.makeText(this, R.string.update_game_running, Toast.LENGTH_LONG).show();
            Intent app = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (app != null) startActivity(app.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } else {
            PremiumActivity.openUpdateOnReturn(UpdateNote.ACTION_INSTALL.equals(getIntent().getAction()));
            startActivity(new Intent(this, PremiumActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }
        finish();
    }
}
