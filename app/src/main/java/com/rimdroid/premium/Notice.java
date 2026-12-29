package com.rimdroid.premium;

import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.Haptics;
import com.rimdroid.R;

/**
 * The launcher's short message: a glass pill with a small icon that shows for a moment. While a sheet is
 * open it belongs into the sheet's window, just above the card: on the page it would lie behind the sheet,
 * blurred, and a button in the sheet that only answers with a message would seem to do nothing.
 */
final class Notice {
    private static final long STAYS = 2600;
    /** Between the message and the card under it, in dp. */
    private static final int GAP = 10;

    private final PremiumActivity host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Glass pill;
    private ImageView icon;
    private TextView words;
    /** The card of the sheet it shows over, or null while it is on the page. */
    private View card;
    /** The message waits for the card of a sheet that is only just opening; its time starts when it shows. */
    private boolean waits;

    private final Runnable hide = () -> {
        Motion.spring(pill, Motion.QUICK).translationY(away()).start();
        Motion.fadeAlong(pill, 0f, 0);
    };
    /** The card is only laid out after the message came, or its buttons changed. */
    private final View.OnLayoutChangeListener follow = (v, l, t, r, b, ol, ot, or, ob) -> {
        if (t != ot || b != ob) ui.post(this::place);
    };

    Notice(PremiumActivity host) { this.host = host; }

    /** Shows the text, with the icon and the haptic of one of Haptics' kinds (SUCCESS, ERROR, WARNING), or as information. */
    void show(CharSequence text, int haptic) {
        if (haptic >= 0) Haptics.play(host, haptic);
        if (pill == null) build();
        int tint = haptic == Haptics.SUCCESS ? PdUi.OK : haptic == Haptics.ERROR ? PdUi.WARN
                : haptic == Haptics.WARNING ? PdUi.AMBER : PdUi.INFO;
        GradientDrawable chip = new GradientDrawable();
        chip.setShape(GradientDrawable.OVAL);
        chip.setColor((0x29 << 24) | (tint & 0x00FFFFFF));
        icon.setBackground(chip);
        icon.setImageResource(haptic == Haptics.SUCCESS ? R.drawable.ic_pd_s_check
                : haptic == Haptics.ERROR || haptic == Haptics.WARNING ? R.drawable.ic_pd_s_alert : R.drawable.ic_pd_s_info);
        icon.setColorFilter(tint);
        words.setText(text);
        ui.removeCallbacks(hide);
        Motion.stop(pill);
        pill.setAlpha(0f);
        pill.setTranslationY(away());
        pill.invalidate();
        waits = true;
        moveToFront();
        place();
    }

    /** It drops in on Smooth, fading in; it leaves on Quick (Motion). */
    private void dropIn() {
        waits = false;
        Motion.spring(pill, Motion.SMOOTH).translationY(0).start();
        Motion.fadeAlong(pill, 1f, 0);
        ui.postDelayed(hide, STAYS);
    }

    /** A sheet has opened or goes away: a message that still shows goes along, over the sheet or back onto the page. */
    void sheetsChanged() {
        if (pill == null || !moveToFront()) return;
        boolean shows = ui.hasCallbacks(hide);
        place();
        if (shows) {
            Motion.stop(pill);
            pill.setTranslationY(0);
            pill.setAlpha(1f);
        }
    }

    private void build() {
        pill = new Glass(host, 24);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setMinimumHeight(dp(48));
        pill.setPadding(dp(8), dp(8), dp(16), dp(8));
        pill.setElevation(dp(12));
        icon = new ImageView(host);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setPadding(dp(7.5f), dp(7.5f), dp(7.5f), dp(7.5f));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        pill.addView(icon, new LinearLayout.LayoutParams(dp(32), dp(32)));
        words = PdUi.text(host, "", 14, 600, PdUi.TEXT);
        words.setMaxWidth(host.getResources().getDisplayMetrics().widthPixels - dp(120));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.setMarginStart(dp(10));
        pill.addView(words, tl);
        pill.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    /** Puts the pill into the window that is in front now; false when it is there already. */
    private boolean moveToFront() {
        View front = Sheet.frontCard(host);
        FrameLayout into = front != null ? (FrameLayout) front.getParent() : host.findViewById(R.id.pd_content);
        if (pill.getParent() == into) return false;
        if (card != null) card.removeOnLayoutChangeListener(follow);
        if (pill.getParent() instanceof ViewGroup) ((ViewGroup) pill.getParent()).removeView(pill);
        card = front;
        if (card != null) card.addOnLayoutChangeListener(follow);
        into.addView(pill, new FrameLayout.LayoutParams(-2, -2));
        return true;
    }

    /**
     * On the page. Portrait: low on the screen, where Android's own notes go, above the action row (bottom
     * bar 104 + buttons 64 + a gap), so it never sits on a page title or a button. Landscape: top centre,
     * clear of the title on the left. Over a sheet: just above its card, or at the top of the screen when
     * the card leaves no room there. It takes no touches, so anything under it still works.
     */
    private void place() {
        FrameLayout in = (FrameLayout) pill.getParent();
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pill.getLayoutParams();
        // A sheet that is only just opening has no size yet: shown now, the message would jump to its place later.
        boolean ready = card == null || card.getHeight() > 0;
        pill.setVisibility(ready ? View.VISIBLE : View.INVISIBLE);
        boolean port = PdUi.portrait(host), above = false;
        int gravity = port ? Gravity.BOTTOM : Gravity.TOP, margin = dp(port ? 184 : 18);
        if (card != null) {
            pill.measure(View.MeasureSpec.makeMeasureSpec(in.getWidth(), View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int top = cutout(in) + dp(8);
            above = card.getTop() >= top + pill.getMeasuredHeight() + dp(GAP);
            gravity = above ? Gravity.BOTTOM : Gravity.TOP;
            margin = above ? in.getHeight() - in.getPaddingBottom() - card.getTop() + dp(GAP) : top;
        }
        // Over the card itself its glass has to hide the text under it; anywhere else the page behind is blurred already.
        pill.overBlur(above && Build.VERSION.SDK_INT >= 31);
        lp.gravity = gravity | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = gravity == Gravity.TOP ? margin : 0;
        lp.bottomMargin = gravity == Gravity.BOTTOM ? margin : 0;
        pill.setLayoutParams(lp);
        if (ready && waits) dropIn();
    }

    private static int cutout(View v) {
        WindowInsets insets = v.getRootWindowInsets();
        return insets == null ? 0 : insets.getInsets(WindowInsets.Type.displayCutout()).top;
    }

    private int away() { return PdUi.portrait(host) ? dp(10) : -dp(10); }

    private int dp(float v) { return PdUi.dp(host, v); }
}
