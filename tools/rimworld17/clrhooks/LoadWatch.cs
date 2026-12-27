// LoadWatch: notices that the game could not finish loading (Dec 24).
//
// A mod can make the loading throw, for example an item whose recipe names something that doesn't exist. The
// game then resets the mod list and starts over, unless Options > "Reset mods config on crash" is off, and we
// switch it off: players lost their whole list to one bad mod. What the game does instead is worse than a
// crash. It logs the exception and goes on to a main menu that is half there: every frame throws, the Debug log
// covers the screen and can't be closed, and nothing else can be tapped.
//
// So while the game loads for the first time this looks at three of its own fields. The loading is over when
// nothing runs and nothing waits in LongEventHandler; if PlayDataLoader then still says "not loaded", it failed.
// The launcher is told, closes the game and says what happened (ClrActivity.onLoadFailed).
//
// That menu says "the start is done" like any other, so from the moment the game's own loading is over without
// having loaded, the app doesn't believe it (rd_clr_set_load_open): the start's picture stays up.
//
// Careful on purpose: mods that load the game's files in their own way (with a progress bar) queue events of
// their own, so one quiet moment is not enough, and without the game's own error it waits longer.
//
// That error is looked for in the game's log first. A mod can keep the log for itself, though: RimLogging holds
// every line back until its defs are loaded, which after such an error never happens, so neither the log nor the
// report said what went wrong (Dec 25). So the last exceptions thrown on the loading thread are remembered while
// the game loads: the one that ended the loading has the whole way out of it in its stack.
// Once the game has loaded, this ends for good. With a game build that has other names nothing happens.
// RIMVERSE_LOAD_WATCH=0 turns it off.
using System;
using System.Collections;
using System.Reflection;
using System.Runtime.ExceptionServices;
using System.Runtime.InteropServices;
using System.Threading;

internal static class LoadWatch
{
    const int PollMs = 150;
    const int QuietWithError = 3, QuietWithout = 20;   // looks in a row with nothing to load: 0.45 s, 3 s

    /// <summary>Does not come back: the process ends in it.</summary>
    [DllImport("clrhost")]
    static extern void rd_clr_load_failed([MarshalAs(UnmanagedType.LPUTF8Str)] string text);

    [DllImport("clrhost")]
    static extern void rd_clr_set_load_open(int open);

    static int started;
    static FieldInfo loaded, currentEvent, eventQueue, eventThread, runningMods;
    static PropertyInfo messages;
    static readonly Exception[] thrown = new Exception[8];   // the last ones on the loading thread
    static int thrownAt;

    static void Log(string s) { PerfProbe.LogLine("load: " + s); }

    /// <summary>From StartupHook.OnAssemblyLoad when the game's own assembly arrives.</summary>
    public static void Start(Assembly game)
    {
        if (Environment.GetEnvironmentVariable("RIMVERSE_LOAD_WATCH") == "0" || Interlocked.Exchange(ref started, 1) != 0) return;
        new Thread(() =>
        {
            try
            {
                if (Bind(game))
                {
                    if (eventThread != null) AppDomain.CurrentDomain.FirstChanceException += Thrown;
                    Watch();
                }
                else Log("the game's loading was not understood, a failed one goes unnoticed");
            }
            catch (Exception e) { Log("stopped watching: " + e.GetType().Name + ": " + e.Message); }
            finally
            {
                AppDomain.CurrentDomain.FirstChanceException -= Thrown;
                Array.Clear(thrown);
                try { rd_clr_set_load_open(0); } catch { }
            }
        }) { IsBackground = true, Name = "Rimverse load" }.Start();
    }

    static bool Bind(Assembly game)
    {
        const BindingFlags any = BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic;
        loaded = game.GetType("Verse.PlayDataLoader")?.GetField("loadedInt", any);
        Type handler = game.GetType("Verse.LongEventHandler");
        currentEvent = handler?.GetField("currentEvent", any);
        eventQueue = handler?.GetField("eventQueue", any);
        eventThread = handler?.GetField("eventThread", any);   // only for the error's text: may be missing
        runningMods = game.GetType("Verse.LoadedModManager")?.GetField("runningMods", any);
        messages = game.GetType("Verse.Log")?.GetProperty("Messages", any);
        return loaded?.FieldType == typeof(bool) && currentEvent != null && eventQueue != null && runningMods != null;
    }

    static void Watch()
    {
        object own = null;   // the event the game loads in
        bool open = false;
        int quiet = 0;
        while (true)
        {
            Thread.Sleep(PollMs);
            // In this order: an event that is over has set "loaded" by then.
            object now = currentEvent.GetValue(null);
            bool busy = now != null || (eventQueue.GetValue(null) as ICollection)?.Count > 0;
            if ((bool)loaded.GetValue(null)) return;
            if (own == null)
            {
                if (now != null && (runningMods.GetValue(null) as ICollection)?.Count > 0) own = now;   // filled first thing in the loading
                continue;
            }
            if (!open && now != own) { open = true; rd_clr_set_load_open(1); }
            if (busy) { quiet = 0; continue; }
            if (++quiet < QuietWithError) continue;
            string error = Error() ?? Unlogged();
            if (error == null && quiet < QuietWithout) continue;
            Log("the game could not finish loading: " + (error ?? "no error of its own"));
            try { if (error != null) Console.Error.WriteLine(error); } catch { }   // rw17_dotnet.log, which reports carry
            rd_clr_load_failed(Plain(error));
            return;
        }
    }

    // Runs in the middle of every throw, so only the loading thread's are kept, without a look at them. The stack
    // is filled in while the exception travels; it is read when the loading is over.
    static void Thrown(object sender, FirstChanceExceptionEventArgs e)
    {
        try
        {
            if (!ReferenceEquals(eventThread.GetValue(null), Thread.CurrentThread)) return;
            int at = thrownAt;
            if (!ReferenceEquals(thrown[at], e.Exception)) thrown[thrownAt = (at + 1) % thrown.Length] = e.Exception;   // "throw;" says it again
        }
        catch { }
    }

    /// <summary>The exception that left the game's loading and was caught by the thread it runs in, in the words of the game's log.</summary>
    static string Unlogged()
    {
        for (int i = 0; i < thrown.Length; i++)
        {
            Exception e = thrown[(thrownAt - i + thrown.Length) % thrown.Length];
            string stack = e?.StackTrace;
            if (stack != null && stack.Contains("Verse.PlayDataLoader.", StringComparison.Ordinal)
                && stack.Contains("Verse.LongEventHandler.", StringComparison.Ordinal)) return "Exception from asynchronous event: " + e;
        }
        return null;
    }

    // For Java: a mod can put any character into its error, and only the names matter there.
    static string Plain(string error)
    {
        if (error == null) return "";
        var b = new System.Text.StringBuilder(error, 0, Math.Min(error.Length, 6000), 6000);
        for (int i = 0; i < b.Length; i++) if (b[i] != '\n' && (b[i] < ' ' || b[i] > '~')) b[i] = '?';
        return b.ToString();
    }

    // The game's own words for it, with where it happened. The list belongs to the game's thread, which writes
    // to it every frame by now: a look that comes at a bad moment is repeated at the next poll.
    static string Error()
    {
        try
        {
            FieldInfo text = null;
            string found = null;
            foreach (object m in (IEnumerable)messages.GetValue(null))
            {
                text ??= m.GetType().GetField("text", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
                string s = text?.GetValue(m) as string;
                if (s != null && s.StartsWith("Exception from ", StringComparison.Ordinal)
                    && s.Contains("Verse.PlayDataLoader.", StringComparison.Ordinal)) found = s;
            }
            return found;
        }
        catch { return null; }
    }
}
