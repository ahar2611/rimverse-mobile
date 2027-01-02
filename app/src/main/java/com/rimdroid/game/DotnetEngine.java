package com.rimdroid.game;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * RimWorld 1.7 (experimental, build flag dotnetEngine=true). 1.7 no longer runs on Unity: it is
 * Ludeon's Waylith engine on .NET 10, Vulkan and GLFW. Its managed code is architecture-free, so the
 * plan is the official .NET 10 runtime for Android (CoreCLR, android-arm64 runtime pack, fetched at
 * build time) plus Android versions of the few native libraries the engine calls.
 *
 * Stage 1 (this class + ClrActivity): start the runtime on the game's RimWorld.dll in its own process
 * and log how far it gets. The game's own x86-64 .so files cannot load on ARM; the first one it asks
 * for is the next thing to replace. The framework the game shipped (their modified 10.0.10) is left
 * out in favour of the stock one from the APK.
 */
public final class DotnetEngine {
    private static final String TAG = "RimDroid/dotnet";
    /** This process runs x86_64 code: an emulatorAbi build on an x86_64 emulator. The game's
     *  x64-marked assemblies then load as they are, and the runtime is the android-x64 one. */
    static final boolean X64 = "x86_64".equals(System.getProperty("os.arch"));
    /** Where the build put the framework assemblies inside the APK (fetchDotnetRuntime). They are
     *  built per CPU (System.Private.CoreLib above all), so x86_64 has its own folder. */
    static final String ASSETS = X64 ? "dotnet/framework-x64" : "dotnet/framework";

    private DotnetEngine() {}


    /** Intent extra: the GPU's own BC support as the launcher asked it (TextureCache.gpuBc). */
    public static final String EXTRA_GPU_BC = "gpu_bc";
    private static int gpuBc = -1;

    /** ClrActivity hands over the launcher's answer: the game process does not ask Vulkan itself
     *  before the game, as libvulkan.so there is the wrapper that reports BC when converting. */
    public static void setGpuBc(int value) { gpuBc = value; }

    /**
     * The textures go through BC -> ETC2/EAC re-encoding (libvulkan.so, "BC on GPUs without it"): on
     * GPUs without BC textures, or for a test on any phone with the file rd_no_bc in the game folder.
     * The engine's GPU texture encoder is turned off with it. Decided by the driver's answer: an
     * Adreno 650 on a 2021 driver has no BC either, and with only Mali/Immortalis/PowerVR named here
     * its encoder stayed on and items drew empty (2026-10-21); the names are the fallback.
     */
    public static boolean bcConversion(GameInstance gi) {
        if (new File(gi.getGamePath(), "rd_no_bc").isFile()) return true;
        if (gpuBc == 0) return true;
        if (gpuBc == 1) return false;
        String renderer = com.rimdroid.GpuInfo.query().renderer;
        if (renderer == null) return false;
        String r = renderer.toLowerCase(Locale.ROOT);
        return r.contains("mali") || r.contains("immortalis") || r.contains("powervr");
    }

    /**
     * Who compresses the pictures of new mods: the GPU, or the CPU. The engine hands them all to the
     * GPU at once, in jobs of up to 65,536 blocks (a million points). Qualcomm's driver ends a job after
     * two seconds and takes the GPU away from the app (kgsl's drawobj_timeout). Most likely that is what
     * closed the game four times on an OPPO CPH2641 (Adreno 610), always on the first start after the
     * mods changed: 160 to 240 batches came back empty, then the device was lost (Dec 26 and 27).
     * So the CPU does it, as it always has on GPUs without BC, and only strong phones use the GPU.
     * Middling ones are left out as a precaution, none of them has reported it. It needs less memory
     * too: 63 mods, first start, highest 1,148 instead of 1,256 MB (cloud, Dec 27). What it costs in
     * time on a phone isn't measured yet. Pictures lost that way don't stay lost: the next start of
     * the same phone had them compressed.
     *
     * <p>From 1.7.5041 no Adreno does it, strong or not ({@code badAdreno}, see {@link #leavesBlocksOut}).
     */
    static boolean gpuCompresses(boolean converted, int phoneClass, boolean badAdreno) {
        return !converted && phoneClass == com.rimdroid.premium.DeviceClass.HIGH && !badAdreno;
    }

    /**
     * 1.7.5041 split the engine's BC7 shader into two passes, opaque blocks and the others, and on Adreno
     * some blocks of the picture sheets are written by neither: colored dots and bits of other pictures on
     * the map, worst zoomed out (found by udarmolota, upstream 384fe957, on an Adreno 610 and an 840).
     * From that version on the engine keeps pictures from the CPU in a folder of their own (its cache tag
     * asks the getters that {@link DotnetPatcher#gpuTextureEncoder} switches off), so damaged ones on the
     * disk are not used again. An unknown GPU or game version counts as affected: a longer first start is the smaller harm.
     */
    static boolean leavesBlocksOut(String gameVersion, String renderer) {
        if (gameVersion != null && !twoPasses(gameVersion)) return false;
        return renderer == null || renderer.trim().isEmpty() || renderer.toLowerCase(Locale.ROOT).contains("adreno");
    }

    /** 1.7.5041 or newer, the versions with the compressor in two passes. An unknown version isn't. */
    static boolean twoPasses(String gameVersion) {
        return gameVersion != null && com.rimdroid.Versions.compare(gameVersion, "1.7.5041") >= 0;
    }

    /** The engine's folder for pictures the GPU compressed: "bc7f", flags in hex, "g" ("s" = the CPU did it). */
    private static final java.util.regex.Pattern GPU_PICTURES = java.util.regex.Pattern.compile("bc7f[0-9a-f]+g.*");

    /**
     * Deletes the pictures the GPU compressed, on a phone where the CPU does it now: the engine never reads
     * them again, and its own clean-up keeps the packs of mods that are still installed (hundreds of
     * megabytes). Before the runtime starts, so nothing has them open. Returns the bytes freed.
     *
     * <p>Only from 1.7.5041 on: before, the folder is called "g" on every real GPU, whoever compresses, so it
     * holds the pictures the CPU made and the game still reads. An unknown version deletes nothing either.
     */
    static long dropGpuPictures(File textureCache, String gameVersion) {
        long freed = 0;
        if (!twoPasses(gameVersion)) return freed;
        File[] versions = textureCache.listFiles();
        if (versions != null) for (File v : versions) {
            File[] ways = v.getName().matches("v[0-9]+") ? v.listFiles() : null;
            if (ways != null) for (File way : ways) {
                if (!GPU_PICTURES.matcher(way.getName()).matches()) continue;
                File[] packs = way.listFiles();   // flat, the engine makes no folders in there
                if (packs != null) for (File pack : packs) {
                    long size = pack.length();
                    if (pack.delete()) freed += size;
                }
                way.delete();
            }
        }
        return freed;
    }

    /** The instance holds RimWorld 1.7 (Waylith): RimWorld.dll + its runtimeconfig, no Unity data. */
    public static boolean isWaylith(GameInstance gi) {
        File root = new File(gi.getGamePath());
        return new File(root, "RimWorld.dll").isFile() && new File(root, "RimWorld.runtimeconfig.json").isFile();
    }

    /** One of the game's programs is all there, or the next start makes it so. */
    public static boolean usable(File dll) { return DotnetPatcher.usable(dll); }

    /** This APK carries the .NET runtime (built with dotnetEngine=true). */
    public static boolean isAvailable(Context context) {
        if (!new File(context.getApplicationInfo().nativeLibraryDir, "libcoreclr.so").isFile()) return false;
        try {
            String[] list = context.getAssets().list(ASSETS);
            return list != null && list.length > 0;
        } catch (IOException e) {
            return false;
        }
    }

    /** The framework assemblies, copied out of the APK once per APK install (they must be files). */
    static File frameworkDir(Context context) throws IOException {
        return extracted(context, ASSETS);
    }

    /** Where the build put the startup hook (tools/rimworld17/build_clrhooks.sh). */
    static final String HOOKS_ASSETS = "dotnet/hooks";

    /**
     * RimDroidClrHooks.dll, the startup hook standing in for the game runtime's switches that mods
     * need (Unity assembly names, glibc's libc for Harmony); null if this APK has none.
     */
    static File hooksFile(Context context) throws IOException {
        File f = new File(extracted(context, HOOKS_ASSETS), "RimDroidClrHooks.dll");
        return f.isFile() ? f : null;
    }

    /** An assets folder, copied out of the APK into files/ under the same path once per APK install. */
    private static File extracted(Context context, String assets) throws IOException {
        File dir = new File(context.getFilesDir(), assets);
        File stamp = new File(dir, ".stamp");
        long apk = apkStamp(context);
        if (stamp.isFile() && readLong(stamp) == apk && apk != 0) return dir;
        AssetManager am = context.getAssets();
        String[] names = am.list(assets);
        if (names == null) throw new IOException("no " + assets + " in this APK");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        byte[] buf = new byte[1 << 16];
        for (String name : names) {
            try (InputStream in = am.open(assets + "/" + name);
                 OutputStream out = new FileOutputStream(new File(dir, name))) {
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        }
        try (FileOutputStream out = new FileOutputStream(stamp)) {
            out.write(Long.toString(apk).getBytes());
        }
        Log.i(TAG, assets + ": " + names.length + " files extracted to " + dir);
        return dir;
    }

    /**
     * Runtime properties for coreclr_initialize. TRUSTED_PLATFORM_ASSEMBLIES = the stock framework +
     * every game assembly whose name the framework does not already have (the game ships its own,
     * modified copies of the System.* ones).
     */
    public static List<String[]> propertiesFor(Context context, GameInstance gi) throws IOException {
        // Canonical paths throughout: the process's current directory comes back from the kernel as
        // /data/data/<pkg>/..., while Context.getFilesDir() says /data/user/0/<pkg>/... (a symlink to
        // the same place). The engine mounts Assets.zip under one spelling and lists folders under
        // the other, comparing ordinally, so every folder of textures came back empty.
        File fw = frameworkDir(context).getCanonicalFile();
        File game = new File(gi.getGamePath()).getCanonicalFile();
        File hooks = hooksFile(context);
        Set<String> names = new HashSet<>();
        StringBuilder tpa = new StringBuilder();
        File[] fwFiles = fw.listFiles();
        if (fwFiles != null) for (File f : fwFiles) {
            if (!f.getName().endsWith(".dll")) continue;
            names.add(f.getName().toLowerCase(Locale.ROOT));
            if (tpa.length() > 0) tpa.append(':');
            // A file of the same name among the hooks replaces the framework's own
            // (System.Runtime.dll, tools/rimworld17/build_runtime_facade.sh).
            File ours = hooks == null ? null : new File(hooks.getParentFile(), f.getName());
            tpa.append((ours != null && ours.isFile() ? ours.getCanonicalFile() : f).getAbsolutePath());
        }
        int gameCount = 0;
        long from = android.os.SystemClock.uptimeMillis();
        long apk = apkStamp(context);
        boolean converted = bcConversion(gi);
        int phoneClass = com.rimdroid.premium.DeviceClass.get(context);
        String version = com.rimdroid.GameBuilds.installedVersion(game);
        boolean gpuEncoder = gpuCompresses(converted, phoneClass, false);
        if (gpuEncoder && (version == null || twoPasses(version)))   // asks for the GPU's name only where it matters
            gpuEncoder = gpuCompresses(converted, phoneClass, leavesBlocksOut(version, com.rimdroid.GpuInfo.query().renderer));
        CheckedFiles checked = new CheckedFiles(new File(game, CheckedFiles.NAME),
                apk == 0 ? null : "1 " + apk + " bc" + converted + " gpu" + gpuEncoder, CheckedFiles.DISK);
        boolean done = patchGame(game, checked, gpuEncoder);
        patchMods(game, checked);
        checked.save();
        Boolean on = DotnetPatcher.gpuTextureEncoderOn(game);   // what the file holds, not what was wanted
        Log.i(TAG, "assemblies ready after " + (android.os.SystemClock.uptimeMillis() - from) + " ms; new mods' pictures: "
                + (on == null ? "can't tell who compresses them" : "the " + (on ? "GPU" : "CPU") + " compresses them")
                + (done ? "" : "; not all of it worked, the next start tries again"));
        if (Boolean.FALSE.equals(on)) {
            long freed = dropGpuPictures(new File(gi.getConfigDataDir(), "TextureCache"), version);
            if (freed > 0) Log.i(TAG, "pictures the GPU had compressed deleted, " + freed / (1024 * 1024) + " MB");
        }
        File[] gameFiles = game.listFiles();
        // Precompiled copies (PrecompiledGame, a test switch): each used only while it matches the
        // file it was compiled from, which the patchers above have just brought up to date.
        File r2r = PrecompiledGame.wanted(gi) ? new File(game, PrecompiledGame.DIR) : null;
        int precompiled = 0;
        if (gameFiles != null) for (File f : gameFiles) {
            String n = f.getName();
            if (!n.endsWith(".dll") || names.contains(n.toLowerCase(Locale.ROOT))) continue;
            File copy = r2r != null && r2r.isDirectory() ? PrecompiledGame.pick(f, r2r) : null;
            if (copy != null) precompiled++;
            tpa.append(':').append((copy != null ? copy : f).getAbsolutePath());
            gameCount++;
        }
        if (r2r != null) Log.i(TAG, "precompiled game assemblies: " + precompiled + " of " + gameCount
                + (r2r.isDirectory() ? "" : " (no " + PrecompiledGame.DIR + "/ folder)"));
        // The startup hook in the TPA too: mods refer to it (AccessChecks' attribute type).
        if (hooks != null) tpa.append(':').append(hooks.getCanonicalPath());
        Log.i(TAG, "TPA: " + names.size() + " framework + " + gameCount + " game assemblies");
        String nativeDirs = context.getApplicationInfo().nativeLibraryDir + ":" + game.getAbsolutePath();
        List<String[]> props = new ArrayList<>();
        props.add(new String[] { "TRUSTED_PLATFORM_ASSEMBLIES", tpa.toString() });
        props.add(new String[] { "APP_PATHS", game.getAbsolutePath() });
        props.add(new String[] { "APP_CONTEXT_BASE_DIRECTORY", game.getAbsolutePath() + "/" });
        props.add(new String[] { "NATIVE_DLL_SEARCH_DIRECTORIES", nativeDirs });
        props.add(new String[] { "RUNTIME_IDENTIFIER", X64 ? "android-x64" : "android-arm64" });
        if (hooks != null) props.add(new String[] { "STARTUP_HOOKS", hooks.getCanonicalPath() });
        // Globalization stays on: RimWorld sets real cultures (en-US and the player's language), which
        // invariant mode refuses ("Only the invariant culture is supported"). .NET for Android uses
        // the system's ICU.
        props.add(new String[] { "System.Runtime.Serialization.EnableUnsafeBinaryFormatterSerialization", "true" });
        return props;
    }

    /**
     * The game's own assemblies, all of them or none: the steps read each other's files and the .rdorig originals. False if a
     * step couldn't do its work (no room on the phone, say): nothing is written down then, and the next start tries again.
     */
    static boolean patchGame(File game, CheckedFiles checked, boolean gpuEncoder) {
        List<File> files = gameAssemblies(game);
        boolean known = !files.isEmpty();
        for (File f : files) known &= checked.known(f);
        if (known) return true;
        boolean all = DotnetPatcher.mend(game);
        all &= retargetX64Assemblies(game);
        all &= DotnetPatcher.patchPlatformChecks(game);
        all &= DotnetPatcher.gpuTextureEncoder(game, gpuEncoder);
        all &= DotnetPatcher.laxGameAssembly(game);
        all &= DotnetPatcher.grantGameHelper(game);
        if (all) for (File f : gameAssemblies(game)) checked.done(f);   // listed again: an original may have been set aside
        return all;
    }

    private static List<File> gameAssemblies(File game) {
        List<File> out = new ArrayList<>();
        File[] files = game.listFiles();
        if (files != null) for (File f : files) {
            String n = f.getName();
            if (n.endsWith(".dll") || n.endsWith(".dll.rdorig")) out.add(f);
        }
        return out;
    }

    /**
     * RimWorld.dll and com.rlabrecque.steamworks.net.dll are built for x64 (PE machine AMD64, IL
     * only, no precompiled code): the stock runtime refuses them on ARM ("The assembly architecture
     * is not compatible"); Ludeon's runtime has a switch for that (WaylithClr.LaxAssemblyArchitecture).
     * Their IL is the same on any CPU, so the machine field is set to ARM64, in place, the original
     * kept as .rdorig. Assemblies with precompiled native code (ReadyToRun) are never touched.
     */
    static boolean retargetX64Assemblies(File game) {
        boolean all = true;
        File[] files = game.listFiles();
        if (files == null) return true;
        for (File f : files) {
            if (!f.getName().endsWith(".dll") || !f.isFile()) continue;
            all &= retargetX64(f, true);
        }
        return all;
    }

    private static final int AMD64 = 0x8664, ARM64 = 0xAA64;

    /** An IL-only PE32+ assembly marked for the other processor (a few mods are built on ARM computers) gets this one's mark (same length, header only). */
    private static boolean retargetX64(File f, boolean backup) {
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "rw")) {
            if (raf.length() < 512) return true;
            byte[] head = new byte[4096];
            raf.readFully(head, 0, (int) Math.min(head.length, raf.length()));
            int machine = machine(head, X64 ? ARM64 : AMD64);
            if (machine < 0) return true;
            if (backup) DotnetPatcher.keepOriginal(f);
            raf.seek(machine);
            int here = X64 ? AMD64 : ARM64;
            raf.write(new byte[] { (byte) here, (byte) (here >> 8) });
            Log.i(TAG, "retargeted " + f.getPath() + (X64 ? " arm64 -> x64" : " x64 -> arm64") + " (IL only)");
            return true;
        } catch (IOException e) {
            Log.w(TAG, "cannot retarget " + f.getName() + ": " + e);
            return false;
        }
    }

    /** {@link #retargetX64(File, boolean)} on an assembly in memory; false if it needs none. */
    static boolean retargetX64(byte[] b) {
        if (X64) return false;
        int machine = machine(b, AMD64);
        if (machine < 0) return false;
        b[machine] = (byte) 0x64;
        b[machine + 1] = (byte) 0xAA;
        return true;
    }

    /** An IL-only assembly marked "32-bit only" becomes one for any CPU (same length, one flag). */
    private static void allow64Bit(File f) {
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "rw")) {
            if (raf.length() < 512) return;
            byte[] head = new byte[4096];
            raf.readFully(head, 0, (int) Math.min(head.length, raf.length()));
            int at = only32BitFlags(head);
            if (at < 0) return;
            raf.seek(at);
            raf.write(new byte[] { (byte) (head[at] & ~0x02), head[at + 1], (byte) (head[at + 2] & ~0x02) });
            Log.i(TAG, f.getPath() + ": no longer marked 32-bit only (IL only)");
        } catch (IOException e) {
            Log.w(TAG, "cannot check " + f.getName() + " for 32-bit only: " + e);
        }
    }

    /** Where the flags of an IL-only PE32 assembly marked 32BITREQUIRED are (CLI header), or -1 if it is not one. */
    static int only32BitFlags(byte[] head) {
        if (head.length < 512 || head[0] != 'M' || head[1] != 'Z') return -1;
        int pe = le32(head, 0x3c);
        if (pe < 0 || pe + 24 + 224 > head.length) return -1;
        if (le16(head, pe + 4) != 0x14c || le16(head, pe + 24) != 0x10b) return -1;   // i386, PE32
        int cliRva = le32(head, pe + 24 + 96 + 14 * 8);
        if (cliRva == 0) return -1;                                 // native, not .NET
        int cli = rvaToOffset(head, pe, cliRva);
        if (cli < 0 || cli + 72 > head.length) return -1;
        int flags = le32(head, cli + 16);
        if ((flags & 1) == 0 || (flags & 2) == 0 || le32(head, cli + 64) != 0) return -1;   // IL only, 32-bit only, no ReadyToRun
        return cli + 16;
    }

    /** Where the machine field of an IL-only PE32+ assembly for that processor is, or -1 if it is not one. */
    static int machine(byte[] head, int processor) {
        if (head.length < 512 || head[0] != 'M' || head[1] != 'Z') return -1;
        int pe = le32(head, 0x3c);
        if (pe < 0 || pe + 24 + 240 > head.length) return -1;
        if (le16(head, pe + 4) != processor) return -1;
        int opt = pe + 24;
        if (le16(head, opt) != 0x20b) return -1;                    // PE32+
        int cliRva = le32(head, opt + 112 + 14 * 8);
        if (cliRva == 0) return -1;                                 // native, not .NET
        int cli = rvaToOffset(head, pe, cliRva);
        if (cli < 0 || cli + 72 > head.length) return -1;
        int flags = le32(head, cli + 16);
        int managedNative = le32(head, cli + 64);
        if ((flags & 1) == 0 || managedNative != 0) return -1;      // IL only, no ReadyToRun
        return pe + 4;
    }

    /**
     * Mods on RimWorld 1.7, before every launch (idempotent; only files that are new or changed since their last check, so a
     * re-downloaded mod is handled again):
     * <ul>
     * <li>x64-marked IL-only assemblies (CameraPlus and others) are retargeted like the game's own:
     *   stock .NET refuses them on ARM64 ("assembly architecture is not compatible"); the game's
     *   runtime has a switch for it (WaylithClr.LaxAssemblyArchitecture).</li>
     * <li>IL-only assemblies marked "32-bit only" (EPOE-Forked's EPIA.dll) lose that mark: every
     *   64-bit .NET refuses them, though their IL runs on any CPU (2026-12-24).</li>
     * <li>MonoMod inside Lib.Harmony (and any MonoMod*.dll) takes the existence of
     *   /system/build.prop as "Android", for which MonoMod.Core has no platform
     *   (PlatformTriple.CreateCurrentSystem: NotImplementedException) — so Harmony could patch
     *   nothing. Android is Linux underneath; with that path renamed in place (same length,
     *   UTF-16 in the #US heap) MonoMod takes its Linux platform. On 1.6 box64 hid the file.</li>
     * <li>Static readonly fields of the mods' own assemblies become writable by reflection, as the
     *   game's runtime allows (DotnetPatcher.laxMetadata; Harmony and MonoMod are left alone).</li>
     * <li>Concord, a patching library other mods need, gets the backend that works here
     *   ({@link #concordBackend}).</li>
     * <li>RimUnity's lists of its files' sums are written again ({@link RimUnityFiles}).</li>
     * </ul>
     */
    static void patchMods(File game, CheckedFiles checked) {
        File mods = new File(game, "Mods");
        if (!mods.isDirectory()) return;
        List<File> all = new ArrayList<>(), work = new ArrayList<>();
        assemblies(mods, all);
        for (File f : all) {
            // A sealed DLL (Lunar) also counts as changed when only its seal did.
            File seal = seal(f);
            boolean known = checked.known(f);
            if (seal.isFile()) known &= checked.known(seal);
            if (!known) work.add(f);
        }
        // Each file by itself, so several at once: the first start with many mods reads them all.
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(Math.min(threads, Math.max(1, work.size())));
        for (File f : work) pool.execute(() -> {
            try {
                String n = f.getName();
                boolean monoMod = n.equals("0Harmony.dll") || n.startsWith("MonoMod") || n.equals(CONCORD_MONOMOD) || n.equals(CONCORD_WAYLITH) && concordBackend(f);
                retargetX64(f, false);
                allow64Bit(f);
                boolean read = monoMod ? hideAndroidFromMonoMod(f) : DotnetPatcher.laxModAssembly(f);
                resealLunar(f, mods);
                if (!read) return;   // couldn't be read or written: try again next time
                checked.done(f);
                if (seal(f).isFile()) checked.done(seal(f));
            } catch (Throwable t) {   // one bad file must not end the app
                Log.w(TAG, "cannot check " + f, t);
            }
        });
        pool.shutdown();
        try {
            while (!pool.awaitTermination(1, java.util.concurrent.TimeUnit.MINUTES)) Log.i(TAG, "still checking the mods' assemblies");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        RimUnityFiles.reseal(all, work, checked);
        Log.i(TAG, "mods: " + all.size() + " assemblies, " + work.size() + " new or changed");
    }

    private static final String CONCORD_WAYLITH = "Concord.Waylith.dll", CONCORD_MONOMOD = "Concord.MonoMod.dll";

    /**
     * Concord (3758333473; Interstellar Framework and RimLogging patch the game through it) brings one backend per game
     * version. The one for 1.7 rewrites methods with the game's own .NET, which a phone doesn't have: it said "no backend
     * installed", and the mods that need it stopped with "Error while instantiating a mod". The one for 1.6 does the same
     * work with MonoMod, as Harmony does, and Concord takes either: it loads the first Concord.*.dll of its folder and only
     * asks whether it was built with the same Concord. So the 1.6 one's bytes go into the 1.7 one's file (2026-12-29).
     *
     * @return true when the file holds the MonoMod backend now
     */
    static boolean concordBackend(File waylith) throws IOException {
        File version = waylith.getParentFile() == null ? null : waylith.getParentFile().getParentFile();   // <mod>/1.7/Backend/
        if (version == null || version.getParentFile() == null) return false;
        File monoMod = new File(version.getParentFile(), "1.6/Backend/" + CONCORD_MONOMOD);
        if (!DotnetPatcher.whole(monoMod)) return false;   // another Concord than the one known here: left as it came
        DotnetPatcher.put(waylith, java.nio.file.Files.readAllBytes(monoMod.toPath()), false);
        Log.i(TAG, "Concord patches with MonoMod here: " + waylith.getPath());
        return true;
    }

    /** Folders of a mod with nothing but pictures, sounds and texts: most of its files. */
    private static final Set<String> NO_CODE = new HashSet<>(java.util.Arrays.asList("textures", "sounds", "languages", ".git"));
    /** Never folders, so not asked: one question to the disk less for each of thousands of files. */
    private static final Set<String> PLAIN_FILES = new HashSet<>(java.util.Arrays.asList("xml", "png", "dds", "jpg", "txt", "cs", "pdb", "ogg", "wav", "md"));

    /** Every DLL under a folder, RimUnity's too. */
    static void assemblies(File dir, List<File> out) {
        java.util.ArrayDeque<File> dirs = new java.util.ArrayDeque<>();
        dirs.add(dir);
        while (!dirs.isEmpty()) {
            File[] list = dirs.poll().listFiles();
            if (list == null) continue;
            for (File f : list) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (NO_CODE.contains(n) || PLAIN_FILES.contains(n.substring(n.lastIndexOf('.') + 1)) && n.indexOf('.') > 0) continue;
                if (f.isDirectory()) dirs.add(f);
                else if (n.endsWith(".dll") || n.endsWith(RimUnityFiles.CODE)) out.add(f);
            }
        }
    }

    private static File seal(File dll) {
        String n = dll.getName();
        return new File(dll.getParentFile(), n.substring(0, n.length() - 4) + ".lfc");
    }

    /**
     * Lunar (the library of Map Preview, Geological Landforms and the author's other mods) checks
     * each of its DLLs against a sibling X.lfc: MD5(dll) XOR MD5(mod version, About/Version.txt, as
     * System.Version prints it). The patches above change the DLL, so Lunar called it "damaged or
     * incomplete" and loaded none of those mods (2026-12-05). The seal is written again for the DLL
     * as it is now, so it also mends DLLs patched by earlier launches.
     */
    private static void resealLunar(File dll, File mods) {
        try {
            File lfc = seal(dll);
            if (!lfc.isFile() || lfc.length() != 16) return;
            File root = dll.getParentFile();   // the mod's own folder: the one right under Mods
            while (root != null && root.getParentFile() != null && !root.getParentFile().equals(mods))
                root = root.getParentFile();
            if (root == null || root.getParentFile() == null) return;
            File versionFile = new File(new File(root, "About"), "Version.txt");
            if (!versionFile.isFile()) return;
            // new Version(text).ToString(): each component as an integer (int.Parse trims spaces).
            String[] parts = new String(java.nio.file.Files.readAllBytes(versionFile.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).replace("﻿", "").split("\\.", -1);
            if (parts.length < 2 || parts.length > 4) return;
            StringBuilder version = new StringBuilder();
            for (String p : parts) {
                if (version.length() > 0) version.append('.');
                version.append(Integer.parseInt(p.trim()));
            }
            java.security.MessageDigest md5 = java.security.MessageDigest.getInstance("MD5");
            byte[] a = md5.digest(java.nio.file.Files.readAllBytes(dll.toPath()));
            byte[] v = md5.digest(version.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            for (int i = 0; i < a.length; i++) a[i] ^= v[i];
            if (java.util.Arrays.equals(a, java.nio.file.Files.readAllBytes(lfc.toPath()))) return;
            java.nio.file.Files.write(lfc.toPath(), a);
            Log.i(TAG, dll.getPath() + ": Lunar seal written again for the patched file (version " + version + ")");
        } catch (Exception e) {
            Log.w(TAG, "cannot reseal " + dll.getPath() + ": " + e);
        }
    }

    private static final byte[] BUILD_PROP = "/system/build.prop".getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
    private static final byte[] NO_PATH = "/system/build.none".getBytes(java.nio.charset.StandardCharsets.UTF_16LE);

    /** False if the file couldn't be read or written. */
    private static boolean hideAndroidFromMonoMod(File f) {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            int n = 0;
            outer:
            for (int i = 0; i + BUILD_PROP.length <= b.length; i++) {
                for (int j = 0; j < BUILD_PROP.length; j++) if (b[i + j] != BUILD_PROP[j]) continue outer;
                System.arraycopy(NO_PATH, 0, b, i, NO_PATH.length);
                n++;
                i += BUILD_PROP.length - 1;
            }
            if (n == 0) return true;
            DotnetPatcher.put(f, b, false);
            Log.i(TAG, "MonoMod in " + f.getPath() + " now sees Linux (" + n + ")");
            return true;
        } catch (IOException e) {
            Log.w(TAG, "cannot patch " + f.getName() + ": " + e);
            return false;
        }
    }

    private static int le16(byte[] b, int o) { return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8; }
    private static int le32(byte[] b, int o) { return le16(b, o) | le16(b, o + 2) << 16; }

    private static int rvaToOffset(byte[] b, int pe, int rva) {
        int sections = le16(b, pe + 6), optSize = le16(b, pe + 20), so = pe + 24 + optSize;
        for (int i = 0; i < sections; i++) {
            int s = so + i * 40;
            if (s + 40 > b.length) return -1;
            int vs = le32(b, s + 8), va = le32(b, s + 12), raw = le32(b, s + 20);
            if (rva >= va && rva < va + Math.max(vs, le32(b, s + 16))) return rva - va + raw;
        }
        return -1;
    }

    /** RimWorld's UI scale steps (Options → Interface). */
    private static final float[] UI_SCALES = { 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 3.5f, 4f };

    /**
     * A phone-sized UI on the first launch: RimWorld 1.7 starts at UI scale 1, which on a 1080-line
     * phone screen is tiny. The largest step that keeps the UI at least 1280x768 virtual pixels goes
     * into the game's Prefs.xml (1.25 on a 1080-line render): RimWorld lays its windows out for 768
     * lines, and at 720 the Needs tab of a colonist with 8+ needs loses its top. The game only greys
     * out bigger steps in its options; it accepts them from the file. Done once per instance, and
     * only over the default 1: a scale the player chose stays.
     */
    public static void defaultUiScale(GameInstance gi, com.rimdroid.InstanceSettings is, int renderW, int renderH) {
        if (is.isUiScaleDefaulted() || renderW <= 0 || renderH <= 0) return;
        float fit = Math.min(renderW / 1280f, renderH / 768f), scale = 1f;
        for (float step : UI_SCALES) if (step <= fit + 1e-3f) scale = step;
        File prefs = new File(new File(gi.getConfigDataDir(), "Config"), "Prefs.xml");
        try {
            if (scale > 1f) {
                String value = scale == Math.rint(scale) ? String.valueOf((int) scale) : String.valueOf(scale);
                if (prefs.isFile()) {
                    String xml = new String(java.nio.file.Files.readAllBytes(prefs.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("<uiScale>\\s*([0-9.]+)\\s*</uiScale>").matcher(xml);
                    if (m.find()) {
                        if (Float.parseFloat(m.group(1)) == 1f)
                            xml = xml.substring(0, m.start()) + "<uiScale>" + value + "</uiScale>" + xml.substring(m.end());
                    } else if (xml.contains("</PrefsData>")) {
                        xml = xml.replace("</PrefsData>", "  <uiScale>" + value + "</uiScale>\n</PrefsData>");
                    }
                    java.nio.file.Files.write(prefs.toPath(), xml.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } else {
                    File dir = prefs.getParentFile();
                    if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
                    String xml = "﻿<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<PrefsData>\n  <uiScale>" + value
                            + "</uiScale>\n</PrefsData>\n";
                    java.nio.file.Files.write(prefs.toPath(), xml.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                Log.i(TAG, "UI scale " + value + " for a " + renderW + "x" + renderH + " render");
            }
            is.setUiScaleDefaulted();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "cannot set the UI scale in " + prefs, e);
        }
    }

    public static Intent launchIntent(Context context, GameInstance gi) {
        Intent i = new Intent(context, com.rimdroid.ClrActivity.class);
        i.putExtra(com.rimdroid.ClrActivity.EXTRA_INSTANCE, gi.getName());
        i.putExtra(EXTRA_GPU_BC, TextureCache.gpuBc());
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    private static long apkStamp(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.lastUpdateTime;
        } catch (Exception e) {
            return 0;
        }
    }

    private static long readLong(File f) {
        try {
            return Long.parseLong(new String(java.nio.file.Files.readAllBytes(f.toPath())).trim());
        } catch (Exception e) {
            return -1;
        }
    }
}
