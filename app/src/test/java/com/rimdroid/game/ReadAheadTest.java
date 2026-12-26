package com.rimdroid.game;

import static org.junit.Assert.assertEquals;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

public class ReadAheadTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private void file(String path) throws Exception {
        File f = new File(tmp.getRoot(), path);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), "x".getBytes());
    }

    private static String names(List<File> files) {
        List<String> n = new ArrayList<>();
        for (File f : files) n.add(f.getName());
        java.util.Collections.sort(n);
        return String.join(" ", n);
    }

    @Test public void codeAndDefinitionsOfEveryVersionFolderButNoPicturesOrSources() throws Exception {
        file("About/About.xml");
        file("1.7/Assemblies/Mod.dll");
        file("1.7/Defs/Things/Guns.xml");
        file("Common/Patches/Patch.xml");
        file("Common/Textures/Gun.png");
        file("Common/Textures/Atlas.xml");
        file("Languages/German/Keyed/Mod.xml");
        file("Source/obj/Mod.dll");
        file("readme.md");
        List<File> code = new ArrayList<>(), defs = new ArrayList<>();
        ReadAhead.collect(tmp.getRoot(), code, defs);
        assertEquals("Mod.dll", names(code));
        assertEquals("About.xml Guns.xml Patch.xml", names(defs));
    }
}
