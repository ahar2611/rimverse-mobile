// Checks and times what tools/dotnet-runtime changes, without the game: per-thread values must be right in
// every thread, and it prints how long the runtime's own small jobs take. Started by run-on-phone.sh.
//   check.dll <file the report is added to> <label>        (Console output goes to logcat on Android)
using System.Diagnostics;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Runtime.Loader;
using System.Text;
using System.Xml.Linq;

struct Mixed { public long A, B, C; public string S; }

static class Plain
{
    [ThreadStatic] public static int I;
    [ThreadStatic] public static long L;
    [ThreadStatic] public static double D;
    [ThreadStatic] public static string S;
    [ThreadStatic] public static List<int> List;
    [ThreadStatic] public static Mixed M;
}

static class WithInit { static readonly int start = Environment.TickCount; [ThreadStatic] public static int V; [ThreadStatic] public static object O; public static int Start => start; }
static class Generic<T> { [ThreadStatic] public static T V; [ThreadStatic] public static int N; }
class Node { public Node Next; public int V; }

static class Program
{
    const MethodImplOptions Alone = MethodImplOptions.NoInlining;
    static int errors;
    static StreamWriter report;

    static void Check(bool ok, string what)
    {
        if (ok || Interlocked.Increment(ref errors) > 20) return;
        lock (report) report.WriteLine("  WRONG: " + what);
    }

    [MethodImpl(Alone)] static void AddTen() { for (int i = 0; i < 10; i++) { Plain.I++; Plain.L += i; Plain.D += 0.5; } }
    [MethodImpl(Alone)] static void Objects(int k) { Plain.S = "s" + k; (Plain.List ??= new List<int>()).Add(k); Plain.M.A += k; Plain.M.S = Plain.S; WithInit.V += k; WithInit.O = Plain.S; }
    [MethodImpl(Alone)] static void Put<T>(T v) { Generic<T>.V = v; Generic<T>.N++; }

    static void OneThread(int id, int rounds)
    {
        Plain.I = 0; Plain.L = 0; Plain.D = 0; Plain.List = null; Plain.M = default; WithInit.V = 0;
        Generic<int>.N = 0; Generic<string>.N = 0; Generic<object>.N = 0;
        long sum = 0;
        for (int r = 0; r < rounds; r++)
        {
            AddTen(); Objects(r); Put(r); Put("x" + r); Put<object>(Plain.S); sum += r;
            Check(Plain.S == "s" + r && (string)WithInit.O == "s" + r, "object, thread " + id);
            Check(Generic<int>.V == r && Generic<string>.V == "x" + r && (string)Generic<object>.V == "s" + r, "generic, thread " + id);
            if (r % 200 == 0) { GC.Collect(r % 400 == 0 ? 0 : 2); Thread.Yield(); }
        }
        Check(Plain.I == rounds * 10 && Plain.L == 45L * rounds && Plain.D == 5.0 * rounds, "numbers, thread " + id);
        Check(Plain.List.Count == rounds && Plain.M.A == sum && Plain.M.S == Plain.S && WithInit.V == (int)sum, "struct and list, thread " + id);
        Check(Generic<int>.N == rounds && Generic<string>.N == rounds && Generic<object>.N == rounds, "generic counts, thread " + id);
    }

    [MethodImpl(Alone)] static void Unloadable()
    {
        var context = new AssemblyLoadContext("check", isCollectible: true);
        var copy = context.LoadFromAssemblyPath(typeof(Program).Assembly.Location).GetType("Program");
        copy.GetField("report", BindingFlags.Static | BindingFlags.NonPublic).SetValue(null, report);
        copy.GetMethod("OneThread", BindingFlags.Static | BindingFlags.NonPublic).Invoke(null, [5000, 400]);
        Check((int)copy.GetField("errors", BindingFlags.Static | BindingFlags.NonPublic).GetValue(null) == 0, "unloadable assembly");
        context.Unload();
    }

    [MethodImpl(Alone)] static int ReadList() { Plain.List ??= new List<int>(); return Plain.List.Count; }
    [MethodImpl(Alone)] static int Bump() => ++Plain.I;
    [MethodImpl(Alone)] static object NewNode() => new Node();

    static void Time(string name, Action job)
    {
        for (int i = 0; i < 3; i++) job();
        Thread.Sleep(150);                       // lets the optimised code arrive
        for (int i = 0; i < 3; i++) job();
        double best = double.MaxValue;
        for (int i = 0; i < 7; i++) { long t = Stopwatch.GetTimestamp(); job(); best = Math.Min(best, Stopwatch.GetElapsedTime(t).TotalMilliseconds); }
        report.WriteLine($"  {name}\t{best:F2} ms");
    }

    static void TimeOnce(string name, Action job)
    {
        long t = Stopwatch.GetTimestamp(); job();
        report.WriteLine($"  {name}\t{Stopwatch.GetElapsedTime(t).TotalMilliseconds:F1} ms");
    }

    static void Compile(string assembly)
    {
        int n = 0;
        foreach (var type in Assembly.Load(assembly).GetTypes().Where(t => !t.ContainsGenericParameters))
            foreach (var m in type.GetMethods(BindingFlags.DeclaredOnly | BindingFlags.Instance | BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic))
            {
                if (n >= 6000 || m.IsAbstract || m.ContainsGenericParameters) continue;
                try { RuntimeHelpers.PrepareMethod(m.MethodHandle); n++; } catch (Exception) { }
            }
    }

    internal static void ColdJob()
    {
        var text = new StringBuilder("<Defs>");
        for (int i = 0; i < 20000; i++) text.Append("<ThingDef Name=\"n").Append(i).Append("\"><defName>d").Append(i).Append("</defName><stats><li>").Append(i % 7).Append("</li><li>2</li></stats></ThingDef>");
        var groups = XDocument.Parse(text.Append("</Defs>").ToString()).Root.Elements()
            .GroupBy(e => e.Element("stats").Elements().First().Value)
            .ToDictionary(g => g.Key, g => g.Select(e => e.Element("defName").Value).OrderBy(s => s, StringComparer.Ordinal).ToList());
        Check(groups.Count == 7 && groups.Values.Sum(l => l.Count) == 20000, "xml job");
    }

    static int Main(string[] args)
    {
        long start = Stopwatch.GetTimestamp();
        report = new StreamWriter(args[0], append: true) { AutoFlush = true };
        AppDomain.CurrentDomain.UnhandledException += (_, e) => { lock (report) report.WriteLine("  STOPPED: " + e.ExceptionObject); };
        report.WriteLine($"{args[1]}\t.NET {Environment.Version}\tprocess start to Main {(DateTime.Now - Process.GetCurrentProcess().StartTime).TotalMilliseconds:F0} ms");
        if (args.Length > 2 && args[2] == "keep") { Check(Keep.Run(report), "kept measurements"); report.WriteLine("  wrong: " + errors); return errors == 0 ? 0 : 1; }
        if (args.Length > 2 && args[2] == "quick") { Check(Quick.Run(report), "quick parsers"); report.WriteLine("  wrong: " + errors); return errors == 0 ? 0 : 1; }
        if (args.Length > 2 && args[2] == "loops") { Check(Loops.Run(report), "long loops"); report.WriteLine("  wrong: " + errors); return errors == 0 ? 0 : 1; }
        TimeOnce("compile 6000 methods (Linq.Expressions)", () => Compile("System.Linq.Expressions"));
        TimeOnce("compile 6000 methods (DataContractSerialization)", () => Compile("System.Private.DataContractSerialization"));
        TimeOnce("compile 6000 methods (Xml)", () => Compile("System.Private.Xml"));
        TimeOnce("cold xml and linq job", ColdJob);
        Time("5M reads of a [ThreadStatic] list", () => { for (int k = 0; k < 5_000_000; k++) ReadList(); });
        Time("5M times [ThreadStatic] ++", () => { for (int k = 0; k < 5_000_000; k++) Bump(); });
        Time("5M new small objects", () => { for (int k = 0; k < 5_000_000; k++) NewNode(); });
        Time("3M locks", () => { var o = new object(); for (int k = 0; k < 3_000_000; k++) lock (o) { } });
        Time("full GC with 300k objects", () => { Node n = null; for (int k = 0; k < 300_000; k++) n = new Node { Next = n, V = k }; GC.Collect(); GC.KeepAlive(n); });
        report.WriteLine($"  all timings\t{Stopwatch.GetElapsedTime(start).TotalMilliseconds:F0} ms");

        for (int wave = 0; wave < 3; wave++)
        {
            var threads = Enumerable.Range(wave * 10, 6).Select(id => new Thread(() => OneThread(id, 2000))).ToList();
            threads.ForEach(t => t.Start());
            OneThread(99, 2000);
            threads.ForEach(t => t.Join());
            Parallel.For(0, 16, i => OneThread(1000 + i, 200));
            Unloadable();
        }
        GC.Collect(); GC.WaitForPendingFinalizers(); GC.Collect();
        int caught = 0;
        for (int i = 0; i < 1000; i++) try { _ = ((List<int>)(i < 0 ? new List<int>() : null)).Count; } catch (NullReferenceException) { caught++; }
        Check(caught == 1000, "null errors");
        report.WriteLine("  wrong: " + errors);
        return errors == 0 ? 0 : 1;
    }
}
