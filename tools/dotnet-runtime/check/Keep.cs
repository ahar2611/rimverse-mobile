// The fourth patch: what .NET measured is kept for the next run (DOTNET_PgoKeepPath). check.dll <report> <name> keep:
// the same work every time, with all kinds of types in the measurements. The first run writes the file, the next one must
// compute the same and compile fewer methods. A damaged file must change nothing.
using System.Diagnostics;
using System.Reflection;
using System.Runtime;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;

interface IShape { long Area(int k); }
sealed class Square : IShape { public long Area(int k) => (long)k * k; }
sealed class Line : IShape { public long Area(int k) => k; }
class Nested<T, U> : IShape { public T A; public virtual long Area(int k) => (A == null ? 1 : 2) + typeof(U).Name.Length + k; public sealed class Deep : Nested<U[], T[,]> { public override long Area(int k) => base.Area(k) * 3; } }

static class Keep
{
    const MethodImplOptions Alone = MethodImplOptions.NoInlining;
    static readonly int start = Environment.TickCount;

    [MethodImpl(Alone)] static long Sum(IShape[] shapes, int k) { long s = 0; foreach (IShape x in shapes) s += x.Area(k); return s; }
    [MethodImpl(Alone)] static long Call(Func<int, long> f, int k) => f(k) + 1;
    [MethodImpl(Alone)] static long Casts(object o, int k) => o is Square s ? s.Area(k) : o is List<(int, string)> l ? l.Count : o is int[,] a ? a[1, k % 2] : 0;
    [MethodImpl(Alone)] static T Largest<T>(IEnumerable<T> items) where T : IComparable<T> { T best = default; foreach (T i in items) if (best == null || i.CompareTo(best) > 0) best = i; return best; }
    [MethodImpl(Alone)] static long Loops(int n) { long s = 0; for (int i = 0; i < n; i++) for (int j = 0; j < 50; j++) s += (i ^ j) % 3 == 0 ? j : -i; return s + (start == 0 ? 1 : 0); }
    static long Twice(int k) => 2L * k;

    static long Work()
    {
        IShape[] shapes = { new Square(), new Square(), new Square(), new Line(), new Nested<string, int>(), new Nested<string, int>.Deep(), new Square() };
        object[] things = { new Square(), new List<(int, string)> { (1, "a") }, new int[2, 2] { { 1, 2 }, { 3, 4 } }, "text" };
        var texts = Enumerable.Range(0, 30).Select(i => "t" + i).ToList();
        var times = Enumerable.Range(0, 30).Select(i => new KeyedTime(i * 7 % 30)).ToArray();
        Func<int, long> twice = Twice, square = new Square().Area;
        long sum = 0;
        for (int round = 0; round < 60; round++)
        {
            for (int k = 0; k < 300; k++)
            {
                sum += Sum(shapes, k) + Call(k % 9 == 0 ? square : twice, k) + Casts(things[k % 4], k);
                if (k % 10 == 0) sum += Largest(texts).Length + Largest(times).At + Largest(new[] { 3, 9, k });
            }
            sum += Loops(200);
            if (round % 15 == 0) Program.ColdJob();
            Thread.Sleep(15);   // the good versions are made beside it
        }
        return sum;
    }

    readonly record struct KeyedTime(int At) : IComparable<KeyedTime> { public int CompareTo(KeyedTime other) => At.CompareTo(other.At); }

    [UnmanagedFunctionPointer(CallingConvention.Cdecl)] delegate int KeepFunction(int atLeast);

    public static bool Run(StreamWriter report)
    {
        string path = Environment.GetEnvironmentVariable("DOTNET_PgoKeepPath");
        long before = path != null && File.Exists(path) ? new FileInfo(path).Length : -1, clock = Stopwatch.GetTimestamp();
        long sum = Work();
        double ms = Stopwatch.GetElapsedTime(clock).TotalMilliseconds;
        Thread.Sleep(400);
        long methods = JitInfo.GetCompiledMethodCount();
        string saved = "no file asked for";
        if (path != null)
        {
            string fw = Path.GetDirectoryName(typeof(object).Assembly.Location);
            var keep = Marshal.GetDelegateForFunctionPointer<KeepFunction>(NativeLibrary.GetExport(NativeLibrary.Load(Path.Combine(fw, "libcoreclr.so")), "rimverse_pgo_keep"));
            clock = Stopwatch.GetTimestamp();
            int first = keep(1), second = keep(1);
            saved = $"file {before} -> {(File.Exists(path) ? new FileInfo(path).Length : -1)} bytes, saved {first} methods, then {second}, {Stopwatch.GetElapsedTime(clock).TotalMilliseconds:F1} ms";
            if (first < 0 || second < 0) return false;
        }
        report.WriteLine($"  kept measurements\t{ms:F0} ms, sum {sum}, {methods} methods compiled, {saved}");
        return sum == Expected;
    }

    const long Expected = 2326557360;
}
