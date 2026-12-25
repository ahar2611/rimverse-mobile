package com.rimdroid;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class SteamClientsTest {

    /** A connection made anywhere else would have no "BC" provider: a download fails when it saves its manifest. */
    @Test
    public void everySteamConnectionIsMadeInOnePlace() throws IOException {
        try (Stream<Path> files = Files.walk(Paths.get("src/main/java"))) {
            List<String> with = files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> read(p).contains("new SteamClient("))
                    .map(p -> p.getFileName().toString()).collect(Collectors.toList());
            assertEquals(java.util.Collections.singletonList("SteamClients.java"), with);
        }
    }

    private static String read(Path p) {
        try {
            return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
