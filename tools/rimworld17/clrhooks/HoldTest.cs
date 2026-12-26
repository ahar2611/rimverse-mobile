// Test builds only: holds .NET as a clean-up on a phone with full memory does (RIMVERSE_TEST_HOLD=SECONDS), once a minute.
using System;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Threading;

static class HoldTest
{
    // Without the usual hand-over the runtime cannot stop this thread, so a collection waits for it, and everybody else for the collection.
    // The runtime's signal wakes a plain sleep, but a read of a clock's file goes on after it.
    [DllImport("libc"), SuppressGCTransition]
    static extern nint read(int file, ref long to, nint size);
    [DllImport("libc")]
    static extern int timerfd_create(int clock, int flags);
    [DllImport("libc")]
    static extern int timerfd_settime(int file, int flags, long[] every, IntPtr old);
    [DllImport("libc")]
    static extern int close(int file);

    internal static void Start()
    {
        if (!uint.TryParse(Environment.GetEnvironmentVariable("RIMVERSE_TEST_HOLD"), out uint s) || s == 0) return;
        new Thread(() =>
        {
            while (true)
            {
                Thread.Sleep(60000);
                try { HeapTidy.Log("test: held .NET for " + Hold(s) + " ms"); }
                catch (Exception e) { HeapTidy.Log("test: not held, " + e.Message); return; }
            }
        }) { IsBackground = true, Name = "Rimverse hold test" }.Start();
    }

    internal static long Hold(uint seconds)
    {
        int clock = timerfd_create(1, 0);
        long to = 0;
        read(-1, ref to, 8);        // the first call of it is slow, so not in the thread that holds
        timerfd_settime(clock, 0, new long[] { 0, 0, seconds, 0 }, IntPtr.Zero);
        var t = new Thread(() => { long n = 0; read(clock, ref n, 8); }) { IsBackground = true };
        t.Start();
        Thread.Sleep(100);
        var took = Stopwatch.StartNew();
        GC.Collect(0, GCCollectionMode.Forced, true);
        long ms = took.ElapsedMilliseconds;
        t.Join();
        close(clock);
        return ms;
    }
}
