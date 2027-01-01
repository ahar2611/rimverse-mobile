package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Rimverse Test only: puts the app back to how it was before its first check, so that a second check in the
 * same lab run begins like a new install, without the game, the caches or the settings the one before left.
 */
final class FreshApp {
    private FreshApp() {}

    static void remember(Context c, File keep) throws IOException {
        delete(keep);
        remember(c.getFilesDir(), new File(keep, "files"), keep.getParentFile());
        remember(c.getCacheDir(), new File(keep, "cache"), null);
        HashMap<String, HashMap<String, Object>> all = new HashMap<>();
        for (String n : settings(c)) all.put(n, new HashMap<>(c.getSharedPreferences(n, 0).getAll()));
        try (ObjectOutputStream o = new ObjectOutputStream(Files.newOutputStream(new File(keep, "settings").toPath()))) {
            o.writeObject(all);
        }
    }

    /** {@code game}: the unpacked game, left as it is for {@link #onlyGame}. */
    @SuppressWarnings("unchecked")
    static void restore(Context c, File keep, File game) throws IOException {
        restore(c.getFilesDir(), new File(keep, "files"), Set.of(keep.getParentFile(), game));
        restore(c.getCacheDir(), new File(keep, "cache"), Set.of());
        HashMap<String, HashMap<String, Object>> all;
        try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(new File(keep, "settings").toPath()))) {
            all = (HashMap<String, HashMap<String, Object>>) in.readObject();
        } catch (ClassNotFoundException e) {
            throw new IOException(e);
        }
        Set<String> names = settings(c);
        names.addAll(all.keySet());
        for (String n : names) {
            SharedPreferences p = c.getSharedPreferences(n, 0);
            // The game's process wrote the file too. This one doesn't know that, and only writes when it sees a change.
            p.edit().putLong("fresh", System.nanoTime()).commit();
            SharedPreferences.Editor e = p.edit().clear();
            Map<String, Object> was = all.get(n);
            if (was != null) for (Map.Entry<String, Object> v : was.entrySet()) put(e, v.getKey(), v.getValue());
            if (!e.commit()) throw new IOException("settings not written: " + n);
        }
    }

    @SuppressWarnings("unchecked")
    private static void put(SharedPreferences.Editor e, String k, Object v) {
        if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
        else if (v instanceof Integer) e.putInt(k, (Integer) v);
        else if (v instanceof Long) e.putLong(k, (Long) v);
        else if (v instanceof Float) e.putFloat(k, (Float) v);
        else if (v instanceof String) e.putString(k, (String) v);
        else if (v instanceof Set) e.putStringSet(k, new HashSet<>((Set<String>) v));
    }

    private static Set<String> settings(Context c) {
        Set<String> out = new HashSet<>();
        String[] all = new File(c.getDataDir(), "shared_prefs").list();
        if (all != null) for (String n : all) if (n.endsWith(".xml")) out.add(n.substring(0, n.length() - 4));
        return out;
    }

    /** A copy of all that is in {@code from}, but for {@code not}. */
    static void remember(File from, File to, File not) throws IOException {
        Files.createDirectories(to.toPath());
        File[] all = from.listFiles();
        if (all != null) for (File f : all) {
            if (f.equals(not)) continue;
            File copy = new File(to, f.getName());
            if (isFolder(f)) remember(f, copy, not);
            else try {
                Files.copy(f.toPath(), copy.toPath(), StandardCopyOption.COPY_ATTRIBUTES, java.nio.file.LinkOption.NOFOLLOW_LINKS);
            } catch (java.nio.file.NoSuchFileException e) {
                // the app is starting meanwhile and took its own temporary file away
            }
        }
    }

    /** Everything new goes, everything changed or gone comes back. */
    static void restore(File to, File from, Set<File> not) throws IOException {
        File[] now = to.listFiles();
        if (now != null) for (File f : now) {
            if (not.contains(f)) continue;
            File was = new File(from, f.getName());
            if (holds(f, not)) {
                restore(f, was, not);
                continue;
            }
            if (!Files.exists(was.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) || isFolder(was) != isFolder(f)) delete(f);
        }
        File[] was = from.listFiles();
        if (was != null) for (File f : was) {
            File there = new File(to, f.getName());
            if (isFolder(f)) {
                Files.createDirectories(there.toPath());
                restore(there, f, not);
            } else Files.copy(f.toPath(), there.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.COPY_ATTRIBUTES, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        }
    }

    private static boolean holds(File folder, Set<File> files) {
        for (File f : files) if (f.getPath().startsWith(folder.getPath() + File.separator)) return true;
        return false;
    }

    /** Takes everything out of the game's folder that isn't one of {@code keep} (names below the folder): what the check before
     *  added, kept or linked. What it changed has another date now, so unpacking writes it again. */
    static void onlyGame(File folder, String name, Set<String> keep) throws IOException {
        File[] all = folder.listFiles();
        if (all != null) for (File f : all) {
            String n = name + f.getName();
            if (isFolder(f)) {
                onlyGame(f, n + "/", keep);
                String[] left = f.list();
                if (left != null && left.length == 0) delete(f);
            } else if (!keep.contains(n) || Files.isSymbolicLink(f.toPath())) delete(f);
        }
    }

    /** Never follows a link out of the folder. */
    static void delete(File f) throws IOException {
        if (isFolder(f)) {
            File[] all = f.listFiles();
            if (all != null) for (File x : all) delete(x);
        }
        Files.deleteIfExists(f.toPath());
    }

    private static boolean isFolder(File f) {
        return Files.isDirectory(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS);
    }
}
