// Test builds only: holds .NET as a clean-up on a phone with full memory does (RIMVERSE_TEST_HOLD=SECONDS), once a minute.
using System;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Threading;

static class HoldTest
{
    // Without the usual hand-over the runtime cannot stop this thread, so a collection waits for it, and everybody else for the collection.
    [DllImport("c"), SuppressGCTransition]
    static extern uint sleep(uint seconds);

    internal static void Start()
    {
        if (!uint.TryParse(Environment.GetEnvironmentVariable("RIMVERSE_TEST_HOLD"), out uint s) || s == 0) return;
        new Thread(() =>
        {
            while (true)
            {
                Thread.Sleep(60000);
                var clock = Stopwatch.StartNew();
                var t = new Thread(() => sleep(s)) { IsBackground = true };
                t.Start();
                Thread.Sleep(300);
                GC.Collect(0, GCCollectionMode.Forced, true);
                HeapTidy.Log("test: held .NET for " + clock.ElapsedMilliseconds + " ms");
            }
        }) { IsBackground = true, Name = "Rimverse hold test" }.Start();
    }
}
