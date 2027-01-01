package com.rimdroid.premium;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Home's planet, alive: it turns slowly (once in three minutes), its clouds drift a little faster, a
 * soft light runs round the rings and the brightest stars twinkle. Drawn exactly over the planet in
 * the picked world's art, so with the motion off (Settings, or the phone's reduce-motion) the art
 * alone shows the same planet. Only on Home, only while it's on screen, at 30 frames a second.
 *
 * <p>The glass on Home blurs what's really drawn: this view is one of the scene's layers and tells
 * the glass when the planet has turned far enough to blur again ({@link #glassFrame()}).
 */
final class PlanetMotion extends View {
    private static final String KEY_ON = "pd_planet_motion";
    private static final float SPIN = (float) (2 * Math.PI / 180);   // one turn in 3 minutes
    private static final float CLOUDS = SPIN * 1.35f;                  // clouds drift a little faster
    private static final float RING_PERIOD = 9f;                       // the ring light goes round in 9 s
    private static final long FRAME_MS = 33;

    static boolean switchedOn() {
        return prefs().getBoolean(KEY_ON, true);
    }

    static void setSwitchedOn(boolean on) {
        prefs().edit().putBoolean(KEY_ON, on).apply();
    }

    private static SharedPreferences prefs() {
        return LauncherPreferences.requireSingleton().getSharedPrefs();
    }

    /** Adds the view right above the art (under the scrim), before the glass collects its layers. */
    static PlanetMotion attach(ViewGroup root, ImageView hero) {
        PlanetMotion v = new PlanetMotion(root.getContext(), hero);
        root.addView(v, root.indexOfChild(hero) + 1, new ViewGroup.LayoutParams(-1, -1));
        return v;
    }

    // The sphere's surface turns on the planet; the light, haze and rim stay put over it (over); the
    // rings are drawn again in front, with the back half only lit up where it shows beside the planet.
    private static final String AGSL =
            "uniform shader tex; uniform shader clouds; uniform shader over; uniform shader ring;\n" +
            "uniform float2 center; uniform float radius;\n" +
            "uniform float spin; uniform float cloudSpin; uniform float shimmer;\n" +
            "uniform float2 texSize; uniform float2 cloudSize; uniform float2 overSize; uniform float2 ringSize;\n" +
            "const float OV = 1.08; const float RX = 1.746; const float RY = 0.658;\n" +
            "const float PI = 3.14159265; const float CA = 0.98384; const float SA = -0.17903;\n" +
            "float2 equirect(float x1, float y1, float z1, float b, float2 size) {\n" +
            "  float cb = cos(b), sb = sin(b);\n" +
            "  float x2 = x1 * cb + z1 * sb; float z2 = -x1 * sb + z1 * cb;\n" +
            "  float lon = atan(x2, z2); float lat = asin(clamp(y1, -1.0, 1.0));\n" +
            "  return float2((lon + PI) / (2.0 * PI) * size.x, clamp((lat + PI * 0.5) / PI * size.y, 0.5, size.y - 0.5));\n" +
            "}\n" +
            "half4 main(float2 p) {\n" +
            "  float2 q = (p - center) / radius;\n" +
            "  float r2 = dot(q, q);\n" +
            "  half4 col = half4(0.0);\n" +
            "  half4 rg = half4(0.0);\n" +
            "  float band = 0.0; float v = 0.0;\n" +
            "  if (abs(q.x) < RX && abs(q.y) < RY) {\n" +
            "    rg = ring.eval((q + float2(RX, RY)) / float2(2.0 * RX, 2.0 * RY) * ringSize);\n" +
            "    float u = q.x * 0.96126 - q.y * 0.27564; v = q.x * 0.27564 + q.y * 0.96126;\n" +
            "    float d = atan(v / 0.24, u) - shimmer;\n" +
            "    d = d - 2.0 * PI * floor((d + PI) / (2.0 * PI));\n" +
            "    band = exp(-(d / 0.45) * (d / 0.45));\n" +
            "    if (v < 0.0 && r2 >= 1.0) col = half4(rg.rgb * half(0.45 * band), 0.0);\n" +
            "  }\n" +
            "  float edge = 1.0 + 2.0 / radius;\n" +
            "  if (r2 < edge * edge) {\n" +
            "    float z = sqrt(max(0.0, 1.0 - r2));\n" +
            "    float y1 = q.y * CA - z * SA; float z1 = q.y * SA + z * CA;\n" +
            "    half3 surf = tex.eval(equirect(q.x, y1, z1, spin, texSize)).rgb;\n" +
            "    half cl = clouds.eval(equirect(q.x, y1, z1, cloudSpin, cloudSize)).r;\n" +
            "    surf = mix(surf, half3(0.97, 0.96, 0.93), cl * 0.95);\n" +
            "    half a = half(clamp((1.0 - sqrt(r2)) * radius + 0.5, 0.0, 1.0));\n" +
            "    col = half4(surf * a, a) + col * (1.0 - a);\n" +
            "  }\n" +
            "  if (abs(q.x) < OV && abs(q.y) < OV) {\n" +
            "    half4 o = over.eval((q + OV) / (2.0 * OV) * overSize);\n" +
            "    col = o + col * (1.0 - o.a);\n" +
            "  }\n" +
            "  if (v >= 0.0 && rg.a > 0.0) {\n" +
            "    half4 f = half4(min(rg.rgb * half(1.0 + 0.45 * band), rg.aaa), rg.a);\n" +
            "    col = f + col * (1.0 - f.a);\n" +
            "  }\n" +
            "  return col;\n" +
            "}\n";

    private final ImageView hero;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private final float[] pt = new float[2];
    private Object shader;   // RuntimeShader, API 33+
    private Bitmap tex, clouds, over, ring;
    private String loaded;
    private boolean home;
    // The art's size and the planet in it (pixels), and the stars that twinkle: x, y, r, colour, period, phase.
    private float artW, artH, artX, artY, artR;
    private final List<float[]> stars = new ArrayList<>();
    private float t;
    private long last;

    private PlanetMotion(Context c, ImageView hero) {
        super(c);
        this.hero = hero;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setWillNotDraw(false);
        setVisibility(GONE);
    }

    /** Android draws it with a shader of ours from version 13 on; before, the picture stands still. */
    static boolean can() { return Build.VERSION.SDK_INT >= 33; }

    /** Home shows the world's art (not a page, not a colony's own picture): the planet may move. */
    void refresh(boolean onHome, boolean artShowing) {
        home = onHome && artShowing;
        // An ambient loop: off with motion off, and resting while easing off (low battery, hot).
        boolean on = home && can() && switchedOn() && Motion.on(getContext())
                && !Motion.easedOff(getContext());
        setVisibility(on ? VISIBLE : GONE);
        if (on) invalidate();
    }

    /** The picked world changed: its planet loads at the next frame. */
    void themeChanged() {
        loaded = null;
        invalidate();
    }

    /** Changes every 0.4 s while the planet turns, so the glass over it blurs it again. */
    int glassFrame() {
        return getVisibility() == VISIBLE ? (int) (t / 0.4f) : -1;
    }

    /** A world's planet, read from the app: about 16 MB. */
    static final class Pictures {
        String theme;
        Bitmap tex, clouds, over, ring;
    }

    /** The picked world's pictures; null when the planet doesn't move here. Safe off the screen's thread. */
    Pictures read() {
        if (getVisibility() != VISIBLE) return null;
        try {
            return read(HomeBackground.current(getContext()));
        } catch (Throwable e) {
            return null;
        }
    }

    private Pictures read(String theme) {
        Pictures p = new Pictures();
        p.theme = theme;
        p.tex = BitmapFactory.decodeResource(getResources(), res("pd_pm_tex_" + theme, "drawable"));
        p.clouds = BitmapFactory.decodeResource(getResources(), R.drawable.pd_pm_clouds);
        p.over = BitmapFactory.decodeResource(getResources(), res("pd_pm_over_" + theme, "drawable"));
        p.ring = BitmapFactory.decodeResource(getResources(), res("pd_pm_ring_" + theme, "drawable"));
        return p;
    }

    private Pictures ready;   // read ahead by back(), used by the next load()
    private boolean gone;

    /** The game is in front: the pictures go. */
    void letGo() {
        gone = true;
        loaded = null;
        ready = null;
        tex = clouds = over = ring = null;
        shader = null;
        paint.setShader(null);
    }

    /** Home is back, with what {@link #read()} gave (null: the next frame reads them). */
    void back(Pictures p) {
        gone = false;
        ready = p;
        invalidate();
    }

    private boolean load() {
        Context c = getContext();
        boolean port = PdUi.portrait(c);
        String theme = HomeBackground.current(c);
        String key = theme + (port ? "_port" : "_land");
        if (key.equals(loaded)) return tex != null;
        loaded = key;
        tex = clouds = over = ring = null;
        stars.clear();
        try {
            Pictures p = ready != null && theme.equals(ready.theme) ? ready : read(theme);
            ready = null;
            tex = p.tex;
            clouds = p.clouds;
            over = p.over;
            ring = p.ring;
            readStars(res("pd_pm_stars_" + key, "raw"));
        } catch (Throwable e) {
            tex = null;
            return false;
        }
        if (tex == null || clouds == null || over == null || ring == null) {
            tex = null;
            return false;
        }
        RuntimeShader s = new RuntimeShader(AGSL);
        s.setInputShader("tex", bitmap(tex, Shader.TileMode.REPEAT));
        s.setInputShader("clouds", bitmap(clouds, Shader.TileMode.REPEAT));
        s.setInputShader("over", bitmap(over, Shader.TileMode.CLAMP));
        s.setInputShader("ring", bitmap(ring, Shader.TileMode.CLAMP));
        s.setFloatUniform("texSize", tex.getWidth(), tex.getHeight());
        s.setFloatUniform("cloudSize", clouds.getWidth(), clouds.getHeight());
        s.setFloatUniform("overSize", over.getWidth(), over.getHeight());
        s.setFloatUniform("ringSize", ring.getWidth(), ring.getHeight());
        shader = s;
        paint.setShader(s);
        return true;
    }

    /**
     * The picked world's planet in its Home art, for the way it's held now: {art width, art height, x, y,
     * radius} in the art's own units (the art's size may differ; scale by its width). Null if unknown.
     */
    static float[] artPlanet(Context c) {
        String key = HomeBackground.current(c) + (PdUi.portrait(c) ? "_port" : "_land");
        int id = c.getResources().getIdentifier("pd_pm_stars_" + key, "raw", c.getPackageName());
        if (id == 0) return null;
        float[] h = new float[5];
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getResources().openRawResource(id)))) {
            String[] f = r.readLine().trim().split(" ");
            for (int i = 0; i < 5; i++) h[i] = Float.parseFloat(f[i]);
        } catch (Throwable e) {
            return null;
        }
        return h[0] > 0 && h[1] > 0 && h[4] > 0 ? h : null;
    }

    /**
     * Where the world's planet is on screen now, in the picture's own frame: {x, y, radius} in pixels,
     * or null when the picture's planet isn't known. The Thrumbo's page glides it from here.
     */
    static float[] planetAt(ImageView hero) {
        float[] h = artPlanet(hero.getContext());
        if (h == null || hero.getDrawable() == null || hero.getWidth() == 0) return null;
        float iw = hero.getDrawable().getIntrinsicWidth(), ih = hero.getDrawable().getIntrinsicHeight();
        if (iw <= 0 || ih <= 0) return null;
        Matrix m = new Matrix(hero.getImageMatrix());
        m.postTranslate(hero.getLeft() + hero.getPaddingLeft(), hero.getTop() + hero.getPaddingTop());
        m.preScale(iw / h[0], ih / h[1]);
        float[] pt = {h[2], h[3]};
        m.mapPoints(pt);
        return new float[]{pt[0], pt[1], m.mapRadius(h[4])};
    }

    private int res(String name, String type) {
        return getResources().getIdentifier(name, type, getContext().getPackageName());
    }

    private static BitmapShader bitmap(Bitmap b, Shader.TileMode x) {
        BitmapShader s = new BitmapShader(b, x, Shader.TileMode.CLAMP);
        s.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        return s;
    }

    private void readStars(int id) throws Exception {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(getResources().openRawResource(id)))) {
            String[] h = r.readLine().trim().split(" ");
            artW = Float.parseFloat(h[0]);
            artH = Float.parseFloat(h[1]);
            artX = Float.parseFloat(h[2]);
            artY = Float.parseFloat(h[3]);
            artR = Float.parseFloat(h[4]);
            Random rnd = new Random(3);
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.trim().split(" ");
                if (f.length < 4) continue;
                stars.add(new float[]{Float.parseFloat(f[0]), Float.parseFloat(f[1]), Float.parseFloat(f[2]),
                        Integer.parseInt(f[3]), 2.2f + rnd.nextFloat() * 3.3f, rnd.nextFloat() * 6.3f});
            }
        }
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) invalidate();
    }

    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus) invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        if (Build.VERSION.SDK_INT < 33 || !home || gone || !load()) return;
        // The art as the picture shows it: the same crop and scale, so the planet lands on its own.
        if (hero.getDrawable() == null) return;
        m.set(hero.getImageMatrix());
        m.postTranslate(hero.getLeft() + hero.getPaddingLeft() + hero.getTranslationX() - getLeft(),
                hero.getTop() + hero.getPaddingTop() + hero.getTranslationY() - getTop());
        float iw = hero.getDrawable().getIntrinsicWidth(), ih = hero.getDrawable().getIntrinsicHeight();
        if (iw <= 0 || ih <= 0) return;
        m.preScale(iw / artW, ih / artH);
        float scale = m.mapRadius(1f);

        // The clock only runs while the planet is shown and moving, so it never jumps ahead.
        boolean moving = isShown() && hasWindowFocus() && c.isHardwareAccelerated();
        long now = SystemClock.uptimeMillis();
        if (c.isHardwareAccelerated()) {
            if (last > 0 && moving) t += Math.min(now - last, 200) / 1000f;
            last = now;
        }

        for (float[] s : stars) {
            float k = 0.55f + 0.45f * (0.5f + 0.5f * (float) Math.sin(2 * Math.PI * t / s[4] + s[5]));
            pt[0] = s[0];
            pt[1] = s[1];
            m.mapPoints(pt);
            star.setColor(0xFF000000 | (int) s[3]);
            star.setAlpha(Math.round((1f - k) * 255));
            c.drawCircle(pt[0], pt[1], s[2] * scale, star);
        }

        pt[0] = artX;
        pt[1] = artY;
        m.mapPoints(pt);
        float r = artR * scale;
        RuntimeShader s = (RuntimeShader) shader;
        s.setFloatUniform("center", pt[0], pt[1]);
        s.setFloatUniform("radius", r);
        s.setFloatUniform("spin", 0.5f + t * SPIN);
        s.setFloatUniform("cloudSpin", 0.5f + t * CLOUDS);
        s.setFloatUniform("shimmer", (float) (t * 2 * Math.PI / RING_PERIOD - 1.2));
        try {
            c.drawRect(pt[0] - 1.76f * r, pt[1] - 1.1f * r, pt[0] + 1.76f * r, pt[1] + 1.1f * r, paint);
        } catch (Throwable ignored) {
            // A canvas that can't run the shader (the glass's own small copy): the art shows the planet.
        }
        if (moving) postInvalidateDelayed(FRAME_MS);
    }
}
