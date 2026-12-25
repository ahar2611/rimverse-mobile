// Old copies of 0Harmony.dll inside other mods, left out quietly (Mod Support, 2026-12-15).
//
// Some mods still ship their own 0Harmony.dll next to their code: HugsLib a 1.2.0.1 in its root
// Assemblies folder, Numbers the same, Dubs Mint Minimap a 3.0.0.0 in 1.7/Assemblies. Under Mono and on
// Ludeon's own .NET a second copy loads side by side and nothing uses it. Stock .NET refuses a second
// assembly with the same name ("Assembly with same name is already loaded"), so the game logged a red
// "Exception loading 0Harmony.dll" at every start. Our patch of ModAssemblyHandler.ReloadAll already
// skips the failed file and loads the rest of that mod (DotnetPatcher.skipFailedModAssemblies), and
// the mods bind to the Harmony already loaded by name (LaxAssemblyBinding), so the copy never ran.
//
// When 0Harmony loads, ModContentPack.GetAllFilesForModPreserveOrder gets a postfix: in a list of
// Assemblies files, a 0Harmony.dll other than the file already loaded is taken out before ReloadAll
// tries it. The first Harmony loaded (the Harmony mod, which sits first) stays the only one; every
// other assembly of that mod loads as before. A copy with exactly the loaded identity would have come
// back as the same assembly and been listed twice, once under that mod; that is left out too.
//
// The same for 0MultiplayerAPI.dll (Dec 24): 78 of 500 mods looked at ship a copy, in several versions, and
// every second version gave that red line. One stays, mods bind to it by name. Which one matters here: 0.3 has no
// MP.InInterface, and the mods built with 0.5 or 0.6 ask for it (Stack gap, Useful Marks; Dec 25). So the
// newest copy of all active mods is loaded, in the place of the first one.
//
// And for the few other libraries that several mods ship (Dec 25, 995 mods looked at: FloatSubMenu in Nice
// Inventory Tab and Useful Colonist Bar, IHoldMultipleThings in Pick Up And Haul and LWM's Deep Storage, ...).
// Every copy has all that any of those mods asks of it. Only for these names: for anything else the red line
// says something a player may need to know.
using System;
using System.Collections.Generic;
using System.IO;
using System.Reflection;

public static class RimDroidSkipLooseHarmony
{
    static bool patched;
    static int logged;
    static string loadedPath;
    static Type mods; // Verse.LoadedModManager
    static readonly HashSet<string> moved = new HashSet<string>(StringComparer.Ordinal); // files already loaded for an earlier mod
    static Action<int, string> log;

    internal static void Install(Assembly harmony, Action<int, string> logger)
    {
        if (patched) return;
        log = logger;
        try { loadedPath = Path.GetFullPath(harmony.Location); } catch { loadedPath = null; }
        try
        {
            Type pack = null;
            foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies())
            {
                string n = a.GetName().Name;
                if (n != "Assembly-CSharp" && n != "RimWorld") continue;
                pack = a.GetType("Verse.ModContentPack", false);
                mods = a.GetType("Verse.LoadedModManager", false);
                if (pack != null) break;
            }
            MethodInfo files = null;
            if (pack != null)
                foreach (MethodInfo m in pack.GetMethods(BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static))
                {
                    ParameterInfo[] p = m.GetParameters();
                    if (m.Name == "GetAllFilesForModPreserveOrder" && p.Length >= 2 && p[1].ParameterType == typeof(string)
                        && m.ReturnType == typeof(List<Tuple<string, FileInfo>>)) { files = m; break; }
                }
            if (files == null) { log(5, "loose Harmony: GetAllFilesForModPreserveOrder not found"); return; }
            Type harmonyType = harmony.GetType("HarmonyLib.Harmony");
            Type harmonyMethod = harmony.GetType("HarmonyLib.HarmonyMethod");
            MethodInfo patch = null;
            foreach (MethodInfo m in harmonyType.GetMethods(BindingFlags.Public | BindingFlags.Instance))
            {
                ParameterInfo[] p = m.GetParameters();
                if (m.Name == "Patch" && p.Length >= 3 && p[0].ParameterType == typeof(MethodBase)) { patch = m; break; }
            }
            if (patch == null) { log(5, "loose Harmony: Harmony.Patch not found"); return; }
            object instance = Activator.CreateInstance(harmonyType, "rimdroid.skiplooseharmony");
            object postfix = Activator.CreateInstance(harmonyMethod, typeof(RimDroidSkipLooseHarmony).GetMethod(nameof(Postfix)));
            object[] args = new object[patch.GetParameters().Length];
            args[0] = files;
            args[2] = postfix;   // (original, prefix, postfix, ...)
            patch.Invoke(instance, args);
            patched = true;
            log(4, "loose Harmony: ModContentPack.GetAllFilesForModPreserveOrder patched (Harmony " + harmony.GetName().Version + ")");
        }
        catch (Exception e)
        {
            log(5, "loose Harmony: cannot patch: " + (e.InnerException ?? e).Message);
        }
    }

    static readonly HashSet<string> Shared = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
    {
        "0MultiplayerAPI", "FloatSubMenu", "IHoldMultipleThings", "LunarLoader", "LogModVersion", "Newtonsoft.Json", "0ModSettingsFramework",
        "AlienRace", "MilkyWay", "MstToyBox", "0ColourPicker", "0ColourPicker16", "0ColourPicker17"
    };

    // The name inside the file, where a mod gave the file another one: What's That Mod's 0ColourPicker17.dll holds 0ColourPicker.
    static string Inside(string file)
    {
        return file.StartsWith("0ColourPicker", StringComparison.OrdinalIgnoreCase) ? "0ColourPicker" : file;
    }

    // Those of them whose newer copies can do more, by their own version number.
    static readonly HashSet<string> NewestFirst = new HashSet<string>(StringComparer.OrdinalIgnoreCase) { "0MultiplayerAPI" };

    // The newest copy in the folders that the active mods load; null when that is the given one, or they can't be read.
    static string Newer(string name, string first)
    {
        const BindingFlags any = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
        string best = null;
        Version top = AssemblyName.GetAssemblyName(first).Version;
        System.Collections.IEnumerable all = mods?.GetProperty("RunningModsListForReading", any)?.GetValue(null) as System.Collections.IEnumerable;
        if (all == null) return null;
        foreach (object mod in all)
        {
            if (!(mod?.GetType().GetField("foldersToLoadDescendingOrder", any)?.GetValue(mod) is List<string> folders)) continue;
            foreach (string folder in folders)
            {
                string dir = Path.Combine(folder, "Assemblies");
                if (!Directory.Exists(dir)) continue;
                foreach (string f in Directory.GetFiles(dir, "*.dll", SearchOption.AllDirectories))
                {
                    if (!string.Equals(Path.GetFileNameWithoutExtension(f), name, StringComparison.OrdinalIgnoreCase)) continue;
                    try
                    {
                        Version v = AssemblyName.GetAssemblyName(f).Version;
                        if (v > top) { top = v; best = Path.GetFullPath(f); }
                    }
                    catch { } // not a readable copy
                }
            }
        }
        return best;
    }

    static bool Loaded(string name)
    {
        foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies())
            if (!a.IsDynamic && string.Equals(a.GetName().Name, name, StringComparison.OrdinalIgnoreCase)) return true;
        return false;
    }

    // An assembly of that name is in the game, and it didn't come from this file.
    static bool LoadedElsewhere(string name, string full)
    {
        foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies())
        {
            if (a.IsDynamic || !string.Equals(a.GetName().Name, name, StringComparison.OrdinalIgnoreCase)) continue;
            string at = a.Location;
            return string.IsNullOrEmpty(at) || !string.Equals(Path.GetFullPath(at), full, StringComparison.Ordinal);
        }
        return false;
    }

    // __1 is the content path ("Assemblies/" when ReloadAll asks).
    public static void Postfix(string __1, List<Tuple<string, FileInfo>> __result)
    {
        if (__result == null || __1 == null || !__1.TrimStart('/', '\\').StartsWith("Assemblies", StringComparison.OrdinalIgnoreCase)) return;
        RimDroidForgiveLetterCase.Run(log);   // only when Harmony was loaded early, otherwise it ran by now
        try
        {
            for (int i = __result.Count - 1; i >= 0; i--)
            {
                FileInfo f = __result[i]?.Item2;
                if (f == null) continue;
                bool harmony = string.Equals(f.Name, "0Harmony.dll", StringComparison.OrdinalIgnoreCase);
                string name = Path.GetFileNameWithoutExtension(f.Name);
                if (!harmony && !Shared.Contains(name)) continue;
                string full = Path.GetFullPath(f.FullName);
                if (harmony) EarlyHarmony.Asked(full);
                if (!harmony && !moved.Contains(full) && NewestFirst.Contains(name) && !Loaded(name))
                {
                    string newer = Newer(name, full);
                    if (newer != null)
                    {
                        moved.Add(newer);
                        __result[i] = new Tuple<string, FileInfo>(__result[i].Item1, new FileInfo(newer));
                        log(4, "loose Harmony: " + newer + " instead of the older " + full);
                    }
                    continue;
                }
                if (harmony ? loadedPath != null && string.Equals(full, loadedPath, StringComparison.Ordinal) : !moved.Contains(full) && !LoadedElsewhere(Inside(name), full)) continue;
                __result.RemoveAt(i);
                if (logged++ < 10) log(4, "loose Harmony: left out " + full + " (already loaded)");
            }
        }
        catch (Exception e)
        {
            log(5, "loose Harmony: " + e.Message);
        }
    }
}
