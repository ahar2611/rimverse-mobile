package com.rimdroid.premium;

import android.text.format.Formatter;
import android.view.Gravity;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.Haptics;
import com.rimdroid.R;

/**
 * Home's "Update ready" pill and its sheet: the release notes with Later and Update; Update
 * downloads in place (a bar fills, the pill on Home shows the same), then Install hands over to
 * Android, which may ask once to confirm.
 */
final class UpdatePill {
    private final PremiumActivity host;
    private final View pill;
    private final TextView pillText;
    /** The app's icon and name, on the same line. */
    private final View brand, icon, name;
    private final float textSize;
    private boolean home = true;
    private Sheet sheet;
    private UpdateFooter footer;
    private int shownState = -1;
    /** Install was tapped, and this has to end first. */
    private AtWork.Hold waits = AtWork.Hold.NONE;
    private final Runnable goOn = this::goOn;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());

    UpdatePill(PremiumActivity host) {
        this.host = host;
        pill = host.findViewById(R.id.pd_update);
        pillText = host.findViewById(R.id.pd_update_text);
        brand = host.findViewById(R.id.pd_brand);
        icon = host.findViewById(R.id.pd_brand_icon);
        name = host.findViewById(R.id.pd_brand_name);
        textSize = pillText != null ? pillText.getTextSize() : 0;
        if (pillText != null) PdUi.oneLine(pillText);
        if (pill != null) pill.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            makeRoom();
            if (l != ol || r != or) v.post(this::fit);
        });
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

    void onResume() {
        if (AppUpdate.allowedNow(host)) install();
        changed();
    }

    void onDestroy() { ui.removeCallbacks(goOn); AppUpdate.listen(null); game.onDestroy(); }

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
        fit();
        makeRoom();
        // The dot takes the picked world's accent.
        if (pill instanceof android.view.ViewGroup && ((android.view.ViewGroup) pill).getChildCount() > 0)
            ((android.view.ViewGroup) pill).getChildAt(0).setBackgroundTintList(android.content.res.ColorStateList.valueOf(PdUi.AMBER));
    }

    /** Between the app's icon and the Thrumbo: long words get smaller before they lose their end. */
    private void fit() {
        if (pillText == null || icon == null || brand == null || !(pill.getParent() instanceof ViewGroup)) return;
        int line = ((ViewGroup) pill.getParent()).getWidth();
        if (line == 0 || icon.getRight() == 0) return;   // not laid out yet: the layout asks again
        int room = line - ((ViewGroup.MarginLayoutParams) pill.getLayoutParams()).getMarginEnd()
                - brand.getLeft() - icon.getRight() - dp(10 + 7 + 10) - pill.getPaddingLeft() - pill.getPaddingRight();
        android.text.TextPaint p = new android.text.TextPaint(pillText.getPaint());
        p.setTextSize(textSize);
        float need = p.measureText(pillText.getText().toString());
        float size = need <= room ? textSize : Math.max(Math.min(dp(11), textSize), textSize * 0.99f * room / need);
        if (Math.abs(size - pillText.getTextSize()) >= 0.5f) pillText.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        if (pillText.getMaxWidth() != room) pillText.setMaxWidth(room);
    }

    /** The app's name goes while the pill needs its place (large text, long words); the icon stays. */
    private void makeRoom() {
        if (name == null || brand == null) return;
        boolean covered = pill.getVisibility() == View.VISIBLE && pill.getWidth() > 0
                && pill.getLeft() < brand.getLeft() + name.getRight() + dp(8);
        name.setVisibility(covered ? View.INVISIBLE : View.VISIBLE);
    }

    private CharSequence pillLabel() {
        if (appUpdate() == null) return game.pillLabel();
        switch (AppUpdate.state()) {
            case AppUpdate.DOWNLOADING: return progressLabel();
            case AppUpdate.READY: return host.getString(R.string.pd_upd_install_ready);
            case AppUpdate.INSTALLING: return host.getString(R.string.installing);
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
        // The download ended with the launcher in front: a game that only just closed must not hold it up.
        if (GameUpdate.get().state() == GameUpdate.State.READY) host.updateAfterGame();
        if (host.isFinishing() || host.isDestroyed()) return;
        game.changed();
        refresh(home);
        if (sheet == null || footer == null) return;
        int s = AppUpdate.state();
        if (AppUpdate.known() == null) { sheet.dismiss(); return; }
        if (s != shownState) showActions(s);
        else if (s == AppUpdate.DOWNLOADING || s == AppUpdate.INSTALLING) setProgress(true);
    }

    /** A tap on the notification: the new version's sheet, and at {@code go} it is put in at once. */
    void fromNote(boolean go) {
        if (appUpdate() == null) return;
        if (sheet == null) openSheet();
        if (go && AppUpdate.state() == AppUpdate.READY) install();
    }

    /** Puts it in, once nothing is at work that Android would cut off together with the app. */
    private void install() {
        if (host.isFinishing() || host.isDestroyed()) return;
        AtWork.Hold hold = AtWork.now();
        boolean game = AppUpdate.gameOpens(host);
        if (game || hold == AtWork.Hold.DOWNLOAD) {
            waitFor(AtWork.Hold.NONE);
            host.say(host.getString(game ? R.string.update_game_running : hold.text), Haptics.WARNING);
        } else if (hold != AtWork.Hold.NONE) {
            if (sheet == null) openSheet();
            waitFor(hold);
            ui.removeCallbacks(goOn);
            ui.postDelayed(goOn, 400);
        } else {
            if (!AppUpdate.install(host, this::install)) host.say(host.getString(R.string.pd_upd_failed), Haptics.ERROR);
            waitFor(AtWork.Hold.NONE);   // the button is back when Android's own switch opens first
        }
    }

    private void goOn() {
        if (waits == AtWork.Hold.NONE) return;
        // Left meanwhile: the button waits for them.
        boolean here = host.getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED);
        if (here && AppUpdate.state() == AppUpdate.READY) install(); else waitFor(AtWork.Hold.NONE);
    }

    private void waitFor(AtWork.Hold hold) {
        if (waits == hold) return;
        waits = hold;
        if (footer != null && AppUpdate.state() == AppUpdate.READY) showActions(AppUpdate.READY);
    }

    void openSheet() {
        AppUpdate.Release r = AppUpdate.known();
        if (r == null) { refresh(home); return; }
        UpdateNote.cancel(host);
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
        footer = new UpdateFooter(host);

        String size = r.size > 0 ? Formatter.formatShortFileSize(host, r.size) : null;
        CharSequence meta = size != null ? host.getString(R.string.pd_upd_meta, size) : host.getString(R.string.pd_upd_meta_plain);
        // "0.4.0-beta.7" says itself that it is one.
        boolean say = r.beta && !r.version().contains("beta");
        sheet = new Sheet(host, host.getString(say ? R.string.pd_upd_title_beta : R.string.pd_upd_title, r.version()))
                .message(meta)
                .icon(R.drawable.ic_pd_s_download, Sheet.TINT_AMBER)
                .footer(footer);
        if (notes.getChildCount() > 0) sheet.content(notes);
        if (PdUi.bigText(host)) sheet.wide();
        shownState = -1;
        showActions(AppUpdate.state());
        sheet.show();
        Sheet mine = sheet;
        // Put away (Later, a tap outside, a pull down): a download carries on, the pill shows it.
        footer.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                if (sheet == mine) { sheet = null; footer = null; waits = AtWork.Hold.NONE; }
            }
        });
    }

    /** The sheet's bottom: Later and Update, the download's bar, or Install. */
    private void showActions(int s) {
        shownState = s;
        if (s == AppUpdate.DOWNLOADING || s == AppUpdate.INSTALLING) {
            footer.bar();
            setProgress(false);
        } else if (s == AppUpdate.READY && waits != AtWork.Hold.NONE) {
            footer.bar();
            footer.progress(host.getString(waits.text), 0f, false);
        } else if (s == AppUpdate.READY) {
            LinearLayout col = new LinearLayout(host);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView install = PdUi.fitOneLine(UpdateFooter.cream(PdUi.primaryButton(host, host.getString(R.string.pd_install), v -> install())));
            col.addView(install, new LinearLayout.LayoutParams(-1, dp(52)));
            TextView hint = PdUi.text(host, host.getString(R.string.pd_upd_closes), 12.5f, 400, PdUi.MUTED);
            hint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
            hl.topMargin = dp(10);
            col.addView(hint, hl);
            footer.show(col);
            fadeIn(col);
        } else {
            footer.choose(PdUi.ghostButton(host, host.getString(R.string.pd_upd_later), v -> { if (sheet != null) sheet.dismiss(); }),
                    PdUi.primaryButton(host, host.getString(R.string.pd_upd_go), v -> {
                        // Over mobile data a big update asks first (L11); waiting closes the sheet.
                        AppUpdate.Release known = AppUpdate.known();
                        long bytes = known != null ? known.size : -1;
                        DataGuard.check(host, bytes, () -> AppUpdate.download(host,
                                () -> host.say(host.getString(R.string.pd_upd_failed), Haptics.ERROR)));
                    }));
        }
    }

    private void setProgress(boolean animate) {
        float part = AppUpdate.total() > 0 ? Math.min(1f, AppUpdate.done() / (float) AppUpdate.total()) : 0f;
        // Installing: once the file is handed over, Android needs some seconds more and says nothing about them.
        boolean in = AppUpdate.state() == AppUpdate.INSTALLING;
        footer.progress(in ? host.getString(R.string.installing) : progressLabel(), in ? part * 0.8f : part, animate);
    }

    private static void fadeIn(View v) {
        v.setAlpha(0f);
        Motion.fade(v, 1f).start();
    }

    private int dp(float v) { return PdUi.dp(host, v); }
}
