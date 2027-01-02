package com.rimdroid.premium;

import com.rimdroid.GogInstallerExtractor;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * What a file picked as the game really is, told by its first bytes and the names inside it, so the setup page
 * can say what to pick instead (idea D24). {@link #GAME} means "nothing speaks against it": the installer decides.
 * No Android here: unit-tested.
 */
enum GameFileKind {
    GAME(""),
    WINDOWS("windows"), MAC("mac"),
    /** One of Ludeon's expansions without the game. */
    EXPANSION("expansion"),
    MOD("mod"),
    /** RAR, 7z, TAR and the like. */
    PACKED("packed"),
    /** A zip with nothing but another packed file in it. */
    INSIDE("inside"),
    /** The website's page, saved in place of the file. */
    PAGE("page"),
    PASSWORD("password"),
    /** The game's folders without its program. */
    PARTS("parts"),
    DAMAGED("damaged"),
    SAVE("save"), APP("app"),
    OTHER("other");

    /** The one word for the setup report. */
    final String word;

    GameFileKind(String word) { this.word = word; }

    static GameFileKind of(String word) {
        for (GameFileKind k : values()) if (k.word.equals(word)) return k;
        return OTHER;
    }

    static GameFileKind look(File file) {
        byte[] head = head(file);
        GameFileKind sure = early(head, head.length);
        if (sure != null) return sure;
        if (head.length == 0 || allZero(head)) return DAMAGED;
        if (starts(head, "MZ")) return opens(file) && inZip(file) == GAME ? GAME : WINDOWS;   // a zip that unpacks itself, or an installer
        if (diskImage(file)) return MAC;
        if (starts(head, "#!")) return GogInstallerExtractor.looksLikeGogBundle(file) ? installer(file) : OTHER;
        if (!starts(head, "PK")) return opens(file) ? inZip(file) : OTHER;
        return inZip(file);
    }

    /** Told by the file's first bytes alone, so nobody waits until gigabytes are copied; null = look inside. */
    static GameFileKind early(byte[] buf, int n) {
        byte[] head = java.util.Arrays.copyOf(buf, Math.min(n, 4096));
        if (starts(head, "idska32")) return WINDOWS;   // one of an installer's .bin parts
        if (starts(head, "xar!")) return MAC;
        if (packed(head)) return PACKED;
        String text = new String(head, StandardCharsets.UTF_8).replace("\uFEFF", "").trim().toLowerCase(Locale.ROOT);
        if (text.startsWith("<!doctype html") || text.startsWith("<html")) return PAGE;
        return text.startsWith("<") && text.contains("<savegame>") ? SAVE : null;
    }

    /** GOG's Linux installer: the game, one of its expansions, or another game. */
    private static GameFileKind installer(File sh) {
        try {
            GogInstallerExtractor.Holds h = GogInstallerExtractor.holds(sh);
            return h == GogInstallerExtractor.Holds.EXPANSION ? EXPANSION : h == GogInstallerExtractor.Holds.OTHER ? OTHER : GAME;
        } catch (IOException e) {
            return DAMAGED;
        }
    }

    private static final Pattern ABOUT = Pattern.compile("(?:^|/)About/About\\.xml$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PACKAGE = Pattern.compile("<packageId>\\s*([^<\\s]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ARCHIVE = Pattern.compile(".*\\.(zip|rar|7z|tar|gz|tgz|xz|txz|bz2|zst)$");
    /** Never empty in a whole game: packed again from a damaged zip, it can be (a player's phone, beta 8). */
    private static final Pattern NEEDED = Pattern.compile("(?:^|/)(?:RimWorld\\.dll|Assembly-CSharp\\.dll|Data/[^/]+/About/About\\.xml)$");
    private static final Pattern WINDOWS_GAME = Pattern.compile(".*(^|/)(rimworldwin[^/]*|setup_[^/]*\\.exe|setup_[^/]*\\.bin|unityplayer\\.dll)(/.*)?$");

    private static GameFileKind inZip(File file) {
        if (GogInstallerExtractor.looksLikeGogBundle(file)) return GAME;
        if (locked(file)) return PASSWORD;
        try (ZipFile z = new ZipFile(file)) {
            boolean game = false, empty = false, windows = false, mac = false, program = false, core = false, ours = false, mod = false, save = false, app = false, archive = false;
            int files = 0;
            for (Enumeration<? extends ZipEntry> all = z.entries(); all.hasMoreElements(); ) {
                ZipEntry e = all.nextElement();
                if (e.isDirectory()) continue;
                String name = e.getName().replace('\\', '/');   // Windows PowerShell packs folders with these
                String base = name.substring(name.lastIndexOf('/') + 1), low = name.toLowerCase(Locale.ROOT);
                if (low.startsWith("__macosx/") || base.equals(".DS_Store")) continue;
                if (base.equals("RimWorldLinux") || base.equals("RimWorld.runtimeconfig.json")) game = true;
                if (e.getSize() == 0 && NEEDED.matcher(name).find()) empty = true;
                if (game) continue;
                files++;
                if (WINDOWS_GAME.matcher(low).matches()) windows = true;
                else if (low.endsWith(".exe") || low.endsWith(".msi")) program = true;
                if (low.contains(".app/contents/") || low.endsWith(".dmg") || low.endsWith(".pkg")) mac = true;
                if (low.endsWith(".rws")) save = true;
                if (low.equals("androidmanifest.xml")) app = true;
                if (ARCHIVE.matcher(low).matches()) archive = true;
                if (ABOUT.matcher(name).find()) {
                    String id = packageId(z, e);
                    if (id.equals("ludeon.rimworld")) core = true;
                    else if (id.startsWith("ludeon.rimworld.")) ours = true;
                    else mod = true;
                }
            }
            if (game) return empty ? DAMAGED : GAME;
            if (files == 0) return OTHER;
            if (windows) return WINDOWS;
            if (mac) return MAC;
            if (core) return PARTS;
            if (mod) return MOD;
            if (ours) return EXPANSION;
            if (app) return APP;
            if (program) return WINDOWS;
            if (save) return SAVE;
            return archive && files <= 10 ? INSIDE : OTHER;
        } catch (IOException | RuntimeException e) {
            return DAMAGED;
        }
    }

    private static String packageId(ZipFile z, ZipEntry e) {
        try (InputStream in = z.getInputStream(e)) {
            Matcher m = PACKAGE.matcher(new String(read(in, 1 << 16), StandardCharsets.UTF_8));
            return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : "";
        } catch (IOException x) {
            return "";
        }
    }

    /** Whether the first real file in there is encrypted. */
    private static boolean locked(File file) {
        try (org.apache.commons.compress.archivers.zip.ZipFile z =
                     org.apache.commons.compress.archivers.zip.ZipFile.builder().setFile(file).setIgnoreLocalFileHeader(true).get()) {
            for (Enumeration<org.apache.commons.compress.archivers.zip.ZipArchiveEntry> all = z.getEntries(); all.hasMoreElements(); ) {
                org.apache.commons.compress.archivers.zip.ZipArchiveEntry e = all.nextElement();
                if (!e.isDirectory() && e.getSize() > 0) return e.getGeneralPurposeBit().usesEncryption();
            }
        } catch (IOException | RuntimeException ignored) { }   // a broken one: the reading after this says so
        return false;
    }

    private static boolean opens(File file) {
        try (ZipFile z = new ZipFile(file)) {
            return z.size() > 0;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static boolean packed(byte[] h) {
        return starts(h, "Rar!") || starts(h, "BZh") || starts(h, 0x37, 0x7A, 0xBC, 0xAF) || starts(h, 0x1F, 0x8B)
                || starts(h, 0xFD, 0x37, 0x7A, 0x58) || starts(h, 0x28, 0xB5, 0x2F, 0xFD)
                || h.length > 262 && h[257] == 'u' && h[258] == 's' && h[259] == 't' && h[260] == 'a' && h[261] == 'r';
    }

    /** A Mac disk image has its mark at the end. */
    private static boolean diskImage(File file) {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            if (f.length() < 512) return false;
            byte[] tail = new byte[4];
            f.seek(f.length() - 512);
            f.readFully(tail);
            return starts(tail, "koly");
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean starts(byte[] head, String mark) {
        byte[] m = mark.getBytes(StandardCharsets.ISO_8859_1);
        if (head.length < m.length) return false;
        for (int i = 0; i < m.length; i++) if (head[i] != m[i]) return false;
        return true;
    }

    private static boolean starts(byte[] head, int... mark) {
        if (head.length < mark.length) return false;
        for (int i = 0; i < mark.length; i++) if ((head[i] & 0xFF) != mark[i]) return false;
        return true;
    }

    private static boolean allZero(byte[] b) {
        for (byte x : b) if (x != 0) return false;
        return true;
    }

    private static byte[] head(File file) {
        try (InputStream in = new java.io.FileInputStream(file)) {
            return read(in, 4096);
        } catch (IOException e) {
            return new byte[0];
        }
    }

    private static byte[] read(InputStream in, int max) throws IOException {
        byte[] buf = new byte[max];
        int n = 0;
        for (int got; n < max && (got = in.read(buf, n, max - n)) > 0; ) n += got;
        return java.util.Arrays.copyOf(buf, n);
    }
}
