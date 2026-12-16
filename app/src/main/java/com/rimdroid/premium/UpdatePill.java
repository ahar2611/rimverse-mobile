package com.rimdroid.premium;

import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.Haptics;
import com.rimdroid.R;

/**
 * Home's "Update ready" pill and its sheet: the release notes with Later and Update; Update
 * downloads in place (a bar fills, the pill on Home shows the same), then Install hands over to
 * Android, which asks once to confirm.
 */
final class UpdatePill {
    private final PremiumActivity host;
    private final View pill;
    private final TextView pillText;
    private boolean home = true;
    private Sheet sheet;
    private FrameLayout actions;
    private TextView progressText;
    private View progressFill;
    private int shownState = -1;

    UpdatePill(PremiumActivity host) {
        this.host = host;
        pill = host.findViewById(R.id.pd_update);
        pillText = host.findViewById(R.id.pd_update_text);
        game = new GameUpdateSheet(host, this::changed);
        if (pill != null) pill.setOnClickListener(v -> {
            if (appUpdate() != null) openSheet(); else game.open();
        });
        AppUpdate.listen(this::changed);
    }

    private final GameUpdateSheet game;

    void openGame() { game.open(); }

    private static AppUpdate.Release appUpdate() { return AppUpdate.switchedOn() ? AppUpdate.known() : null; }

    /** At app start (not on a rotation): look for a newer release if 6 hours have passed. */
    void checkIfDue() {
        AppUpdate.checkIfDue(host);
        // The tested game build too: Home offers it once it is newer than the game here.
        com.rimdroid.GameBuilds.refreshIfDue(host, false, this::changed);
        // The Discord announcement the Thrumbo brings; its corner icon pulses for a new one.
        DiscordNews.refreshIfDue(host, host::refreshThrumbo);
    }

    void onResume() { AppUpdate.resumeInstall(host); changed(); }

    void onDestroy() { AppUpdate.listen(null); game.onDestroy(); }

    /** Shows the pill on Home while a newer release is known. */
    void refresh(boolean onHome) {
        home = onHome;
        if (pill == null) return;
        AppUpdate.Release r = appUpdate();
        // The app's own update first; otherwise a game update that is offered or under way.
        boolean show = home && (r != null || game.showing());
        if (show && pill.getVisibility() != View.VISIBLE) {
            pill.setAlpha(0f);
            Motion.fade(pill, 1f).start();
            // "Update ready" wants attention: the alerts' heartbeat, three beats, then it rests.
            pill.post(() -> Motion.beatTimes(pill, 3));
        }
        pill.setVisibility(show ? View.VISIBLE : View.GONE);
        if (pillText != null) pillText.setText(pillLabel());
        // The dot takes the picked world's accent.
        if (pill instanceof android.view.ViewGroup && ((android.view.ViewGroup) pill).getChildCount() > 0)
            ((android.view.ViewGroup) pill).getChildAt(0).setBackgroundTintList(android.content.res.ColorStateList.valueOf(PdUi.AMBER));
    }

    private CharSequence pillLabel() {
        if (appUpdate() == null) return game.pillLabel();
        switch (AppUpdate.state()) {
            case AppUpdate.DOWNLOADING: return progressLabel();
            case AppUpdate.READY: return host.getString(R.string.pd_upd_install_ready);
            default: return host.getString(R.string.pd_update_ready);
        }
    }

    private CharSequence progressLabel() {
        long mb = 1_000_000L;
        long total = Math.max(1, Math.round(AppUpdate.total() / (double) mb));
        long done = Math.min(total, Math.round(AppUpdate.done() / (double) mb));
        return AppUpdate.total() > 0 ? host.getString(R.string.pd_upd_downloading, done, total)
                : host.getString(R.string.pd_upd_downloading_plain);
    }

    private void changed() {
        if (host.isFinishing() || host.isDestroyed()) return;
        game.changed();
        refresh(home);
        if (sheet == null || actions == null) return;
        int s = AppUpdate.state();
        if (AppUpdate.known() == null) { sheet.dismiss(); return; }
        if (s != shownState) showActions(s);
        else if (s == AppUpdate.DOWNLOADING) setProgress(true);
    }

    void openSheet() {
        AppUpdate.Release r = AppUpdate.known();
        if (r == null) { refresh(home); return; }
        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout notes = new LinearLayout(host);
        notes.setOrientation(LinearLayout.VERTICAL);
        notes.setPadding(dp(4), 0, dp(4), 0);
        for (String line : r.lines) {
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
        if (notes.getChildCount() > 0) body.addView(notes);
        actions = new FrameLayout(host);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
        al.topMargin = dp(notes.getChildCount() > 0 ? 16 : 4);
        body.addView(actions, al);

        String size = r.size > 0 ? Formatter.formatShortFileSize(host, r.size) : null;
        CharSequence meta = size != null ? host.getString(R.string.pd_upd_meta, size) : host.getString(R.string.pd_upd_meta_plain);
        sheet = new Sheet(host, host.getString(r.beta ? R.string.pd_upd_title_beta : R.string.pd_upd_title, r.version()))
                .message(meta)
                .icon(R.drawable.ic_pd_s_download, Sheet.TINT_AMBER)
                .content(body);
        shownState = -1;
        showActions(AppUpdate.state());
        sheet.show();
        Sheet mine = sheet;
        // Put away (Later, a tap outside, a pull down): a download carries on, the pill shows it.
        actions.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                if (sheet == mine) { sheet = null; actions = null; progressText = null; progressFill = null; }
            }
        });
    }

    /** The sheet's bottom: Later and Update, the download's bar, or Install. */
    private void showActions(int s) {
        shownState = s;
        actions.removeAllViews();
        int h = dp(52);
        if (s == AppUpdate.DOWNLOADING) {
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
        } else if (s == AppUpdate.READY) {
            LinearLayout col = new LinearLayout(host);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView install = cream(PdUi.primaryButton(host, host.getString(R.string.pd_install), v -> {
                if (!AppUpdate.install(host)) host.say(host.getString(R.string.pd_upd_failed), Haptics.ERROR);
            }));
            col.addView(install, new LinearLayout.LayoutParams(-1, h));
            TextView hint = PdUi.text(host, host.getString(R.string.pd_upd_install_hint), 12.5f, 400, PdUi.MUTED);
            hint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
            hl.topMargin = dp(10);
            col.addView(hint, hl);
            actions.addView(col, new FrameLayout.LayoutParams(-1, -2));
            fadeIn(col);
        } else {
            LinearLayout row = new LinearLayout(host);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView later = PdUi.ghostButton(host, host.getString(R.string.pd_upd_later), v -> { if (sheet != null) sheet.dismiss(); });
            row.addView(later, new LinearLayout.LayoutParams(0, h, 1f));
            TextView go = cream(PdUi.primaryButton(host, host.getString(R.string.pd_upd_go),
                    v -> {
                        // Over mobile data a big update asks first (L11); waiting closes the sheet.
                        AppUpdate.Release known = AppUpdate.known();
                        long bytes = known != null ? known.size : -1;
                        DataGuard.check(host, bytes, () -> AppUpdate.download(host,
                                () -> host.say(host.getString(R.string.pd_upd_failed), Haptics.ERROR)));
                    }));
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(0, h, 1f);
            gl.setMarginStart(dp(10));
            row.addView(go, gl);
            actions.addView(row, new FrameLayout.LayoutParams(-1, -2));
        }
    }

    private void setProgress(boolean animate) {
        if (progressText != null) progressText.setText(progressLabel());
        if (progressFill == null) return;
        float f = AppUpdate.total() > 0 ? Math.min(1f, AppUpdate.done() / (float) AppUpdate.total()) : 0f;
        progressFill.animate().cancel();
        if (animate) Motion.spring(progressFill, Motion.SMOOTH).scaleX(f).start();
        else progressFill.setScaleX(f);
    }

    private TextView cream(TextView b) {
        b.setBackground(PdUi.pressable(host, PdUi.rounded(0xFFF3EFE6, 0, host, PdUi.BUTTON_RADIUS), PdUi.BUTTON_RADIUS));
        return b;
    }

    private static void fadeIn(View v) {
        v.setAlpha(0f);
        Motion.fade(v, 1f).start();
    }

    private int dp(float v) { return PdUi.dp(host, v); }
}
