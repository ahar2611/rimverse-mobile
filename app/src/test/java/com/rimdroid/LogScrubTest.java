package com.rimdroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.Test;

public class LogScrubTest {
    @Test public void textLosesPersonalDetails() {
        String s = LogScrub.text("user SomePlayer id 76561198000000001 mail a.b@example.com token=abc123 done", "someplayer");
        assertEquals("user <account> id <steamid> mail <email> token=<removed> done", s);
    }

    @Test public void ordinaryLinesStay() {
        String s = "10:21 LOW_MEMORY (LMK) proc=com.rimverse.mobile:clr rss=3100000kB";
        assertEquals(s, LogScrub.text(s, null));
    }

    @Test public void binaryKeepsItsLength() {
        byte[] in = ("\u0001\u00ff\u0010name SomePlayer 76561198000000001\u0000\u0080end").getBytes(StandardCharsets.ISO_8859_1);
        byte[] out = LogScrub.binary(in, "someplayer");
        assertEquals(in.length, out.length);
        String s = new String(out, StandardCharsets.ISO_8859_1);
        assertFalse(s.contains("SomePlayer"));
        assertFalse(s.contains("7656119"));
        assertTrue(s.endsWith("\u0000\u0080end"));
        byte[] clean = {0, 1, (byte) 200, (byte) 255, 10};
        assertArrayEquals(clean, LogScrub.binary(clean, "someplayer"));
    }
}
