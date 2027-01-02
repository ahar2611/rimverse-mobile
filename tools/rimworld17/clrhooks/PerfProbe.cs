// PerfProbe: what makes the game stutter on a phone (weaker phones, 2026-12-19).
//
// A background thread wakes once a second and reads the frame gaps that libglfw.so's rd_frame_tick
// measures at each present (rd_frame_stats), next to the runtime's own counters for that second:
// collections per generation, GC pause time, bytes allocated and methods JIT-compiled. A second with a
// gap over 50 ms is logged as a "hitch" line with those counters, so the log shows whether a stutter
// came with a collection, a burst of JIT work, or neither (game logic, the GPU, the phone's governor).
// It also says what the game's own thread did in that second: time on a core, time ready but without a
// core, and page faults (memory touched for the first time, or read back from swap or storage). What is
// left of the second it was asleep: waiting for the GPU, a lock, a collection or the next frame.
// A frame that began before that second (a save can take 1.4 s) gets the figures of the 2 or 3 seconds it
// lasted, and the line says so ("over 3 s").
// Every 30 s a "perf" line sums the window. Lines go to logcat (tag RimDroid/clrhooks), which the
// launcher keeps in the game's log and in exported reports.
//
// Switches, from the instance's environment field (ClrActivity passes RIMVERSE_* through):
//  - RIMVERSE_PROBE=0 turns the probe off.
//  - RIMVERSE_TURBO=0/30: turbo ticks off, or allowed down to 30 fps (Turbo.cs; default floor 60).
//  - RIMVERSE_PREJIT=1 compiles the game's methods ahead of their first call on a low-priority thread,
//    once the game has been drawing for a while, so opening a screen for the first time does not
//    stall on the JIT. Off by default: it costs memory for code and a core for a minute; to be measured.
using System;
using System.Reflection;
using System.Runtime;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Threading;

internal static class PerfProbe
{
    const string Tag = "RimDroid/clrhooks";
    const int WindowSeconds = 30;
    const int MaxHitchLinesPerWindow = 12;

    static int started;
    static int prejitStarted;
    static int gameTid;      // 0 until libglfw knows it: the thread that starts .NET isn't the one the game runs on

    [DllImport("glfw")]
    static extern void rd_frame_stats(out ulong frames, out uint maxUs, out uint over50, out uint over100);

    [DllImport("glfw")]
    static extern int rd_game_tid();

    [DllImport("vulkan")]
    static extern long rd_gpu_wait_ns();

    static long GpuWaitNs()
    {
        try { return rd_gpu_wait_ns(); } catch { return -1; }
    }

    [DllImport("c")]
    static extern int gettid();

    [DllImport("c")]
    static extern int setpriority(int which, int who, int prio);

    [DllImport("log", EntryPoint = "__android_log_write")]
    static extern int AndroidLog(int priority, string tag, string text);

    static void Log(string text)
    {
        try { AndroidLog(4, Tag, text); } catch { }
    }

    internal static void LogLine(string text) { Log(text); }

    static bool Switch(string name, bool fallback)
    {
        string v = Environment.GetEnvironmentVariable(name);
        if (string.IsNullOrEmpty(v)) return fallback;
        return v != "0" && !v.Equals("false", StringComparison.OrdinalIgnoreCase);
    }

    /// <summary>From StartupHook.Initialize, before the game's Main.</summary>
    public static void Start()
    {
        if (Interlocked.Exchange(ref started, 1) != 0) return;
        if (!Switch("RIMVERSE_PROBE", true)) { Log("perf probe off (RIMVERSE_PROBE=0)"); return; }
        var t = new Thread(Run) { IsBackground = true, Name = "Rimverse perf probe" };
        t.Start();
    }

    /// <summary>From StartupHook.OnAssemblyLoad when the game's own assembly arrives.</summary>
    public static void GameAssemblyLoaded(Assembly game)
    {
        Turbo.SetGame(game);
        if (!Switch("RIMVERSE_PREJIT", false)) return;
        if (Interlocked.Exchange(ref prejitStarted, 1) != 0) return;
        var t = new Thread(() => Prejit(game)) { IsBackground = true, Name = "Rimverse prejit" };
        t.Start();
    }

    struct Counters
    {
        public int Gen0, Gen1, Gen2;
        public TimeSpan Pause;
        public long Allocated;
        public long JitMethods;
        public TimeSpan JitTime;

        public static Counters Now()
        {
            return new Counters
            {
                Gen0 = GC.CollectionCount(0),
                Gen1 = GC.CollectionCount(1),
                Gen2 = GC.CollectionCount(2),
                Pause = GC.GetTotalPauseDuration(),
                Allocated = GC.GetTotalAllocatedBytes(false),
                JitMethods = JitInfo.GetCompiledMethodCount(false),
                JitTime = JitInfo.GetCompilationTime(false),
            };
        }

        public static string Delta(Counters a, Counters b)
        {
            return "gc " + (b.Gen0 - a.Gen0) + "/" + (b.Gen1 - a.Gen1) + "/" + (b.Gen2 - a.Gen2)
                + " pause " + Ms(b.Pause - a.Pause) + " ms"
                + " alloc " + ((b.Allocated - a.Allocated) >> 20) + " MB"
                + " | jit " + (b.JitMethods - a.JitMethods) + " methods " + Ms(b.JitTime - a.JitTime) + " ms";
        }

        static long Ms(TimeSpan t) { return (long)t.TotalMilliseconds; }
    }

    // The game thread's totals so far, from the kernel. A phone that does not keep one of them leaves it at 0.
    struct GameThread
    {
        public int Tid;
        public long CoreNs, QueuedNs, Faults, StorageFaults;

        public static GameThread Now()
        {
            int tid = 0;
            try { tid = rd_game_tid(); } catch { }
            if (tid != gameTid) { gameTid = tid; Log("perf probe: the game's thread is " + tid + " (process " + Environment.ProcessId + ")"); }
            var t = new GameThread { Tid = tid };
            if (tid == 0) return t;
            string dir = "/proc/self/task/" + gameTid;
            try
            {
                string[] sched = System.IO.File.ReadAllText(dir + "/schedstat").Split(' ');
                t.CoreNs = long.Parse(sched[0]);
                t.QueuedNs = long.Parse(sched[1]);
            }
            catch { }
            try
            {
                // "tid (name) state ppid ...": the name can hold spaces and brackets, so count from its end.
                string stat = System.IO.File.ReadAllText(dir + "/stat");
                string[] f = stat.Substring(stat.LastIndexOf(')') + 2).Split(' ');
                t.Faults = long.Parse(f[7]);
                t.StorageFaults = long.Parse(f[9]);
            }
            catch { }
            return t;
        }

        public static string Delta(GameThread a, GameThread b)
        {
            if (b.Tid == 0) return "game thread not known yet";
            if (a.Tid != b.Tid) return "game thread new";   // totals of two threads don't compare
            return "game thread " + (b.CoreNs - a.CoreNs) / 1000000 + " ms on a core, " + (b.QueuedNs - a.QueuedNs) / 1000000
                + " ms waiting for one, " + (b.Faults - a.Faults) + " page faults, " + (b.StorageFaults - a.StorageFaults) + " from storage or swap";
        }
    }

    // The last full collection when it is a new one: whether the game stood still for all of it, and for how long.
    static long fullSeen;

    static string FullCollection()
    {
        try
        {
            GCMemoryInfo back = GC.GetGCMemoryInfo(GCKind.Background), stop = GC.GetGCMemoryInfo(GCKind.FullBlocking);
            GCMemoryInfo g = back.Index > stop.Index ? back : stop;
            if (g.Index <= fullSeen) return "";
            fullSeen = g.Index;
            double ms = 0;
            foreach (TimeSpan p in g.PauseDurations) ms += p.TotalMilliseconds;
            return " | full gc " + (g.Concurrent ? "in the background" : g.Compacted ? "blocking, compacting" : "blocking") + ", stopped the game " + (long)ms + " ms";
        }
        catch { return ""; }
    }

    static void Run()
    {
        try { setpriority(0, gettid(), 10); } catch { }
        bool frames = true;
        try { rd_frame_stats(out _, out _, out _, out _); }
        catch (Exception e) { frames = false; Log("perf probe: no frame stats (" + e.GetType().Name + "), runtime counters only"); }
        Log("perf probe on: gc " + (GCSettings.IsServerGC ? "server" : "workstation")
            + (GCSettings.LatencyMode == GCLatencyMode.Interactive ? " concurrent" : " " + GCSettings.LatencyMode)
            + ", cpus " + Environment.ProcessorCount);

        Counters windowStart = Counters.Now();
        GameThread windowThread = GameThread.Now();
        // The figures at the start of each of the last seconds, the newest first.
        var second = new Counters[4];
        var secondThread = new GameThread[4];
        Array.Fill(second, windowStart);
        Array.Fill(secondThread, windowThread);
        long gpuWaitStart = GpuWaitNs();
        ulong windowFrames = 0, lastFrames = 0;
        uint windowMaxUs = 0, window50 = 0, window100 = 0;
        int seconds = 0, hitchLines = 0;
        if (frames) { rd_frame_stats(out lastFrames, out _, out _, out _); }

        while (true)
        {
            Thread.Sleep(1000);
            try { Turbo.Tick(); } catch (Exception e) { Log("turbo stopped: " + e.GetType().Name + ": " + e.Message); }
            try
            {
                Counters now = Counters.Now();
                GameThread nowThread = GameThread.Now();
                string full = FullCollection();   // known when it is over, which can be seconds after it began
                if (full.Length > 0) Log("gc:" + full.Substring(2));
                if (frames)
                {
                    rd_frame_stats(out ulong total, out uint maxUs, out uint over50, out uint over100);
                    ulong drawn = total - lastFrames;
                    lastFrames = total;
                    windowFrames += drawn;
                    if (maxUs > windowMaxUs) windowMaxUs = maxUs;
                    window50 += over50;
                    window100 += over100;
                    if (over50 > 0 && hitchLines < MaxHitchLinesPerWindow)
                    {
                        hitchLines++;
                        // The longest frame ended in this second. Go back far enough to have all of it.
                        int back = Math.Min((int)(maxUs / 1000000) + (maxUs > 500000 ? 1 : 0), second.Length - 1);
                        string over = back > 0 ? "over " + (back + 1) + " s: " : "";
                        Log("hitch: " + drawn + " frames, longest " + (maxUs / 1000) + " ms, " + over50 + " >50 ms, "
                            + over100 + " >100 ms | " + over + Counters.Delta(second[back], now) + " | " + GameThread.Delta(secondThread[back], nowThread));
                    }
                }
                Array.Copy(second, 0, second, 1, second.Length - 1);
                Array.Copy(secondThread, 0, secondThread, 1, secondThread.Length - 1);
                second[0] = now;
                secondThread[0] = nowThread;
                if (++seconds < WindowSeconds) continue;

                long heapMb = -1;
                try { heapMb = GC.GetGCMemoryInfo().HeapSizeBytes >> 20; } catch { }
                long gpuWaitNow = GpuWaitNs();
                string gpuWait = gpuWaitStart >= 0 && gpuWaitNow >= gpuWaitStart
                    ? " | gpu wait " + ((gpuWaitNow - gpuWaitStart) / 10000000L / seconds) + "%" : "";
                gpuWaitStart = gpuWaitNow;
                Log("perf " + seconds + "s: "
                    + (frames ? windowFrames + " frames (" + (windowFrames / (ulong)seconds) + " fps), longest "
                        + (windowMaxUs / 1000) + " ms, " + window50 + " >50 ms, " + window100 + " >100 ms | " : "")
                    + Counters.Delta(windowStart, now) + " | heap " + heapMb + " MB" + gpuWait + " | " + GameThread.Delta(windowThread, nowThread));
                windowStart = now;
                windowThread = nowThread;
                windowFrames = 0; windowMaxUs = 0; window50 = 0; window100 = 0;
                seconds = 0; hitchLines = 0;
            }
            catch (Exception e)
            {
                Log("perf probe stopped: " + e.GetType().Name + ": " + e.Message);
                return;
            }
        }
    }

    // Compile every plain method of the game's assembly before its first call. Waits until the game
    // has been up for a while (the main menu), runs at the lowest priority, and skips what cannot be
    // compiled ahead (open generics, abstract and runtime-provided methods).
    static void Prejit(Assembly game)
    {
        try { setpriority(0, gettid(), 19); } catch { }
        Thread.Sleep(20000);
        var clock = System.Diagnostics.Stopwatch.StartNew();
        long jitBefore = JitInfo.GetCompiledMethodCount(false);
        int done = 0, failed = 0;
        Type[] types;
        try { types = game.GetTypes(); }
        catch (ReflectionTypeLoadException e) { types = e.Types; }
        const BindingFlags all = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance
            | BindingFlags.Static | BindingFlags.DeclaredOnly;
        foreach (Type t in types)
        {
            if (t == null || t.ContainsGenericParameters) continue;
            MethodBase[] methods;
            try
            {
                MethodInfo[] m = t.GetMethods(all);
                ConstructorInfo[] c = t.GetConstructors(all);
                methods = new MethodBase[m.Length + c.Length];
                m.CopyTo(methods, 0);
                c.CopyTo(methods, m.Length);
            }
            catch { continue; }
            foreach (MethodBase mb in methods)
            {
                if (mb.IsAbstract || mb.ContainsGenericParameters) continue;
                MethodImplAttributes impl = mb.MethodImplementationFlags;
                if ((impl & (MethodImplAttributes.Runtime | MethodImplAttributes.InternalCall)) != 0) continue;
                if ((mb.Attributes & MethodAttributes.PinvokeImpl) != 0) continue;
                try { RuntimeHelpers.PrepareMethod(mb.MethodHandle); done++; }
                catch { failed++; }
            }
        }
        Log("prejit " + game.GetName().Name + ": " + done + " methods (" + failed + " skipped), "
            + (JitInfo.GetCompiledMethodCount(false) - jitBefore) + " compiled, "
            + clock.ElapsedMilliseconds + " ms");
    }
}
