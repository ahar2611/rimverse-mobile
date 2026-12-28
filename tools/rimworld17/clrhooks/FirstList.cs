// FirstList: .NET prepares the engine's code on a thread of its own (Dec 28).
//
// Until the first mod's own code runs, a start calls 8,000 methods for the first time, the engine's and the game's, and
// .NET compiles each of them at that moment, one after another, while the start waits. On a PC that is about a second, on
// a phone with small cores several. .NET can write down which ones a start needed and compile them ahead on a thread of
// its own the next time (System.Runtime.ProfileOptimization). Our mod does that from its first line on, with lists of
// its own (MobileCodeLists.cs there). This is the one before those, and only this hook is early enough for it.
//
// In the cloud with 63 mods (Dec 28): a start takes 12.0 instead of 12.6 s.
//
// The list is ended and written by our mod when it starts the next one: .NET keeps one list at a time, and all of them
// in one folder that can be named once. So RIMVERSE_FIRST_LIST names the mod's own folder (CodeLists beside the saves).
// While the list is open there is a file "first.open". The mod takes it away; if it is still there at the next start, that
// start ended before any mod, or the mod is an older one that doesn't know this list. Then nothing is prepared, only
// written down. .NET itself passes over a list that was made with another build of the engine or the game.
// RIMVERSE_FIRST_LIST=0 (or "firstlist" in the phone list) turns it off, and so does RIMVERSE_CODE_LISTS=0, with the mod's.
using System;
using System.IO;
using System.Runtime;

internal static class FirstList
{
    const string Name = "first", Data = "Rimverse.FirstList";

    /// <summary>From StartupHook.Initialize, as soon as it listens to what .NET loads.</summary>
    public static void Start()
    {
        string place = Environment.GetEnvironmentVariable("RIMVERSE_FIRST_LIST");
        if (string.IsNullOrEmpty(place) || place == "0" || Environment.GetEnvironmentVariable("RIMVERSE_CODE_LISTS") == "0") return;
        try
        {
            if (!Directory.Exists(Path.GetDirectoryName(place))) return;   // the game's first start makes its folders itself
            Directory.CreateDirectory(place);
            string list = Path.Combine(place, Name), open = list + ".open";
            if (File.Exists(open)) File.Delete(list);
            else File.WriteAllText(open, "");
            var file = new FileInfo(list);
            long had = file.Exists ? file.Length : 0;
            ProfileOptimization.SetProfileRoot(place);
            ProfileOptimization.StartProfile(Name);
            AppContext.SetData(Data, had);   // tells our mod that there is one, and how long the last one was
        }
        catch (Exception e) { PerfProbe.LogLine("first code list: none, " + e.GetType().Name + ": " + e.Message); }
    }
}
