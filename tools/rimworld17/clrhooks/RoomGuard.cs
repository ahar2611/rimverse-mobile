// RoomGuard: makes room while the game is being played, before Android has to close it (2026-12-26).
//
// What players' phones with 4 GB wrote down before they closed the game: hours of play with no compressed memory left did no harm. It
// went wrong when something big started in that state, a new colony, a load or a map: .NET asked for 300 MB more within 30 s, while
// 900 MB of pictures of the old colony lay in graphics memory, which Android can't compress, and nobody saw them behind the loading screen.
//
// The engine can let go of pictures and load them again when they are drawn (Waylith.Rendering.TextureResidency), but it only does
// so once the graphics chip has nothing left, and on a phone that is after Android has closed the game. So this asks for it:
//  - Behind a loading screen, half a second after it came up and again while it stays: all pictures. Those the new map needs come back with
//    its first frames. And the colony that was on the screen leaves the .NET heap before the next one is made, not after.
//    The C heap gives back its free pages when the load is over.
//  - During play, when less than PlayPercent of the phone is left together with its compressed memory: only pictures the engine has not
//    drawn for a while. One of them comes back in the frame that shows it again.
// Only on a phone that runs short (AwayMemory.Short), so a phone with 8 GB never sees any of this.
// RIMVERSE_ROOM_GUARD=0 (or "roomguard" in the phone list) turns it off, =1 does it on every phone.
using System;
using System.Diagnostics;
using System.Threading;

internal static class RoomGuard
{
    const double LoadSeconds = 0.5, AgainSeconds = 6;     // behind a loading screen: the first time, and then every
    const double LookSeconds = 5, PlaySeconds = 30;       // during play: how often it looks, and how often it acts
    const int PlayPercent = 45;
    const long WorthALine = 4L << 20;

    static string mode;
    static double loadAt = -AgainSeconds, lookAt, playAt = -PlaySeconds;
    static bool acted;
    static int asked;

    public static void Start() { try { mode = Environment.GetEnvironmentVariable("RIMVERSE_ROOM_GUARD"); } catch { } }

    /// <summary>Something has been loading for so many seconds that is no save.</summary>
    public static void Load(double now, double took, Func<bool> still)
    {
        if (mode == "0" || took < LoadSeconds || now - loadAt < AgainSeconds) return;
        string left = "";
        if (mode != "1" && !AwayMemory.Short(out left)) return;
        loadAt = now;
        acted = true;
        Do("behind the loading screen", left, still, true);
    }

    /// <summary>Whether what the last colony left in the .NET heap has to go before the next one is made, and not after.</summary>
    public static bool Clear() { return mode != "0" && (mode == "1" || AwayMemory.Short(out _)); }

    /// <summary>The load is over and cleaned up after.</summary>
    public static void Loaded()
    {
        if (acted) AwayMemory.CHeap();
        acted = false;
        loadAt = -AgainSeconds;
    }

    /// <summary>The game is on the screen and nothing loads.</summary>
    public static void Play(double now, Func<bool> still)
    {
        if (mode == "0" || now < lookAt) return;
        lookAt = now + LookSeconds;
        if (now - playAt < PlaySeconds) return;
        int percent = AwayMemory.Left(out string left);
        if (mode != "1" && percent >= PlayPercent) return;
        playAt = now;
        Do("during play", left, still, false);
    }

    // The main thread does it once it is between two frames, which a load that runs on it can put off for long. Never two at once.
    static void Do(string when, string left, Func<bool> still, bool used)
    {
        if (Interlocked.Exchange(ref asked, 1) != 0) return;
        string wrong = "this game's pictures were not understood";
        bool understood = Ask(ref wrong, () =>
        {
            try
            {
                if (!still()) return;
                var clock = Stopwatch.StartNew();
                long bytes = AwayMemory.Offload(used);
                if (bytes < WorthALine) return;
                string line = "room " + when + ": pictures " + (bytes >> 20) + " MB let go in " + clock.ElapsedMilliseconds + " ms, the phone had " + left;
                HeapTidy.Log(line);
                HeapTidy.File(line);
            }
            catch (Exception e)
            {
                mode = "0";
                HeapTidy.Log("room guard off: " + (e.InnerException ?? e).Message);
            }
            finally { Volatile.Write(ref asked, 0); }
        });
        if (understood) return;
        Volatile.Write(ref asked, 0);
        mode = "0";
        HeapTidy.Log("room guard off: " + wrong);
    }

    static bool Ask(ref string wrong, Action what)
    {
        try { return AwayMemory.OnMain(what); }
        catch (Exception e)
        {
            wrong = (e.InnerException ?? e).Message;
            return false;
        }
    }
}
