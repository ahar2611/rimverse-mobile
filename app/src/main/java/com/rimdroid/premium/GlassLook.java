package com.rimdroid.premium;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import java.util.Random;
import java.util.WeakHashMap;

/**
 * The one glass every launcher surface uses (cards, buttons, pills, the rail, sheets, notices), the same
 * as the game's (Lanney, Dec 11: "apply the settings everywhere please, from now on and always"): the
 * art behind, blurred as strongly as the game's Strong setting (down to 1/64 and back), under black at
 * 50 %, with a fine grain fixed to the screen and a hairline edge that catches light at the top.
 *
 * <p>The blur is of the page's background only (the art, its scrim and dim), never of other cards, the way
 * the game blurs the map and not its own UI. It is worked out once per background, not per frame. Where there
 * is no blurred background to show, the glass is one solid dark colour ({@link #SOLID}), the game's for "blur
 * off" (Dec 21: "text under is visible and things look messy"), so nothing under it ever shows through.
 *
 * <p>Each glass shows exactly the part of the background under it (Lanney, Dec 12: "i never want to see
 * this issue anywhere again"): the place is worked out through every transform of the glass and its
 * parents (scroll, translation, scale, rotation), never from the top-left corner alone, and each layer
 * is blurred with its own transform. A debuggable build has a check for it: with
 * {@code files/glass-check} present, every glass draws a sharp test pattern as a difference against the
 * same pattern laid flat behind the page, so a glass in the right place comes out black, and logs where it is
 * ({@code adb logcat -s GlassCheck}); tools/glass_check.py measures the screenshots.
 */
final class GlassLook {
    private GlassLook() {}

    private static final String CHECK_TAG = "GlassCheck";
    /** Debuggable builds only: the check mode above. Read once per process. */
    private static Boolean check;
    /** Check mode only: a deliberate shift in pixels (files/glass-check holds it), to prove the check catches one. */
    private static int checkShift;

    static boolean checking(Context c) {
        if (check == null) {
            if (c == null) return false;
            boolean on = false;
            try {
                if ((c.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                    java.io.File f = new java.io.File(c.getFilesDir(), "glass-check");
                    on = f.isFile();
                    if (on) {
                        String t = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                                java.nio.charset.StandardCharsets.UTF_8).trim();
                        if (!t.isEmpty()) try { checkShift = Integer.parseInt(t); } catch (NumberFormatException ignored) { }
                    }
                }
            } catch (Exception ignored) { }
            check = on;
            if (on) android.util.Log.i(CHECK_TAG, "on, shift " + checkShift);
        }
        return check;
    }

    /**
     * A view's own frame (its top-left at 0,0) to screen pixels, through every transform of the view
     * and its parents: their places, scrolls, translations, scales and rotations. The window's root
     * adds where the window is.
     */
    static void toScreen(View v, Matrix out) {
        out.reset();
        View cur = v;
        while (true) {
            ViewParent p = cur.getParent();
            if (!(p instanceof View)) {
                int[] at = new int[2];
                cur.getLocationOnScreen(at);
                out.postTranslate(at[0], at[1]);
                return;
            }
            Matrix own = cur.getMatrix();
            if (!own.isIdentity()) out.postConcat(own);
            View pv = (View) p;
            out.postTranslate(cur.getLeft() - pv.getScrollX(), cur.getTop() - pv.getScrollY());
            cur = pv;
        }
    }

    /** Black at 0.50, the game's tint and opacity (Look tuner: rgb 0,0,0, over blur 0.50). */
    static final int TINT = 0x80000000;
    /** Without a blur: one solid colour, the same as the game's panels with blur off. */
    static final int SOLID = 0xFF23201B;
    /** Something small that opens over such a panel, a shade lighter so it stands out (the game's too). */
    static final int SOLID_POPUP = 0xFF2F2C27;
    /** The game's grain 0.40, of a noise that is itself 0-14 % white. */
    private static final float GRAIN = 0.40f;
    /** The game's border (0x1C) and the light the top edge catches (14 % at the top, 6 % low down). */
    private static final int EDGE = 0x1CFFFFFF, EDGE_TOP = 0x24FFFFFF, EDGE_LOW = 0x0FFFFFFF;

    /** A glass background with the edge. Radius in dp; 100 makes a pill. */
    static Drawable of(Context c, float radiusDp) {
        return new Pane(PdUi.dp(c, radiusDp), true);
    }

    /** A glass background without the edge, for views that draw their own (Colonies' newest card). */
    static Drawable plain(Context c, float radiusDp) {
        return new Pane(PdUi.dp(c, radiusDp), false);
    }

    /** A glass button: the glass under the press ripple. */
    static Drawable pressable(Context c, float radiusDp) {
        return PdUi.pressable(c, of(c, radiusDp), radiusDp);
    }

    /**
     * Names the views a container's glass sits on: full-size layers in their drawing order (art, scrim,
     * dim). Glass inside the container shows them blurred. The blur follows changes by itself (another
     * picture, the dim shown or hidden, a new size).
     */
    static void scene(ViewGroup container, View... layers) {
        container.setTag(com.rimdroid.R.id.pd_glass_scene, new Scene(container, layers));
    }

    /**
     * While a scene's layers zoom and no glass is showing over them (it faded out, or hasn't come in
     * yet), the blur waits instead of redrawing every frame. Let go before any glass shows again: the
     * blur then catches up with what is really drawn in the same frame.
     */
    static void hold(View container, boolean on) {
        Object s = container == null ? null : container.getTag(com.rimdroid.R.id.pd_glass_scene);
        if (s instanceof Scene) {
            ((Scene) s).held = on;
            if (!on) container.invalidate();
        }
    }

    /**
     * After a layout is inflated: the root's layers under its content (art, scrim, dim) become the
     * scene, and every view drawn with the layout glass (@drawable/pd_glass*) gets this glass instead.
     */
    static void inflated(Activity a) {
        View rootView = a.findViewById(com.rimdroid.R.id.pd_root);
        View content = a.findViewById(com.rimdroid.R.id.pd_content);
        if (rootView instanceof ViewGroup && content != null && content.getParent() == rootView) {
            ViewGroup root = (ViewGroup) rootView;
            int n = root.indexOfChild(content);
            View[] layers = new View[n];
            for (int i = 0; i < n; i++) layers[i] = root.getChildAt(i);
            scene(root, layers);
        }
        int glass = a.getColor(com.rimdroid.R.color.pd_glass);
        swap(a.getWindow().getDecorView(), glass);
    }

    private static void swap(View v, int glass) {
        Drawable bg = v.getBackground();
        boolean ripple = bg instanceof android.graphics.drawable.RippleDrawable
                && ((android.graphics.drawable.RippleDrawable) bg).getNumberOfLayers() > 0;
        Drawable shape = ripple ? ((android.graphics.drawable.RippleDrawable) bg).getDrawable(0) : bg;
        if (shape instanceof android.graphics.drawable.GradientDrawable) {
            android.graphics.drawable.GradientDrawable g = (android.graphics.drawable.GradientDrawable) shape;
            android.content.res.ColorStateList fill = g.getColor();
            if (fill != null && fill.getDefaultColor() == glass) {
                float density = v.getResources().getDisplayMetrics().density;
                float radiusDp = g.getCornerRadius() / density;
                v.setBackground(ripple ? pressable(v.getContext(), radiusDp) : of(v.getContext(), radiusDp));
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) swap(g.getChildAt(i), glass);
        }
    }

    // ---- the blurred background ----

    private static final WeakHashMap<Activity, Scene> MAIN = new WeakHashMap<>();

    /** A container's background, blurred, and when it last changed. */
    private static final class Scene implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        final ViewGroup container;
        final View[] layers;
        Bitmap blurred;
        int version;
        boolean held;
        private long signature = Long.MIN_VALUE;

        Scene(ViewGroup container, View[] layers) {
            this.container = container;
            this.layers = layers;
            checking(container.getContext());
            Activity a = activity(container.getContext());
            if (a != null && !MAIN.containsKey(a)) MAIN.put(a, this);
            container.addOnAttachStateChangeListener(this);
            if (container.isAttachedToWindow()) onViewAttachedToWindow(container);
        }

        @Override public void onViewAttachedToWindow(View v) {
            // Before any glass registers, so the glass sees the new blur in the same frame.
            v.getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override public void onViewDetachedFromWindow(View v) {
            v.getViewTreeObserver().removeOnPreDrawListener(this);
        }

        @Override public boolean onPreDraw() {
            if (held) return true;
            long s = signature();
            if (s != signature) {
                signature = s;
                rebuild();
            }
            return true;
        }

        /** What the background shows: the size, each layer's visibility, picture and colour. */
        private long signature() {
            long s = container.getWidth() * 31L + container.getHeight();
            for (View l : layers) {
                s = s * 31 + l.getVisibility();
                s = s * 31 + System.identityHashCode(l.getBackground());
                if (l.getBackground() instanceof ColorDrawable) s = s * 31 + ((ColorDrawable) l.getBackground()).getColor();
                if (l instanceof ImageView) s = s * 31 + System.identityHashCode(((ImageView) l).getDrawable());
                s = s * 31 + Float.floatToIntBits(l.getAlpha());
                s = s * 31 + l.getMatrix().hashCode();
                s = s * 31 + l.getLeft() * 7919L + l.getTop();
                // Home's turning planet: blur again as it turns.
                if (l instanceof PlanetMotion) s = s * 31 + ((PlanetMotion) l).glassFrame();
            }
            return s;
        }

        private void rebuild() {
            int w = container.getWidth(), h = container.getHeight();
            Bitmap result = null;
            if (w > 0 && h > 0) {
                try {
                    // The background at 1/8 of the screen, then down to 1/64 and back up to 1/8: the game's
                    // Strong blur. Drawn stretched over the screen, the last step's filtering smooths it.
                    int bw = Math.max(8, w / 8), bh = Math.max(8, h / 8);
                    Bitmap base = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                    Canvas cv = new Canvas(base);
                    cv.scale(bw / (float) w, bh / (float) h);
                    Drawable under = container.getBackground();
                    if (under != null) {
                        under.setBounds(0, 0, w, h);
                        under.draw(cv);
                    }
                    for (View l : layers) {
                        if (l.getVisibility() != View.VISIBLE || l.getWidth() == 0) continue;
                        int save = cv.save();
                        cv.translate(l.getLeft(), l.getTop());
                        // The layer's own transform (a moved or scaled picture) as the screen shows it.
                        Matrix own = l.getMatrix();
                        if (!own.isIdentity()) cv.concat(own);
                        if (l.getAlpha() < 1f) cv.saveLayerAlpha(0, 0, l.getWidth(), l.getHeight(), Math.round(l.getAlpha() * 255));
                        l.draw(cv);
                        cv.restoreToCount(save);
                    }
                    result = strongBlur(base);
                } catch (Throwable t) {
                    // A picture that can't be drawn in software (a hardware bitmap): the solid colour.
                    result = null;
                }
            }
            blurred = result;
            version++;
            if (check != null && check) showProbe();
        }

        private View probe;
        /** Check mode: a sharp pattern the size of the scene, so a place off by even a pixel shows. */
        Bitmap pattern;

        private void makePattern() {
            int w = container.getWidth(), h = container.getHeight();
            if (w <= 0 || h <= 0) return;
            if (pattern != null && pattern.getWidth() == w && pattern.getHeight() == h) return;
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            c.drawColor(0xFF000000);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            // Thin lines both ways, in colours that change across the screen: every place looks different.
            p.setStrokeWidth(3);
            for (int x = -h; x < w; x += 23) {
                p.setColor(android.graphics.Color.HSVToColor(new float[]{(x + h) * 360f / (w + h), .8f, 1f}));
                c.drawLine(x, 0, x + h, h, p);
            }
            for (int y = 0; y < h; y += 37) {
                p.setColor(android.graphics.Color.HSVToColor(new float[]{y * 360f / h, .6f, .9f}));
                c.drawLine(0, y, w, y, p);
            }
            pattern = b;
        }

        /** Check mode: the pattern laid flat right over the layers, under the page, for the glass to match. */
        private void showProbe() {
            makePattern();
            if (probe == null) {
                probe = new View(container.getContext()) {
                    final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
                    final Matrix pm = new Matrix();
                    @Override protected void onDraw(Canvas c) {
                        Bitmap b = pattern;
                        if (b == null) return;
                        pm.setScale(getWidth() / (float) b.getWidth(), getHeight() / (float) b.getHeight());
                        c.drawBitmap(b, pm, p);
                    }
                };
                probe.setWillNotDraw(false);
                probe.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                int at = 0;
                for (View l : layers) at = Math.max(at, container.indexOfChild(l) + 1);
                container.addView(probe, at, new ViewGroup.LayoutParams(-1, -1));
            }
            probe.invalidate();
        }
    }

    /** Halve to 1/8 of the input three times (1/64 of the screen), then double back twice. */
    private static Bitmap strongBlur(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        Bitmap cur = b;
        int[] ws = new int[4], hs = new int[4];
        ws[0] = w; hs[0] = h;
        for (int i = 1; i < 4; i++) {
            ws[i] = Math.max(2, ws[i - 1] / 2);
            hs[i] = Math.max(2, hs[i - 1] / 2);
            cur = step(cur, ws[i], hs[i]);
        }
        for (int i = 2; i >= 0; i--) cur = step(cur, ws[i], hs[i]);
        return cur;
    }

    private static Bitmap step(Bitmap from, int w, int h) {
        Bitmap to = Bitmap.createScaledBitmap(from, w, h, true);
        if (to != from) from.recycle();
        return to;
    }

    // ---- the grain ----

    private static Bitmap grain;

    /** White noise, 0-14 % per pixel like the game's, shown at 40 %; one grain per screen pixel. */
    private static Bitmap grain() {
        if (grain == null) {
            int n = 256;
            Bitmap g = Bitmap.createBitmap(n, n, Bitmap.Config.ALPHA_8);
            byte[] px = new byte[n * n];
            Random rnd = new Random(7);
            for (int i = 0; i < px.length; i++) px[i] = (byte) Math.round(rnd.nextFloat() * 0.14f * 255f);
            g.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(px));
            grain = g;
        }
        return grain;
    }

    static Activity activity(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    // ---- the glass itself ----

    /** The glass, drawn as a view's background (or inside its press ripple). */
    static final class Pane extends Drawable implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private final float radius;
        private final boolean edge;
        private boolean overBlur;

        private final Paint art = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint noise = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF box = new RectF();
        private final Matrix m = new Matrix(), nm = new Matrix();
        private final Matrix hostToScreen = new Matrix(), sceneToScreen = new Matrix(), screenToScene = new Matrix();
        private final Matrix sceneToHost = new Matrix();
        private final float[] vals = new float[9], drawnVals = new float[9];
        private final Rect checked = new Rect();
        private BitmapShader noiseShader;
        private int lineH = -1;

        private View host;
        private Scene scene;
        private int drawnVersion;
        private boolean drawnOnce;

        Pane(float radius, boolean edge) {
            this.radius = radius;
            this.edge = edge;
            line.setStyle(Paint.Style.STROKE);
        }

        /** The window behind is already blurred for real (sheets on Android 12+): only the tint and grain. */
        void overBlur(boolean on) {
            overBlur = on;
            invalidateSelf();
        }

        private View hostView() {
            Callback cb = getCallback();
            while (cb instanceof Drawable) cb = ((Drawable) cb).getCallback();
            return cb instanceof View ? (View) cb : null;
        }

        /** The scene of the nearest container that names one; else the activity's main one. */
        private Scene findScene(View v) {
            for (ViewParent p = v.getParent(); p instanceof View; p = p.getParent()) {
                Object t = ((View) p).getTag(com.rimdroid.R.id.pd_glass_scene);
                if (t instanceof Scene) return (Scene) t;
            }
            Activity a = activity(v.getContext());
            return a == null ? null : MAIN.get(a);
        }

        private void follow(View v) {
            if (v == host) return;
            if (host != null) {
                host.removeOnAttachStateChangeListener(this);
                host.getViewTreeObserver().removeOnPreDrawListener(this);
            }
            host = v;
            scene = null;
            if (v != null) {
                v.addOnAttachStateChangeListener(this);
                if (v.isAttachedToWindow()) v.getViewTreeObserver().addOnPreDrawListener(this);
            }
        }

        @Override public void onViewAttachedToWindow(View v) {
            v.getViewTreeObserver().addOnPreDrawListener(this);
            scene = null;
        }

        @Override public void onViewDetachedFromWindow(View v) {
            v.getViewTreeObserver().removeOnPreDrawListener(this);
            if (check != null && check && !checked.isEmpty()) {
                checked.setEmpty();
                android.util.Log.i(CHECK_TAG, "gone #" + Integer.toHexString(System.identityHashCode(this)));
            }
        }

        /**
         * Fixed to the screen: redraw when the view or a parent moved, scrolled or scaled (sliding in,
         * growing in), or the background changed.
         */
        @Override public boolean onPreDraw() {
            if (host == null) return true;
            if (check != null && check && !checked.isEmpty() && !(host.isShown() && host.getGlobalVisibleRect(seenPart))) {
                checked.setEmpty();
                android.util.Log.i(CHECK_TAG, "gone #" + Integer.toHexString(System.identityHashCode(this)));
            }
            Scene s = scene;
            boolean moved = !drawnOnce;
            if (!moved && s != null) {
                placeOf(host, s);
                hostToScreen.getValues(vals);
                for (int i = 0; i < 9 && !moved; i++) moved = Math.abs(vals[i] - drawnVals[i]) > 1e-4f;
            }
            // Only glass that can be seen is drawn. Asking for the rest never ends: it stays undrawn, so the next picture asks
            // again, 60 to 120 times a second, also behind the game.
            if ((moved || (s != null && s.version != drawnVersion)) && seen(host)) invalidateSelf();
            return true;
        }

        private final Rect seenPart = new Rect();

        /** Whether the next picture draws this view: the window is up, no parent is hidden, and it isn't scrolled away. */
        private boolean seen(View v) {
            return v.getWindowVisibility() == View.VISIBLE && v.isShown() && v.getGlobalVisibleRect(seenPart);
        }

        /** The host's frame to the scene's frame, through the screen: hostToScreen ends up host to scene. */
        private boolean placeOf(View v, Scene s) {
            toScreen(s.container, sceneToScreen);
            if (!sceneToScreen.invert(screenToScene)) return false;
            toScreen(v, hostToScreen);
            hostToScreen.postConcat(screenToScene);
            return true;
        }

        @Override public void draw(Canvas canvas) {
            Rect r = getBounds();
            if (r.isEmpty()) return;
            View v = hostView();
            follow(v);
            float rad = Math.min(radius, Math.min(r.width(), r.height()) / 2f);
            box.set(r);
            clip.reset();
            clip.addRoundRect(box, rad, rad, Path.Direction.CW);
            int save = canvas.save();
            canvas.clipPath(clip);

            // Where the host's frame is on the screen (the canvas here is in that frame), for the grain.
            float gx = 0, gy = 0;
            if (v != null && scene == null) scene = findScene(v);
            Scene s = scene;
            boolean placed = v != null && s != null && s.container.getWidth() > 0 && placeOf(v, s);
            if (placed) {
                hostToScreen.getValues(drawnVals);
                drawnOnce = true;
                sceneToScreen.getValues(vals);
                gx = drawnVals[Matrix.MTRANS_X] + vals[Matrix.MTRANS_X];
                gy = drawnVals[Matrix.MTRANS_Y] + vals[Matrix.MTRANS_Y];
            }
            boolean check = checking(host != null ? host.getContext() : null);
            boolean solid = false;
            if (!overBlur && placed && s.blurred != null) {
                // The blur's pixels to the scene's frame, then into the host's frame: the exact part under it.
                Bitmap b = check && s.pattern != null ? s.pattern : s.blurred;
                m.setScale(s.container.getWidth() / (float) b.getWidth(), s.container.getHeight() / (float) b.getHeight());
                if (hostToScreen.invert(sceneToHost)) {
                    m.postConcat(sceneToHost);
                    if (check) {
                        m.postTranslate(checkShift, checkShift);
                        art.setBlendMode(sameWindow(v, s) ? android.graphics.BlendMode.DIFFERENCE : null);
                    }
                    canvas.drawBitmap(b, m, art);
                } else {
                    solid = true;
                }
                drawnVersion = s.version;
            } else {
                solid = !overBlur;
                if (s != null) drawnVersion = s.version;
            }
            if (check) {
                report(v, s, r, placed && !overBlur && s.blurred != null);
                canvas.restoreToCount(save);
                return;
            }

            fill.setColor(solid ? SOLID : TINT);
            canvas.drawRect(box, fill);

            if (!solid) {
                if (noiseShader == null) {
                    noiseShader = new BitmapShader(grain(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
                    noise.setShader(noiseShader);
                    noise.setColor(0xFFFFFFFF);
                    noise.setAlpha(Math.round(GRAIN * 255));
                    noise.setFilterBitmap(false);
                }
                nm.setTranslate(-gx, -gy);
                noiseShader.setLocalMatrix(nm);
                canvas.drawRect(box, noise);
            }
            canvas.restoreToCount(save);

            if (edge) {
                float w = Math.max(1f, Math.round(android.content.res.Resources.getSystem().getDisplayMetrics().density));
                if (lineH != r.height()) {
                    lineH = r.height();
                    float k = Math.min(1f, 2f * rad / Math.max(1, r.height()));
                    line.setShader(new LinearGradient(0, 0, 0, r.height(), new int[]{EDGE_TOP, EDGE, EDGE_LOW},
                            new float[]{0f, k, 1f}, Shader.TileMode.CLAMP));
                }
                line.setStrokeWidth(w);
                nm.setTranslate(0, r.top);
                line.getShader().setLocalMatrix(nm);
                float in = w / 2f;
                box.set(r.left + in, r.top + in, r.right - in, r.bottom - in);
                canvas.drawRoundRect(box, rad - in, rad - in, line);
            }
        }

        private static boolean sameWindow(View v, Scene s) {
            return v != null && v.getRootView() == s.container.getRootView();
        }

        /** Check mode: where this glass is on the screen (only when it moved), for tools/glass_check.py. */
        private void report(View v, Scene s, Rect r, boolean blurred) {
            if (v == null) return;
            // The part the screen shows: clipped by scrolling lists and the window.
            Rect now = new Rect();
            if (!v.isShown() || !v.getGlobalVisibleRect(now)) now.setEmpty();
            int[] win = new int[2];
            v.getRootView().getLocationOnScreen(win);
            now.offset(win[0], win[1]);
            if (now.equals(checked)) return;
            checked.set(now);
            String id = "#" + Integer.toHexString(System.identityHashCode(this));
            if (now.isEmpty()) { android.util.Log.i(CHECK_TAG, "gone " + id); return; }
            // A list's faded edges are drawn into a layer of their own, where a difference has nothing
            // under it: the tool leaves those bands out.
            for (ViewParent p = v.getParent(); p instanceof View; p = p.getParent()) {
                View pv = (View) p;
                if (pv.isVerticalFadingEdgeEnabled()) {
                    Rect vis = new Rect();
                    if (pv.getGlobalVisibleRect(vis)) {
                        vis.offset(win[0], win[1]);
                        int fl = pv.getVerticalFadingEdgeLength();
                        android.util.Log.i(CHECK_TAG, "fade " + vis.left + " " + vis.top + " " + vis.right + " " + (vis.top + fl));
                        android.util.Log.i(CHECK_TAG, "fade " + vis.left + " " + (vis.bottom - fl) + " " + vis.right + " " + vis.bottom);
                    }
                    break;
                }
                // Sideways strips (Workshop shelves, chips) fade at their left and right.
                if (pv.isHorizontalFadingEdgeEnabled()) {
                    Rect vis = new Rect();
                    if (pv.getGlobalVisibleRect(vis)) {
                        vis.offset(win[0], win[1]);
                        int fl = pv.getHorizontalFadingEdgeLength();
                        android.util.Log.i(CHECK_TAG, "fade " + vis.left + " " + vis.top + " " + (vis.left + fl) + " " + vis.bottom);
                        android.util.Log.i(CHECK_TAG, "fade " + (vis.right - fl) + " " + vis.top + " " + vis.right + " " + vis.bottom);
                    }
                    // A shelf can sit inside a list that fades up and down: keep looking.
                }
            }
            String kind = !blurred ? "plain" : sameWindow(v, s) ? "same" : "window";
            android.util.Log.i(CHECK_TAG, "rect " + kind + " " + now.left + " " + now.top + " " + now.right + " "
                    + now.bottom + " r" + Math.round(radius) + " " + id + " " + v.getClass().getSimpleName());
        }

        @Override public void getOutline(Outline outline) {
            Rect r = getBounds();
            outline.setRoundRect(r, Math.min(radius, Math.min(r.width(), r.height()) / 2f));
            outline.setAlpha(1f);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
