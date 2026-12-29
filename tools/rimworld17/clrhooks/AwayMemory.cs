// AwayMemory: gives memory back while the player is in another app (2026-12-24).
//
// Android closes the biggest app nobody looks at when another one needs room, so on a phone with little
// memory the game was gone after answering a message. HeapTidy already closes the holes of the .NET heap out of
// sight. When the phone is short this goes further, in this order:
//  1. Pictures the engine can load again go out of graphics memory. That is the engine's own way of making
//     room (Waylith.Rendering.TextureResidency); it would only do it once the graphics chip has nothing left,
//     which on a phone means all memory is gone. They come back as they are drawn.
//  2. HeapTidy's collection, sooner than usual. The C heap's free pages go back as well.
//  3. What is left is offered to the phone's compressed memory (madvise MADV_PAGEOUT, as Chrome does with its own
//     pages out of sight): about a third of its size, and only the parts the game touches come back.
//     Only as far as the phone has room there: Android also closes apps when compressed memory runs out.
//     Never a collection after this: it would bring everything back.
// A phone with plenty of memory only gets HeapTidy's collection, and coming back costs nothing there.
//
// In the cloud with a big colony and five expansions (2026-12-24): 1344 MB on the map, 630 MB four seconds after
// leaving and 180 MB of compressed memory for what went there. Back in the game one frame took 0.4 s longer
// than usual, and 440 MB were not asked for again. Android may freeze an app soon after it left the
// screen, so nothing here waits for long.
// RIMVERSE_AWAY_MEMORY=0 (or "awaymemory" in the phone list) turns it off, =1 does it on every phone.
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;

internal static class AwayMemory
{
    /// <summary>On a short phone the steps start after this long out of sight. The next app is opening just then.</summary>
    public const double Seconds = 1.5;
    const int PageOut = 21;                  // MADV_PAGEOUT, Linux 5.4
    const int PurgeAll = -104, Purge = -101; // bionic's mallopt
    const long Piece = 16L << 20;            // the player can come back at any moment: look between pieces
    const long SmallMap = 256L << 10;        // smaller ones are not worth a call each

    [DllImport("c", SetLastError = true)]
    static extern int madvise(IntPtr address, UIntPtr length, int advice);

    [DllImport("c")]
    static extern int mallopt(int option, int value);

    static string mode;

    public static void Start() { try { mode = Environment.GetEnvironmentVariable("RIMVERSE_AWAY_MEMORY"); } catch { } }

    public static bool On => mode != "0";

    public static bool Wanted() { return mode == "1" || Short(out _); }

    /// <summary>The phone runs short: under a third of its memory can still be had, as Android counts it, or under two
    /// thirds together with the compressed memory that is left. Players' phones with 4 GB (moto g 5G, OPPO A38 class,
    /// 2026-12-26) said "1000 MB free" all the time while compressed memory was full, and then closed the game.</summary>
    public static bool Short(out string left)
    {
        Read(out Memory m);
        left = m.Available + " MB free and " + m.SwapFree + " MB of compressed memory left";
        return m.Total > 0 && (m.Available * 3 < m.Total || m.SwapTotal > 0 && (m.Available + m.SwapFree) * 3 < m.Total * 2);
    }

    /// <summary>How much of the phone's memory is left together with the compressed memory, in percent of the first.</summary>
    public static int Left(out string left)
    {
        Read(out Memory m);
        left = m.Available + " MB free and " + m.SwapFree + " MB of compressed memory left";
        return m.Total == 0 ? 100 : (int)((m.Available + m.SwapFree) * 100 / m.Total);
    }

    struct Memory { public long Total, Available, SwapTotal, SwapFree; }

    // Megabytes.
    static void Read(out Memory m)
    {
        m = default;
        foreach (string l in File.ReadLines("/proc/meminfo"))
        {
            if (l.StartsWith("MemTotal:", StringComparison.Ordinal)) m.Total = Mb(l);
            else if (l.StartsWith("MemAvailable:", StringComparison.Ordinal)) m.Available = Mb(l);
            else if (l.StartsWith("SwapTotal:", StringComparison.Ordinal)) m.SwapTotal = Mb(l);
            else if (l.StartsWith("SwapFree:", StringComparison.Ordinal)) { m.SwapFree = Mb(l); break; }
        }
    }

    static long Mb(string line)
    {
        long n = 0;
        foreach (char c in line) if (c >= '0' && c <= '9') n = n * 10 + (c - '0');
        return n >> 10;
    }

    // ---- 1. pictures ----

    /// <summary>Asks the game's main thread to let go of every picture it can load again, and waits for it, two
    /// seconds at most. Returns what to write down.</summary>
    public static string Pictures(Func<bool> away)
    {
        string did = "pictures: the game didn't answer";
        using var done = new ManualResetEventSlim();
        // Only out of sight: back in the game a waiting call must not empty what is on the screen.
        bool asked = OnMain(() =>
        {
            string now = "pictures stay";
            try { if (away()) now = "pictures " + (Offload(true) >> 20) + " MB"; }
            catch (Exception e) { HeapTidy.Log("pictures stay: " + (e.InnerException ?? e).Message); }
            finally { did = now; try { done.Set(); } catch (ObjectDisposedException) { } }
        });
        if (!asked) return "pictures not understood";
        done.Wait(2000);
        return did;
    }

    static MethodInfo offload, run, drawn;
    static PropertyInfo app;

    /// <summary>Has the game's main thread do something between two of its frames. False when we don't understand this game.</summary>
    public static bool OnMain(Action what)
    {
        if (run == null)
        {
            const BindingFlags any = BindingFlags.Static | BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic;
            Type type = Find("Waylith.EngineApplication");
            offload = Find("Waylith.Rendering.TextureResidency")?.GetMethod("Offload", any, null, new[] { typeof(long), typeof(bool), typeof(bool) }, null);
            drawn = Find("Waylith.Rendering.RenderThread")?.GetMethod("TryWaitUntilIdleFromProducer", any, null, new[] { typeof(TimeSpan) }, null);
            app = type?.GetProperty("Instance", any);
            if (offload?.ReturnType == typeof(long) && drawn?.ReturnType == typeof(bool)) run = type?.GetMethod("InvokeOnApplicationThread", any, null, new[] { typeof(Action) }, null);
        }
        object it = run == null ? null : app?.GetValue(null);
        if (it == null) return false;
        run.Invoke(it, new object[] { what });
        return true;
    }

    /// <summary>Lets go of the pictures the engine can load again, also of those it has just drawn if "used". Only from OnMain. Bytes.
    ///
    /// Only while the drawing thread has nothing to do, as the engine does it before it moves pictures. The engine lists the textures with
    /// their pictures first and then frees what each texture holds by then. With the first frame of a start the drawing thread puts the real
    /// picture for the water's depth where a 1x1 stand-in was. In the middle of this that one was freed, nothing makes it again, and the first
    /// frame of the map drew into freed memory (Galaxy A31, 2026-12-29: 3 of 4 starts closed as the colony opened). A thread that is still
    /// busy after a quarter of a second means nothing goes this time.</summary>
    public static long Offload(bool used)
    {
        if (Environment.GetEnvironmentVariable("RIMVERSE_AWAY_NO_WAIT") == "1") HeapTidy.Log("lab: pictures go without waiting for the drawing"); // lab branch only, as beta 7 does it
        else if (!(bool)drawn.Invoke(null, new object[] { TimeSpan.FromMilliseconds(250) })) return 0;
        return (long)offload.Invoke(null, new object[] { long.MaxValue, true, used });
    }

    static Type Find(string name)
    {
        foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies())
            if (a.GetName().Name == "Waylith") return a.GetType(name);
        return null;
    }

    // ---- 2. the C heap ----

    public static void CHeap()
    {
        try { if (mallopt(PurgeAll, 0) == 0) mallopt(Purge, 0); } catch { }
    }

    /// <summary>What a load asked for outside .NET and let go again (drawings on their way to the graphics chip, .NET's
    /// compiler) stays with the game until the C library hands it back. Eight loads of one save in a row kept 130 MB of it
    /// on a computer. The game goes on meanwhile.</summary>
    public static string CHeapAfterLoad()
    {
        long before = Resident();
        var clock = Stopwatch.StartNew();
        CHeap();
        return "after a load the C heap gave back " + Math.Max(0, before - Resident() >> 20) + " MB in " + clock.ElapsedMilliseconds + " ms";
    }

    static long Resident()
    {
        try { return long.Parse(System.IO.File.ReadAllText("/proc/self/statm").Split(' ')[1]) * Environment.SystemPageSize; } catch { return 0; }
    }

    // ---- 3. compressed memory ----

    /// <summary>Offers the game's own memory to the phone's compressed memory until two fifths of the phone are
    /// free, a third of the compressed memory is left, or the player is back.</summary>
    public static string Compress(Func<bool> away)
    {
        if (madvise((IntPtr)Environment.SystemPageSize, UIntPtr.Zero, PageOut) != 0) return "compressed nothing, this phone can't";
        Read(out Memory before);
        if (before.SwapTotal == 0) return "compressed nothing, this phone has no room for it";
        var clock = Stopwatch.StartNew();
        string why = "all of it";
        long offered = 0;
        List<(long From, long To)> maps = Maps();
        foreach ((long from, long to) in maps)
        {
            for (long at = from; at < to; at += Piece)
            {
                if (!away()) { why = "the player is back"; goto end; }
                Read(out Memory now);
                if (now.SwapFree * 3 < now.SwapTotal) { why = "no more room there"; goto end; }
                if (mode != "1" && now.Available * 5 > now.Total * 2) { why = "the phone has enough"; goto end; }
                long size = Math.Min(Piece, to - at);
                if (madvise((IntPtr)at, (UIntPtr)(ulong)size, PageOut) == 0) offered += size;
            }
        }
    end:
        Read(out Memory after);
        return "offered " + (offered >> 20) + " MB to compressed memory in " + clock.ElapsedMilliseconds + " ms, " + (before.SwapFree - after.SwapFree)
            + " MB went (" + why + "), the phone has " + before.Available + " -> " + after.Available + " MB";
    }

    // The game's own private memory: no files, no graphics memory (that belongs to a device file), no thread stacks.
    static List<(long, long)> Maps()
    {
        var list = new List<(long, long)>();
        foreach (string l in File.ReadLines("/proc/self/maps"))
        {
            // 7f12345000-7f12445000 rw-p 00000000 00:00 0    [anon:name]
            int dash = l.IndexOf('-'), space = l.IndexOf(' ', dash + 1);
            if (dash < 0 || space < 0 || l.Length < space + 5 || l[space + 1] != 'r' || l[space + 2] != 'w' || l[space + 4] != 'p') continue;
            string[] part = l.Split(' ', 6, StringSplitOptions.RemoveEmptyEntries);
            if (part.Length < 5 || part[4] != "0" || part.Length > 5 && (part[5].Contains("stack") || part[5].StartsWith('/'))) continue;
            long from = Convert.ToInt64(l[..dash], 16), to = Convert.ToInt64(l[(dash + 1)..space], 16);
            if (to - from >= SmallMap) list.Add((from, to));
        }
        return list;
    }
}
