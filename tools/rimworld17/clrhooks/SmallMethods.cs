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
// loaded: the game's and the engine's at once, the mods' when ours is loaded, which is the last one and before any mod's
// first line runs. Nothing gets slower: a changed method can't be built in anyway. A line that no longer fits (another
// build of that library) is left out, and a method that no mod changes any more loses nothing but a few nanoseconds,
// until the file is written again at the end of this start.
//
// The mark is one bit of .NET's own record of a method. Where it is gets checked with two methods of this file first;
// anything unexpected and nothing is marked, then our mod does all of it as before.
//
// The file: RIMVERSE_SMALL_METHODS (set by the launcher; 0 = off). One line per library:
//     G|name|MVID|token token ..       G = the game's or the engine's, M = a mod's; tokens in hex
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
    static readonly HashSet<IntPtr> marked = new HashSet<IntPtr>();
    static readonly List<Thread> busy = new List<Thread>();
    static readonly List<Assembly> mods = new List<Assembly>();
    static Action<int, string> log;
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
                if (part.Length != 4 || !Guid.TryParse(part[2], out Guid mvid)) continue;
                string[] words = part[3].Split(' ', StringSplitOptions.RemoveEmptyEntries);
                var tokens = new List<int>(words.Length);
                foreach (string w in words)
                    if (int.TryParse(w, NumberStyles.HexNumber, CultureInfo.InvariantCulture, out int t) && t >> 24 == 6) tokens.Add(t);
                read[part[1]] = new Library { mod = part[0] == "M", mvid = mvid, tokens = tokens.ToArray() };
            }
            if (read.Count == 0) return;
            wanted = read;
            foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies()) Loaded(a, a.GetName().Name);
        }
        catch (Exception e) { log(5, "small methods: " + e.Message); }
    }

    /// <summary>For every library .NET loads.</summary>
    public static void Loaded(Assembly a, string name)
    {
        Dictionary<string, Library> open = wanted;   // another thread may close it meanwhile
        if (open == null || a.IsDynamic) return;
        if (name == Ours) { Finish(open); return; }
        Library l;
        lock (open) { if (!open.TryGetValue(name, out l)) return; }
        if (l.mod) { lock (mods) mods.Add(a); return; }
        lock (open) { if (!open.Remove(name)) return; }
        // On a thread of its own: looking up a method loads its class, and the game goes on loading meanwhile.
        var t = new Thread(() => Mark(a, l)) { IsBackground = true, Name = "rd-small" };
        lock (busy) busy.Add(t);
        t.Start();
    }

    /// <summary>
    /// Our mod is the last one to be loaded, and none has run yet: now the mods' own methods, whose libraries can see each other now. Should somebody have put
    /// a mod behind ours, that one's methods stay unmarked, and our mod rewrites their callers as it did before all this.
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
            wanted = null;
            HashSet<IntPtr> done;
            lock (marked) done = new HashSet<IntPtr>(marked);   // a copy: a thread that wasn't done in time goes on
            AppContext.SetData(Data, done);
            log(4, "small methods: " + done.Count + " that mods changed in the last start are never built in"
                + (left > 0 ? ", " + left + " no longer there" : "") + ", " + (ticks * 1000 / System.Diagnostics.Stopwatch.Frequency) + " ms");
        }
        catch (Exception e) { log(5, "small methods: " + e.Message); }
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
