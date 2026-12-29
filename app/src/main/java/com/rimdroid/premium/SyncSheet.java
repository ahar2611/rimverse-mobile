package com.rimdroid.premium;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.rimdroid.GogAuth;
import com.rimdroid.Haptics;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.premium.SaveSyncAsk.Cloud;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * "Sync saves" on the Colonies page: each cloud the player is signed in to, with its switch and how the last sync
 * went, and a button that syncs now. Nobody needs it: {@link CloudSync} runs before Play and after the game.
 */
final class SyncSheet {
    /** What a cloud's row says. */
    enum Line { NOTHING, SIGN_IN, RUNS, FAILED, SYNCED }

    /** The one on the screen; a sync goes on without it. Main thread, like the next. */
    private static SyncSheet open;
    private static boolean busy;

    private final PremiumActivity host;
    private final Runnable changed;
    private final Set<Cloud> before;
    private final Map<Cloud, LinearLayout> rows = new EnumMap<>(Cloud.class);
    private final Set<Cloud> failed = EnumSet.noneOf(Cloud.class);
    private Sheet sheet;
    private TextView now;

    /** @param changed runs after a sync: the list of colonies and its time may be others now */
    SyncSheet(PremiumActivity host, Runnable changed) { this(host, changed, EnumSet.noneOf(Cloud.class)); }

    /** @param before the rows it had: a cloud that ended the sign-in at its very first sync keeps its row */
    private SyncSheet(PremiumActivity host, Runnable changed, Set<Cloud> before) {
        this.host = host;
        this.changed = changed;
        this.before = before;
    }

    static boolean offered(PremiumActivity host) {
        for (Cloud cloud : Cloud.values()) if (there(host, cloud)) return true;
        return false;
    }

    /** Signed in, or it was and the cloud has ended it: this is where to sign in again. */
    private static boolean there(PremiumActivity host, Cloud cloud) {
        return signedIn(host, cloud) || on(cloud) && CloudSync.lastSync(host.instance(), cloud) > 0;
    }

    private static boolean signedIn(Context c, Cloud cloud) {
        return cloud == Cloud.STEAM ? SteamAccount.isSignedIn(c) : GogAuth.isSignedIn();
    }

    private static boolean on(Cloud cloud) {
        return cloud == Cloud.STEAM ? CloudSync.switchedOn() : CloudSync.gogSwitchedOn();
    }

    void show() {
        LinearLayout group = PdUi.group(host);
        for (Cloud cloud : Cloud.values()) if (before.contains(cloud) || there(host, cloud)) PdUi.addRow(group, row(cloud));
        now = PdUi.fitOneLine(PdUi.primaryButton(host, host.getString(R.string.pd_sync_now), v -> sync()));
        now.setMinHeight(PdUi.dp(host, 52));   // the sheet gives its last line only the height it asks for
        sheet = new Sheet(host, host.getString(R.string.pd_sync_ask_yes)).icon(R.drawable.ic_pd_s_cloud, Sheet.TINT_INFO)
                .message(host.getString(R.string.pd_sync_meta))
                .content(group).footer(now)
                .onClose(() -> { if (open == this) open = null; });
        open = this;
        fill();
        sheet.show();
    }

    private LinearLayout row(Cloud cloud) {
        MaterialSwitch s = signedIn(host, cloud) ? PdUi.toggle(host, on(cloud)) : null;
        LinearLayout row = PdUi.row(host, host.getString(cloud == Cloud.STEAM ? R.string.pd_c_cloud : R.string.pd_gog_title), "", s);
        if (s != null) {
            s.setOnCheckedChangeListener((b, on) -> {
                if (cloud == Cloud.STEAM) CloudSync.setSwitchedOn(on);
                else CloudSync.setGogSwitchedOn(on);
                fill();
                changed.run();
            });
            row.setOnClickListener(v -> s.toggle());
        } else {
            row.setOnClickListener(v -> {
                sheet.dismiss();
                if (cloud == Cloud.STEAM) host.openSteamSignIn();
                else host.openGogSignIn();
            });
        }
        rows.put(cloud, row);
        return row;
    }

    static Line line(boolean signedIn, boolean on, boolean busy, boolean failed, long last) {
        if (!signedIn) return Line.SIGN_IN;
        if (on && busy) return Line.RUNS;
        if (on && failed) return Line.FAILED;
        return last > 0 ? Line.SYNCED : Line.NOTHING;
    }

    private void fill() {
        boolean any = false;
        for (Map.Entry<Cloud, LinearLayout> e : rows.entrySet()) {
            Cloud cloud = e.getKey();
            boolean signedIn = signedIn(host, cloud), on = on(cloud);
            any |= signedIn && on;
            long last = CloudSync.lastSync(host.instance(), cloud);
            Line line = line(signedIn, on, busy, failed.contains(cloud), last);
            View sub = e.getValue().findViewWithTag("subtitle");
            sub.setVisibility(line == Line.NOTHING ? View.GONE : View.VISIBLE);
            if (line != Line.NOTHING) PdUi.setSubtitle(e.getValue(), text(cloud, line, last));
        }
        now.setText(busy ? R.string.pd_sync_running : R.string.pd_sync_now);
        now.setEnabled(any && !busy);
        now.setAlpha(now.isEnabled() ? 1f : 0.45f);
    }

    private String text(Cloud cloud, Line line, long last) {
        switch (line) {
            case SIGN_IN: return host.getString(cloud == Cloud.STEAM ? R.string.pd_cloud_rejected : R.string.pd_cloud_gog_rejected);
            case RUNS: return host.getString(R.string.pd_sync_running);
            case FAILED: return host.getString(R.string.pd_s_failed_meta);
            default:
                // The Colonies page has it in the middle of a line: "6 saves · synced 5 min ago".
                Locale l = host.getResources().getConfiguration().getLocales().get(0);
                String s = host.getString(R.string.pd_c_synced, HomeModel.ago(last, System.currentTimeMillis()).toLowerCase(l));
                return s.substring(0, 1).toUpperCase(l) + s.substring(1);
        }
    }

    private void sync() {
        GameInstance gi = host.instance();
        if (busy || gi == null) return;
        if (InstanceShortcuts.isGameRunning(host)) {
            sheet.dismiss();
            host.say(host.getString(R.string.update_game_running), Haptics.WARNING);
            return;
        }
        if (AtWork.closing(host)) return;
        busy = true;
        failed.clear();
        fill();
        Context app = host.getApplicationContext();
        int turn = CloudSync.turn();
        long began = System.currentTimeMillis();
        AtWork.saves("rd-cloud-now", () -> {
            CloudSync.Result r = CloudSync.sync(app, gi, turn, 30_000, 15 * 60_000);
            new Handler(Looper.getMainLooper()).post(() -> {
                busy = false;
                if (open != null) open.ended(gi, began);
                if (host.isDestroyed()) return;
                if (r.ran) host.refreshHome();   // the newest colony may be the PC's
                changed.run();
            });
        });
    }

    private void ended(GameInstance gi, long began) {
        for (Cloud cloud : rows.keySet())
            if (on(cloud) && CloudSync.lastSync(gi, cloud) < began) failed.add(cloud);
        if (sheet == null || host.isDestroyed()) return;
        boolean lost = false;
        for (Cloud cloud : rows.keySet()) lost |= on(cloud) && !signedIn(host, cloud);
        if (lost) {   // a cloud ended the sign-in: its row is another one now
            sheet.dismiss();
            new SyncSheet(host, changed, rows.keySet()).show();
            return;
        }
        fill();
        Haptics.play(now, failed.isEmpty() ? Haptics.SUCCESS : Haptics.WARNING);
    }
}
