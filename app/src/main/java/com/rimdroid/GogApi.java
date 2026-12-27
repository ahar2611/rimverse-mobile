package com.rimdroid;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The three questions a GOG setup asks: what does the account own, what is there for Linux, and where is this
 * file. GOG's API takes the sign-in's token alone, no cookies. Blocks on network: call from a worker thread.
 */
public final class GogApi {
    /** GOG answered, but not with what was asked for. */
    static final class Refused extends IOException {
        final int code;
        Refused(int code, String what) { super("GOG returned HTTP " + code + " for " + what); this.code = code; }
    }

    /** Where a file is right now (GOG signs the address for this account, and it runs out) and how to check it. */
    static final class Link {
        final String url, checksum;
        Link(String url, String checksum) { this.url = url; this.checksum = checksum; }
    }

    private GogApi() {}

    /** RimWorld and its expansions, as far as the signed-in account owns them. Empty: no RimWorld there. */
    public static List<GogGame.Part> ownedParts() throws IOException {
        Set<Long> owned = ownedProducts();
        if (!owned.contains(GogGame.RIMWORLD)) return new java.util.ArrayList<>();
        return GogGame.owned(listed(), owned);
    }

    private static List<GogGame.Part> listed() throws IOException {
        return GogGame.parse(get(GogHosts.api() + "/products/" + GogGame.RIMWORLD
                + "?expand=downloads,expanded_dlcs", false, "the game's files"));
    }

    /** The game's version on GOG ("1.7.5041") for somebody signed in there, as last read; null when it never was. */
    public static String newest(android.content.Context c) { return GogAuth.isSignedIn() ? GogSession.newest(c) : null; }

    /** Reads it from GOG's public page, for those signed in there: nobody else's phone asks GOG anything. */
    public static void readNewest(android.content.Context c) {
        if (!GogAuth.isSignedIn()) return;
        try {
            String v = GogGame.version(listed());
            if (v != null && GogAuth.isSignedIn()) GogSession.newest(c, v);
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("RimDroid/GOG", "the newest version isn't readable now", e);
        }
    }

    /** The numbers of everything the account owns. They stay here: only RimWorld's are looked at. */
    public static Set<Long> ownedProducts() throws IOException {
        Set<Long> out = new HashSet<>();
        JsonObject o = object(get(GogHosts.embed() + "/user/data/games", true, "the library"), "the library");
        if (o.has("owned")) for (JsonElement e : o.getAsJsonArray("owned")) out.add(e.getAsLong());
        return out;
    }

    /** The expansions the signed-in account has, as last read (Steam's numbers, as the Store page knows them). */
    public static Set<Integer> expansions(android.content.Context c) {
        return GogAuth.isSignedIn() ? GogSession.expansions(c) : new HashSet<>();
    }

    /** When they were last read; 0 for never. */
    public static long expansionsRead(android.content.Context c) { return GogSession.checked(c); }

    public static void readExpansions(android.content.Context c) throws IOException {
        Set<Integer> out = new HashSet<>();
        for (long id : ownedProducts()) if (GogGame.steamApp(id) != 0) out.add(GogGame.steamApp(id));
        GogSession.remember(c, out);
    }

    static Link link(GogGame.Part p) throws IOException {
        JsonObject o = object(get(p.link, true, p.name), p.name);
        if (!o.has("downlink")) throw new Refused(200, p.name);
        return new Link(o.get("downlink").getAsString(),
                o.has("checksum") && !o.get("checksum").isJsonNull() ? o.get("checksum").getAsString() : null);
    }

    private static final Pattern MD5 = Pattern.compile("\\bmd5=\"([0-9a-fA-F]{32})\"");

    /** The file's MD5 as GOG lists it, or null when it doesn't say. */
    static String md5(Link link) {
        if (link.checksum == null || link.checksum.isEmpty()) return null;
        try {
            return md5(get(link.checksum, false, "a checksum"));
        } catch (IOException e) {
            return null;   // some files have none; the length is checked either way
        }
    }

    static String md5(String xml) {
        Matcher m = MD5.matcher(xml);
        return m.find() ? m.group(1).toLowerCase(java.util.Locale.ROOT) : null;
    }

    private static JsonObject object(String body, String what) throws IOException {
        try {
            return JsonParser.parseString(body).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new Refused(200, what + " (not JSON)");
        }
    }

    /** {@code what} is for the log and the error: addresses can hold a signature, so they are never in either. */
    private static String get(String url, boolean signedIn, String what) throws IOException {
        for (int tries = 0; ; tries++) {
            HttpURLConnection c = open(url);
            try {
                if (signedIn) {
                    c.setInstanceFollowRedirects(false);   // signed out, GOG sends to its sign-in page
                    c.setRequestProperty("Authorization", "Bearer " + bearer());
                }
                c.setRequestProperty("Accept", "application/json, text/plain, */*");
                int code = c.getResponseCode();
                if (code == 200) return text(c.getInputStream());
                if (signedIn && (code / 100 == 3 || code == 401 || code == 403)) {
                    if (tries == 0) { GogAuth.refused(); continue; }   // the token may have ended before its time
                    if (code != 403) throw new GogAuth.SignedOut("not taken (HTTP " + code + ")");
                }
                throw new Refused(code, what);
            } finally {
                c.disconnect();
            }
        }
    }

    static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        // GOG's servers turn away Android's own default agent: the same one as the page's.
        c.setRequestProperty("User-Agent", GogLibrary.userAgent());
        c.setConnectTimeout(20_000);
        c.setReadTimeout(30_000);
        return c;
    }

    private static String bearer() throws IOException {
        try {
            return GogAuth.bearer();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("GOG's token wasn't readable", e);
        }
    }

    private static String text(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 14];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
