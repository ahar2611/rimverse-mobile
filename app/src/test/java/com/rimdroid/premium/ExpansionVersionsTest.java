package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.Map;

import org.junit.Test;

public class ExpansionVersionsTest {
    private static File expansion(File data, String name) throws Exception {
        File about = new File(data, name + "/About/About.xml");
        about.getParentFile().mkdirs();
        Files.write(about.toPath(), "<ModMetaData/>".getBytes());
        return about;
    }

    @Test
    public void baselineThenChangedOnly() throws Exception {
        File data = Files.createTempDirectory("rv-data").toFile();
        expansion(data, "Royalty");
        File bio = expansion(data, "Biotech");
        assertNull(ExpansionVersions.get(data, "Royalty"));
        ExpansionVersions.baseline(data, "1.7.5028");
        assertEquals("1.7.5028", ExpansionVersions.get(data, "Royalty"));
        assertNull(ExpansionVersions.get(data, "Odyssey"));   // not installed: no mark

        Map<String, String> before = ExpansionVersions.snapshot(data);
        Files.write(bio.toPath(), "<ModMetaData>new</ModMetaData>".getBytes());   // replaced by an update
        expansion(data, "Odyssey");                                                  // newly added
        ExpansionVersions.markChanged(data, before, "1.8.5200");
        assertEquals("1.7.5028", ExpansionVersions.get(data, "Royalty"));
        assertEquals("1.8.5200", ExpansionVersions.get(data, "Biotech"));
        assertEquals("1.8.5200", ExpansionVersions.get(data, "Odyssey"));
    }

    @Test
    public void outOfDateByVersionLine() {
        assertTrue(ExpansionVersions.outOfDate("1.7.5028", "1.8.5200"));
        assertFalse(ExpansionVersions.outOfDate("1.7.5028", "1.7.5041"));
        assertFalse(ExpansionVersions.outOfDate(null, "1.8"));
        assertEquals("1.7", ExpansionVersions.minor("1.7.5028"));
    }
}
