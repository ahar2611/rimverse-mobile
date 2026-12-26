// FastCores: does the game's own thread run on the phone's fast cores, and is it worth keeping it there (cheap phones, 2026-12-25)?
//
// Most cheap phones have two fast cores and six slow ones. A slow core does half the work of a fast one on the moto g04 (544 of 1024 by the
// kernel's own table) and a third on the Galaxy A15 (348 of 1024). A big colony is held up by one thread, the game's own, so every moment it spends
// on a slow core costs twice or three times as much. Android moves a busy thread to a fast core by itself, but nobody promises that it stays
// there: the drawing thread, .NET's compiler and other apps want the same two. (The big core pinning in glfw_android.c is for phones with at
// least three big cores and leaves these phones alone.)
//
// Off unless asked for, from the instance's environment field:
//  - RIMVERSE_FAST_CORES=1      the game's thread stays on the fastest cores
//  - RIMVERSE_FAST_CORES=3      the drawing thread too
//  - RIMVERSE_FAST_CORES=turns  measures: 6 seconds left to Android, 6 seconds kept there, and so on, in one and the same game, with a line for
//                               each turn and a sum every ten. "turns:10:013" = 10 seconds, and the three ways 0, 1 and 3 in turns.
// Lines go to logcat (tag RimDroid/clrhooks) and start with "cores:".
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

internal static unsafe class FastCores
{
    const int Look = 50;   // ms between two looks at where the threads are

    [DllImport("glfw")] static extern int rd_game_tid();
    [DllImport("glfw")] static extern ulong rd_frame_count();
    [DllImport("c")] static extern int gettid();
    [DllImport("c")] static extern int setpriority(int which, int who, int prio);
    [DllImport("c", SetLastError = true)] static extern int sched_setaffinity(int tid, nint size, ulong* cores);

    internal static Assembly Game;   // the game's assembly, once it is there

    static ulong fast, every;
    static int turn = 6;
    static int[] ways = { 0, 1 };
    static bool turns;

    public static void Start()
    {
        string v = Environment.GetEnvironmentVariable("RIMVERSE_FAST_CORES");
        if (string.IsNullOrEmpty(v) || v == "0") return;
        string[] p = v.Split(':');
        turns = p[0] == "turns";
        if (turns)
        {
            if (p.Length > 1 && int.TryParse(p[1], out int s) && s > 1) turn = s;
            if (p.Length > 2 && p[2].Length > 0) ways = Array.ConvertAll(p[2].ToCharArray(), c => c - '0');
        }
        else ways = new[] { int.TryParse(p[0], out int w) ? w : 1 };
        string table = Table();
        if (fast == 0) { PerfProbe.LogLine("cores: all alike, nothing to choose (" + table + ")"); return; }
        PerfProbe.LogLine("cores: " + (turns ? turn + " s each way in turns" : "way " + ways[0]) + ", cores and what they can do: " + table);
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
        long best = 0;
        foreach (long n in can) best = Math.Max(best, n);
        for (int c = 0; c < can.Count; c++)
        {
            every |= 1UL << c;
            if (best > 0 && can[c] * 10 >= best * 9) fast |= 1UL << c;
        }
        if (fast == every) fast = 0;
        return string.Join(" ", can);
    }

    static long Number(string file)
    {
        try { return long.Parse(File.ReadAllText(file).Trim(), CultureInfo.InvariantCulture); } catch { return 0; }
    }

    /// <summary>One thread over a turn: its time on a core, its time waiting for one, and how often it was seen running, there and on a fast one.</summary>
    sealed class Watched
    {
        public int Tid, Seen, SeenFast;
        long core, wait;
        public double Core, Wait;

        public void From(int tid) { Tid = tid; Seen = SeenFast = 0; Times(out core, out wait); }
        public void To() { Times(out long c, out long w); Core = (c - core) / 1e6; Wait = (w - wait) / 1e6; }

        void Times(out long c, out long w)
        {
            c = w = 0;
            if (Tid == 0) return;
            try { string[] f = File.ReadAllText("/proc/self/task/" + Tid + "/schedstat").Split(' '); c = long.Parse(f[0]); w = long.Parse(f[1]); } catch { }
        }

        public void Peek()
        {
            if (Tid == 0) return;
            string[] f = Stat(Tid, out _);
            if (f == null || f[0] != "R") return;
            Seen++;
            if (int.TryParse(f[36], out int on) && on >= 0 && on < 64 && (fast >> on & 1) != 0) SeenFast++;
        }

        public string Words(double ms) => (int)(100 * Core / ms) + " % on a core (" + (Seen == 0 ? "never seen" : 100 * SeenFast / Seen + " % of it fast")
            + "), " + (100 * Wait / ms).ToString("0.0", CultureInfo.InvariantCulture) + " % waiting for one";
    }

    /// <summary>"tid (name) state ppid ...": the name can hold spaces and brackets, so what follows is counted from its end.</summary>
    static string[] Stat(int tid, out string name)
    {
        name = "";
        try
        {
            string s = File.ReadAllText("/proc/self/task/" + tid + "/stat");
            int a = s.IndexOf('('), b = s.LastIndexOf(')');
            name = s.Substring(a + 1, b - a - 1);
            return s.Substring(b + 2).Split(' ');
        }
        catch { return null; }
    }

    /// <summary>The engine's drawing thread. Android has a small one of the same name in every app: the busier one is ours.</summary>
    static int Drawing()
    {
        int best = 0;
        long most = -1;
        foreach (string d in Directory.GetDirectories("/proc/self/task"))
        {
            if (!int.TryParse(Path.GetFileName(d), out int tid)) continue;
            string[] f = Stat(tid, out string name);
            if (f == null || name != "RenderThread") continue;
            long work = long.Parse(f[11]) + long.Parse(f[12]);
            if (work > most) { most = work; best = tid; }
        }
        return best;
    }

    static string Keep(int tid, bool there)
    {
        if (tid == 0) return "";
        ulong cores = there ? fast : every;
        return sched_setaffinity(tid, sizeof(ulong), &cores) == 0 ? "" : ", refused (" + Marshal.GetLastPInvokeError() + ")";
    }

    // The game's own count of steps and its speed, read from outside. 0 steps: no colony yet.
    static PropertyInfo current, ticks, speed;
    static FieldInfo manager;

    static bool Steps(out int n, out int at)
    {
        n = at = 0;
        try
        {
            if (current == null)
            {
                if (Game == null) return false;
                current = Game.GetType("Verse.Current").GetProperty("Game");
                manager = Game.GetType("Verse.Game").GetField("tickManager");
                ticks = Game.GetType("Verse.TickManager").GetProperty("TicksGame");
                speed = Game.GetType("Verse.TickManager").GetProperty("CurTimeSpeed");
            }
            object g = current.GetValue(null), m = g == null ? null : manager.GetValue(g);
            if (m == null) return false;
            n = (int)ticks.GetValue(m);
            at = Convert.ToInt32(speed.GetValue(m));
            return true;
        }
        catch { return false; }
    }

    sealed class Sum { public double Ms, Steps, Pictures, Core, Wait; public int Seen, Fast, Turns; }

    static void Run()
    {
        try { setpriority(0, gettid(), 10); } catch { }
        var sums = new SortedDictionary<int, Sum>();
        var game = new Watched();
        var draw = new Watched();
        int n = 0, told = 0;
        try
        {
            while (true)
            {
                int gameTid = rd_game_tid();
                if (gameTid == 0) { Thread.Sleep(1000); continue; }
                int drawTid = Drawing();
                // Each round starts one further, or a phone that changes something every 30 seconds would always do it in the same way's turn.
                int way = ways[(n % ways.Length + n / ways.Length) % ways.Length];
                string refused = Keep(gameTid, (way & 1) != 0) + Keep(drawTid, (way & 2) != 0);
                if (!turns)
                {
                    if (told++ == 0 || refused.Length > 0 && told < 5) PerfProbe.LogLine("cores: the game's thread " + gameTid + ((way & 2) != 0 ? " and the drawing thread " + drawTid : "") + " kept on the fast cores" + refused);
                    Thread.Sleep(5000);
                    continue;
                }
                game.From(gameTid);
                draw.From(drawTid);
                bool same = Steps(out int from, out int at);
                ulong pictures = rd_frame_count();
                var clock = System.Diagnostics.Stopwatch.StartNew();
                while (clock.ElapsedMilliseconds < turn * 1000)
                {
                    Thread.Sleep(Look);
                    game.Peek();
                    draw.Peek();
                    if (same) same = Steps(out _, out int now) && now == at;
                }
                game.To();
                draw.To();
                double ms = clock.Elapsed.TotalMilliseconds;
                n++;
                Steps(out int to, out _);
                pictures = rd_frame_count() - pictures;
                if (!same || to <= from) continue;   // no colony, paused, or the speed was changed
                PerfProbe.LogLine("cores: way " + way + ", speed " + at + ": " + F((to - from) * 1000 / ms) + " steps/s, " + F(pictures * 1000 / ms) + " fps | game "
                    + game.Words(ms) + " | drawing " + draw.Words(ms) + refused);
                int key = at * 10 + way;
                if (!sums.TryGetValue(key, out Sum s)) sums[key] = s = new Sum();
                s.Ms += ms; s.Steps += to - from; s.Pictures += pictures; s.Core += game.Core; s.Wait += game.Wait; s.Seen += game.Seen; s.Fast += game.SeenFast; s.Turns++;
                if (++told % 10 != 0) continue;
                var all = new StringBuilder("cores: SUM");
                foreach (var e in sums)
                    all.Append(" | speed ").Append(e.Key / 10).Append(" way ").Append(e.Key % 10).Append(", ").Append(e.Value.Turns).Append(" turns: ").Append(F(e.Value.Steps * 1000 / e.Value.Ms))
                        .Append(" steps/s, ").Append(F(e.Value.Pictures * 1000 / e.Value.Ms)).Append(" fps, on a core ").Append(F(100 * e.Value.Core / e.Value.Ms)).Append(" %, fast ").Append(e.Value.Seen == 0 ? 0 : 100 * e.Value.Fast / e.Value.Seen)
                        .Append(" %, waiting ").Append(F(100 * e.Value.Wait / e.Value.Ms)).Append(" %");
                PerfProbe.LogLine(all.ToString());
            }
        }
        catch (Exception e) { PerfProbe.LogLine("cores: stopped: " + e.GetType().Name + ": " + e.Message); }
    }

    static string F(double x) => x.ToString("0.0", CultureInfo.InvariantCulture);
}
