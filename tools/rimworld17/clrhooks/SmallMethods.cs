// Small methods that mods change are never built into other code, from the very first moment (Dec 25).
//
// .NET builds a small method (a getter, a one-liner) right into the good version of its callers. When a mod changes
// that small method later, those callers never notice, without any warning: that mod's change does nothing there. A
// method that a mod changed itself is compiled for good at once, so this happens with many mods all the time (128 mods:
// 32 places). Our mod finds such callers and rewrites them once more, 0.8 to 1.8 s of a start with 170 mods on a PC and
// a few times that on a cheap phone, and it can't reach callers that .NET compiled itself.
//
// Which small methods mods change is the same at every start with the same mods. So our mod writes them down at the end
// of loading (MobileSmallMethods.cs there), and here they get .NET's own mark "don't build in" (what
// [MethodImpl(NoInlining)] does, and what Harmony does itself once a method is changed) as soon as their library is
// loaded: the game's and the engine's at once, the mods' when all of them are loaded, which is before any mod's first
// line runs. The engine says when that is (UnityStubs.ModLoadingHooks). Up to December 28 they were done when our own
// mod was loaded. It stands near the top of most lists, so whatever came behind it was left out, and our mod looked
// through all changed methods at every start: 1.7 s on a moto g04 with 63 mods.
// Nothing gets slower: a changed method can't be built in anyway. A line that no longer fits (another
// build of that library) is left out, and a method that no mod changes any more loses nothing but a few nanoseconds,
// until the file is written again at the end of this start.
//
// The mark is one bit of .NET's own record of a method. Where it is gets checked with two methods of this file first;
// anything unexpected and nothing is marked, then our mod does all of it as before.
//
// The file: RIMVERSE_SMALL_METHODS (set by the launcher; 0 = off). One line per library:
//     G|name|MVID|token token ..       G = the game's or the engine's, M = a mod's; tokens in hex
//     I|name|MVID|token|types|types    one method of a generic type or a generic method: with which types its class
//                                      and it itself are filled in, by full name with a ; between two (from mod 0.4.21)
// What was marked is handed to our mod as AppContext data "Rimverse.SmallMethods", a HashSet<IntPtr> of method handles.
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Threading;

internal static unsafe class SmallMethods
{
    const string Ours = "RimWorldMobileUI", Data = "Rimverse.SmallMethods";
    const int FlagsAt = 6;                 // MethodDesc.m_wFlags in .NET 10 (src/coreclr/vm/method.hpp)
    const ushort NotInline = 0x2000;       // mdfNotInline

    sealed class Library { public bool mod; public Guid mvid; public int[] tokens; }

    static Dictionary<string, Library> wanted;
    static readonly List<string[]> filled = new List<string[]>();   // the I lines
    static readonly HashSet<IntPtr> marked = new HashSet<IntPtr>();
    static readonly List<Thread> busy = new List<Thread>();
    static readonly List<Assembly> mods = new List<Assembly>();
    static Action<int, string> log;
    static volatile bool finished;                                  // the mods' own are marked
    static int left;
    static long ticks;

    public static void Start(Action<int, string> say)
    {
        log = say;
        string path = Environment.GetEnvironmentVariable("RIMVERSE_SMALL_METHODS");
        if (string.IsNullOrEmpty(path) || path == "0" || !File.Exists(path)) return;
        try
        {
            if (Environment.Version.Major != 10 || !BitIsThere()) { log(5, "small methods: this .NET keeps its mark elsewhere, nothing marked"); return; }
            var read = new Dictionary<string, Library>(StringComparer.Ordinal);
            foreach (string line in File.ReadLines(path))
            {
                string[] part = line.Split('|');
                if (part.Length == 6 && part[0] == "I") { filled.Add(part); continue; }
                if (part.Length != 4 || !Guid.TryParse(part[2], out Guid mvid)) continue;
                string[] words = part[3].Split(' ', StringSplitOptions.RemoveEmptyEntries);
                var tokens = new List<int>(words.Length);
                foreach (string w in words)
                    if (int.TryParse(w, NumberStyles.HexNumber, CultureInfo.InvariantCulture, out int t) && t >> 24 == 6) tokens.Add(t);
                read[part[1]] = new Library { mod = part[0] == "M", mvid = mvid, tokens = tokens.ToArray() };
            }
            if (read.Count == 0 && filled.Count == 0) return;
            wanted = read;
            foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies()) Loaded(a, a.GetName().Name);
        }
        catch (Exception e) { log(5, "small methods: " + e.Message); }
    }

    /// <summary>For every library .NET loads.</summary>
    public static void Loaded(Assembly a, string name)
    {
        Dictionary<string, Library> open = wanted;
        if (open == null || a.IsDynamic) return;
        Library l;
        if (name == Ours)
        {
            if (!WhenAllAreHere(open)) { Finish(open); return; }
            lock (open) { if (!open.TryGetValue(name, out l)) return; }   // ours is a mod like the others then
        }
        lock (open) { if (!open.TryGetValue(name, out l)) return; }
        // A mod's library that comes later still (loaded by a mod itself) is left alone: it may need others that aren't here yet, and .NET never asks
        // again for one it didn't find.
        if (l.mod) { if (!finished) lock (mods) mods.Add(a); return; }
        lock (open) { if (!open.Remove(name)) return; }
        // On a thread of its own: looking up a method loads its class, and the game goes on loading meanwhile.
        var t = new Thread(() => { Mark(a, l); if (finished) HandOut(); }) { IsBackground = true, Name = "rd-small" };
        lock (busy) busy.Add(t);
        t.Start();
    }

    /// <summary>The engine calls this once between the last mod's library and the first mod's first line. False: an engine without that.</summary>
    static bool WhenAllAreHere(Dictionary<string, Library> open)
    {
        try
        {
            FieldInfo hook = Type.GetType("UnityStubs.ModLoadingHooks, UnityStubs")?.GetField("AfterAssembliesLoaded", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic);
            if (hook?.FieldType != typeof(Action<IReadOnlyList<Assembly>>)) return false;
            // In front of what the engine itself does then: that may already run code of a mod.
            hook.SetValue(null, (Action<IReadOnlyList<Assembly>>)(_ => { if (!finished) Finish(open); }) + (Action<IReadOnlyList<Assembly>>)hook.GetValue(null));
            return true;
        }
        catch (Exception e) { log(5, "small methods: " + e.Message); return false; }
    }

    /// <summary>
    /// All mods are loaded and none has run yet: now the mods' own methods, whose libraries can see each other now. An engine that doesn't say when that is
    /// gets here with our mod instead, and what comes behind ours stays unmarked: our mod rewrites those callers as it did before all this.
    /// </summary>
    static void Finish(Dictionary<string, Library> open)
    {
        try
        {
            Thread[] wait;
            lock (busy) wait = busy.ToArray();
            // They were done long ago. Never without a limit, one for all of them: this runs inside .NET's own load of our mod.
            long until = Environment.TickCount64 + 2000;
            foreach (Thread t in wait) t.Join((int)Math.Max(0, until - Environment.TickCount64));
            Assembly[] all;
            lock (mods) all = mods.ToArray();
            foreach (Assembly a in all)
            {
                Library l;
                lock (open) { if (!open.TryGetValue(a.GetName().Name, out l)) continue; }
                Mark(a, l);
            }
            MarkFilled();
            finished = true;
            log(4, "small methods: " + HandOut() + " that mods changed in the last start are never built in"
                + (left > 0 ? ", " + left + " no longer there" : "") + ", " + (ticks * 1000 / System.Diagnostics.Stopwatch.Frequency) + " ms");
        }
        catch (Exception e) { log(5, "small methods: " + e.Message); }
    }

    // A copy: a thread that wasn't done in time goes on, and libraries of the engine come later, too.
    static int HandOut()
    {
        lock (marked)
        {
            AppContext.SetData(Data, new HashSet<IntPtr>(marked));
            return marked.Count;
        }
    }

    static void Mark(Assembly a, Library l)
    {
        long start = System.Diagnostics.Stopwatch.GetTimestamp();
        var done = new List<IntPtr>(l.tokens.Length);
        int gone = 0;
        try
        {
            Module m = a.ManifestModule;
            if (m.ModuleVersionId != l.mvid) gone = l.tokens.Length;   // another build of it
            else foreach (int token in l.tokens)
                try
                {
                    IntPtr p = m.ModuleHandle.GetRuntimeMethodHandleFromMetadataToken(token).Value;
                    Interlocked.Or(ref *(int*)(p + FlagsAt - 2), NotInline << 16);   // the two bytes before it are its place in the table, untouched by "or 0"
                    done.Add(p);
                }
                catch (Exception) { gone++; }   // its class can't be loaded: then nobody can change it either
        }
        catch (Exception e) { log(5, "small methods of " + a.GetName().Name + ": " + e.Message); }
        lock (marked)
        {
            marked.UnionWith(done);
            left += gone;
            ticks += System.Diagnostics.Stopwatch.GetTimestamp() - start;
        }
    }

    // List<Thing>.Add is another method than List<Pawn>.Add for .NET, as far as this mark goes, and Harmony changes one of them.
    static void MarkFilled()
    {
        if (filled.Count == 0) return;
        long start = System.Diagnostics.Stopwatch.GetTimestamp();
        var here = new Dictionary<string, Assembly>(StringComparer.Ordinal);
        foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies()) if (!a.IsDynamic) here.TryAdd(a.GetName().Name, a);
        Type[] Types(string names) => names.Length == 0 ? Type.EmptyTypes : Array.ConvertAll(names.Split(';'), n => Type.GetType(n, l => here.GetValueOrDefault(l.Name), null, true));
        foreach (string[] part in filled)
            try
            {
                Module m = here[part[1]].ManifestModule;
                if (m.ModuleVersionId != Guid.Parse(part[2])) { left++; continue; }
                MethodBase found = m.ResolveMethod(int.Parse(part[3], NumberStyles.HexNumber, CultureInfo.InvariantCulture));
                Type[] types = Types(part[4]), own = Types(part[5]);
                if (types.Length > 0) found = MethodBase.GetMethodFromHandle(found.MethodHandle, found.DeclaringType.MakeGenericType(types).TypeHandle);
                if (own.Length > 0) found = ((MethodInfo)found).MakeGenericMethod(own);
                if (found.ContainsGenericParameters) { left++; continue; }
                IntPtr p = found.MethodHandle.Value;
                Interlocked.Or(ref *(int*)(p + FlagsAt - 2), NotInline << 16);
                lock (marked) marked.Add(p);
            }
            catch (Exception) { left++; }   // a mod that is gone, or a class of it that can't be loaded
        ticks += System.Diagnostics.Stopwatch.GetTimestamp() - start;
    }

    // ---- is the mark where we think it is? ----

    [MethodImpl(MethodImplOptions.NoInlining)] static int Whole() => 1;
    static int Plain() => 1;
    [MethodImpl(MethodImplOptions.NoInlining)] static int Whole2() => 2;
    static int Plain2() => 2;

    static bool BitIsThere()
    {
        const BindingFlags any = BindingFlags.Static | BindingFlags.NonPublic;
        foreach (var (name, on) in new[] { (nameof(Whole), true), (nameof(Plain), false), (nameof(Whole2), true), (nameof(Plain2), false) })
        {
            IntPtr p = typeof(SmallMethods).GetMethod(name, any).MethodHandle.Value;
            if (((*(ushort*)(p + FlagsAt) & NotInline) != 0) != on) return false;
        }
        return true;
    }
}
