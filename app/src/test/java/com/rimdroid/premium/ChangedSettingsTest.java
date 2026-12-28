package com.rimdroid.premium;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ChangedSettingsTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private static final ChangedSettings.Words ENGLISH = new ChangedSettings.Words(Collections.emptyMap(), "on", "off");

    /** The list the app ships. */
    private static List<ChangedSettings.Known> known() throws Exception {
        File f = new File("src/main/assets/mod-settings.json");
        if (!f.isFile()) f = new File("app/src/main/assets/mod-settings.json");
        return ChangedSettings.known(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    }

    /** As RimWorld writes it, with the byte order mark. */
    private static byte[] file(String settings) {
        return ("\uFEFF<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<SettingsBlock>\n\t<ModSettings Class=\"RimWorldMobileUI.MobileUiSettings\">\n"
                + settings + "\n\t</ModSettings>\n</SettingsBlock>").getBytes(StandardCharsets.UTF_8);
    }

    private static String read(String settings, ChangedSettings.Words w) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (ChangedSettings.One o : ChangedSettings.mod(known(), ChangedSettings.values(file(settings)), w))
            sb.append(o.label).append(": ").append(o.shown).append('|');
        return sb.toString();
    }

    @Test public void anUntouchedFileSaysNothing() throws Exception {
        // What the mod writes for a player who changed nothing: a value at its normal and empty lists.
        assertEquals("", read("<placementAid>1</placementAid><settingsVersion>5</settingsVersion><shownHints />"
                + "<pinnedBuilds><li>Wall</li></pinnedBuilds><supplyPins IsNull=\"True\" />", ENGLISH));
    }

    @Test public void theTwoChangedOnesAndNoMore() throws Exception {
        String settings = "<placementAid>1</placementAid><uiSize>2</uiSize><shrinkOversizedWindows>True</shrinkOversizedWindows>"
                + "<favoriteDesignatorKeys><li>secret</li></favoriteDesignatorKeys><lastOrderKey>abc</lastOrderKey>";
        assertEquals("UI size: Larger|Shrink tall pages instead: on|", read(settings, ENGLISH));
        assertEquals("[{\"name\":\"uiSize\",\"value\":2},{\"name\":\"shrinkOversizedWindows\",\"value\":true}]",
                ChangedSettings.json(ChangedSettings.mod(known(), ChangedSettings.values(file(settings)), ENGLISH)).toString());
    }

    @Test public void switchesWithTwoWordsAndNumbers() throws Exception {
        assertEquals("Long-press menu: Radial|Furthest zoom: 90.5|Placement aid: Off|",
                sorted(read("<radialLongPressMenu>True</radialLongPressMenu><maxCameraZoom>90.4999</maxCameraZoom><placementAid>0</placementAid>"
                        + "<minCameraZoom>4.5</minCameraZoom>", ENGLISH), "Long", "Furthest", "Placement"));
    }

    /** The mod's order may change; the test's doesn't. */
    private static String sorted(String line, String... order) {
        StringBuilder sb = new StringBuilder();
        for (String o : order) for (String part : line.split("\\|")) if (part.startsWith(o)) sb.append(part).append('|');
        assertEquals(line.length(), sb.length());
        return sb.toString();
    }

    @Test public void theTunerIsOneLine() throws Exception {
        String settings = "<tuneR>0.2</tuneR><tuneBlur>12</tuneBlur>";
        assertEquals("Look tuner: on|", read(settings, ENGLISH));
        assertEquals("[{\"name\":\"Look tuner\",\"value\":\"moved\"}]",
                ChangedSettings.json(ChangedSettings.mod(known(), ChangedSettings.values(file(settings)), ENGLISH)).toString());
    }

    @Test public void brokenValuesAreLeftOut() throws Exception {
        assertEquals("", read("<uiSize>big</uiSize><launcherBlur>maybe</launcherBlur><maxCameraZoom>NaN</maxCameraZoom>", ENGLISH));
    }

    @Test public void namesInThePlayersLanguage() throws Exception {
        Map<String, String> en = ChangedSettings.values("<LanguageData><A>UI size</A><B>Larger</B><C>Only English</C></LanguageData>".getBytes(StandardCharsets.UTF_8));
        Map<String, String> de = ChangedSettings.values("<LanguageData><A>UI-Größe</A><B>Größer</B></LanguageData>".getBytes(StandardCharsets.UTF_8));
        ChangedSettings.Words w = new ChangedSettings.Words(ChangedSettings.pairs(en, de), "An", "Aus");
        assertEquals("UI-Größe: Größer|Shrink tall pages instead: An|",
                read("<uiSize>2</uiSize><shrinkOversizedWindows>True</shrinkOversizedWindows>", w));
    }

    @Test public void theNewestFileCounts() throws Exception {
        File config = tmp.newFolder("Config");
        assertNull(ChangedSettings.file(config));
        File old = new File(config, "Mod_1234567_MobileUiMod.xml"), now = new File(config, "Mod_RimWorldMobileUI_MobileUiMod.xml");
        assertTrue(old.createNewFile() && now.createNewFile() && new File(config, "Mod_Other_OtherMod.xml").createNewFile());
        assertTrue(old.setLastModified(1_000_000L) && now.setLastModified(2_000_000L));
        assertEquals(now, ChangedSettings.file(config));
    }

    @Test public void theListIsWhole() throws Exception {
        Map<String, String> names = new HashMap<>();
        for (ChangedSettings.Known k : known()) {
            assertNotNull(k.normal);
            assertNull(k.name, names.put(k.name, k.label));
            assertEquals(k.name, ChangedSettings.plain(k.name));
        }
        assertTrue(names.size() >= 134);
        assertArrayEquals(new String[] { "Shrink tall pages instead", "UI size" },
                new String[] { names.get("shrinkOversizedWindows"), names.get("uiSize") });
    }

    @Test public void launcherNamesFitTheService() {
        assertEquals("Gear and health details", ChangedSettings.plain("Gear & health details"));
        assertEquals("140 %", ChangedSettings.plain("140 %"));
        assertEquals(40, ChangedSettings.plain("abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxyz").length());
    }

    @Test public void sharpnessIsNamedOnlyWhenThePlayerPickedAnotherSize() {
        assertEquals("100 %", ChangedSettings.drawnAt(true, 100, 85));
        assertEquals("72 %", ChangedSettings.drawnAt(true, 72, 85));   // an old number on a strong phone
        assertNull(ChangedSettings.drawnAt(false, 85, 85));
        assertNull(ChangedSettings.drawnAt(true, 72, 72));
    }
}
