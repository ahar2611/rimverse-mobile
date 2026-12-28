// StartCores: does the thread that the player waits for get the phone's fast cores while the game starts (cheap phones, 2026-12-28)?
//
// A start is one thread's work after another: the thread that loads the game, then the game's own. Beside them .NET compiles code on up to three
// threads of its own, for 57 s in all in an 87 s start with 63 mods on a moto g04, and our mod prepares patches on another. That phone has two fast
// cores and six that do half the work. Whenever a busy helper sits on a fast core, the thread that counts sits on a slow one and the player waits
// twice as long for that piece. Android spreads busy threads evenly; it can't know which of them somebody waits for. We do.
//
// Off unless asked for, from the instance's environment field: RIMVERSE_START_CORES, any of these letters together:
//  - w  only look
//  - l  the thread that is waited for (loading, then the game's own) stays on the fast cores
//  - t  .NET's thread that makes the faster versions of code stays on the slow ones
//  - p  our own threads that prepare patches stay there too
// "lt:c0" = with these cores as the fast ones (hex), for a machine whose cores are all alike.
// Everything goes back to Android when the start is over. Only for phones with two or three fast cores: one alone is too few for this, and more
// than three are glfw_android.c's.
// Lines go to logcat (tag RimDroid/clrhooks) and start with "start cores:". They say for how long each thread was waited for, how much of that time
// it was on a core at all, and how much of it on a fast one.
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;

internal static unsafe class StartCores
{
    const int Look = 50, Rounds = 4;   // ms between two looks at the busy threads; every fourth looks for new ones
    const string Loading = "game loading";

    [DllImport("glfw")] static extern int rd_game_tid();
    [DllImport("c")] static extern int gettid();
    [DllImport("c")] static extern int setpriority(int which, int who, int prio);
    [DllImport("c", SetLastError = true)] static extern int sched_setaffinity(int tid, nint size, ulong* cores);
    [DllImport("c", SetLastError = true)] static extern int sched_getaffinity(int tid, nint size, ulong* cores);

    internal static Assembly Game;             // the game's assembly, once it is there
    internal static volatile bool ModsAreHere; // the first mod's library is loaded: the game's own classes are ready by then

    static ulong fast, every;
    static bool keepWaited, slowCompiler, slowPatches;

    public static void Start()
    {
        string v = Environment.GetEnvironmentVariable("RIMVERSE_START_CORES");
        if (string.IsNullOrEmpty(v) || v == "0") return;
        string[] p = v.Split(':');
        keepWaited = p[0].Contains('l');
        slowCompiler = p[0].Contains('t');
        slowPatches = p[0].Contains('p');
        ulong mine;
        if (sched_getaffinity(0, sizeof(ulong), &mine) < 0) return;
        every = mine;
        string table = Table();
        if (p.Length > 1 && ulong.TryParse(p[1], NumberStyles.HexNumber, CultureInfo.InvariantCulture, out ulong given)) fast = given & every;
        int n = System.Numerics.BitOperations.PopCount(fast);
        if (n < 2 || n > 3 || fast == every)
        {
            PerfProbe.LogLine("start cores: left alone, " + n + " fast ones (" + table + ")");
            return;
        }
        PerfProbe.LogLine("start cores: way " + p[0] + ", " + n + " fast ones of " + System.Numerics.BitOperations.PopCount(every) + " (" + table + ")");
        new Thread(Run) { IsBackground = true, Name = "Rimverse cores" }.Start();
    }

    /// <summary>What each core can do by the kernel's table. The fast ones: within a tenth of the fastest.</summary>
    static string Table()
    {
        var can = new List<long>();
        for (int c = 0; c < 64; c++)
        {
            string at = "/sys/devices/system/cpu/cpu" + c;
            if (!Directory.Exists(at)) break;
            long n = Number(at + "/cpu_capacity");
            can.Add(n > 0 ? n : Number(at + "/cpufreq/cpuinfo_max_freq"));
        }
        long best = can.Count == 0 ? 0 : can.Max();
        for (int c = 0; c < can.Count; c++)
            if (best > 0 && can[c] * 10 >= best * 9) fast |= 1UL << c;
        fast &= every;
        return string.Join(" ", can);
    }

    static long Number(string file)
    {
        try { return long.Parse(File.ReadAllText(file).Trim(), CultureInfo.InvariantCulture); } catch { return 0; }
    }

    sealed class Watched
    {
        public int Tid, Nice;
        public string Name = "";
        public ulong Kept, Had;        // what it was given, 0 = nothing; and before the end
        public bool Busy;
        public long Core, Wait;        // ns so far, as the kernel counts
        public double Did, OnFast, Waited;   // ms since we look at it
        public double Asked, AskedCore, AskedFast, AskedWait;   // ms while the player waited for it
        long scanCore;

        /// <summary>What happened since the last look. False: the thread is gone.</summary>
        public bool Next(double ms, bool asked)
        {
            long c, w;
            string[] f;
            try
            {
                string[] s = File.ReadAllText("/proc/self/task/" + Tid + "/schedstat").Split(' ');
                c = long.Parse(s[0], CultureInfo.InvariantCulture);
                w = long.Parse(s[1], CultureInfo.InvariantCulture);
                string t = File.ReadAllText("/proc/self/task/" + Tid + "/stat");
                int a = t.IndexOf('('), b = t.LastIndexOf(')');
                Name = t.Substring(a + 1, b - a - 1);
                f = t.Substring(b + 2).Split(' ');
            }
            catch { return false; }
            double did = (c - Core) / 1e6, waited = (w - Wait) / 1e6;
            bool first = Core == 0 && Wait == 0;
            Core = c; Wait = w;
            Nice = int.Parse(f[16], CultureInfo.InvariantCulture);
            int on = int.Parse(f[36], CultureInfo.InvariantCulture);
            if (first && !asked) return true;
            double onFast = on >= 0 && on < 64 && (fast >> on & 1) != 0 ? did : 0;
            Did += did; Waited += waited; OnFast += onFast;
            if (asked) { Asked += ms; AskedCore += Math.Min(did, ms); AskedFast += Math.Min(onFast, ms); AskedWait += waited; }
            return true;
        }

        public void Scan() { Busy = Core - scanCore > 5_000_000; scanCore = Core; }

        public string Words() => Name + "/" + Tid + (Nice != 0 ? " nice " + Nice : "") + " " + S(Did) + " s on a core (" + P(OnFast, Did) + " fast), " + S(Waited) + " s waiting for one" + (Had == 0 ? "" : ", kept on the " + (Had == fast ? "fast" : "slow") + " ones");
    }

    static readonly Dictionary<int, Watched> all = new Dictionary<int, Watched>();
    static readonly List<Watched> gone = new List<Watched>();
    static string refused;

    /// <summary>0 = back to all of them.</summary>
    static void Keep(Watched t, ulong cores)
    {
        if (t.Kept == cores) return;
        ulong to = cores == 0 ? every : cores;
        if (sched_setaffinity(t.Tid, sizeof(ulong), &to) != 0 && refused == null) refused = "no core for " + t.Name + " (" + Marshal.GetLastPInvokeError() + ")";
        t.Kept = cores;
        if (cores != 0) t.Had = cores;
    }

    static FieldInfo eventThread;
    static PropertyInfo anyEvent, state;
    static Thread named;

    /// <summary>The thread that loads, if one does. It gets a name, so that its number can be found.</summary>
    static bool Loads(out bool idle)
    {
        idle = false;
        if (!ModsAreHere || Game == null) return false;
        if (eventThread == null)
        {
            Type h = Game.GetType("Verse.LongEventHandler"), c = Game.GetType("Verse.Current");
            anyEvent = h.GetProperty("AnyEventNowOrWaiting");
            state = c.GetProperty("ProgramState");
            eventThread = h.GetField("eventThread", BindingFlags.Static | BindingFlags.NonPublic | BindingFlags.Public);
        }
        var t = (Thread)eventThread.GetValue(null);
        idle = t == null && !(bool)anyEvent.GetValue(null) && Convert.ToInt32(state.GetValue(null)) != 1;   // 1 = a map is being made
        if (t == null || !t.IsAlive) return false;
        if (t != named) { named = t; if (t.Name != Loading) t.Name = Loading; }
        return true;
    }

    static void Run()
    {
        try { setpriority(0, gettid(), 10); } catch { }
        int me = gettid(), quiet = 0;
        var clock = System.Diagnostics.Stopwatch.StartNew();
        double last = 0;
        try
        {
            ulong slow = every & ~fast;
            sched_setaffinity(0, sizeof(ulong), &slow);
            for (int round = 0; clock.ElapsedMilliseconds < 600_000; round++)
            {
                Thread.Sleep(Look);
                double now = clock.Elapsed.TotalMilliseconds, ms = now - last;
                last = now;
                bool loads = Loads(out bool idle);
                quiet = idle ? quiet + 1 : 0;
                if (quiet * Look > 3000) break;
                bool scan = round % Rounds == 0;
                if (scan)
                    foreach (string d in Directory.EnumerateDirectories("/proc/self/task"))
                        if (int.TryParse(Path.GetFileName(d.AsSpan()), out int tid) && tid != me && !all.ContainsKey(tid)) all[tid] = new Watched { Tid = tid, Busy = true };
                int game = 0;
                try { game = rd_game_tid(); } catch { }
                foreach (Watched t in all.Values.ToArray())
                {
                    bool load = t.Name == Loading;
                    if (!scan && !t.Busy && !load && t.Tid != game) continue;
                    if (!t.Next(ms, loads ? load : t.Tid == game && !idle)) { all.Remove(t.Tid); if (t.Did > 200) gone.Add(t); continue; }
                    if (scan) t.Scan();
                    // A new thread takes over the cores of the one that made it. So each gets its own word, once.
                    ulong want = keepWaited && (t.Tid == game || t.Name == Loading) ? fast
                        : slowCompiler && t.Name.StartsWith(".NET Tiered", StringComparison.Ordinal) || slowPatches && t.Name.StartsWith("Rimverse patch", StringComparison.Ordinal) ? slow : 0;
                    if (want == 0 && t.Kept == 0 && keepWaited) { ulong has = 0; if (sched_getaffinity(t.Tid, sizeof(ulong), &has) >= 0 && has == fast) t.Kept = fast; }
                    Keep(t, want);
                }
            }
        }
        catch (Exception e) { refused = e.GetType().Name + ": " + e.Message; }
        foreach (Watched t in all.Values) Keep(t, 0);
        gone.AddRange(all.Values);
        double asked = gone.Sum(t => t.Asked);
        PerfProbe.LogLine("start cores: over after " + S(clock.Elapsed.TotalMilliseconds) + " s. Waited for: " + string.Join("; ", gone.Where(t => t.Asked > 500).OrderByDescending(t => t.Asked).Select(t =>
            t.Name + " " + S(t.Asked) + " s, of these " + P(t.AskedCore, t.Asked) + " on a core, " + P(t.AskedFast, t.Asked) + " on a fast one, " + P(t.AskedWait, t.Asked) + " waiting for one")) + (refused == null ? "" : " | " + refused));
        foreach (Watched t in gone.Where(t => t.Did > 300).OrderByDescending(t => t.Did).Take(14)) PerfProbe.LogLine("start cores: " + t.Words());
        PerfProbe.LogLine("start cores: all threads together " + S(gone.Sum(t => t.Did)) + " s on a core, " + P(gone.Sum(t => t.OnFast), gone.Sum(t => t.Did)) + " of it on fast ones");
    }

    static string S(double ms) => (ms / 1000).ToString("0.0", CultureInfo.InvariantCulture);
    static string P(double part, double of) => of <= 0 ? "0 %" : (100 * part / of).ToString("0", CultureInfo.InvariantCulture) + " %";
}
