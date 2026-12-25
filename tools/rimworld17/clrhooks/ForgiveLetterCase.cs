// Mod folders written in the wrong letter case, read as on Windows (Mod Support, 2026-12-25).
//
// On Windows "languages" and "Languages" are the same folder. In the app's own storage they are not, so
// what lies in a folder with a wrong letter never reached the game: of 692 mods looked at, seven
// translations had "languages", "keyed" or "Definjected" (two whole translation packs stayed empty, with
// a red "did not load any content"), and one mod's LoadFolders.xml said "1.7/Mod" for a folder "1.7/MOD".
//
// Runs once, when 0Harmony loads: the game knows by then which folders of which mods it will read, and
// has read nothing but Harmony. A folder to load that isn't there is swapped for the one that differs
// only in letters. Languages and, for the player's language and English, the folders in it get the name
// the game looks for: on a PC that would be the same folder. The other folders the game reads (Defs,
// Textures, Sounds, ...) were right in all 692.
using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Reflection;

public static class RimDroidForgiveLetterCase
{
    static readonly string[] InLanguage = { "Keyed", "DefInjected", "Strings" };
    static bool done;
    static int changed;
    static Action<int, string> log;

    internal static void Run(Action<int, string> logger)
    {
        if (done) return;
        done = true;
        log = logger;
        var clock = System.Diagnostics.Stopwatch.StartNew();
        try
        {
            Type manager = null, prefs = null;
            foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies())
            {
                if (a.IsDynamic) continue;
                manager = a.GetType("Verse.LoadedModManager", false);
                if (manager == null) continue;
                prefs = a.GetType("Verse.Prefs", false);
                break;
            }
            var packs = manager?.GetProperty("RunningModsListForReading", BindingFlags.Public | BindingFlags.Static)?.GetValue(null) as IList;
            if (packs == null || packs.Count == 0) { log(5, "letter case: no list of mods yet"); return; }
            var languages = new List<string> { "English" };
            try
            {
                if (prefs?.GetProperty("LangFolderName", BindingFlags.Public | BindingFlags.Static)?.GetValue(null) is string mine && mine.Length > 0 && mine != "English")
                {
                    languages.Add(mine);
                    int note = mine.IndexOf(" (", StringComparison.Ordinal);   // "Russian (Русский)": mods may use the short name
                    if (note > 0) languages.Add(mine.Substring(0, note));
                }
            }
            catch (Exception e) { log(5, "letter case: language unknown: " + (e.InnerException ?? e).Message); }
            Type pack = packs[0].GetType();
            FieldInfo folders = pack.GetField("foldersToLoadDescendingOrder");
            PropertyInfo root = pack.GetProperty("RootDir"), official = pack.GetProperty("IsOfficialMod");
            if (folders == null || root == null) { log(5, "letter case: ModContentPack looks different"); return; }
            int mods = 0;
            foreach (object p in packs)
            {
                if (official?.GetValue(p) is bool own && own) continue;
                if (folders.GetValue(p) is not List<string> list || root.GetValue(p) is not string dir) continue;
                mods++;
                try { Mod(dir, list, languages); }
                catch (Exception e) { log(5, "letter case: " + dir + ": " + e.Message); }
            }
            log(4, "letter case: " + mods + " mods looked at, " + changed + " folders put right, " + clock.ElapsedMilliseconds + " ms");
        }
        catch (Exception e)
        {
            log(5, "letter case: " + (e.InnerException ?? e).Message);
        }
    }

    static void Mod(string root, List<string> folders, List<string> languages)
    {
        for (int i = 0; i < folders.Count; i++)
        {
            if (!Directory.Exists(folders[i]))
            {
                string real = Find(root, folders[i]);
                if (real == null) continue;   // not there at all: as on a PC
                Note(folders[i] + " is " + real);
                folders[i] = real;
            }
            string all = Named(folders[i], "Languages");
            if (all == null) continue;
            foreach (string language in languages)
            {
                string one = Path.Combine(all, language);
                if (!Directory.Exists(one)) continue;
                foreach (string part in InLanguage) Named(one, part);
            }
        }
    }

    // The folder of that name in here, renamed first when only its letters' case is wrong. null: none.
    static string Named(string parent, string name)
    {
        string right = Path.Combine(parent, name);
        if (Directory.Exists(right)) return right;
        string wrong = Like(parent, name);
        if (wrong == null) return null;
        Directory.Move(wrong, right);
        Note(wrong + " is now " + name);
        return right;
    }

    // "1.7/Mod/RKA" under root as it is really written, null when there is no such folder.
    static string Find(string root, string folder)
    {
        string at = root;
        foreach (string part in Path.GetRelativePath(root, folder).Split('/', '\\'))
        {
            if (part.Length == 0 || part == ".") continue;
            if (part == "..") return null;
            string next = Path.Combine(at, part);
            if (!Directory.Exists(next)) next = Like(at, part);
            if (next == null) return null;
            at = next;
        }
        return at;
    }

    static string Like(string parent, string name)
    {
        foreach (string d in Directory.EnumerateDirectories(parent))
            if (string.Equals(Path.GetFileName(d), name, StringComparison.OrdinalIgnoreCase)) return d;
        return null;
    }

    static void Note(string what)
    {
        if (changed++ < 20) log(4, "letter case: " + what);
    }
}
