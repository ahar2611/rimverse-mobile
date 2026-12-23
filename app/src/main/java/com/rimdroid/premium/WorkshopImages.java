package com.rimdroid.premium;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Workshop pictures for the cards and the mod page: fetched a few at a time, shrunk to the size they
 * are shown at, and kept in memory while the Workshop is open. A recycled card never shows another
 * mod's picture: the view remembers which address it waits for.
 */
final class WorkshopImages {
    private WorkshopImages() {}

    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount(); }
    };
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Forgets every picture; the next look at the Workshop fetches them again. */
    static void clear() { CACHE.evictAll(); }

    /** Shows {@code url} in {@code v}, about {@code widthPx} wide; null clears it. */
    static void load(ImageView v, String url, int widthPx) {
        v.setTag(com.rimdroid.R.id.pd_ws_image_url, url);
        if (url == null || url.isEmpty()) { v.setImageDrawable(null); return; }
        String key = url + "#" + widthPx;
        Bitmap hit = CACHE.get(key);
        if (hit != null) { v.setImageBitmap(hit); return; }
        v.setImageDrawable(null);
        POOL.execute(() -> {
            Bitmap b = fetch(url, widthPx);
            if (b != null) CACHE.put(key, b);
            MAIN.post(() -> {
                if (url.equals(v.getTag(com.rimdroid.R.id.pd_ws_image_url)) && b != null) {
                    v.setAlpha(0f);
                    v.setImageBitmap(b);
                    Motion.fade(v, 1f).start();
                }
            });
        });
    }

    private static Bitmap fetch(String url, int widthPx) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10_000);
            c.setReadTimeout(15_000);
            c.setInstanceFollowRedirects(true);
            if (c.getResponseCode() != 200) return null;
            byte[] data;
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
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= Math.max(1, widthPx)) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, d);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
