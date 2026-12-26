package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** What the launcher accepts as RimWorld's Indonesian translation. */
public class LanguagePackTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static final String ABOUT = "<ModMetaData>\n  <name>Pack</name>\n  <packageId>Alkirhmdni.RimWorld.IndonesianLanguagePack</packageId>\n</ModMetaData>";

    private File zip(String... namesAndTexts) throws Exception {
        File f = tmp.newFile();
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            for (int i = 0; i < namesAndTexts.length; i += 2) {
                z.putNextEntry(new ZipEntry(namesAndTexts[i]));
                z.write(namesAndTexts[i + 1].getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return f;
    }

    @Test public void readsTheReleaseFromTheAddress() {
        String base = "https://github.com/Ludeon/RimWorld-Indonesian/releases/download/", file = "/RimWorld-Indonesian-Language-Pack.zip";
        assertEquals("v1.7.13", LanguagePack.releaseIn(base + "v1.7.13" + file));
        assertNull(LanguagePack.releaseIn(null));
        assertNull(LanguagePack.releaseIn(base + file.substring(1)));
        assertNull(LanguagePack.releaseIn(base + "v1/../../x" + file));
        assertNull(LanguagePack.releaseIn("https://example.com/download/v1.7.13" + file));
        assertNull(LanguagePack.releaseIn("https://github.com/login"));
    }

    @Test public void takesThePack() throws Exception {
        assertTrue(LanguagePack.textOnly(zip("Pack/", "", "Pack/About/About.xml", ABOUT, "Pack/README-ID.txt", "x",
                "Pack/Languages/Indonesian/LanguageInfo.xml", "<LanguageInfo/>", "Pack/Languages/Indonesian/LangIcon.png", "x",
                "Pack/Languages/Indonesian/Strings/Names/a.txt", "x")));
    }

    @Test public void refusesEverythingElse() throws Exception {
        assertFalse("code", LanguagePack.textOnly(zip("Pack/About/About.xml", ABOUT, "Pack/Assemblies/x.dll", "x")));
        assertFalse("code among the words", LanguagePack.textOnly(zip("Pack/About/About.xml", ABOUT, "Pack/Languages/x.dll", "x")));
        assertFalse("game rules", LanguagePack.textOnly(zip("Pack/About/About.xml", ABOUT, "Pack/Defs/x.xml", "x")));
        assertFalse("patches", LanguagePack.textOnly(zip("Pack/About/About.xml", ABOUT, "Pack/1.7/Patches/x.xml", "x")));
        assertFalse("another mod", LanguagePack.textOnly(zip("Pack/About/About.xml", ABOUT.replace("Alki", "Other"))));
        assertFalse("a second mod", LanguagePack.textOnly(zip("Pack/About/About.xml", ABOUT, "Other/About/About.xml", ABOUT)));
        assertFalse("no mod", LanguagePack.textOnly(zip("Pack/Languages/Indonesian/LanguageInfo.xml", "x")));
        File broken = tmp.newFile();
        assertFalse("no zip", LanguagePack.textOnly(broken));
    }
}
