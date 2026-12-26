package com.rimdroid.premium;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.GameBuilds;
import com.rimdroid.Haptics;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.R;

/**
 * Home's "Game update ready" pill (it shares the app update's spot, which goes first) and its
 * sheet: the tested build, what stays, Later and Update; then a bar while it downloads and goes in.
 */
final class GameUpdateSheet {
    private final PremiumActivity host;
    private final Runnable changed;
    private Sheet sheet;
    private FrameLayout actions;
    private TextView progressText;
    private View progressFill;
    private GameUpdate.State shown;
    /** What the open sheet offers. */
    private boolean beta;
    private String version;

    GameUpdateSheet(PremiumActivity host, Runnable changed) {
        this.host = host;
        this.changed = changed;
        GameUpdate.get().listen(changed);
    }

    void onDestroy() { GameUpdate.get().listen(null); }

    private GameBuilds.Build offered() { return GameUpdate.offered(host, host.homeInstance()); }

    /** Whether the pill is about the game: an update offered, under way, or one that stopped. */
    boolean showing() {
        GameUpdate u = GameUpdate.get();
        return u.running() || u.state() == GameUpdate.State.FAILED || offered() != null;
    }

    CharSequence pillLabel() {
        GameUpdate u = GameUpdate.get();
        switch (u.state()) {
            case DOWNLOADING: return host.getString(R.string.pd_gu_pill_progress, u.percent());
            case INSTALLING: return host.getString(R.string.pd_gu_pill_installing);
            case FAILED: return host.getString(R.string.pd_gu_pill_failed);
            default:
                GameBuilds.Build b = offered();
                return host.getString(b != null && b != GameBuilds.cached(host).tested ? R.string.pd_gu_pill_beta : R.string.pd_gu_pill);
        }
    }

    /** Called with every change of the update (and of the app's): keeps the sheet in step. */
    void changed() {
        GameUpdate u = GameUpdate.get();
        if (u.state() == GameUpdate.State.DONE) {
            String v = u.target();
            u.reset();
            if (sheet != null) sheet.dismiss();
            host.say(host.getString(R.string.pd_gu_done, v), Haptics.SUCCESS);
            return;
        }
        if (sheet == null || actions == null) return;
        if (u.state() != shown) {
            // It stopped while the sheet is open (or goes on after that): the sheet says so, not only the button.
            boolean failed = u.state() == GameUpdate.State.FAILED;
            if (failed != (shown == GameUpdate.State.FAILED)) sheet.turn(title(failed), message(failed), tint(failed));
            showActions(u.state());
        }
        else if (u.state() == GameUpdate.State.DOWNLOADING) setProgress(true);
    }

    void open() {
        GameUpdate u = GameUpdate.get();
        boolean failed = u.state() == GameUpdate.State.FAILED;
        GameBuilds.Snapshot list = GameBuilds.cached(host);
        GameBuilds.Build b = offered();
        if (!u.running() && !failed && b == null) { changed.run(); return; }
        beta = u.running() || failed ? u.beta() : b != list.tested;
        version = u.target() != null && (u.running() || failed) ? u.target()
                : GameBuildText.name(host, b != null ? b : list.tested);

        LinearLayout notes = new LinearLayout(host);
        notes.setOrientation(LinearLayout.VERTICAL);
        notes.setPadding(dp(4), 0, dp(4), 0);
        String installed = host.homeInstance() != null
                ? GameBuilds.installedVersion(new java.io.File(host.homeInstance().getGamePath())) : null;
        if (installed != null) note(notes, host.getString(R.string.pd_gu_have, installed));
        note(notes, host.getString(R.string.pd_gu_keep));
        boolean gog = GameUpdate.fromGog(host, host.homeInstance());
        if (beta) {
            note(notes, host.getString(R.string.pd_gu_beta_note, GameBuildText.name(host, list.tested)));
        } else if (!gog) {
            String steam = GameBuildText.steam(host, list);
            if (steam != null) note(notes, steam);
        }

        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(notes);
        actions = new FrameLayout(host);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
        al.topMargin = dp(16);
        body.addView(actions, al);

        sheet = new Sheet(host, title(failed))
                .message(message(failed))
                .icon(R.drawable.ic_pd_s_download, tint(failed))
                .content(body);
        shown = null;
        showActions(u.state());
        sheet.show();
        Sheet mine = sheet;
        // Put away: the update carries on, the pill shows it.
        actions.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                if (sheet == mine) { sheet = null; actions = null; progressText = null; progressFill = null; }
            }
        });
    }

    private CharSequence title(boolean failed) {
        return failed ? host.getString(R.string.pd_gu_failed_title)
                : host.getString(beta ? R.string.pd_gu_title_beta : R.string.pd_gu_title, version);
    }

    private CharSequence message(boolean failed) {
        if (!failed) return host.getString(!beta ? R.string.pd_gu_meta
                : GameUpdate.fromGog(host, host.homeInstance()) ? R.string.pd_gu_meta_beta_gog : R.string.pd_gu_meta_beta);
        long free = GameUpdate.get().noRoom();
        return free >= 0 ? noRoom(free) : host.getString(signInAgain() ? R.string.pd_gog_expired : R.string.pd_gu_failed_meta);
    }

    private static int tint(boolean failed) { return failed ? Sheet.TINT_WARN : Sheet.TINT_AMBER; }

    private void note(LinearLayout notes, CharSequence line) {
        LinearLayout li = new LinearLayout(host);
        li.setOrientation(LinearLayout.HORIZONTAL);
        li.setPadding(0, dp(5), 0, dp(5));
        TextView dot = PdUi.text(host, "•", 14, 700, PdUi.AMBER_TEXT);
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        li.addView(dot);
        TextView t = PdUi.text(host, line, 14, 400, PdUi.TEXT);
        t.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.setMarginStart(dp(10));
        li.addView(t, tlp);
        notes.addView(li);
    }

    private void showActions(GameUpdate.State s) {
        shown = s;
        actions.removeAllViews();
        int h = dp(52);
        if (s == GameUpdate.State.DOWNLOADING || s == GameUpdate.State.INSTALLING) {
            FrameLayout bar = new FrameLayout(host);
            bar.setBackground(PdUi.rounded(0x14FFFFFF, 0x1FFFFFFF, host, PdUi.BUTTON_RADIUS));
            progressText = PdUi.oneLine(PdUi.text(host, progressLabel(), 15, 600, PdUi.TEXT));
            progressText.setGravity(Gravity.CENTER);
            bar.addView(progressText, new FrameLayout.LayoutParams(-1, -1));
            View track = new View(host);
            track.setBackground(PdUi.rounded(0x1FFFFFFF, 0, host, 2));
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-1, dp(3), Gravity.BOTTOM);
            tl.setMargins(dp(20), 0, dp(20), dp(10));
            bar.addView(track, tl);
            progressFill = new View(host);
            progressFill.setBackground(PdUi.rounded(0xFFF3EFE6, 0, host, 2));
            progressFill.setPivotX(0);
            progressFill.setScaleX(0f);
            bar.addView(progressFill, new FrameLayout.LayoutParams(tl));
            actions.addView(bar, new FrameLayout.LayoutParams(-1, h));
            setProgress(false);
        } else {
            LinearLayout row = new LinearLayout(host);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView later = PdUi.ghostButton(host, host.getString(R.string.pd_upd_later), v -> {
                GameUpdate.get().reset();
                if (sheet != null) sheet.dismiss();
                changed.run();
            });
            row.addView(later, new LinearLayout.LayoutParams(0, h, 1f));
            boolean failed = s == GameUpdate.State.FAILED;
            TextView go = PdUi.primaryButton(host, host.getString(!failed ? R.string.pd_upd_go
                    : signInAgain() ? R.string.pd_w_sign_in : R.string.pd_gu_retry), v -> go());
            go.setBackground(PdUi.pressable(host, PdUi.rounded(0xFFF3EFE6, 0, host, PdUi.BUTTON_RADIUS), PdUi.BUTTON_RADIUS));
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(0, h, 1f);
            gl.setMarginStart(dp(10));
            row.addView(go, gl);
            actions.addView(row, new FrameLayout.LayoutParams(-1, -2));
        }
    }

    private void go() {
        if (InstanceShortcuts.isGameRunning(host)) {
            host.say(host.getString(R.string.pd_gu_close_game), Haptics.WARNING);
            return;
        }
        if (signInAgain()) {
            if (sheet != null) sheet.dismiss();
            host.openGogSignIn(this::go);
            return;
        }
        if (!SteamAccount.isSignedIn(host) && !GameUpdate.fromGog(host, host.homeInstance())) {
            host.say(host.getString(R.string.pd_gu_signed_out), Haptics.WARNING);
            return;
        }
        // About 1 GB comes down before anything is replaced: say there's no room now, not halfway.
        com.rimdroid.game.GameInstance gi = host.homeInstance();
        long free = gi == null ? -1 : new java.io.File(gi.getGamePath()).getUsableSpace();
        if (free >= 0 && free < PremiumActivity.REPAIR_ROOM) {
            host.say(noRoom(free), Haptics.WARNING);
            return;
        }
        GameUpdate.get().reset();
        // About a gigabyte: over mobile data it asks first (L11).
        DataGuard.check(host, 1_000_000_000L, () -> {
            if (!GameUpdate.get().start(host, host.homeInstance(), false))
                host.say(host.getString(ExpansionDownload.get().running() ? R.string.pd_s_dl_busy
                        : GameUpdate.fromGog(host, host.homeInstance()) ? R.string.pd_gog_offline : R.string.pd_gu_signed_out), Haptics.WARNING);
            changed.run();
        });
    }

    /** The game came from GOG, and GOG no longer knows this phone. */
    private boolean signInAgain() { return GameUpdate.needsGog(host, host.homeInstance()); }

    private String noRoom(long free) {
        return host.getString(R.string.pd_gu_no_room_update, android.text.format.Formatter.formatShortFileSize(host, free));
    }

    private CharSequence progressLabel() {
        GameUpdate u = GameUpdate.get();
        if (u.waiting()) return host.getString(R.string.pd_gog_wait);
        if (u.state() == GameUpdate.State.INSTALLING) return host.getString(R.string.pd_gu_installing);
        String left = PdUi.timeLeft(host, u.etaMillis());
        return left != null ? u.percent() + "%  ·  " + left : u.percent() + "%";
    }

    private void setProgress(boolean animate) {
        if (progressText != null) progressText.setText(progressLabel());
        if (progressFill == null) return;
        GameUpdate u = GameUpdate.get();
        float f = u.state() == GameUpdate.State.INSTALLING ? 1f : u.percent() / 100f;
        progressFill.animate().cancel();
        if (animate) Motion.spring(progressFill, Motion.SMOOTH).scaleX(f).start();
        else progressFill.setScaleX(f);
    }

    private int dp(float v) { return PdUi.dp(host, v); }
}
