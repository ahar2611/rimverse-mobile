package com.rimdroid;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Takes personal details out of a log before it leaves the phone: the Steam account name, e-mails,
 * Steam ids and anything that looks like a password or a token. Used for everything a report sends
 * and for the zip "Share instead" hands to another app. No Android classes here (unit-tested).
 */
public final class LogScrub {
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.]+");
    private static final Pattern TOKEN = Pattern.compile("(?i)(token|password|secret|auth|key)([\"'=: ]+)[^\\s\"',;]+");
    private static final Pattern LONG_SECRET = Pattern.compile("\\b(?:eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]+|[A-Za-z0-9+/_-]{40,}={0,2})\\b");
    private static final Pattern JWT = Pattern.compile("eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]+");
    private static final Pattern STEAM_ID = Pattern.compile("\\b7656119\\d{10}\\b");

    private LogScrub() {}

    /** @param account the Steam account name, or null when signed out */
    public static String text(String s, String account) {
        if (account != null && account.length() >= 3) s = s.replaceAll("(?i)" + Pattern.quote(account), "<account>");
        s = EMAIL.matcher(s).replaceAll("<email>");
        s = STEAM_ID.matcher(s).replaceAll("<steamid>");
        s = TOKEN.matcher(s).replaceAll("$1$2<removed>");
        s = LONG_SECRET.matcher(s).replaceAll("<removed>");
        return s;
    }

    /**
     * Android's crash traces are binary (protobuf tombstones): the same details are overwritten with
     * x's in place, so every length stays right and the file still decodes.
     */
    public static byte[] binary(byte[] b, String account) {
        String s = new String(b, StandardCharsets.ISO_8859_1);   // one char per byte, both ways
        if (account != null && account.length() >= 3)
            s = mask(Pattern.compile("(?i)" + Pattern.quote(account)), s);
        s = mask(EMAIL, s);
        s = mask(Pattern.compile("7656119\\d{10}"), s);
        s = mask(JWT, s);
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String mask(Pattern p, String s) {
        Matcher m = p.matcher(s);
        StringBuilder out = null;
        while (m.find()) {
            if (out == null) out = new StringBuilder(s);
            for (int i = m.start(); i < m.end(); i++) out.setCharAt(i, 'x');
        }
        return out == null ? s : out.toString();
    }
}
