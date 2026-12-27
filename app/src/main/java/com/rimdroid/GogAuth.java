package com.rimdroid;

import android.net.Uri;
import android.util.Log;
import android.webkit.CookieManager;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * The GOG sign-in: GOG's own page (in our WebView, or in the phone's browser) ends on an address that carries a
 * code, and the code is exchanged here for a token. GOG's API takes the token alone; the account pages of the
 * classic screen ({@link GogLibrary}) want the page's cookies as well.
 *
 * <p>A page is not a convenience: GOG's sign-in can show a CAPTCHA, an e-mail check or a two-step code, and
 * nobody types a password into the app itself. A sign-in through a linked account (Google and others) can't
 * finish in a WebView: Google refuses, on a phone the flow just ended on a blank page (2026-09-14). Those go
 * through the phone's browser, see {@link com.rimdroid.premium.GogActivity}.
 *
 * <p><b>What is kept:</b> GOG's refresh token, encrypted ({@link GogSession}), and the page's cookies in Android's
 * own store for this app. {@link #signOut()} deletes both.
 */
public final class GogAuth {
    private static final String TAG = "RimDroid/GOG";

    // GOG Galaxy's own client credentials. They are fixed, public knowledge (every third-party GOG
    // client uses them) rather than a granted API key — GOG can rotate them, which would show up as
    // a sudden 400 from the token endpoint. See the brief's risk section.
    private static final String CLIENT_ID     = "46899977096215655";
    private static final String CLIENT_SECRET = "9d85c43b1482497dbbce61f6e4aa173a433796eeae2ca8c5f6129f2dc4de46d9";

    /** Galaxy's own redirect target. We never load it — catching the navigation IS the callback. */
    private static String done() { return GogHosts.embed() + "/on_login_success"; }
    private static String redirect() { return done() + "?origin=client"; }

    /** Refresh this long before the token actually expires, so a slow request can't straddle it. */
    private static final long REFRESH_MARGIN_MS = 60_000L;

    /** The sign-in is over: it was never there, was signed out, or GOG doesn't take it any more. */
    public static final class SignedOut extends java.io.IOException {
        SignedOut(String why) { super("GOG sign-in: " + why); }
    }

    private static volatile String accessToken;
    private static String refreshToken;
    private static String userId;
    private static volatile long expiresAtMs;

    private GogAuth() {}

    /** The page to load in the WebView to begin a sign-in. */
    public static String authUrl() {
        return GogHosts.auth() + "/auth"
                + "?client_id="    + enc(CLIENT_ID)
                + "&redirect_uri=" + enc(redirect())
                + "&response_type=code"
                + "&layout=client2";
    }

    /**
     * GOG's sign-in form is 390 points wide whatever the screen, and the page can't be scrolled sideways: on
     * phones, whose card is 330 to 380 wide, its right edge was cut off (seen on a Galaxy A05s). This makes the
     * page just small enough for its widest form, again when the phone is turned. GOG's own pages only.
     */
    public static void fitSignIn(android.webkit.WebView web, String url) {
        String host = url == null ? null : android.net.Uri.parse(url).getHost();
        if (!GogHosts.own(host)) return;
        web.evaluateJavascript("(function(){if(window.rvFit)return;"
                + "window.rvFit=function(){var need=0,f=document.forms,i;"
                + "for(i=0;i<f.length;i++)need=Math.max(need,f[i].offsetWidth);"
                + "document.documentElement.style.zoom=need>innerWidth?innerWidth/need:'';};"
                + "rvFit();addEventListener('resize',rvFit);})()", null);
    }

    /** A linked account's sign-in: another company's page, or the window of GOG's that leads there. */
    public static boolean linked(android.net.Uri page) {
        return page != null && (!GogHosts.own(page.getHost()) || GogHosts.linked(page.getHost(), page.getPath()));
    }

    /** That sign-in is through, but its window stayed in front of GOG's page. */
    public static boolean linkedDone(android.net.Uri page) {
        return page != null && GogHosts.linkedDone(page.getHost(), page.getPath());
    }

    /**
     * The authorisation code, if this URL is the post-login redirect. The WebView hands us every
     * navigation; this returns null for all of them except the one that carries {@code ?code=}.
     */
    public static String codeFrom(String url) {
        if (url == null || !url.startsWith(done())) return null;
        try {
            String code = Uri.parse(url).getQueryParameter("code");
            return (code == null || code.isEmpty()) ? null : code;
        } catch (Exception e) {
            Log.w(TAG, "could not parse redirect: " + e);
            return null;
        }
    }

    /** Exchange the code for tokens. Blocking — call off the UI thread. */
    public static synchronized void signInWithCode(String code) throws Exception {
        for (int tries = 0; ; tries++) {
            try {
                store(token("grant_type=authorization_code"
                        + "&code="         + enc(code)
                        + "&redirect_uri=" + enc(redirect())));
                Log.i(TAG, "signed in");
                return;
            } catch (GogApi.Refused e) {
                throw e;
            } catch (java.io.IOException e) {
                // Back from the browser, the first request can find the network still asleep.
                if (tries == 2) throw e;
                Thread.sleep(1500);
            }
        }
    }

    /** GOG answered and said no, as opposed to not being reached. */
    public static boolean refused(Throwable e) { return e instanceof GogApi.Refused; }

    /** Signed in now, or on an earlier day and never signed out. Never waits for a request (the screens ask). */
    public static boolean isSignedIn() {
        return accessToken != null || GogSession.has(RimDroidApplication.APP);
    }

    /** GOG's own id for the signed-in user, or null. Handy for logs; never send it anywhere else. */
    public static synchronized String userId() {
        return userId;
    }

    /** A token GOG takes now, asking for a new one when it has run out. Blocking: call off the UI thread. */
    public static synchronized String bearer() throws Exception {
        if (accessToken != null && System.currentTimeMillis() < expiresAtMs - REFRESH_MARGIN_MS) return accessToken;
        String kept = refreshToken != null ? refreshToken : GogSession.load(RimDroidApplication.APP);
        if (kept == null) throw new SignedOut("signed out");
        Log.i(TAG, "asking for a new access token");
        store(token("grant_type=refresh_token&refresh_token=" + enc(kept)));
        return accessToken;
    }

    /**
     * A pass for RimWorld's own folder in GOG's cloud ({@link GogCloud}): GOG gives it for our sign-in and the game's
     * number and key. "Without a new session" leaves our own sign-in as it is, so nothing of the answer is kept.
     */
    static synchronized GogCloud.Pass pass(String client, String key) throws java.io.IOException {
        try {
            for (int tries = 0; ; tries++) {
                bearer();   // our own sign-in still holds, or this says that it is over
                String kept = refreshToken != null ? refreshToken : GogSession.load(RimDroidApplication.APP);
                if (kept == null) throw new SignedOut("signed out");
                try {
                    JSONObject j = ask(client, key, "grant_type=refresh_token&refresh_token=" + enc(kept) + "&without_new_session=1");
                    return new GogCloud.Pass(j.getString("access_token"), j.getString("user_id"), client);
                } catch (GogApi.Refused e) {
                    if (tries > 0 || e.code != 400 && e.code != 401) throw e;
                    refused();   // is it our sign-in, or the game's key? A new token of our own tells
                }
            }
        } catch (java.io.IOException e) {
            throw e;
        } catch (Exception e) {
            throw new java.io.IOException("GOG's pass for the cloud wasn't readable");
        }
    }

    /** GOG refused the token before its time: {@link #bearer()} asks for a new one. */
    static void refused() { expiresAtMs = 0; }

    /**
     * The {@code Cookie:} header for gog.com, straight from the WebView's store. Null when the user
     * has never signed in, or when Android has since dropped the cookies — treat that as "signed
     * out" and send them through the login screen again rather than failing the download silently.
     */
    public static String cookieHeader() {
        try {
            CookieManager cm = CookieManager.getInstance();
            // Merge, do not pick one host. The OAuth flow walks auth → login → embed and never
            // visits www, so on a fresh sign-in the only cookies we hold are galaxy-login-al and
            // galaxy-login-s on login.gog.com (confirmed by reading the WebView cookie store on
            // device, 2026-09-14) — and the listing endpoints live on www. A browser would refuse
            // to send a login.gog.com cookie to www; we are a plain HTTP client and may, and GOG
            // treats that pair as the account session. Once GogLoginFragment has loaded
            // www.gog.com once, the proper www cookies exist and win here by being seen first.
            java.util.LinkedHashMap<String, String> jar = new java.util.LinkedHashMap<>();
            for (String host : new String[]{
                    "https://www.gog.com", "https://gog.com",
                    "https://login.gog.com", "https://embed.gog.com" }) {
                String line = cm.getCookie(host);
                if (line == null || line.isEmpty()) continue;
                for (String pair : line.split(";")) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) continue;
                    String name = pair.substring(0, eq).trim();
                    // First host wins: www's own session must not be overwritten by a stale
                    // login-host copy of the same name.
                    if (!name.isEmpty() && !jar.containsKey(name))
                        jar.put(name, pair.trim());
                }
            }
            if (jar.isEmpty()) return null;
            return String.join("; ", jar.values());
        } catch (Throwable t) {          // CookieManager throws if no WebView is available at all
            Log.w(TAG, "cookie store unavailable: " + t);
            return null;
        }
    }

    /** Forget the tokens AND clear the cookies — this is what makes "sign out" honest. */
    public static synchronized void signOut() {
        accessToken = refreshToken = userId = null;
        expiresAtMs = 0;
        GogSession.clear(RimDroidApplication.APP);
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Throwable t) {
            Log.w(TAG, "could not clear cookies: " + t);
        }
        Log.i(TAG, "signed out");
    }

    // --- plumbing ------------------------------------------------------------------------------

    /** One call to the token endpoint. {@code grantParams} carries grant_type and its arguments. */
    private static JSONObject token(String grantParams) throws Exception {
        try {
            return ask(CLIENT_ID, CLIENT_SECRET, grantParams);
        } catch (GogApi.Refused e) {
            // 400 for every sign-in after a working build means GOG rotated the Galaxy client
            // credentials above, not that the user typed something wrong. For a kept sign-in it is over.
            if ((e.code == 400 || e.code == 401) && grantParams.startsWith("grant_type=refresh_token")) {
                signOut();
                throw new SignedOut("not taken any more (HTTP " + e.code + ")");
            }
            throw e;
        }
    }

    private static JSONObject ask(String client, String key, String grantParams) throws Exception {
        String url = GogHosts.auth() + "/token"
                + "?client_id="     + enc(client)
                + "&client_secret=" + enc(key)
                + "&" + grantParams;
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            int code = conn.getResponseCode();
            if (code != 200) {
                Log.w(TAG, "no token: HTTP " + code + " " + readAll(conn.getErrorStream()));
                throw new GogApi.Refused(code, "a token");
            }
            return new JSONObject(readAll(conn.getInputStream()));
        } finally {
            conn.disconnect();
        }
    }

    private static void store(JSONObject j) throws Exception {
        accessToken  = j.getString("access_token");
        refreshToken = j.getString("refresh_token");
        userId       = j.optString("user_id", userId);
        // expires_in is seconds, about an hour.
        expiresAtMs  = System.currentTimeMillis() + j.optLong("expires_in", 3600L) * 1000L;
        GogSession.save(RimDroidApplication.APP, refreshToken);   // GOG hands out a new one each time
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;   // the values we encode are ASCII; this cannot realistically fire
        }
    }
}
