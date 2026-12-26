package com.rimdroid;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What one pull from Steam Cloud really brought, and so which versions up there may be replaced. A save whose
 * download failed (full storage, lost connection) must leave nothing here that looks like a save, and its version
 * in the cloud must stay: it may be the only good one. No Steam and no Android in here.
 */
public final class CloudPull {
    private final File dir;
    /** Name to the SHA-1 the cloud gave for the version that is here now, downloaded whole or the same already. */
    private final Map<String, String> here = new ConcurrentHashMap<>();
    private volatile int listed = -1;

    /** @param dir where the downloads go, emptied before a pull */
    CloudPull(File dir) { this.dir = dir; }

    /** Nothing of an earlier pull may be taken for this one's. */
    void empty() {
        File[] old = dir.listFiles();
        //noinspection ResultOfMethodCallIgnored
        if (old != null) for (File f : old) f.delete();
    }

    /** How many saves the cloud has: the pull is whole once each of them is here. */
    void listed(int saves) { listed = saves; }

    void same(String name, byte[] cloudSha) { here.put(name, hex(cloudSha)); }

    /** Writes one download whole or not at all: it gets its name only once every byte is on the disk. */
    void store(String name, byte[] raw, long when, byte[] cloudSha) throws IOException {
        File part = new File(dir, name + ".rdpart");
        try {
            try (FileOutputStream os = new FileOutputStream(part)) { os.write(raw); }
            if (part.length() != raw.length) throw new IOException("cut off");
            // The cloud's own time goes along: which version is newer is decided by it.
            if (when > 0 && !part.setLastModified(when)) throw new IOException("can't be dated");
            if (!part.renameTo(new File(dir, name))) throw new IOException("can't be put in place");
            here.put(name, hex(cloudSha));
        } finally {
            //noinspection ResultOfMethodCallIgnored
            part.delete();   // still there only when something went wrong
        }
    }

    /** Every save the cloud listed is here. */
    public boolean whole() { return listed >= 0 && here.size() >= listed; }

    /** Whether the version that is in the cloud now is the one this pull has seen: only that one may be replaced. */
    boolean mayReplace(String name, byte[] cloudSha) { return hex(cloudSha).equals(here.get(name)); }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        if (b != null) for (byte x : b) s.append(String.format(java.util.Locale.ROOT, "%02x", x));
        return s.toString();
    }
}
