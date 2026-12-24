// The engine's graphics benchmark is not run (Dec 24).
//
// From 1.7.5028 Waylith measures the graphics chip once per phone (Waylith.Hardware.GpuProbe): it takes
// 272 MB and sends the chip a fixed amount of work, then looks at the clock. A phone that is done in time
// keeps the result on disk (Galaxy S25: 549 ms, once). A slower one is over the limit before the first
// measurement counts, so nothing is kept and it all runs again at every start:
//     GpuProbe: incomplete after 5320 ms (0 GFLOP/s, 0.0 GB/s), using conservative (low) tier this boot
//     and re-probing next boot.                                        (moto g04; Galaxy A15: 1855 ms)
// Meanwhile the chip is busy, and what the game sends it has to wait.
//
// Nothing in the game or the engine reads the result: HardwareProfile.Tier, Get and TryGet have no callers
// in 5028 and 5041. Without a benchmark they answer what these phones get anyway, "conservative (low)",
// which is also what the S25 measures. HardwareProfile.BeginProbe does nothing once `started` is set, so
// that is all this does, before the game's Main. No patch, and with another engine build that has no such
// field nothing happens. RIMVERSE_GPU_BENCHMARK=1 lets it run.
using System;
using System.Reflection;

public static class RimDroidSkipGpuBenchmark
{
    internal static void Install(Action<int, string> log)
    {
        if (Environment.GetEnvironmentVariable("RIMVERSE_GPU_BENCHMARK") == "1") return;
        try
        {
            FieldInfo started = Type.GetType("Waylith.Hardware.HardwareProfile, Waylith", false)
                ?.GetField("started", BindingFlags.NonPublic | BindingFlags.Static);
            if (started == null || started.FieldType != typeof(bool)) { log(4, "graphics benchmark: none in this engine build"); return; }
            started.SetValue(null, true);
            log(4, "graphics benchmark: left out, nothing uses its result");
        }
        catch (Exception e) { log(5, "graphics benchmark: " + e.Message); }   // then it runs, as before
    }
}
