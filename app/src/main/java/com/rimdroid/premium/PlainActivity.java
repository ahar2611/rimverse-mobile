package com.rimdroid.premium;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rimdroid.BuildConfig;
import com.rimdroid.R;
import com.rimdroid.RimDroidApplication;
import com.rimdroid.game.GameInstance;

/**
 * What comes up when Home closed twice in a row while opening (see {@link Openings}): send what happened, try again, or
 * get the newest version. It uses as little as possible of what may have failed: no pictures, no glass, no own fonts,
 * and the manifest has it drawn without the graphics driver.
 */
public final class PlainActivity extends Activity {
    private static final int GROUND = 0xFF0D0C0B, BUTTON = 0xFF2F2C27;

    private TextView why, send, sendNote;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        android.content.res.Configuration language = com.rimdroid.game.AppLanguage.over(base);   // below Android 13 only
        if (language != null) applyOverrideConfiguration(language);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout page = new LinearLayout(this) {
            @Override protected void onMeasure(int w, int h) {
                super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(MeasureSpec.getSize(w), dp(480)), MeasureSpec.EXACTLY), h);
            }
        };
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(24), dp(40), dp(24), dp(24));
        add(page, text(getString(R.string.pd_plain_title), 24, true, PdUi.TEXT), 0);
        why = text(getString(R.string.pd_plain_meta), 16, false, PdUi.MUTED);
        add(page, why, 12);

        send = button(getString(R.string.pd_crash_send), true, v -> send());
        sendNote = text(getString(R.string.pd_crash_send_meta_app), 14, false, PdUi.MUTED);
        why.setVisibility(View.GONE);   // it asks to send: only while there is something to send
        send.setVisibility(View.GONE);
        sendNote.setVisibility(View.GONE);
        sendNote.setTextIsSelectable(true);   // the report's code
        add(page, send, 28);
        add(page, sendNote, 10);
        add(page, button(getString(R.string.pd_plain_again), false, v -> again()), 28);
        add(page, button(getString(R.string.pd_plain_newest), false, v -> newest()), 12);
        add(page, text("Rimverse Mobile " + BuildConfig.VERSION_NAME, 13, false, PdUi.FAINT), 24);

        LinearLayout middle = new LinearLayout(this);
        middle.setGravity(Gravity.CENTER_HORIZONTAL);
        middle.addView(page, new LinearLayout.LayoutParams(-1, -2));
        ScrollView all = new ScrollView(this);
        all.setBackgroundColor(GROUND);
        all.addView(middle, new ScrollView.LayoutParams(-1, -2));
        all.setOnApplyWindowInsetsListener((v, in) -> {
            Insets safe = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return in;
        });
        setContentView(all);

        Context app = getApplicationContext();
        new Thread(() -> {
            LauncherCrash crash = Openings.crash(app);
            runOnUiThread(() -> {
                if (crash == null || send.getTag() != null) return;
                send.setTag(crash);
                why.setVisibility(View.VISIBLE);
                send.setVisibility(View.VISIBLE);
                sendNote.setVisibility(View.VISIBLE);
            });
        }, "rd-plain-crash").start();
    }

    private void send() {
        LauncherCrash crash = (LauncherCrash) send.getTag();
        send.setEnabled(false);
        send.setAlpha(0.5f);
        Context app = getApplicationContext();
        new Thread(() -> {
            GameInstance gi = null;
            try { gi = HomeModel.homeInstance(); } catch (RuntimeException ignored) { }   // the report goes without the game's part
            ReportSender.Outcome o = ReportSender.launcherCrash(app, gi, crash);
            boolean gone = o != null && o.kind != ReportSender.Outcome.Kind.REFUSED;
            if (gone) crash.answered(app);
            runOnUiThread(() -> {
                if (gone) {
                    why.setVisibility(View.GONE);
                    send.setVisibility(View.GONE);
                }
                send.setEnabled(true);
                send.setAlpha(1);
                sendNote.setText(!gone ? getString(R.string.pd_c_failed)
                        : o.kind == ReportSender.Outcome.Kind.QUEUED ? getString(R.string.pd_perf_queued)
                        : getString(R.string.pd_crash_sent) + (o.code != null ? "\n" + getString(R.string.pd_rb_code, o.code) : ""));
            });
        }, "rd-plain-send").start();
    }

    private void again() {
        if (Openings.again()) ((RimDroidApplication) getApplication()).fixOldInstances();   // the start left it out
        startActivity(new Intent(this, PremiumActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }

    private void newest() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.pd_plain_url))));
        } catch (ActivityNotFoundException e) {
            sendNote.setVisibility(View.VISIBLE);
            sendNote.setText(R.string.pd_plain_url);
        }
    }

    // ---- The page's own small parts ----

    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }

    private void add(LinearLayout to, View v, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        to.addView(v, p);
    }

    private TextView text(String s, float sp, boolean strong, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(strong ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return t;
    }

    private TextView button(String s, boolean main, View.OnClickListener l) {
        TextView t = text(s, 16, true, main ? PdUi.ON_PRIMARY : PdUi.TEXT);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(52));
        t.setPadding(dp(16), dp(10), dp(16), dp(10));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(main ? PdUi.TEXT : BUTTON);
        shape.setCornerRadius(dp(16));
        Drawable pressed = new RippleDrawable(ColorStateList.valueOf(main ? 0x33000000 : 0x33FFFFFF), shape, null);
        t.setBackground(pressed);
        t.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(v, i);
                i.setClassName(android.widget.Button.class.getName());
            }
        });
        t.setOnClickListener(l);
        return t;
    }
}
