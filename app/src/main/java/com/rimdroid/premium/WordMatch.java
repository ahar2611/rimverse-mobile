package com.rimdroid.premium;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Suggest a better word" (Dec 21): finds which of the launcher's own lines a shown text is, and turns
 * the filled places of a line (%1$s) into {1} for the player and back. Only a line of the app is ever
 * found: a colony, save, mod or account name matches none, so it can't be picked and can't be sent.
 * No Android here: unit-tested.
 */
final class WordMatch {
    /** The server takes lines up to this long. */
    static final int LINE_MAX = 500, BETTER_MAX = 300, KEYS_MAX = 8;

    /** One launcher line: every name it has, its English and its wording now, as the app keeps them. */
    static final class Line {
        final String now, english;
        final List<String> keys = new ArrayList<>();

        Line(String key, String now, String english) {
            this.now = now;
            this.english = english;
            keys.add(key);
        }
    }

    private static final class Template {
        final Line line;
        final Pattern pattern;
        final String longest;
        final int letters;

        Template(Line line, Pattern pattern, String longest, int letters) {
            this.line = line;
            this.pattern = pattern;
            this.longest = longest;
            this.letters = letters;
        }
    }

    /** %1$s, %d, %.1f: a place the app fills in. "50 % of" is no hole. */
    private static final Pattern HOLE = Pattern.compile("%(\\d+\\$)?[-#+0,(]*\\d*(\\.\\d+)?[sdf]");
    private static final Pattern HOLE_OR_PERCENT = Pattern.compile(HOLE.pattern() + "|%%");
    private static final Pattern SHOWN_HOLE = Pattern.compile("\\{(\\d{1,2})\\}");
    /** The number a filter chip has behind its word ("On  22"): two spaces, so a mod called "Tools 2" isn't cut. */
    private static final Pattern COUNT = Pattern.compile(" {2,}\\p{Nd}+\\s*$");

    private final Locale locale;
    private final Map<String, List<Line>> exact = new HashMap<>();
    private final List<Template> templates = new ArrayList<>();
    private final Map<String, Line> byText = new HashMap<>();
    private final Map<String, Line> asked = new HashMap<>();
    private static final Line NONE = new Line("", "", "");

    WordMatch(Locale locale) { this.locale = locale; }

    // ---------------------------------------------------------------- the app's lines

    void add(String key, String now, String english) {
        if (key == null || now == null || english == null) return;
        now = now.trim();
        english = english.trim();
        if (english.isEmpty() || now.length() > LINE_MAX || english.length() > LINE_MAX) return;
        String words = HOLE_OR_PERCENT.matcher(now).replaceAll(" ");
        if (!enough(words) || now.startsWith("http")) return;
        Line same = byText.get(now);
        if (same != null) {
            if (!same.keys.contains(key) && same.keys.size() < KEYS_MAX) same.keys.add(key);
            return;
        }
        Line line = new Line(key, now, english);
        byText.put(now, line);
        if (HOLE.matcher(now).find()) {
            templates.add(template(line));
        } else {
            String shown = same(now.replace("%%", "%"));
            exact.computeIfAbsent(shown, k -> new ArrayList<>()).add(line);
            // getString() without values keeps "%%" as it is.
            if (now.contains("%%")) exact.computeIfAbsent(same(now), k -> new ArrayList<>()).add(line);
        }
    }

    int size() { return byText.size(); }

    /** Two letters, or one Chinese, Japanese or Korean sign: less than that says nothing. */
    private static boolean enough(String s) {
        int letters = 0;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (!Character.isLetter(c)) continue;
            if (cjk(c) || ++letters >= 2) return true;
        }
        return false;
    }

    private static boolean cjk(int c) {
        Character.UnicodeScript s = Character.UnicodeScript.of(c);
        return s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA
                || s == Character.UnicodeScript.KATAKANA || s == Character.UnicodeScript.HANGUL;
    }

    private Template template(Line line) {
        StringBuilder p = new StringBuilder();
        Matcher m = HOLE_OR_PERCENT.matcher(line.now);
        int from = 0, letters = 0;
        String longest = "";
        List<String> parts = new ArrayList<>();
        List<String> holes = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        while (m.find()) {
            part.append(line.now, from, m.start());
            from = m.end();
            if ("%%".equals(m.group())) { part.append('%'); continue; }
            parts.add(part.toString());
            holes.add(m.group());
            part.setLength(0);
        }
        parts.add(part.append(line.now.substring(from)).toString());
        for (int i = 0; i < parts.size(); i++) {
            // The parts are compared like the shown text: one space for any run of spaces, capitals.
            String s = upper(spaces(parts.get(i)));
            if (i == 0) s = stripStart(s);
            if (i == parts.size() - 1) s = stripEnd(s);
            p.append(Pattern.quote(s));
            for (int k = 0; k < s.length(); k++) if (Character.isLetter(s.charAt(k))) letters++;
            if (s.trim().length() > longest.length()) longest = s.trim();
            if (i < holes.size()) p.append(holes.get(i).endsWith("s") ? ".+" : "[-+]?\\p{Nd}[\\p{Nd}.,'\u2019 ]*");
        }
        return new Template(line, Pattern.compile(p.toString(), Pattern.DOTALL), longest, letters);
    }

    // ---------------------------------------------------------------- shown text to line

    /** A line of the launcher in a shown text, and where in it. */
    static final class Piece {
        final Line line;
        final int start, end;

        Piece(Line line, int start, int end) {
            this.line = line;
            this.start = start;
            this.end = end;
        }
    }

    /**
     * The launcher's lines in a shown text. Mostly one, the whole text; a text put together from several
     * ("Mia · 12 mods · 3 off") is looked up piece by piece, and what is no line (the name) is left out.
     */
    List<Piece> pieces(CharSequence shown) {
        List<Piece> out = new ArrayList<>();
        if (shown == null) return out;
        String s = shown.toString();
        if (s.length() == 0 || s.length() > 4 * LINE_MAX) return out;
        Line whole = one(s);
        if (whole != null) {
            out.add(new Piece(whole, 0, s.length()));
            return out;
        }
        Matcher count = COUNT.matcher(s);
        if (count.find()) {
            Line word = one(s.substring(0, count.start()));
            if (word != null) {
                out.add(new Piece(word, 0, count.start()));
                return out;
            }
        }
        int start = 0;
        while (start <= s.length()) {
            int nl = s.indexOf('\n', start), dot = s.indexOf(" · ", start);
            int end = nl < 0 ? dot : dot < 0 ? nl : Math.min(nl, dot);
            int next = end < 0 ? s.length() + 1 : end + (end == nl ? 1 : 3);
            if (end < 0) end = s.length();
            if (start > 0 || end < s.length()) {
                Line l = one(s.substring(start, end));
                int from = start, to = end;
                while (from < to && edge(s.charAt(from))) from++;
                while (to > from && edge(s.charAt(to - 1))) to--;
                if (l != null) out.add(new Piece(l, from, to));
            }
            start = next;
        }
        return out;
    }

    /** The first line of the launcher in a shown text, or null. */
    Line find(CharSequence shown) {
        List<Piece> all = pieces(shown);
        return all.isEmpty() ? null : all.get(0).line;
    }

    private Line one(String text) {
        String s = same(text);
        if (s.isEmpty()) return null;
        Line known = asked.get(s);
        if (known == null) {
            known = look(text, s);
            if (asked.size() > 2000) asked.clear();
            asked.put(s, known == null ? NONE : known);
        }
        return known == NONE ? null : known;
    }

    private Line look(String text, String s) {
        List<Line> lines = exact.get(s);
        if (lines != null) {
            // "Mods" and "MODS" are two lines that look the same in capitals: the one written like this.
            for (Line l : lines) if (l.now.equals(text.trim())) return l;
            return lines.get(0);
        }
        Template best = null;
        for (Template t : templates)
            if ((best == null || t.letters > best.letters) && s.contains(t.longest) && t.pattern.matcher(s).matches()) best = t;
        return best == null ? null : best.line;
    }

    /** What two texts are compared by: capitals, single spaces, without the arrows and dots around it. */
    private String same(String s) {
        return stripEnd(stripStart(upper(spaces(s))));
    }

    private String upper(String s) { return s.toUpperCase(locale); }

    private static String spaces(String s) {
        StringBuilder b = new StringBuilder(s.length());
        boolean gap = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                if (!gap) b.append(' ');
                gap = true;
            } else if (c != '\u200B' && c != '\u2060' && c != '\u00AD') {
                b.append(c);
                gap = false;
            }
        }
        return b.toString();
    }

    private static boolean edge(char c) { return c == ' ' || "▾▴▸›‹•·→←".indexOf(c) >= 0; }

    private static String stripStart(String s) {
        int i = 0;
        while (i < s.length() && edge(s.charAt(i))) i++;
        return s.substring(i);
    }

    private static String stripEnd(String s) {
        int i = s.length();
        while (i > 0 && edge(s.charAt(i - 1))) i--;
        return s.substring(0, i);
    }

    // ---------------------------------------------------------------- holes

    /** The line as the player sees it: {1} where the app fills something in, "%" for "%%". */
    static String show(String raw) {
        Matcher m = HOLE_OR_PERCENT.matcher(raw);
        boolean format = formats(raw);
        StringBuilder b = new StringBuilder();
        int from = 0, plain = 0;
        while (m.find()) {
            b.append(raw, from, m.start());
            from = m.end();
            if ("%%".equals(m.group())) b.append(format ? "%" : "%%");
            else b.append('{').append(m.group(1) != null ? number(m.group(1)) : ++plain).append('}');
        }
        return b.append(raw.substring(from)).toString();
    }

    /** What the player wrote, as the app would keep it: {1} becomes the hole {@code now} has there. */
    static String raw(String written, String now) {
        Map<Integer, String> holes = new HashMap<>();
        Matcher m = HOLE.matcher(now.replace("%%", "\u0000\u0000"));
        int plain = 0;
        while (m.find()) {
            int n = m.group(1) != null ? number(m.group(1)) : ++plain;
            if (!holes.containsKey(n)) holes.put(n, m.group());
        }
        String s = written.trim();
        if (formats(now)) s = s.replace("%", "%%");
        Matcher w = SHOWN_HOLE.matcher(s);
        StringBuilder b = new StringBuilder();
        int from = 0;
        while (w.find()) {
            String hole = holes.get(Integer.parseInt(w.group(1)));
            b.append(s, from, w.start()).append(hole != null ? hole : w.group());
            from = w.end();
        }
        return b.append(s.substring(from)).toString();
    }

    /** Whether the app runs the line through its filler, where a lone "%" would break it. */
    private static boolean formats(String raw) { return HOLE.matcher(raw).find(); }

    private static int number(String position) { return Integer.parseInt(position.substring(0, position.length() - 1)); }

    /** The {1}, {2} the player must keep, in order and once each: "{1}, {2}", or "" for none. */
    static String holesOf(String now) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = SHOWN_HOLE.matcher(show(now));
        while (m.find()) out.add(m.group());
        List<String> l = new ArrayList<>(out);
        Collections.sort(l);
        return String.join(", ", l);
    }

    private static List<String> holes(String raw) {
        List<String> out = new ArrayList<>();
        Matcher m = HOLE.matcher(raw.replace("%%", "\u0000\u0000"));
        while (m.find()) out.add(m.group());
        Collections.sort(out);
        return out;
    }

    enum Check { OK, EMPTY, SAME, LONG, HOLES }

    /** Whether what the player wrote can go. */
    static Check check(String written, String now) {
        if (written == null || written.trim().isEmpty()) return Check.EMPTY;
        String better = raw(written, now);
        if (better.equals(now)) return Check.SAME;
        if (better.length() > BETTER_MAX) return Check.LONG;
        if (!holes(better).equals(holes(now))) return Check.HOLES;
        // A {3} that no hole stands for would show as it is.
        Matcher m = SHOWN_HOLE.matcher(better);
        if (formats(now) && m.find()) return Check.HOLES;
        return Check.OK;
    }
}
