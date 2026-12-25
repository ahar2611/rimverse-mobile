// KeptProfile: .NET remembers what it measured about the game's code (2026-12-25).
//
// .NET compiles a busy method three times: quickly, then once more with counters in it to see how it is used, and
// only then well. All of that starts over with every start of the game, and it falls into the loading and
// into the first minutes on the map. Our own build of .NET (tools/dotnet-runtime, patch 4) writes the measurements
// into a file when it is asked to, and at the next start a method that is in the file skips the middle step. .NET
// can't ask itself: on Android a game ends without a word, and only we know when there is time.
//
// So: two minutes after a load, then every five minutes, and when the player leaves the game, each time only when
// enough new methods were measured since the last file.
//
// In the cloud with a big colony and five expansions (2026-12-25): ready to play after 24 s
// instead of 28, and 11 frames over 30 ms instead of 22 in the first 30 s on the map. The file has 0.5 MB.
// The launcher names the file in DOTNET_PgoKeepPath (KeptProfile.java there) and drops it after a crash.
// RIMVERSE_KEEP_PROFILE=0 (or "keptprofile" in the phone list) turns it off.
using System;
using System.Diagnostics;
using System.Runtime.InteropServices;

internal static class KeptProfile
{
    const double AfterLoadSeconds = 120, EverySeconds = 300;
    const int Few = 300, FewOnLeaving = 50;   // new methods that make a new file worth it

    [DllImport("clrhost")]
    static extern int rd_clr_keep_profile(int atLeast);

    [DllImport("clrhost")]
    static extern int rd_clr_in_background();

    static bool on;
    static bool left;
    static double lookAt, dueAt = AfterLoadSeconds;

    public static void Start() { on = !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("DOTNET_PgoKeepPath")); }

    /// <summary>From HeapTidy's loop, several times a second.</summary>
    public static void Poll(double now, bool loading)
    {
        if (!on || now < lookAt) return;
        lookAt = now + 1;
        if (loading) { dueAt = now + AfterLoadSeconds; return; }
        bool away = false;
        try { away = rd_clr_in_background() != 0; } catch (EntryPointNotFoundException) { }
        bool leaving = away && !left;
        left = away;
        if (!leaving && (away || now < dueAt)) return;
        dueAt = now + EverySeconds;
        var clock = Stopwatch.StartNew();
        int methods;
        try { methods = rd_clr_keep_profile(leaving ? FewOnLeaving : Few); }
        catch (EntryPointNotFoundException) { on = false; return; }
        if (methods == 0) return;
        PerfProbe.LogLine(methods > 0 ? "kept what .NET measured about " + methods + " methods for the next start, " + clock.ElapsedMilliseconds + " ms"
            : methods == -1 ? "this .NET can't keep what it measured" : "what .NET measured could not be kept (" + methods + ")");
        if (methods == -1) on = false;
    }
}
