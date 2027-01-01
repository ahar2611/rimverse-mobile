package com.rimdroid.game;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** RimUnity only takes files that have the sums it was built with; the launcher changes the DLLs (RimUnityFiles). */
public class RimUnityFilesTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final String NAME = "36B3DAA75864A912BF31E73C3D667B63778431554B2C2F3569E878C94B8EEA7F";   // another 64 digits, in the loader's own name

    private File root() { return new File(folder.getRoot(), "Mods/3624805128/1.7/RU"); }
    private File loader() { return new File(root(), "Assemblies/RimUnity.Embedded.dll"); }
    private File runtime(String n) { return new File(root(), "RimUnityRuntime/" + n); }

    private static void put(File f, byte[] b) throws IOException {
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), b);
    }

    private static byte[] read(File f) throws IOException { return Files.readAllBytes(f.toPath()); }

    private static String sum(byte[] b) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) sb.append(String.format(Locale.ROOT, "%02X", x));
        return sb.toString();
    }

    private static byte[] loaderWith(String... sums) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(64);   // a name's length is one byte, not four
        out.write(NAME.getBytes(StandardCharsets.US_ASCII));
        for (String s : sums) {
            out.write(new byte[] { 7, 9, 64, 0, 0, 0 });
            out.write(s.getBytes(StandardCharsets.US_ASCII));
        }
        out.write(new byte[] { 1, 2, 3 });
        return out.toByteArray();
    }

    /** As the mod comes: every sum is right. */
    private void mod() throws Exception {
        byte[] core = { 1, 2, 3 }, shader = { 4, 5 };
        put(runtime("Assemblies/RimUnity.Core.dll"), core);
        put(runtime("Shaders/a.glsl"), shader);
        byte[] list = ("{\"version\":\"0.1.29\",\"note\":\"é\",\"files\":{\"Assemblies/RimUnity.Core.dll\":\"" + sum(core) + "\", \"Shaders/a.glsl\":\"" + sum(shader) + "\"}}").getBytes(StandardCharsets.UTF_8);
        put(runtime("runtime.json"), list);
        put(loader(), loaderWith(sum(list)));
    }

    private void isRight() throws Exception {
        String list = new String(read(runtime("runtime.json")), StandardCharsets.UTF_8);
        assertTrue(list, list.contains("\"Assemblies/RimUnity.Core.dll\":\"" + sum(read(runtime("Assemblies/RimUnity.Core.dll"))) + "\""));
        assertTrue(list, list.contains("\"Shaders/a.glsl\":\"" + sum(read(runtime("Shaders/a.glsl"))) + "\"") && list.contains("é"));
        assertArrayEquals(loaderWith(sum(read(runtime("runtime.json")))), read(loader()));
    }

    @Test public void asItComesNothingIsWritten() throws Exception {
        mod();
        isRight();
        assertFalse(RimUnityFiles.reseal(loader()));
    }

    @Test public void aChangedDllGetsItsNewSum() throws Exception {
        mod();
        put(runtime("Assemblies/RimUnity.Core.dll"), new byte[] { 9, 9, 9, 9 });
        assertTrue(RimUnityFiles.reseal(loader()));
        isRight();
        assertFalse("once is enough", RimUnityFiles.reseal(loader()));
    }

    @Test public void aStartThatEndedBetweenTheTwoIsMended() throws Exception {
        mod();
        byte[] before = read(loader());
        put(runtime("Assemblies/RimUnity.Core.dll"), new byte[] { 9, 9, 9, 9 });
        RimUnityFiles.reseal(loader());
        put(loader(), before);
        assertTrue(RimUnityFiles.reseal(loader()));
        isRight();
    }

    @Test public void anotherLoaderStaysAsItCame() throws Exception {
        mod();
        put(runtime("Assemblies/RimUnity.Core.dll"), new byte[] { 9 });
        byte[] list = read(runtime("runtime.json"));
        for (byte[] dll : new byte[][] { loaderWith(), loaderWith(NAME, NAME), { 64, 0, 0, 0, 'A' }, {} }) {
            put(loader(), dll);
            assertFalse(RimUnityFiles.reseal(loader()));
            assertArrayEquals(dll, read(loader()));
            assertArrayEquals(list, read(runtime("runtime.json")));
        }
    }

    @Test public void aFileOutsideIsNotRead() throws Exception {
        mod();
        put(new File(root(), "Assemblies/Other.dll"), new byte[] { 1 });
        byte[] list = ("{\"files\":{\"../Assemblies/Other.dll\":\"" + NAME + "\"}}").getBytes(StandardCharsets.UTF_8);
        put(runtime("runtime.json"), list);
        put(loader(), loaderWith(sum(list)));
        assertFalse(RimUnityFiles.reseal(loader()));
    }

    @Test public void onlyWhatIsNewIsLookedAt() throws Exception {
        mod();
        put(new File(root(), "Assemblies/X.rimunity"), new byte[] { 1 });
        List<File> all = new ArrayList<>();
        DotnetEngine.assemblies(folder.getRoot(), all);
        List<String> names = new ArrayList<>();
        for (File f : all) names.add(f.getName());
        names.sort(null);
        assertEquals(Arrays.asList("RimUnity.Core.dll", "RimUnity.Embedded.dll", "X.rimunity"), names);

        File notes = new File(folder.getRoot(), CheckedFiles.NAME);
        CheckedFiles.Stamp stamp = f -> f.isFile() ? f.length() + "" : null;
        CheckedFiles first = new CheckedFiles(notes, "1", stamp);
        put(runtime("Assemblies/RimUnity.Core.dll"), new byte[] { 9, 9, 9, 9 });
        RimUnityFiles.reseal(all, all, first);
        isRight();
        first.save();

        byte[] old = loaderWith(NAME);   // not looked at again while nothing is new
        put(loader(), old);
        RimUnityFiles.reseal(all, new ArrayList<>(), new CheckedFiles(notes, "1", stamp));
        assertArrayEquals(old, read(loader()));
        RimUnityFiles.reseal(all, Arrays.asList(runtime("Assemblies/RimUnity.Core.dll")), new CheckedFiles(notes, "1", stamp));
        isRight();
    }
}
