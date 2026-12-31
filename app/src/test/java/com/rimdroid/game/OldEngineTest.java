package com.rimdroid.game;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The app opens without the libraries of RimWorld 1.5 and 1.6: only their own game screen loads them. */
public class OldEngineTest {
    private static TreeSet<String> filesWith(String text) throws Exception {
        List<Path> all;
        try (Stream<Path> s = Files.walk(Paths.get("src/main/java"))) {
            all = s.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
        }
        TreeSet<String> found = new TreeSet<>();
        for (Path p : all) if (new String(Files.readAllBytes(p), StandardCharsets.UTF_8).contains(text)) found.add(p.getFileName().toString());
        return found;
    }

    @Test public void onlyTheirGameScreenLoadsThem() throws Exception {
        assertEquals("[OldEngine.java]", filesWith("loadLibrary(\"rimdroid\")").toString());
        assertEquals("[OldEngine.java]", filesWith("loadLibrary(\"rimdroidlinker\")").toString());
        assertEquals("[GameActivity.java, GameLauncher.java]", filesWith("OldEngine.load()").toString());
    }

    /** The library's constructor called into the linker at every load; now it waits until it is asked. */
    @Test public void theLinkerIsLeftAloneUntilAsked() throws Exception {
        String s = new String(Files.readAllBytes(Paths.get("src/main/cpp/liblinkernsbypass/android_linker_ns.cpp")), StandardCharsets.UTF_8);
        assertEquals(-1, s.indexOf("__attribute__((constructor))"));
    }
}
