// LateMenuPicture: the menu's big picture waits until the mods are loading (Dec 25).
//
// The game's first frame draws the main menu's background behind its "loading" box: 8000 x 5000 points, unpacked,
// put together and brought to the graphics card on the game's own thread, about two seconds on a phone with small
// cores. Only when that frame is through does the game begin to load, so the whole start waits for a picture that
// our start picture covers anyway. Here the first frames leave it out. As soon as the loading runs, on a thread of
// its own, the picture is drawn like always, next to it instead of before it.
//
// The game keeps whoever draws the background in UIMenuBackgroundManager.background. Ours takes that place before
// the first frame, gives it back by itself and is never seen again. A game build without these names, or a first
// frame that was faster than this, starts as it always did. RIMVERSE_LATE_MENU_PICTURE=0 turns it off.
using System;
using System.Diagnostics;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Threading;

internal static class LateMenuPicture
{
    const int GiveUpMs = 3000;   // nothing loads on a thread of its own: draw it after all
    static int started;
    static FieldInfo eventThread;

    /// <summary>From StartupHook.OnAssemblyLoad when the game's own assembly arrives.</summary>
    public static void Start(Assembly game)
    {
        if (Environment.GetEnvironmentVariable("RIMVERSE_LATE_MENU_PICTURE") == "0" || Interlocked.Exchange(ref started, 1) != 0) return;
        new Thread(() =>
        {
            try
            {
                eventThread = game.GetType("Verse.LongEventHandler")?.GetField("eventThread", BindingFlags.Static | BindingFlags.NonPublic | BindingFlags.Public);
                if (eventThread?.FieldType == typeof(Thread)) TakePlace();
                else PerfProbe.LogLine("menu picture: the game's loading was not understood, drawn as always");
            }
            catch (Exception e) { PerfProbe.LogLine("menu picture: drawn as always: " + e.GetType().Name + ": " + e.Message); }
        }) { IsBackground = true, Name = "Rimverse menu picture" }.Start();
    }

    [MethodImpl(MethodImplOptions.NoInlining)]
    static void TakePlace()
    {
        var clock = Stopwatch.StartNew();
        while (clock.ElapsedMilliseconds < 60000 && eventThread.GetValue(null) == null)
        {
            Verse.UIMenuBackground now = Verse.UIMenuBackgroundManager.background;
            if (now != null)
            {
                Interlocked.CompareExchange(ref Verse.UIMenuBackgroundManager.background, new Later(now), now);
                return;
            }
            Thread.Sleep(5);
        }
    }

    sealed class Later : Verse.UIMenuBackground
    {
        readonly Verse.UIMenuBackground real;
        Stopwatch clock;
        int frames;

        public Later(Verse.UIMenuBackground real) { this.real = real; }

        public override void BackgroundOnGUI()
        {
            clock ??= Stopwatch.StartNew();
            if (eventThread.GetValue(null) == null && clock.ElapsedMilliseconds < GiveUpMs) { frames++; return; }
            Interlocked.CompareExchange(ref Verse.UIMenuBackgroundManager.background, real, this);
            long waited = clock.ElapsedMilliseconds;
            real.BackgroundOnGUI();
            PerfProbe.LogLine("menu picture: left out of the first " + frames + " passes (" + waited + " ms), then drawn in " + (clock.ElapsedMilliseconds - waited) + " ms while the game loads");
        }
    }
}
