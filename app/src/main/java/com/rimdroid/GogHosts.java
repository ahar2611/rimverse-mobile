package com.rimdroid;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Where GOG lives. A debug build can be pointed at a made-up GOG instead (tools/screens/fakegog.py): the file
 * files/gog-test.txt holds its address. That is how the whole way from the sign-in to the installed game is
 * checked without anybody's account; a build for players never looks for the file.
 */
final class GogHosts {
    private static String test;
    private static boolean looked;

    private GogHosts() {}

    static String auth()  { return or("https://auth.gog.com"); }
    static String embed() { return or("https://embed.gog.com"); }
    static String api()   { return or("https://api.gog.com"); }
    /** What a build of a game consists of. */
    static String content() { return or("https://content-system.gog.com"); }
    /** Where Galaxy keeps saves. */
    static String cloud() { return or("https://cloudstorage.gog.com"); }

    /** Whether {@code host} is GOG's own: every other page is somebody else's sign-in (Google, Discord...). */
    static boolean own(String host) {
        if (host == null) return false;
        String t = test();
        if (t != null && t.contains("//" + host)) return true;
        return host.equals("gog.com") || host.endsWith(".gog.com");
    }

    /**
     * GOG's "Google", "Steam"... buttons: a window of its own at external-accounts.gog.com/login/providers/NAME/init,
     * which goes on to the other company. In the end it stands at .../back and tells GOG's page who it was.
     */
    static boolean linked(String host, String path) {
        return own(host) && path != null && path.startsWith("/login/providers/");
    }

    /** ... and the other company has said yes. */
    static boolean linkedDone(String host, String path) {
        return linked(host, path) && path.endsWith("/back");
    }

    private static String or(String real) {
        String t = test();
        return t != null ? t : real;
    }

    private static synchronized String test() {
        if (!BuildConfig.DEBUG || RimDroidApplication.APP == null) return null;   // no app: a unit test
        if (!looked) {
            looked = true;
            File f = new File(RimDroidApplication.APP.getFilesDir(), "gog-test.txt");
            try {
                if (f.isFile()) test = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
            } catch (java.io.IOException ignored) { }
        }
        return test;
    }
}
