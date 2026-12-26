package com.rimdroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

public class CloudPullTest {
    private static final byte[] ONE = {1, 2, 3}, SHA = {10, (byte) 200}, OTHER = {10, (byte) 201};
    private static final long WHEN = 1_700_000_000_000L;
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File dir;
    private CloudPull pull;

    @Before public void start() {
        dir = tmp.getRoot();
        pull = new CloudPull(dir);
    }

    private boolean stored(String name, byte[] raw, long when, byte[] sha) {
        try {
            pull.store(name, raw, when, sha);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Test public void aDownloadComesWholeWithItsTime() throws Exception {
        pull.listed(1);
        assertFalse(pull.whole());
        assertTrue(stored("Colony.rws", ONE, WHEN, SHA));
        File f = new File(dir, "Colony.rws");
        assertArrayEquals(ONE, Files.readAllBytes(f.toPath()));
        assertEquals(WHEN, f.lastModified());
        assertEquals("nothing else is left there", 1, dir.list().length);
        assertTrue(pull.whole());
    }

    @Test public void aFailedWriteLeavesNothing() throws Exception {
        // A folder with something in it can't be written over: the write itself works, the last step doesn't.
        assertTrue(new File(dir, "Colony.rws/x").mkdirs());
        pull.listed(1);
        assertFalse(stored("Colony.rws", ONE, WHEN, SHA));
        assertEquals("no part of it either", 1, dir.list().length);
        assertFalse(stored("No such folder/Colony.rws", ONE, WHEN, SHA));
        assertFalse(pull.whole());
        assertFalse("the cloud's may be the only good one", pull.mayReplace("Colony.rws", SHA));
    }

    @Test public void onlyAVersionThatWasSeenMayBeReplaced() {
        pull.same("Same.rws", SHA);
        assertTrue(stored("Newer here.rws", ONE, WHEN, SHA));
        assertTrue(pull.mayReplace("Same.rws", SHA));
        assertTrue(pull.mayReplace("Newer here.rws", SHA));
        assertFalse("changed up there since", pull.mayReplace("Newer here.rws", OTHER));
        assertFalse("never came down", pull.mayReplace("Failed.rws", SHA));
        assertFalse("never came down, and the cloud names no hash", pull.mayReplace("Failed.rws", null));
    }

    @Test public void anEmptyCloudIsWholeAndAPullThatNeverListedIsNot() {
        assertFalse(pull.whole());
        pull.listed(0);
        assertTrue(pull.whole());
    }

    @Test public void whatAnEarlierPullLeftIsGone() throws Exception {
        assertTrue(new File(dir, "Old.rws").createNewFile());
        assertTrue(new File(dir, "Cut off.rws.rdpart").createNewFile());
        pull.empty();
        assertEquals(0, dir.list().length);
    }
}
