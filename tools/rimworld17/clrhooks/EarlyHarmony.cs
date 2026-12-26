// EarlyHarmony: Harmony gets ready while the engine starts (Dec 25).
//
// The first change Harmony makes takes long: .NET has to compile most of Harmony, MonoMod and Cecil for it, half a
// second on a PC, about two on a phone with small cores. The game loads the Harmony mod first of all mods, so the
// whole loading stood still for it, while in the seconds before, as the engine and the graphics card start, other
// cores had nothing to do.
//
// So what the last start loaded is written down: which 0Harmony.dll, and what the list of mods looked like. When both
// are still the same at the next start, that file is loaded on a thread of its own as soon as the game's library is
// there, and everything this hook hangs into Harmony is put in right away. The game loads the same file later, gets
// the same library back and finds it warm. With another list, another file or no note, nothing happens early.
// No mod ever meets a Harmony that is half done: .NET lets the game's own load of the file wait until everything that
// listens to the first load has returned. NEVER wait for this thread ourselves in OnAssemblyLoad: .NET raises that
// event in the middle of other work, with its lock on a half-loaded type held, and the thread here needs those types
// (a start hung for good that way, one in eight, Dec 25).
// The file is named by RIMVERSE_EARLY_HARMONY; without it, or with 0, this is off.
using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Runtime.Loader;
using System.Threading;

internal static class EarlyHarmony
{
    static readonly string note = Environment.GetEnvironmentVariable("RIMVERSE_EARLY_HARMONY");
    static Assembly game;
    static string early;   // the file loaded early, null when nothing was
    static bool asked;

    static bool On => !string.IsNullOrEmpty(note) && note != "0";

    /// <summary>From StartupHook.OnAssemblyLoad when the game's own assembly arrives.</summary>
    public static void Start(Assembly gameAssembly)
    {
        if (!On || game != null) return;
        game = gameAssembly;
        if (!File.Exists(note)) return;
        new Thread(Load) { IsBackground = true, Name = "Rimverse Harmony" }.Start();
    }

    static void Load()
    {
        var clock = Stopwatch.StartNew();
        try
        {
            // Nothing of the game is asked here: most of it isn't awake yet.
            string[] last = File.ReadAllText(note).Split('\n', 4);
            if (last.Length != 4 || Describe(last[0]) != last[1] || !File.Exists(last[2]) || File.ReadAllText(last[2]) != last[3])
            {
                PerfProbe.LogLine("harmony: the mods changed, it loads with them");
                return;
            }
            early = last[0];
            AssemblyLoadContext.Default.LoadFromAssemblyPath(early);   // OnAssemblyLoad puts everything in, on this thread
            PerfProbe.LogLine("harmony: ready before any mod, took " + clock.ElapsedMilliseconds + " ms");
        }
        catch (Exception e)
        {
            // Unless it is there all the same, it comes with the mods, as if nothing had been tried.
            if (!Array.Exists(AppDomain.CurrentDomain.GetAssemblies(), a => a.GetName().Name == "0Harmony")) early = null;
            PerfProbe.LogLine("harmony: not early: " + e.GetType().Name + ": " + e.Message);
        }
    }

    /// <summary>0Harmony has arrived. True when the game itself loads it, false when this did.</summary>
    public static bool Loaded(string file)
    {
        if (early != null) return false;
        if (On && game != null) Note(file);
        return true;
    }

    /// <summary>The game is about to load this 0Harmony.dll. Only the first one counts: other mods ship old copies of
    /// it, which are left out anyway.</summary>
    public static void Asked(string file)
    {
        if (asked) return;
        asked = true;
        if (early == null || early == file) return;
        try { File.Delete(note); } catch { }
        PerfProbe.LogLine("harmony: the game wants " + file + ", so the next start loads it with the mods again");
    }

    static void Note(string file)
    {
        try
        {
            string config = game.GetType("Verse.GenFilePaths")?.GetProperty("ModsConfigFilePath", BindingFlags.Public | BindingFlags.Static)?.GetValue(null) as string;
            if (config == null || !File.Exists(config)) { File.Delete(note); return; }
            File.WriteAllText(note + ".new", file + "\n" + Describe(file) + "\n" + Path.GetFullPath(config) + "\n" + File.ReadAllText(config));
            File.Move(note + ".new", note, true);
        }
        catch (Exception e) { PerfProbe.LogLine("harmony: not noted: " + e.GetType().Name + ": " + e.Message); }
    }

    static string Describe(string file)
    {
        var f = new FileInfo(file);
        return f.Exists ? f.Length + " " + f.LastWriteTimeUtc.Ticks : "none";
    }
}
