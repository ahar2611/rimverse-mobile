// Transpilers that forget a value, on stock .NET as on a phone: "dotnet run" here, no game needed. Each is refused without clrhooks/LaxStack.cs and must run right with it.
using System;
using System.Collections.Generic;
using System.Reflection;
using System.Reflection.Emit;
using System.Runtime.CompilerServices;
using HarmonyLib;

public static class Code
{
    private const MethodImplOptions Keep = MethodImplOptions.NoInlining;
    public static int Sum;
    public static bool Yes = true;
    [MethodImpl(Keep)] public static void Two(List<int> a, int b) => Sum += 100; // the call the transpiler takes out, with one Pop for its two values
    [MethodImpl(Keep)] public static void Add() => Sum += 1;

    [MethodImpl(Keep)] public static int BeforeTry(List<int> l) { Two(l, 5); foreach (int i in l) Sum += i; Add(); return 7; }
    [MethodImpl(Keep)] public static void BeforeRet(List<int> l) { Two(l, 5); Add(); }
    [MethodImpl(Keep)] public static int UnderResult(List<int> l) { Two(l, 5); Add(); return 7; }
    [MethodImpl(Keep)] public static void ThroughIf(List<int> l) { Two(l, 5); if (Yes) Add(); else Sum += 50; if (Yes) Add(); }
    [MethodImpl(Keep)] public static int TwoWaysOut(List<int> l) { Two(l, 5); if (Yes) { Add(); return 7; } return 8; }
    [MethodImpl(Keep)] public static int TryInTry(List<int> l) { Two(l, 5); try { try { Two(l, 6); foreach (int i in l) Sum += i; } catch (ArgumentException e) when (e.Message == "x") { return 1; } } finally { Add(); } return 7; }
    [MethodImpl(Keep)] public static int WithCatch(List<int> l) { Two(l, 5); try { Add(); l[9] = 1; } catch (ArgumentOutOfRangeException) { Sum += 10; } return 7; }
    [MethodImpl(Keep)] public static int InsideTry(List<int> l) { try { Two(l, 5); } finally { Add(); } return 7; }
}

public static class Program
{
    private static readonly MethodInfo Two = AccessTools.Method(typeof(Code), nameof(Code.Two));

    public static IEnumerable<CodeInstruction> OnePop(IEnumerable<CodeInstruction> code)
    {
        foreach (CodeInstruction c in code) yield return c.Calls(Two) ? new CodeInstruction(OpCodes.Pop).MoveLabelsFrom(c).MoveBlocksFrom(c) : c;
    }

    private static void Log(int level, string text) => Console.WriteLine("  " + level + " " + text);

    public static int Main()
    {
        var want = new (string name, int sum, bool refused)[] { ("BeforeTry", 4, true), ("BeforeRet", 1, true), ("UnderResult", 1, true), ("ThroughIf", 2, true), ("TwoWaysOut", 1, true), ("TryInTry", 4, true), ("WithCatch", 11, true), ("InsideTry", 1, false) };
        int bad = 0;
        foreach (bool repair in new[] { false, true })
        {
            Console.WriteLine(repair ? "with it:" : "without it:");
            if (repair) { RimDroidLaxCallvirt.Install(typeof(Harmony).Assembly, Log); RimDroidLaxStack.Install(typeof(Harmony).Assembly, Log); }
            foreach (var (name, sum, refused) in want)
            {
                MethodInfo m = AccessTools.Method(typeof(Code), name);
                var h = new Harmony("test." + name);
                bool threw = false;
                try { h.Patch(m, transpiler: new HarmonyMethod(typeof(Program), nameof(OnePop))); } catch (Exception) { threw = true; }
                bool ok = threw == (refused && !repair);
                if (!threw)
                {
                    Code.Sum = 0;
                    object result = m.Invoke(null, new object[] { new List<int> { 1, 2 } });
                    ok &= Code.Sum == sum && (result == null || (int)result == 7);
                    h.UnpatchAll(h.Id);
                }
                if (!ok) bad++;
                Console.WriteLine((ok ? "ok    " : "WRONG ") + name + (threw ? ": refused" : ": runs, " + Code.Sum));
            }
        }
        Console.WriteLine(bad == 0 ? "all good" : bad + " wrong");
        return bad;
    }
}
