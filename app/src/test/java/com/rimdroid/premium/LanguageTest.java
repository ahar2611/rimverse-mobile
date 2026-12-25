package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Locale;

public class LanguageTest {
    private static String row(String tag) {
        return Language.TAGS[Language.indexOf(Locale.forLanguageTag(tag))];
    }

    @Test
    public void chineseGoesByScript() {
        assertEquals("zh-CN", row("zh-CN"));
        assertEquals("zh-CN", row("zh-Hans-SG"));
        assertEquals("zh-CN", row("zh"));
        assertEquals("zh-TW", row("zh-TW"));
        assertEquals("zh-TW", row("zh-Hant"));
        assertEquals("zh-TW", row("zh-HK"));
        assertEquals("zh-CN", row("zh-Hans-HK"));
    }

    @Test
    public void othersGoByLanguage() {
        assertEquals("pt-BR", row("pt-PT"));
        assertEquals("de", row("de-AT"));
        assertEquals("", row("xx"));
    }

    @Test
    public void indonesianUnderBothOfItsCodes() {
        for (Locale l : new Locale[] {new Locale("in"), new Locale("id"), Locale.forLanguageTag("id-ID")})
            assertEquals("id", Language.TAGS[Language.indexOf(l)]);
    }
}
