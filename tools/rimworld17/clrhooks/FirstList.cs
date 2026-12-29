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
using System.Collections.Concurrent;
using System.IO;
using System.Reflection;
using System.Reflection.Emit;
using System.Runtime;
using System.Runtime.CompilerServices;

internal static class FirstList
{
    const string Name = "first", Data = "Rimverse.FirstList", Meets = "Rimverse.FirstList.MeetsHarmony";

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
            PerfProbe.LogLine("first code list: " + had / 1024 + " KB from last time");
        }
        catch (Exception e) { PerfProbe.LogLine("first code list: none, " + e.GetType().Name + ": " + e.Message); }
    }

    /// <summary>
    /// From StartupHook.OnAssemblyLoad, before the first change Harmony makes. From then on Harmony's own library (MonoMod)
    /// sits inside .NET's compiler, and every thread that compiles a method asks a ConcurrentDictionary there. The first one
    /// to do so holds that dictionary's lock while it needs code of the dictionary itself that may not be compiled yet. When
    /// the list's thread is compiling just that, it asks the dictionary too as soon as it is done, and both wait for each
    /// other for good: the list has these methods in the very order Harmony's thread needs them, so the two come close there
    /// in every start. Seen once in the cloud (Dec 28) in about seventy starts, and in 7 of 8 when a test makes the two
    /// meet. So everything the dictionary does under its lock is compiled here, with another one of the same kind, while
    /// nobody sits in the compiler yet.
    /// </summary>
    public static void BeforeHarmony()
    {
        try
        {
            var same = new ConcurrentDictionary<nint, ValueTuple<nint, IDisposable>>();
            for (nint i = 1; i <= 300; i++) same.TryAdd(i, default);          // grows too
            same.TryAdd(1, default);                                         // one that is there already
            same.GetOrAdd(2, static i => new ValueTuple<nint, IDisposable>(i, null));
            same.GetOrAdd(1000, static i => new ValueTuple<nint, IDisposable>(i, null));
        }
        catch (Exception e) { PerfProbe.LogLine("first code list: not made ready for Harmony, " + e.GetType().Name + ": " + e.Message); }
    }

    /// <summary>
    /// The first change made with Harmony, and it is one to Harmony itself. When Harmony puts its jump into a method, it holds a lock
    /// it has for that method, and has the method's own code compiled meanwhile. The list has the same methods in the same order. When
    /// its thread is just at that very method, Harmony waits for it for good: at the end of each compiling Harmony is asked too, and
    /// there that thread waits for the lock. While we change Harmony here, the two are a few milliseconds apart in every start. With a
    /// list that is made to be slow 6 of 23 starts stood still, at the changes mods make (cloud, Dec 29).
    /// So from here on a method's own code is made before Harmony takes the lock. Then waiting for the other thread ends.
    /// Our mod only lets the list run when it finds that this is so (Meets).
    /// </summary>
    public static void MeetHarmony(Assembly harmony)
    {
        try
        {
            const BindingFlags any = BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic;
            Type tools = harmony.GetType("HarmonyLib.PatchTools", true);
            var two = new[] { typeof(MethodBase), typeof(MethodBase) };
            MethodInfo puts = tools.GetMethod("DetourMethodDefault", any, null, two, null) ?? tools.GetMethod("DetourMethod", any, null, two, null)
                ?? throw new MissingMethodException("PatchTools.DetourMethod");
            MethodInfo patch = null;
            foreach (MethodInfo m in harmony.GetType("HarmonyLib.Harmony", true).GetMethods())
            {
                ParameterInfo[] p = m.GetParameters();
                if (m.Name == "Patch" && p.Length >= 3 && p[0].ParameterType == typeof(MethodBase)) { patch = m; break; }
            }
            if (patch == null) throw new MissingMethodException("Harmony.Patch");
            object[] args = new object[patch.GetParameters().Length];
            args[0] = puts;
            args[1] = Activator.CreateInstance(harmony.GetType("HarmonyLib.HarmonyMethod", true), typeof(FirstList).GetMethod(nameof(Ready)));
            patch.Invoke(Activator.CreateInstance(harmony.GetType("HarmonyLib.Harmony", true), "rimdroid.firstlist"), args);
            AppContext.SetData(Meets, true);
        }
        catch (Exception e) { PerfProbe.LogLine("first code list: Harmony may meet it, " + (e.InnerException ?? e).GetType().Name + ": " + (e.InnerException ?? e).Message); }
    }

    /// <summary>In front of Harmony's jump into a method.</summary>
    public static void Ready(MethodBase __0)
    {
        if (__0 == null || __0.IsAbstract || __0 is DynamicMethod || __0.ContainsGenericParameters) return;
        try
        {
            __0.MethodHandle.GetFunctionPointer();   // a virtual method nobody has asked for has no entry yet, and PrepareMethod passes over it without a word
            Type of = __0.DeclaringType;
            if (!__0.IsGenericMethod && of?.IsGenericType != true) { RuntimeHelpers.PrepareMethod(__0.MethodHandle); return; }
            Type[] a = of?.IsGenericType == true ? of.GetGenericArguments() : Type.EmptyTypes, b = __0.IsGenericMethod ? __0.GetGenericArguments() : Type.EmptyTypes;
            var all = new RuntimeTypeHandle[a.Length + b.Length];
            for (int i = 0; i < all.Length; i++) all[i] = (i < a.Length ? a[i] : b[i - a.Length]).TypeHandle;
            RuntimeHelpers.PrepareMethod(__0.MethodHandle, all);
        }
        catch { }   // Harmony says what is wrong with it
    }
}
