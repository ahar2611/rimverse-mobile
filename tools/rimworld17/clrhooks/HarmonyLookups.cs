// Harmony finds a mod's patch method again by the ID of its file, and looks through every library of the game for that,
// each time, on several threads (AccessTools.GetMethodByModuleAndToken). It does so for every patch that is already on a
// method whenever one more is added. With our own mod alone that was a quarter of the time its patches took, with many
// mods it adds up, and on a phone with small cores it is worse. A library's ID never changes, so it is remembered here.
using System;
using System.Collections.Concurrent;
using System.Reflection;

public static class RimDroidHarmonyLookups
{
    static readonly ConcurrentDictionary<Guid, Module> modules = new ConcurrentDictionary<Guid, Module>();
    static readonly ConcurrentDictionary<Assembly, bool> seen = new ConcurrentDictionary<Assembly, bool>();
    static bool patched;

    internal static void Install(Assembly harmony, Action<int, string> log)
    {
        if (patched || Environment.GetEnvironmentVariable("RIMVERSE_HARMONY_LOOKUPS") == "0") return;
        try
        {
            Type accessTools = harmony.GetType("HarmonyLib.AccessTools");
            MethodInfo original = accessTools?.GetMethod("GetMethodByModuleAndToken", new[] { typeof(string), typeof(int) });
            if (original == null || original.ReturnType != typeof(MethodInfo)) { log(4, "harmony lookups: this Harmony has none"); return; }
            Type harmonyType = harmony.GetType("HarmonyLib.Harmony");
            Type harmonyMethod = harmony.GetType("HarmonyLib.HarmonyMethod");
            MethodInfo patch = null;
            foreach (MethodInfo m in harmonyType.GetMethods(BindingFlags.Public | BindingFlags.Instance))
            {
                ParameterInfo[] p = m.GetParameters();
                if (m.Name == "Patch" && p.Length >= 3 && p[0].ParameterType == typeof(MethodBase)) { patch = m; break; }
            }
            if (patch == null) { log(5, "harmony lookups: Harmony.Patch not found"); return; }
            object[] args = new object[patch.GetParameters().Length];
            args[0] = original;
            args[1] = Activator.CreateInstance(harmonyMethod, typeof(RimDroidHarmonyLookups).GetMethod(nameof(Prefix)));   // (original, prefix, postfix, ...)
            patch.Invoke(Activator.CreateInstance(harmonyType, "rimdroid.harmonylookups"), args);
            patched = true;
            log(4, "harmony lookups: a library is looked for once");
        }
        catch (Exception e)
        {
            log(5, "harmony lookups: cannot patch Harmony: " + (e.InnerException ?? e).Message);
        }
    }

    // Prefix on AccessTools.GetMethodByModuleAndToken(string moduleGUID, int token): names must match.
    public static bool Prefix(string moduleGUID, int token, ref MethodInfo __result)
    {
        if (!Guid.TryParse(moduleGUID, out Guid id)) return true;
        if (!modules.TryGetValue(id, out Module module))
        {
            foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies())
            {
                if (seen.ContainsKey(a)) continue;
                try { foreach (Module m in a.GetModules()) modules.TryAdd(m.ModuleVersionId, m); } catch { }
                if (!a.IsDynamic) seen[a] = true;   // one made at run time may still get modules
            }
            if (!modules.TryGetValue(id, out module)) return true;
        }
        __result = (MethodInfo)module.ResolveMethod(token);
        return false;
    }
}
