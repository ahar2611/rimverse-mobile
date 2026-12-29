package com.rimdroid.premium;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** What Android says while the app updates itself: its answer to the installation, and that the new version is in. */
public class UpdateReceiver extends BroadcastReceiver {
    static final String ACTION_ANSWER = "com.rimverse.INSTALL_ANSWER";

    @Override
    public void onReceive(Context c, Intent i) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) AppUpdate.replaced(c.getApplicationContext());
        else if (ACTION_ANSWER.equals(i.getAction())) AppInstall.answer(i);
    }
}
