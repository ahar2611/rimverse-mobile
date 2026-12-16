package com.rimdroid.premium;

import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.R;

/**
 * Home's "What's new" card (L8): after an update, up to five lines from this version's release
 * notes in the top corner, with "All notes" and "Got it". Gone for good once dismissed.
 */
final class WhatsNewCard {
    private final PremiumActivity host;
    private View card;

    WhatsNewCard(PremiumActivity host) { this.host = host; }

    /** Looks the notes up once after an update (network), then shows them if there are any. */
    void checkInBackground() {
        new Thread(() -> {
            if (WhatsNew.check(host.getApplicationContext()))
                host.runOnUiThread(() -> { if (!host.isFinishing()) refresh(true); });
        }, "rd-whats-new").start();
    }

    /** Shows or hides the card for the page now showing. */
    void refresh(boolean home) {
        WhatsNew.Notes n = home ? WhatsNew.pending() : null;
        if (n == null) {
            if (card != null) card.setVisibility(View.GONE);
            return;
        }
        if (card == null) {
            card = build(n);
            FrameLayout content = host.findViewById(R.id.pd_content);
            content.addView(card, layoutParams());
            // It rises into place on Smooth, fading in (Motion).
            card.setAlpha(0f);
            card.setTranslationY(PdUi.dp(host, 22));
            Motion.spring(card, Motion.SMOOTH).translationY(0f).start();
            Motion.fadeAlong(card, 1f, 0);
        }
        card.setVisibility(View.VISIBLE);
    }

    private FrameLayout.LayoutParams layoutParams() {
        boolean port = PdUi.portrait(host);
        int screen = host.getResources().getConfiguration().screenWidthDp;
        int width = Math.min(318, screen - 40);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(PdUi.dp(host, width), -2,
                port ? Gravity.TOP | Gravity.CENTER_HORIZONTAL : Gravity.TOP | Gravity.END);
        // Under the brand in portrait; in the free top corner on a phone on its side.
        lp.topMargin = PdUi.dp(host, port ? 62 : 16);
        lp.setMarginEnd(port ? 0 : host.getResources().getDimensionPixelSize(R.dimen.pd_edge));
        View update = host.findViewById(R.id.pd_update);
        if (update != null && update.getVisibility() == View.VISIBLE) lp.topMargin += PdUi.dp(host, 48);
        return lp;
    }

    private View build(WhatsNew.Notes n) {
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(GlassLook.of(host, PdUi.CARD_RADIUS));
        box.setElevation(PdUi.dp(host, 10));
        box.setPadding(PdUi.dp(host, 16), PdUi.dp(host, 14), PdUi.dp(host, 16), PdUi.dp(host, 14));
        box.setClickable(true);   // taps on the card stay on the card
        box.setAccessibilityPaneTitle(host.getString(R.string.pd_wn_title));

        LinearLayout head = new LinearLayout(host);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setBaselineAligned(true);
        TextView title = PdUi.text(host, host.getString(R.string.pd_wn_title), 15, 700, PdUi.TEXT);
        title.setAccessibilityHeading(true);
        head.addView(title);
        TextView ver = PdUi.oneLine(PdUi.text(host, host.getString(R.string.pd_wn_version, n.version), 11.5f, 400, PdUi.MUTED));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0, -2, 1f);
        vlp.setMarginStart(PdUi.dp(host, 8));
        head.addView(ver, vlp);
        box.addView(head);

        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, PdUi.dp(host, 4), 0, PdUi.dp(host, 12));
        for (String line : n.lines) {
            LinearLayout li = new LinearLayout(host);
            li.setOrientation(LinearLayout.HORIZONTAL);
            li.setPadding(0, PdUi.dp(host, 6), 0, 0);
            TextView dot = PdUi.text(host, "•", 12.5f, 700, PdUi.AMBER_TEXT);
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            li.addView(dot);
            TextView t = PdUi.text(host, line, 12.5f, 400, PdUi.TEXT);
            t.setLineSpacing(PdUi.dp(host, 2), 1f);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
            tlp.setMarginStart(PdUi.dp(host, 8));
            li.addView(t, tlp);
            list.addView(li);
        }
        box.addView(list);

        LinearLayout bar = new LinearLayout(host);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        int h = PdUi.dp(host, 40);
        if (n.url != null) {
            TextView all = PdUi.ghostButton(host, host.getString(R.string.pd_wn_all), v -> {
                try { host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(n.url))); } catch (Exception ignored) {}
            });
            all.setTextSize(13);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, h, 1f);
            alp.setMarginEnd(PdUi.dp(host, 8));
            bar.addView(all, alp);
        }
        TextView ok = PdUi.primaryButton(host, host.getString(R.string.pd_wn_ok), v -> dismiss());
        ok.setTextSize(13);
        ok.setBackground(PdUi.pressable(host, PdUi.rounded(0xFFF3EFE6, 0, host, PdUi.BUTTON_RADIUS), PdUi.BUTTON_RADIUS));
        bar.addView(ok, new LinearLayout.LayoutParams(0, h, 1f));
        box.addView(bar);
        return box;
    }

    private void dismiss() {
        WhatsNew.dismiss();
        View v = card;
        card = null;
        if (v == null) return;
        Motion.spring(v, Motion.QUICK).scaleX(0.96f).scaleY(0.96f).start();
        android.animation.Animator f = Motion.fadeAlong(v, 0f, 0);
        Runnable gone = () -> { if (v.getParent() instanceof FrameLayout) ((FrameLayout) v.getParent()).removeView(v); };
        if (f != null) Motion.after(f, gone); else gone.run();
    }
}
