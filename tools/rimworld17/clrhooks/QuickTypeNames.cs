// Mods asking for other mods' classes, answered without going through every class there is (Dec 25).
//
// A mod that works together with others asks Harmony for their classes by name, and most of those mods
// aren't there: AccessTools.TypeByName("CombatExtended.ITab_Inventory"). Harmony 3 first asks every
// loaded library for that name, which is quick. If nobody has it, it makes a list of all classes of all
// libraries and compares their full names and then their short names, which .NET has to put together for
// each of the 45,000 of them. Every such question took 14 to 75 ms on a Linux PC with 63 mods, the first
// one 295 ms: 1.2 s of one start, all on the threads the player waits for, and a phone needs several
// times that. In the middle of a game it is one long frame.
//
// So Harmony's method gets a prefix that finds the same class: the first two steps as they are, and the
// short name read in the libraries' own tables, without a list. No full name can be missed that way: a
// library that has one says so in the first step. 0.4 ms a question, and the same answer as Harmony's for
// all 48,577 names tried in that game: every short name, every seventh full one and 5,909 made up ones.
//
// Names with characters that mean something in a type's name (a list of type arguments, an array, a
// library's name behind it) and Harmony's debug mode, which writes down what wasn't found, still go to
// Harmony itself. RIMVERSE_QUICK_TYPES=0 leaves all of them there.
using System;
using System.Collections.Generic;
using System.Reflection;
using System.Reflection.Metadata;
using System.Reflection.Metadata.Ecma335;

public static class RimDroidQuickTypeNames
{
    // A library: Harmony leaves some out, and one made at run time has no tables to read.
    sealed class Library { internal bool LeftOut; internal MetadataReader Tables; }

    static readonly char[] special = { ',', '[', ']', '*', '&', '\\' };
    static readonly Dictionary<Assembly, Library> libraries = new Dictionary<Assembly, Library>();
    static Assembly own;
    static FieldInfo debug;
    static bool patched;

    internal static void Install(Assembly harmony, Action<int, string> log)
    {
        if (patched || Environment.GetEnvironmentVariable("RIMVERSE_QUICK_TYPES") == "0") return;
        try
        {
            Type harmonyType = harmony.GetType("HarmonyLib.Harmony");
            Type harmonyMethod = harmony.GetType("HarmonyLib.HarmonyMethod");
            MethodInfo original = harmony.GetType("HarmonyLib.AccessTools")?.GetMethod("TypeByName", new[] { typeof(string) });
            MethodInfo patch = null;
            foreach (MethodInfo m in harmonyType.GetMethods(BindingFlags.Public | BindingFlags.Instance))
            {
                ParameterInfo[] p = m.GetParameters();
                if (m.Name == "Patch" && p.Length >= 3 && p[0].ParameterType == typeof(MethodBase)) { patch = m; break; }
            }
            if (original == null || patch == null || original.GetParameters()[0].Name != "name") { log(5, "type names: Harmony's method not found"); return; }
            own = harmony;
            debug = harmonyType.GetField("DEBUG", BindingFlags.Public | BindingFlags.Static);
            object[] args = new object[patch.GetParameters().Length];
            args[0] = original;
            args[1] = Activator.CreateInstance(harmonyMethod, typeof(RimDroidQuickTypeNames).GetMethod(nameof(Prefix)));
            patch.Invoke(Activator.CreateInstance(harmonyType, "rimdroid.quicktypenames"), args);
            patched = true;
            log(4, "type names: looked up in the libraries' own tables");
        }
        catch (Exception e)
        {
            log(5, "type names: cannot patch Harmony: " + (e.InnerException ?? e).Message);
        }
    }

    // Prefix on AccessTools.TypeByName(string name): names must match. False = answered here.
    public static bool Prefix(string name, ref Type __result)
    {
        if (string.IsNullOrEmpty(name) || name.IndexOfAny(special) >= 0 || debug?.GetValue(null) is true) return true;
        try { __result = Find(name); return false; }
        catch { return true; } // whatever it is, it's Harmony's to say
    }

    internal static Type Find(string name)
    {
        Type t = own.GetType(name, false) ?? typeof(object).Assembly.GetType(name, false);
        if (t != null) return t;
        Assembly[] all = AppDomain.CurrentDomain.GetAssemblies();
        var known = new Library[all.Length];
        for (int i = 0; i < all.Length; i++)
        {
            known[i] = Of(all[i]);
            if (!known[i].LeftOut && (t = all[i].GetType(name, false)) != null) return t;
        }
        for (int i = 0; i < all.Length; i++)
            if (!known[i].LeftOut && (t = Short(all[i], known[i], name)) != null) return t;
        return null;
    }

    static Type Short(Assembly a, Library known, string name)
    {
        if (known.Tables == null)
        {
            Type[] made;
            try { made = a.GetTypes(); }
            catch (ReflectionTypeLoadException e) { made = e.Types; }
            foreach (Type t in made) if (t != null && t.Name == name) return t;
            return null;
        }
        MetadataStringComparer same = known.Tables.StringComparer;
        foreach (TypeDefinitionHandle h in known.Tables.TypeDefinitions)
        {
            if (!same.Equals(known.Tables.GetTypeDefinition(h).Name, name)) continue;
            int token = MetadataTokens.GetToken(h);
            if (token == 0x02000001) continue; // <Module>, which is no class
            try { return a.ManifestModule.ResolveType(token); }
            catch { } // a class whose base is in a library that isn't there: not in Harmony's list either
        }
        return null;
    }

    static unsafe Library Of(Assembly a)
    {
        lock (libraries) if (libraries.TryGetValue(a, out Library known)) return known;
        var made = new Library { LeftOut = a.FullName.StartsWith("Microsoft.VisualStudio", StringComparison.Ordinal) };
        if (a.IsDynamic) return made;
        if (!made.LeftOut && a.TryGetRawMetadata(out byte* start, out int size)) made.Tables = new MetadataReader(start, size);
        if (!a.IsCollectible) lock (libraries) libraries[a] = made;
        return made;
    }
}
