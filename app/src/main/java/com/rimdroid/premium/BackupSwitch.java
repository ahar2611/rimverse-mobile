package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Settings > "Back up saves with your phone" (on by default) and what the last backup took. See
 * {@link SaveBackupAgent}. Off, the phone's backup keeps only the launcher's settings.
 */
final class BackupSwitch {
    private BackupSwitch() {}

    static final String KEY_ON = "pd_backup_saves";
    private static final String KEY_AT = "pd_backup_last_at";
    private static final String KEY_BYTES = "pd_backup_last_bytes";
    private static final String KEY_SAVES = "pd_backup_last_saves";
    private static final String KEY_LEFT = "pd_backup_last_left_out";

    static boolean switchedOn(Context c) {
        return SaveBackupAgent.prefs(c).getBoolean(KEY_ON, true);
    }

    static void setSwitchedOn(Context c, boolean on) {
        SaveBackupAgent.prefs(c).edit().putBoolean(KEY_ON, on).apply();
        new android.app.backup.BackupManager(c).dataChanged();
    }

    static void noteBackup(Context c, long bytes, int saves, int leftOut) {
        SaveBackupAgent.prefs(c).edit().putLong(KEY_AT, System.currentTimeMillis()).putLong(KEY_BYTES, bytes)
                .putInt(KEY_SAVES, saves).putInt(KEY_LEFT, leftOut).commit();
    }

    /** "Last backup 12 MB, 6 saves (2 older ones left out)", or the plain line before the first one. */
    static String line(Context c) {
        SharedPreferences p = SaveBackupAgent.prefs(c);
        long at = p.getLong(KEY_AT, 0);
        if (at == 0) return c.getString(com.rimdroid.R.string.pd_set_backup_meta);
        String size = android.text.format.Formatter.formatShortFileSize(c, p.getLong(KEY_BYTES, 0));
        int saves = p.getInt(KEY_SAVES, 0), left = p.getInt(KEY_LEFT, 0);
        long now = System.currentTimeMillis();
        String when = now - at < 60_000L ? c.getString(com.rimdroid.R.string.pd_set_backup_just_now)
                : android.text.format.DateUtils.getRelativeTimeSpanString(at, now,
                        android.text.format.DateUtils.MINUTE_IN_MILLIS).toString();
        String s = c.getResources().getQuantityString(com.rimdroid.R.plurals.pd_set_backup_last, saves, size, saves, when);
        return left > 0 ? s + " " + c.getResources().getQuantityString(com.rimdroid.R.plurals.pd_set_backup_left, left, left) : s;
    }
}
