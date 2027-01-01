package com.rimdroid.premium;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Workshop pictures for the cards and the mod page: fetched a few at a time, what is on the screen
 * first, cut and shrunk to the box they are shown in, and kept in memory while the Workshop is open.
 * A recycled card never shows another mod's picture: the view remembers which one it waits for.
 * All but the fetching happens on the main thread.
 */
final class WorkshopImages {
    private WorkshopImages() {}

    private static final int AT_ONCE = 4;
    /** How long a picture that didn't arrive rests before each further try: a download may fill the line. */
    private static final long[] AGAIN_MS = { 2_000, 5_000, 15_000, 30_000 };

    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount(); }
    };
    private static final ExecutorService POOL = Executors.newFixedThreadPool(AT_ONCE);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** A picture on its way, and the views it is for. */
    private static final class Ask {
        final String key, url;
        final int width, height;
        final List<WeakReference<ImageView>> views = new ArrayList<>(1);
        /** Being fetched, or resting before another try. */
        boolean taken;
        int tries;

        Ask(String key, String url, int width, int height) {
            this.key = key; this.url = url; this.width = width; this.height = height;
        }
    }

    private static final Map<String, Ask> ASKS = new LinkedHashMap<>();
    private static int busy;
    private static boolean nextPosted;

    /** Forgets every picture; the next look at the Workshop fetches them again. */
    static void clear() { CACHE.evictAll(); }

    /** Shows {@code url} in {@code v}, a 16:10 box about {@code widthPx} wide; null clears it. */
    static void load(ImageView v, String url, int widthPx) { load(v, url, widthPx, widthPx * 10 / 16); }

    /** Shows {@code url} in {@code v}, a box of about this size that crops what doesn't fit; null clears it. */
    static void load(ImageView v, String url, int widthPx, int heightPx) {
        String key = url == null || url.isEmpty() ? null : url + "#" + widthPx + "x" + heightPx;
        Ask ask = key == null ? null : ASKS.get(key);
        // Lists are bound again and again: a picture that is there, or on its way to this view, stays.
        if (key != null && key.equals(v.getTag(com.rimdroid.R.id.pd_ws_image_url)) && (v.getDrawable() != null || ask != null)) return;
        v.setTag(com.rimdroid.R.id.pd_ws_image_url, key);
        Bitmap hit = key == null ? null : CACHE.get(key);
        if (hit != null) { v.setImageBitmap(hit); return; }
        v.setImageDrawable(null);
        if (key == null) return;
        if (ask == null) ASKS.put(key, ask = new Ask(key, url, widthPx, heightPx));
        ask.views.add(new WeakReference<>(v));
        // Once the views asked for now have their places: then it shows which of them are on the screen.
        if (!nextPosted) { nextPosted = true; MAIN.post(() -> { nextPosted = false; next(); }); }
    }

    private static void next() {
        while (busy < AT_ONCE) {
            Ask a = pick();
            if (a == null) return;
            a.taken = true;
            busy++;
            POOL.execute(() -> {
                Bitmap got = null;
                boolean again = false;
                try { got = fetch(a.url, a.width, a.height); }
                catch (IOException e) { again = true; }
                catch (RuntimeException | OutOfMemoryError e) { android.util.Log.w("RimDroid/Workshop", "a picture can't be read", e); }
                Bitmap b = got;
                boolean more = again;
                MAIN.post(() -> { busy--; arrived(a, b, more); next(); });
            });
        }
    }

    /** What to fetch now: a picture on the screen before the ones further on, and none that nobody waits for any more. */
    private static Ask pick() {
        Ask first = null;
        List<Ask> gone = new ArrayList<>();
        Ask seen = null;
        for (Ask a : ASKS.values()) {
            if (a.taken) continue;
            boolean wanted = false;
            for (WeakReference<ImageView> r : a.views) {
                ImageView v = waiting(r, a);
                if (v == null) continue;
                wanted = true;
                if (v.isShown() && v.getGlobalVisibleRect(new Rect())) { seen = a; break; }
            }
            if (seen != null) break;
            if (!wanted) gone.add(a);
            else if (first == null) first = a;
        }
        for (Ask a : gone) ASKS.remove(a.key);
        return seen != null ? seen : first;
    }

    /** The view, as long as it still waits for this picture; else null. */
    private static ImageView waiting(WeakReference<ImageView> r, Ask a) {
        ImageView v = r.get();
        return v != null && a.key.equals(v.getTag(com.rimdroid.R.id.pd_ws_image_url)) ? v : null;
    }

    private static void arrived(Ask a, Bitmap b, boolean again) {
        if (b == null && again && a.tries < AGAIN_MS.length) {
            MAIN.postDelayed(() -> { a.taken = false; next(); }, AGAIN_MS[a.tries++]);
            return;
        }
        ASKS.remove(a.key);
        if (b == null) return;
        CACHE.put(a.key, b);
        for (WeakReference<ImageView> r : a.views) {
            ImageView v = waiting(r, a);
            if (v == null || v.getDrawable() != null) continue;
            v.setAlpha(0f);
            v.setImageBitmap(b);
            Motion.fade(v, 1f).start();
        }
    }

    /** The picture cut to the box; null when there is none to be had, an IOException when another try may help. */
    private static Bitmap fetch(String url, int width, int height) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        byte[] data;
        boolean whole = false;
        try {
            c.setConnectTimeout(10_000);
            c.setReadTimeout(15_000);
            c.setInstanceFollowRedirects(true);
            int code = c.getResponseCode();
            if (code == 429 || code >= 500) throw new IOException("status " + code);
            if (code != 200) return null;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 12 * 1024 * 1024) return null;   // not a preview picture
                }
                data = out.toByteArray();
            }
            whole = true;
        } finally {
            if (!whole) c.disconnect();   // else the next picture comes over the same connection
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= width && o.outHeight / (sample * 2) >= height) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, d);
        if (b == null) return null;
        int[] part = Cut.of(b.getWidth(), b.getHeight(), width, height);
        float scale = Math.min(1f, (float) width / part[2]);
        if (scale == 1f && part[2] == b.getWidth() && part[3] == b.getHeight()) return b;
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        Bitmap cut = Bitmap.createBitmap(b, part[0], part[1], part[2], part[3], m, true);
        if (cut != b) b.recycle();
        return cut;
    }

    /** Which part of a picture a box shows. Plain Java, for the unit tests. */
    static final class Cut {
        private Cut() {}

        /** Left, top, width and height of the middle of a {@code w} by {@code h} picture, in the box's shape. */
        static int[] of(int w, int h, int boxW, int boxH) {
            int cw = w, ch = h;
            if ((long) w * boxH > (long) h * boxW) cw = Math.max(1, Math.round((float) h * boxW / boxH));
            else ch = Math.max(1, Math.round((float) w * boxH / boxW));
            cw = Math.min(cw, w);
            ch = Math.min(ch, h);
            return new int[] { (w - cw) / 2, (h - ch) / 2, cw, ch };
        }
    }
}
