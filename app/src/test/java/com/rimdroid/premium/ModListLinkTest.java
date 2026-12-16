package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.rimdroid.mods.ModList;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;
import org.junit.Test;

/** L13: the shared mod list link, in the format the website's /m page reads too. */
public class ModListLinkTest {

    private static List<ModListLink.Entry> sample() {
        return Arrays.asList(new ModListLink.Entry(2009463077L, "Harmony-like"),
                new ModListLink.Entry(867467808L, "Camera+"),
                new ModListLink.Entry(0, "My Local Mod"),
                new ModListLink.Entry(730936602L, "Achtung!"));
    }

    @Test public void roundTripKeepsOrderIdsAndLocalNames() {
        String link = ModListLink.link(sample());
        assertTrue(link, link.startsWith("https://rimverse-mobile.vercel.app/m#1."));
        List<ModListLink.Entry> back = ModListLink.parse(link);
        assertEquals("[2009463077, 867467808, ~My Local Mod, 730936602]", String.valueOf(back));
    }

    @Test public void readsTheQueryFormTheBareCodeAndAMessage() {
        String code = ModListLink.code(sample());
        String q = "https://rimverse-mobile.vercel.app/m?d=" + code;
        assertEquals(4, ModListLink.parse(q).size());
        assertEquals(4, ModListLink.parse(code).size());
        assertEquals(4, ModListLink.parse("My Rimverse mod list (4 mods)\n" + ModListLink.SITE + "#" + code).size());
    }

    /** Exactly the website's recipe: raw DEFLATE (nowrap), base64url, no padding, "1." in front. */
    @Test public void readsTheWebsiteRecipe() {
        byte[] in = "867467808\n~Some Local\n730936602".getBytes(StandardCharsets.UTF_8);
        Deflater d = new Deflater(9, true);
        d.setInput(in);
        d.finish();
        byte[] buf = new byte[256];
        int n = d.deflate(buf);
        d.end();
        String code = "1." + Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(buf, n));
        assertEquals("[867467808, ~Some Local, 730936602]", String.valueOf(ModListLink.parse(code)));
    }

    @Test public void nonsenseAndCutOffLinksDoNotRead() {
        assertNull(ModListLink.parse(null));
        assertNull(ModListLink.parse("https://rimverse-mobile.vercel.app/m"));
        assertNull(ModListLink.parse("hello"));
        String code = ModListLink.code(sample());
        assertNull(ModListLink.parse(code.substring(0, 6)));
    }

    @Test public void fiftyModsFitInADiscordMessage() {
        List<ModListLink.Entry> many = new ArrayList<>();
        for (int i = 0; i < 60; i++) many.add(new ModListLink.Entry(2000000000L + i * 7919L * 13, ""));
        assertTrue(ModListLink.link(many).length() < 1500);
    }

    @Test public void sharedModsGoAfterCoreDlcsAndHarmonyOthersStayOnAfter() {
        Map<String, ModList.Mod> byId = new HashMap<>();
        List<String> current = Arrays.asList("brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty",
                "mine.one", "shared.b", "ahar2611.rimworldmobileui");
        List<String> shared = Arrays.asList("shared.a", "shared.b");
        assertEquals(Arrays.asList("brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty",
                "shared.a", "shared.b", "mine.one", "ahar2611.rimworldmobileui"),
                ModListLink.order(current, shared, byId));
    }
}
