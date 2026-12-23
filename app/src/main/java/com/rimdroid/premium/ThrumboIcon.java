package com.rimdroid.premium;

import android.animation.ValueAnimator;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import com.rimdroid.Haptics;
import com.rimdroid.R;

/**
 * Home's Thrumbo: a cream close-up of its head on a 56 dp glass button in the top corner. It breathes
 * and blinks; amber marks beat beside it (the alerts' lub-dub) when it has news; late at night its eyes stay shut and a
 * little "z" drifts up. A tap makes it hop and opens its page (ThrumboActivity).
 *
 * <p>It moves only while Home is on screen, at 30 frames a second, and stands still when Android's
 * animations or our Animations switch are off. Easing off (low battery, hot) it rests, news marks aside.
 */
final class ThrumboIcon extends View {
    private static final int CREAM = 0xFFF3EFE6;

    private final PremiumActivity host;
    private final Bitmap head, sleep, marks;
    private final Paint art = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint lid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint z = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** The closed eye's line, so shut eyes read as asleep, not missing. */
    private final Paint lash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final long start = SystemClock.uptimeMillis();
    private boolean news, nap, onHome;
    private float hop;   // 0..1 while hopping
    private final int marginEnd, marginTop;
    /** The update pill's own end margin, from the layout. */
    private int pillEnd = -1;

    private ThrumboIcon(PremiumActivity host) {
        super(host);
        this.host = host;
        head = BitmapFactory.decodeResource(getResources(), R.drawable.pd_thrumbo_head);
        sleep = BitmapFactory.decodeResource(getResources(), R.drawable.pd_thrumbo_head_sleep);
        marks = BitmapFactory.decodeResource(getResources(), R.drawable.pd_thrumbo_marks);
        lid.setColor(CREAM);
        lash.setColor(0xFF26231F);
        lash.setStyle(Paint.Style.STROKE);
        lash.setStrokeCap(Paint.Cap.ROUND);
        lash.setStrokeWidth(1.3f * getResources().getDisplayMetrics().density);
        z.setColor(CREAM);
        z.setTypeface(PdUi.inter(host, 800));
        z.setTextAlign(Paint.Align.CENTER);
        boolean port = PdUi.portrait(host);
        marginEnd = PdUi.dp(host, port ? 20 : 24);
        marginTop = PdUi.dp(host, port ? 10 : 14);
        setBackground(GlassLook.pressable(host, PdUi.BUTTON_RADIUS));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), PdUi.dp(v.getContext(), PdUi.BUTTON_RADIUS));
            }
        });
        setClipToOutline(true);
        setContentDescription("Thrumbo");
        setClickable(true);
        setFocusable(true);
        TouchHaptics.kind(this, TouchHaptics.NONE);
        setOnClickListener(v -> open());
        setVisibility(GONE);
    }

    /** Puts the Thrumbo in Home's top corner (hidden until refresh). */
    static ThrumboIcon attach(PremiumActivity a) {
        ViewGroup content = a.findViewById(R.id.pd_content);
        if (content == null) return null;
        ThrumboIcon t = new ThrumboIcon(a);
        int size = PdUi.dp(a, 56);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
        lp.setMarginEnd(t.marginEnd);
        lp.topMargin = t.marginTop;
        content.addView(t, lp);
        return t;
    }

    /** In place at once, without fading in: the screen was only built anew. */
    void still() {
        animate().cancel();
        setAlpha(1f);
    }

    /** Shown on Home only (and when switched on in Settings); the update pill moves over beside it. */
    void refresh(boolean home, HomeModel m) {
        onHome = home;
        boolean show = home && ThrumboPet.switchedOn();
        if (show) {
            ThrumboPet.meet(getContext(), m);
            news = ThrumboPet.hasNews(getContext(), m);
            nap = ThrumboPet.napping();
            setContentDescription(news ? getContext().getString(R.string.pd_th_icon_news) : nap ? getContext().getString(R.string.pd_th_icon_nap) : "Thrumbo");
        }
        if (show && getVisibility() != VISIBLE) {
            setAlpha(0f);
            Motion.fade(this, 1f).start();
        }
        setVisibility(show ? VISIBLE : GONE);
        View pill = host.findViewById(R.id.pd_update);
        if (pill != null && pill.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams plp = (FrameLayout.LayoutParams) pill.getLayoutParams();
            if (pillEnd < 0) pillEnd = plp.getMarginEnd();
            int want = show ? marginEnd + PdUi.dp(getContext(), 56 + 10) : pillEnd;
            if (plp.getMarginEnd() != want) { plp.setMarginEnd(want); pill.setLayoutParams(plp); }
        }
        invalidate();
    }

    private void open() {
        Haptics.play(this, Haptics.SELECT);
        // It hops while Home's buttons fade; its page then glides Home's planet to its place under it.
        if (Motion.on(host)) {
            ValueAnimator a = ValueAnimator.ofFloat(0f, 1f).setDuration(Motion.ms(host, 260));
            a.addUpdateListener(v -> { hop = (float) v.getAnimatedValue(); invalidate(); });
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator x) { hop = 0; invalidate(); }
            });
            a.start();
        }
        host.zoomToPlanet(this::launch);
    }

    private void launch() {
        Intent i = new Intent(host, ThrumboActivity.class);
        float[] from = Motion.on(host) ? host.petFrom() : null;
        boolean zoom = from != null;
        if (zoom) i.putExtra(ThrumboActivity.EXTRA_FROM, from);
        ActivityOptions o = zoom
                ? ActivityOptions.makeCustomAnimation(host, R.anim.pd_fade_in_quick, 0)
                : ActivityOptions.makeScaleUpAnimation(this, 0, 0, getWidth(), getHeight());
        host.startActivity(i, o.toBundle());
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        if (w == 0 || head == null) return;
        // Breathing, blinking and the "z" are idle art: they rest while easing off (low battery, hot).
        // News marks are an alert: they keep their heartbeat.
        boolean on = Motion.on(getContext()) && onHome && isShown();
        boolean idle = on && !Motion.easedOff(getContext());
        boolean moving = on && (idle || news);
        long ms = SystemClock.uptimeMillis() - start;
        float t = idle ? ms / 1000f : 0f;
        float dp = getResources().getDisplayMetrics().density;

        c.save();
        // A hop: up 4 dp and back down.
        if (hop > 0) c.translate(0, (float) -Math.sin(hop * Math.PI) * 4 * dp);
        // Breathing: 4 % taller and wider, from the bottom middle, every 3.4 s.
        float breath = 1f + 0.04f * wave(t, 3.4f);
        c.scale(breath, breath, w / 2f, h);
        r.set(0, 0, w, h);
        // Napping: the asleep art (Lanney's head with eyes and mouth closed, drawn from the art
        // itself, so nothing is patched over it). Awake: a lid blink every 4.6 s.
        c.drawBitmap(nap && sleep != null ? sleep : head, null, r, art);
        float shut = nap ? 0f : blink(t);
        if (shut > 0.01f) {
            drawLid(c, w, h, 0.270f, 0.350f, 0.110f, 0.094f, shut);
            drawLid(c, w, h, 0.430f, 0.372f, 0.154f, 0.134f, shut);
        }
        c.restore();

        if (news && marks != null) {
            // The one heartbeat (lub-dub every 1.3 s) every alert uses; colour and opacity stay.
            float s = 1f + 0.09f * (on ? Motion.beat(ms) : 0f);
            c.save();
            c.scale(s, s, w * 0.30f, h * 0.22f);
            r.set(0, 0, w, h);
            c.drawBitmap(marks, null, r, art);
            c.restore();
        }
        if (nap) {
            drawZ(c, w, h, dp, t, 0f, 12f);
            drawZ(c, w, h, dp, t, 1.3f, 9f);
        }
        if (moving) postInvalidateDelayed(33);
    }

    private void drawLid(Canvas c, int w, int h, float x, float y, float lw, float lh, float shut) {
        r.set(w * x, h * y, w * (x + lw), h * (y + lh * shut));
        c.drawOval(r, lid);
        // The eyes are see-through in the art: a bare lid looked like eyes gone, not shut.
        if (shut > 0.6f) c.drawArc(r, 20, 140, false, lash);
    }

    /** A "z" that drifts up and right and fades, every 2.6 s. */
    private void drawZ(Canvas c, int w, int h, float dp, float t, float delay, float sizeDp) {
        float p = ((t + 2.6f - delay) % 2.6f) / 2.6f;
        float alpha = p < 0.3f ? p / 0.3f : 1f - (p - 0.3f) / 0.7f;
        z.setTextSize(sizeDp * dp);
        z.setAlpha(Math.round(255 * Math.max(0, alpha)));
        c.drawText("z", w * 0.72f + p * 3 * dp + (delay > 0 ? 5 * dp : 0), h * 0.36f - p * 6 * dp - (delay > 0 ? 5 * dp : 0), z);
    }

    /** 0 → 1 → 0 over a period, eased. */
    static float wave(float t, float period) {
        return 0.5f - 0.5f * (float) Math.cos(2 * Math.PI * (t % period) / period);
    }

    /** How shut the eyes are: open, then a quick blink at the end of each 4.6 s. */
    static float blink(float t) {
        float p = (t % 4.6f) / 4.6f;
        if (p < 0.93f) return 0f;
        return p < 0.955f ? (p - 0.93f) / 0.025f : Math.max(0f, 1f - (p - 0.955f) / 0.045f);
    }
}
