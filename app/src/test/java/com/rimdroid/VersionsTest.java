package com.rimdroid;

import static org.junit.Assert.*;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class VersionsTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void onlyVersionsBefore17AreTooOld() {
        assertTrue(Versions.tooOld("1.6.4633"));
        assertTrue(Versions.tooOld("1.5.4409"));
        assertTrue(Versions.tooOld("1.4"));
        assertFalse(Versions.tooOld("1.7"));
        assertFalse(Versions.tooOld("1.7.5028"));
        assertFalse(Versions.tooOld("1.8.1"));
        assertFalse(Versions.tooOld(null));
        assertFalse(Versions.tooOld(""));
        assertFalse(Versions.tooOld("unknown"));
        assertTrue(Versions.compare("1.7.5030", "1.7.5028") > 0);
        assertEquals(0, Versions.compare("1.7", "1.7.0"));
    }

    @Test
    public void readsTheVersionFile() {
        assertEquals("1.7.5028", Versions.parse("1.7.5028 rev893"));
        assertEquals("1.6.4633", Versions.parse("\n1.6.4633\r\n"));
        assertNull(Versions.parse(" \n"));
        assertNull(Versions.parse(null));
    }

    @Test
    public void theSameGameWhateverTheBuild() {
        assertTrue(Versions.sameMajor("1.7.5028", "1.7.5041"));
        assertTrue(Versions.sameMajor("1.7", "1.7.5041"));
        assertFalse(Versions.sameMajor("1.6.4633", "1.7.5041"));
        assertFalse(Versions.sameMajor("1", "1.7.5041"));
        assertFalse(Versions.sameMajor(null, "1.7.5041"));
        assertFalse(Versions.sameMajor("1.7.5041", null));
    }

    /** A zip with these files: name, text, name, text... */
    private File zip(String... files) throws IOException {
        File f = tmp.newFile();
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            for (int i = 0; i < files.length; i += 2) {
                z.putNextEntry(new ZipEntry(files[i]));
                z.write(files[i + 1].getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return f;
    }

    @Test
    public void tellsTheGameInsideAZip() throws IOException {
        assertEquals("1.6.4633", Versions.inZip(zip("RimWorldLinux", "", "Version.txt", "1.6.4633 rev1261")));
        assertEquals("1.7.5028", Versions.inZip(zip("Version.txt", "1.7.5028 rev893", "RimWorld.runtimeconfig.json", "{}")));
        // In a folder of its own, with a mod's version file and a second game further down.
        assertEquals("1.6.4871", Versions.inZip(zip("RimWorld/Mods/Some/About/Version.txt", "2.4.1",
                "RimWorld/old/game/RimWorldLinux", "", "RimWorld/old/game/Version.txt", "1.4.3901",
                "RimWorld/RimWorldLinux", "", "RimWorld/Version.txt", "1.6.4871 rev600")));
        // Not a game, one without its version, and not a zip: let through, the install checks them.
        assertNull(Versions.inZip(zip("Version.txt", "1.6.4633", "readme.txt", "")));
        assertNull(Versions.inZip(zip("RimWorldLinux", "")));
        assertNull(Versions.inZip(tmp.newFile()));
        assertNull(Versions.inZip(new File(tmp.getRoot(), "none.zip")));
    }
}
