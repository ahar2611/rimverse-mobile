// The fourth patch again: a method that was optimized in the middle of its loops starts optimized in the next run.
// check.dll <report> <name> loops, with DOTNET_PgoKeepPath: the first run writes the file, from the second one on the method
// with nine loops is compiled once by this thread instead of up to ten times, and computes the same.
using System.Diagnostics;
using System.Runtime;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;

static class Loops
{
    static int step = 3;

    [MethodImpl(MethodImplOptions.NoInlining)]
    static long Nine(int[] a, int k)
    {
        long s = k;
        for (int i = 0; i < a.Length; i++) s += a[i] * (long)step;
        for (int i = 0; i < a.Length; i += 2) s ^= a[i] + k;
        for (int i = a.Length - 1; i >= 0; i--) if ((a[i] & 1) == 0) s += i;
        foreach (int x in a) s -= x % 7;
        for (int i = 0; i < a.Length; i++) { s += i; if (s < 0) s = -s; }
        for (int i = 1; i < a.Length; i++) s += Math.Max(a[i], a[i - 1]);
        for (int i = 0; i < a.Length; i++) s += (a[i] * 31) ^ i;
        int left = a.Length; while (left-- > 0) s += left & k;
        for (int i = 0; i < a.Length; i++) s += a[a.Length - 1 - i] >> 1;
        return s;
    }

    [UnmanagedFunctionPointer(CallingConvention.Cdecl)] delegate int Function(int value);

    public static bool Run(StreamWriter report)
    {
        string path = Environment.GetEnvironmentVariable("DOTNET_PgoKeepPath");
        if (path == null) { report.WriteLine("  long loops\tno file asked for"); return true; }
        bool known = File.Exists(path);
        IntPtr clr = NativeLibrary.Load(Path.Combine(Path.GetDirectoryName(typeof(object).Assembly.Location), "libcoreclr.so"));
        T Get<T>(string name) => Marshal.GetDelegateForFunctionPointer<T>(NativeLibrary.GetExport(clr, name));
        Function keep = Get<Function>("rimverse_pgo_keep"), now = Get<Function>("rimverse_pgo_long_loops");
        int told = now(1);
        var a = new int[1777];
        for (int i = 0; i < a.Length; i++) a[i] = (i * 7919) % 1000;

        if (step != 3 || JitInfo.GetCompiledMethodCount(currentThread: true) < 0) return false;   // both compile something the first time
        long before = JitInfo.GetCompiledMethodCount(currentThread: true), clock = Stopwatch.GetTimestamp(), sum = 0;
        for (int k = 0; k < 60; k++) sum += Nine(a, k);
        long compiled = JitInfo.GetCompiledMethodCount(currentThread: true) - before;
        double ms = Stopwatch.GetElapsedTime(clock).TotalMilliseconds;
        for (int k = 60; k < 600; k++) { sum += Nine(a, k); if (k % 20 == 0) Thread.Sleep(15); }   // the good version is made beside it
        Thread.Sleep(400);
        int first = keep(1), second = keep(1);
        report.WriteLine($"  long loops\ttold {told}, sum {sum}, 60 calls {ms:F1} ms, {compiled} times compiled in the way, saved {first} methods, then {second}");
        return sum == Expected && told == 1 && first >= 0 && second >= 0 && (known ? compiled <= 1 : compiled > 1);
    }

    const long Expected = 20533679984;   // worked out apart from .NET
}
