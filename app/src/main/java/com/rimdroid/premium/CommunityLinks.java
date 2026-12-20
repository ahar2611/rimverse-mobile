package com.rimdroid.premium;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The project's links (download page, Discord, YouTube, TikTok, Ko-fi): one list, assets/links.json, that the
 * launcher's Settings show and the game's Mobile UI mod reads too. ClrActivity writes it to the
 * app's files and passes the path in RIMVERSE_LINKS. An empty URL means the link is hidden.
 */
public final class CommunityLinks {

    public static final String ENV = "RIMVERSE_LINKS";
    private CommunityLinks() {}

    /** Key to URL, in file order, empty ones left out. */
    static Map<String, String> load(Context c) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            JSONObject o = new JSONObject(read(c));
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                String url = o.optString(k, "").trim();
                if (url.startsWith("https://")) out.put(k, url);
            }
        } catch (Exception ignored) { /* no links */ }
        return out;
    }

    private static String read(Context c) throws java.io.IOException {
        try (InputStream in = c.getAssets().open("links.json")) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return b.toString("UTF-8");
        }
    }

    /** Copies the list where the game can read it; returns its path, or null. */
    public static String writeForGame(Context c) {
        try {
            File f = new File(c.getFilesDir(), "links.json");
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(read(c).getBytes(StandardCharsets.UTF_8));
            }
            return f.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }
}
