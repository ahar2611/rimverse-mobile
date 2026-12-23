package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;
import java.util.Locale;

public class WordMatchTest {
    private static WordMatch german() {
        WordMatch m = new WordMatch(Locale.GERMANY);
        m.add("pd_nav_mods", "Mods", "Mods");
        m.add("pd_perf_low", "Niedrig", "Low");
        m.add("pd_label_game", "Größe", "Size");
        m.add("pd_open", "Öffnen", "Open");
        m.add("pd_open_2", "Öffnen", "Open");
        m.add("pd_c_colonists", "%1$d Kolonist", "%1$d colonist");
        m.add("pd_c_colonists", "%1$d Kolonisten", "%1$d colonists");
        m.add("pd_c_saved", "Gespeichert %1$s", "Saved %1$s");
        m.add("pd_both", "%1$s · %2$s", "%1$s · %2$s");
        m.add("pd_battery", "Akku %1$d %% · hält noch %2$s", "Battery %1$d%% · %2$s left");
        m.add("pd_more", "Mehr dazu", "More");
        m.add("pd_two", "Erste Zeile\nZweite  Zeile", "First line\nSecond line");
        m.add("pd_link", "https://rimverse.app", "https://rimverse.app");
        return m;
    }

    private static String key(WordMatch m, String shown) {
        WordMatch.Line l = m.find(shown);
        return l == null ? null : l.keys.get(0);
    }

    @Test public void plainAndCapitals() {
        WordMatch m = german();
        assertEquals("pd_perf_low", key(m, "Niedrig"));
        assertEquals("pd_perf_low", key(m, "NIEDRIG"));
        assertEquals("pd_label_game", key(m, "GRÖSSE"));   // ß in capitals is SS
        assertEquals("pd_more", key(m, "Mehr dazu  ▾"));
        assertEquals("pd_two", key(m, "Erste Zeile\nZweite Zeile"));
        assertEquals(Arrays.asList("pd_open", "pd_open_2"), m.find("Öffnen").keys);
    }

    @Test public void turkishCapitals() {
        WordMatch m = new WordMatch(Locale.forLanguageTag("tr"));
        m.add("a", "İndir", "Download");
        assertEquals("a", key(m, "İNDİR"));
    }

    @Test public void filledHolesAndPlurals() {
        WordMatch m = german();
        assertEquals("%1$d Kolonist", m.find("1 Kolonist").now);
        assertEquals("%1$d Kolonisten", m.find("12 Kolonisten").now);
        assertEquals("%1$d Kolonisten", m.find("1.200 Kolonisten").now);
        assertEquals("pd_c_saved", key(m, "Gespeichert vor 3 Std."));
        assertEquals("pd_battery", key(m, "Akku 80 % · hält noch 2 Std."));
        assertNull(m.find("Mias Kolonisten"));   // a number goes there, not a name
    }

    @Test public void namesMatchNothing() {
        WordMatch m = german();
        for (String s : new String[]{"Mias Kolonie", "Babilon 2", "Vanilla Expanded Framework", "lanney", "12", "3 · 4", "", "https://rimverse.app"})
            assertNull(s, m.find(s));
    }

    @Test public void piecesOfOneText() {
        WordMatch m = german();
        String s = "Neu-Arrakis · 12 Kolonisten · Niedrig";
        assertEquals("pd_c_colonists", key(m, s));
        java.util.List<WordMatch.Piece> p = m.pieces(s);
        assertEquals(2, p.size());   // the name itself is no line
        assertEquals("12 Kolonisten", s.substring(p.get(0).start, p.get(0).end));
        assertEquals("pd_c_colonists", p.get(0).line.keys.get(0));
        assertEquals("Niedrig", s.substring(p.get(1).start, p.get(1).end));
        assertEquals("pd_perf_low", p.get(1).line.keys.get(0));
        p = m.pieces("Mia  ·  3 Kolonisten  ·  Niedrig ▾");   // wider gaps, as on the cards
        assertEquals(8, p.get(0).start);
        assertEquals(20, p.get(0).end);
        assertEquals("pd_perf_low", p.get(1).line.keys.get(0));
        p = m.pieces("Mehr dazu ▾");
        assertEquals(1, p.size());
        assertEquals(0, p.get(0).start);
        assertEquals(11, p.get(0).end);
        assertEquals("pd_perf_low", key(m, "Colony\nNiedrig"));
    }

    @Test public void wordAndCountOnAChip() {
        WordMatch m = german();
        java.util.List<WordMatch.Piece> p = m.pieces("Niedrig  22");
        assertEquals(1, p.size());
        assertEquals("pd_perf_low", p.get(0).line.keys.get(0));
        assertEquals(0, p.get(0).start);
        assertEquals(7, p.get(0).end);   // the outline goes around the word, not the number
        assertEquals(p.get(0).line, m.find("NIEDRIG  3"));
        assertNull(m.find("Niedrig 22"));   // one space: that is a name
        assertNull(m.find("Mias Kolonie  22"));
        assertNull(m.find("  22"));
    }

    @Test public void japanese() {
        WordMatch m = new WordMatch(Locale.JAPAN);
        m.add("day", "%1$d日", "%1$d days");
        m.add("set", "設定", "Settings");
        m.add("dot", "%1$s。", "%1$s.");
        assertEquals("day", key(m, "3日"));
        assertEquals("set", key(m, "設定"));
        assertNull(m.find("コロニー。"));
    }

    @Test public void theLongestLineWins() {
        WordMatch m = german();
        m.add("pd_c_saved_in", "Gespeichert %1$s in %2$s", "Saved %1$s in %2$s");
        assertEquals("pd_c_saved_in", key(m, "Gespeichert gestern in Mias Kolonie"));
    }

    @Test public void holesShownAndBack() {
        String now = "Akku %1$d %% · hält noch %2$s";
        assertEquals("Akku {1} % · hält noch {2}", WordMatch.show(now));
        assertEquals(now, WordMatch.raw(WordMatch.show(now), now));
        assertEquals("Noch %2$s, Akku %1$d%%", WordMatch.raw("Noch {2}, Akku {1}%", now));
        assertEquals("{1}, {2}", WordMatch.holesOf(now));
        assertEquals("", WordMatch.holesOf("Mods"));
        assertEquals("%d von %s", WordMatch.raw(WordMatch.show("%d von %s"), "%d von %s"));
        assertEquals("50 % of it", WordMatch.show("50 % of it"));
        assertEquals("50 % less", WordMatch.raw("50 % less", "50 % of it"));
    }

    @Test public void whatCanGo() {
        String now = "%1$d Kolonisten";
        assertEquals(WordMatch.Check.OK, WordMatch.check("{1} Siedler", now));
        assertEquals(WordMatch.Check.SAME, WordMatch.check(" {1} Kolonisten ", now));
        assertEquals(WordMatch.Check.HOLES, WordMatch.check("Siedler", now));
        assertEquals(WordMatch.Check.HOLES, WordMatch.check("{1} {1} Siedler", now));
        assertEquals(WordMatch.Check.HOLES, WordMatch.check("{1} {2} Siedler", now));
        assertEquals(WordMatch.Check.EMPTY, WordMatch.check("  ", now));
        assertEquals(WordMatch.Check.OK, WordMatch.check("Weniger", "Niedrig"));
        assertEquals(WordMatch.Check.HOLES, WordMatch.check("Zu %s", "Niedrig"));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 301; i++) b.append('a');
        assertEquals(WordMatch.Check.LONG, WordMatch.check(b.toString(), "Niedrig"));
        assertNotNull(WordMatch.show(now));
    }

    // ---------------------------------------------------------------- the launcher's real lines

    private static java.util.Map<String, String> strings(java.io.File dir) throws Exception {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        java.io.File[] files = dir.listFiles((d, n) -> n.startsWith("strings") && n.endsWith(".xml"));
        if (files == null) return out;
        for (java.io.File f : files) {
            org.w3c.dom.NodeList l = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                    .parse(f).getElementsByTagName("string");
            for (int i = 0; i < l.getLength(); i++) {
                org.w3c.dom.Element e = (org.w3c.dom.Element) l.item(i);
                String t = e.getTextContent().trim();
                if (t.length() > 1 && t.startsWith("\"") && t.endsWith("\"")) t = t.substring(1, t.length() - 1);
                out.put(e.getAttribute("name"), t.replaceAll("\\s+", " ").replace("\\n", "\n").replace("\\'", "'").replace("\\\"", "\""));
            }
        }
        return out;
    }

    /** Every language: each line is found again as shown, filled lines too, and other people's names are not. */
    @Test public void everyLanguageOfTheLauncher() throws Exception {
        java.io.File res = new java.io.File("src/main/res");
        java.util.Map<String, String> english = strings(new java.io.File(res, "values"));
        java.io.File[] dirs = res.listFiles((d, n) -> n.startsWith("values-") && new java.io.File(new java.io.File(d, n), "strings.xml").exists());
        assertNotNull(dirs);
        org.junit.Assert.assertTrue("" + dirs.length, dirs.length >= 25);
        StringBuilder wrong = new StringBuilder();
        for (java.io.File dir : dirs) {
            String tag = dir.getName().substring(7).replace("-r", "-");
            WordMatch m = new WordMatch(Locale.forLanguageTag(tag));
            java.util.Map<String, String> now = strings(dir);
            for (java.util.Map.Entry<String, String> e : english.entrySet())
                m.add(e.getKey(), now.getOrDefault(e.getKey(), e.getValue()), e.getValue());
            org.junit.Assert.assertTrue(tag + " " + m.size(), m.size() > 1000);
            for (java.util.Map.Entry<String, String> e : now.entrySet()) {
                String raw = e.getValue().trim(), key = e.getKey();
                if (raw.isEmpty() || raw.length() > 500 || raw.startsWith("http")
                        || english.getOrDefault(key, "").length() > 500) continue;   // the server takes no longer ones
                String back = WordMatch.raw(WordMatch.show(raw), raw);
                if (!back.equals(raw)) wrong.append(tag).append(' ').append(key).append(" back: ").append(raw).append(" / ").append(back).append('\n');
                String shown = raw.replaceAll("%(\\d+\\$)?[df]", "7").replaceAll("%(\\d+\\$)?s", "Babilon").replace("%%", "%");
                WordMatch.Line l = m.find(shown);
                if (l == null && raw.replaceAll("%(\\d+\\$)?[sdf]", "").codePoints().filter(Character::isLetter).count() >= 2)
                    wrong.append(tag).append(' ').append(key).append(" not found: ").append(shown).append('\n');
            }
            for (String name : new String[]{"Vanilla Expanded Framework", "HugsLib", "RimHUD", "Character Editor", "Dubs Bad Hygiene",
                    "Allow Tool", "Babilon", "Autosave-3", "Common Sense", "Hospitality", "lanney963", "Combat Extended (Continued)", "New Arrivals 2"}) {
                WordMatch.Line l = m.find(name);
                if (l != null) wrong.append(tag).append(" name ").append(name).append(" = ").append(l.keys).append(' ').append(l.now).append('\n');
            }
        }
        assertEquals("", wrong.toString());
    }
}
