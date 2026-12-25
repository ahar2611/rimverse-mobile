package com.rimdroid.game;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.Test;

public class GameLanguageTest {
    private static final List<String> GAME = Arrays.asList("ChineseSimplified (简体中文)", "ChineseTraditional (繁體中文)",
            "English", "German (Deutsch)", "Japanese (日本語)", "Korean (한국어)", "Portuguese (Português)",
            "PortugueseBrazilian (Português Brasileiro)", "Spanish (Español(Castellano))", "SpanishLatin (Español(Latinoamérica))");

    @Test public void firstMatchingPhoneLanguageWins() {
        assertEquals("Japanese (日本語)", GameLanguage.pick(Arrays.asList(Locale.JAPAN, Locale.GERMANY), GAME));
        assertEquals("German (Deutsch)", GameLanguage.pick(Arrays.asList(new Locale("xx"), Locale.GERMANY), GAME));
    }

    @Test public void englishFirstOrNoMatchKeepsEnglish() {
        assertNull(GameLanguage.pick(Arrays.asList(Locale.US, Locale.JAPAN), GAME));
        assertNull(GameLanguage.pick(Arrays.asList(new Locale("xx")), GAME));
        assertNull(GameLanguage.pick(Arrays.asList(Locale.FRANCE), GAME));   // not installed
    }

    @Test public void chineseScriptsAndRegionalVariants() {
        assertEquals("ChineseTraditional (繁體中文)", GameLanguage.pick(Arrays.asList(Locale.TAIWAN), GAME));
        assertEquals("ChineseSimplified (简体中文)", GameLanguage.pick(Arrays.asList(Locale.CHINA), GAME));
        assertEquals("ChineseTraditional (繁體中文)",
                GameLanguage.pick(Arrays.asList(Locale.forLanguageTag("zh-Hant-CN")), GAME));
        assertEquals("PortugueseBrazilian (Português Brasileiro)",
                GameLanguage.pick(Arrays.asList(Locale.forLanguageTag("pt-BR")), GAME));
        assertEquals("Spanish (Español(Castellano))", GameLanguage.pick(Arrays.asList(Locale.forLanguageTag("es-ES")), GAME));
        assertEquals("SpanishLatin (Español(Latinoamérica))", GameLanguage.pick(Arrays.asList(Locale.forLanguageTag("es-MX")), GAME));
    }

    @Test public void prefsLanguageIsSetOnlyWhereMissing() {
        assertFalse(GameLanguage.hasLanguage("<PrefsData><uiScale>1.25</uiScale></PrefsData>"));
        assertFalse(GameLanguage.hasLanguage("<PrefsData><langFolderName></langFolderName></PrefsData>"));
        assertTrue(GameLanguage.hasLanguage("<PrefsData><langFolderName>English</langFolderName></PrefsData>"));
        String fresh = GameLanguage.withLanguage(null, "Japanese (日本語)");
        assertTrue(fresh.contains("<PrefsData>\n  <langFolderName>Japanese (日本語)</langFolderName>\n</PrefsData>"));
        String kept = GameLanguage.withLanguage("<PrefsData>\n  <uiScale>1.25</uiScale>\n</PrefsData>", "Korean (한국어)");
        assertTrue(kept.contains("<uiScale>1.25</uiScale>"));
        assertTrue(kept.contains("<langFolderName>Korean (한국어)</langFolderName>"));
        String empty = GameLanguage.withLanguage("<PrefsData><langFolderName></langFolderName></PrefsData>", "German (Deutsch)");
        assertEquals("<PrefsData><langFolderName>German (Deutsch)</langFolderName></PrefsData>", empty);
    }

    @Test public void tarPacksAreNamedWithoutTheirExtension() {
        assertEquals("Japanese", GameLanguage.keyOf("Japanese (日本語)"));
        assertEquals("SpanishLatin", GameLanguage.keyOf("SpanishLatin (Español(Latinoamérica))"));
        assertEquals("English", GameLanguage.keyOf("English"));
    }

    @Test public void gameLanguagesMapToTheLaunchers() {
        assertEquals("ru", GameLanguage.launcherTag("Russian (Русский)"));
        assertEquals("es", GameLanguage.launcherTag("SpanishLatin (Español(Latinoamérica))"));
        assertEquals("es", GameLanguage.launcherTag("Spanish (Español(Castellano))"));
        assertEquals("pt-BR", GameLanguage.launcherTag("PortugueseBrazilian (Português Brasileiro)"));
        assertEquals("zh-CN", GameLanguage.launcherTag("ChineseSimplified (简体中文)"));
        assertEquals("en", GameLanguage.launcherTag("English"));
        assertEquals("en", GameLanguage.launcherTag(null));
        assertEquals("de", GameLanguage.launcherTag("German (Deutsch)"));
        assertEquals("fr", GameLanguage.launcherTag("French (Français)"));
        assertEquals("ja", GameLanguage.launcherTag("Japanese (日本語)"));
        assertEquals("ko", GameLanguage.launcherTag("Korean (한국어)"));
        assertEquals("pl", GameLanguage.launcherTag("Polish (Polski)"));
        assertEquals("it", GameLanguage.launcherTag("Italian (Italiano)"));
        assertEquals("tr", GameLanguage.launcherTag("Turkish (Türkçe)"));
        assertEquals("uk", GameLanguage.launcherTag("Ukrainian (Українська)"));
        assertEquals("cs", GameLanguage.launcherTag("Czech (Čeština)"));
        assertEquals("zh-TW", GameLanguage.launcherTag("ChineseTraditional (繁體中文)"));
        assertEquals("sk", GameLanguage.launcherTag("Slovak (Slovenčina)"));
        assertEquals("hu", GameLanguage.launcherTag("Hungarian (Magyar)"));
        assertEquals("nl", GameLanguage.launcherTag("Dutch (Nederlands)"));
        assertEquals("sv", GameLanguage.launcherTag("Swedish (Svenska)"));
        assertEquals("nb", GameLanguage.launcherTag("Norwegian (Norsk)"));
        assertEquals("da", GameLanguage.launcherTag("Danish (Dansk)"));
        assertEquals("fi", GameLanguage.launcherTag("Finnish (Suomi)"));
        assertEquals("el", GameLanguage.launcherTag("Greek (Ελληνικά)"));
        assertEquals("ro", GameLanguage.launcherTag("Romanian (Română)"));
        assertEquals("ca", GameLanguage.launcherTag("Catalan (Català)"));
        assertEquals("et", GameLanguage.launcherTag("Estonian (Eesti)"));
        assertEquals("id", GameLanguage.launcherTag("Indonesian"));
        assertEquals("id", GameLanguage.launcherTag("Indonesian (Bahasa Indonesia)"));
        assertNull(GameLanguage.launcherTag("Vietnamese (Tiếng Việt)"));
        assertEquals("Russian (Русский)", GameLanguage.folderIn("<PrefsData><langFolderName>Russian (Русский)</langFolderName></PrefsData>"));
        assertNull(GameLanguage.folderIn("<PrefsData><langFolderName></langFolderName></PrefsData>"));
        assertNull(GameLanguage.folderIn(null));
    }

    @Test
    public void chineseScriptsAreTwoLanguages() {
        String simplified = GameLanguage.launcherLanguage(Locale.forLanguageTag(GameLanguage.launcherTag("ChineseSimplified (简体中文)")));
        String traditional = GameLanguage.launcherLanguage(Locale.forLanguageTag(GameLanguage.launcherTag("ChineseTraditional (繁體中文)")));
        assertEquals("zh-CN", simplified);
        assertEquals("zh-TW", traditional);
        assertEquals("zh-TW", GameLanguage.launcherLanguage(Locale.forLanguageTag("zh-Hant-HK")));
        assertEquals("zh-TW", GameLanguage.launcherLanguage(Locale.forLanguageTag("zh-HK")));
        assertEquals("zh-CN", GameLanguage.launcherLanguage(Locale.forLanguageTag("zh-Hans-TW")));
        assertEquals("zh-CN", GameLanguage.launcherLanguage(Locale.forLanguageTag("zh")));
        assertEquals("pt", GameLanguage.launcherLanguage(Locale.forLanguageTag("pt-BR")));
        assertEquals("es", GameLanguage.launcherLanguage(Locale.forLanguageTag("es-MX")));
    }

    private static final Locale INDONESIA = Locale.forLanguageTag("id-ID");

    @Test public void indonesianUnderBothOfItsCodes() {
        for (Locale l : new Locale[] { new Locale("in"), new Locale("id"), new Locale("in", "ID"), INDONESIA }) {
            assertEquals("id", GameLanguage.launcherLanguage(l));
            assertArrayEquals(new String[] { "Indonesian" }, GameLanguage.keys(l));
        }
    }

    /** RimWorld ships no Indonesian: its English isn't a pick then, but it is once a mod brings the language. */
    @Test public void aLanguageTheGameCannotLoad() {
        List<String> withMod = new java.util.ArrayList<>(GAME);
        withMod.add("Indonesian");
        assertTrue(GameLanguage.lacks(Arrays.asList(INDONESIA, Locale.US), GAME));
        assertTrue(GameLanguage.lacks(Arrays.asList(INDONESIA, Locale.GERMANY), GAME));
        assertFalse(GameLanguage.lacks(Arrays.asList(INDONESIA, Locale.US), withMod));
        assertEquals("Indonesian", GameLanguage.pick(Arrays.asList(INDONESIA, Locale.GERMANY), withMod));
        assertFalse(GameLanguage.lacks(Arrays.asList(Locale.GERMANY), GAME));
        assertFalse(GameLanguage.lacks(Arrays.asList(Locale.US), GAME));
        assertFalse(GameLanguage.lacks(Arrays.asList(Locale.forLanguageTag("vi-VN")), GAME));   // the launcher is in English too
        assertFalse(GameLanguage.lacks(Arrays.asList(INDONESIA), Arrays.asList()));              // no game to ask
    }

    @Test public void whatTheLastSyncSaid() {
        java.util.Properties old = new java.util.Properties();
        old.setProperty("game", "English");
        assertTrue(GameLanguage.lacked(old, Arrays.asList(INDONESIA)));       // written before the launcher had it
        assertFalse(GameLanguage.lacked(old, Arrays.asList(Locale.JAPAN)));   // English picked in the game
        old.setProperty("lacks", "false");
        assertFalse(GameLanguage.lacked(old, Arrays.asList(INDONESIA)));      // English picked in the game
        old.setProperty("lacks", "true");
        assertTrue(GameLanguage.lacked(old, Arrays.asList(INDONESIA)));
    }

    @Test public void aModsLanguageFolders() throws Exception {
        java.io.File mod = java.nio.file.Files.createTempDirectory("mod").toFile();
        assertTrue(new java.io.File(mod, "Languages/English").mkdirs());
        assertTrue(new java.io.File(mod, "Languages/Indonesian").mkdirs());
        assertTrue(new java.io.File(mod, "1.7/Languages/Indonesian").mkdirs());
        assertTrue(new java.io.File(mod, "Common/Languages/Thai").mkdirs());
        assertTrue(new java.io.File(mod, "Textures/UI").mkdirs());
        assertEquals(Arrays.asList("English", "Indonesian", "Thai"), GameLanguage.inMod(mod));
    }
}
