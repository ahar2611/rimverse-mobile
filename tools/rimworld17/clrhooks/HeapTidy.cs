// HeapTidy: closes the holes that loading leaves in the .NET heap (2026-12-22).
//
// Loading a colony fills the large-object heap with big arrays and drops most of them again. .NET never
// closes the holes on its own: a full collection frees the arrays but moves nothing there. On an S25 a
// freshly loaded vanilla colony had 982 MB of heap for 596 MB of live objects, 331 MB of it holes between
// large objects, and 1210 MB taken from the phone.
//
// So this does one full collection that also moves the large objects together and hands the free memory
// back, only at moments when nobody sees the game stand still:
//  - when a long load ends (start, world and map generation, opening a save), before the first frames;
//  - when the game has been in the background for a few seconds, which also makes Android less likely to
//    end it there. Coming back from there costs nothing extra.
// Never while playing. Saves are long events too, and on a slow phone they take as long as a load: a player's OPPO with 4 GB stood
// still for another 8.9 s after a save of 3 s (2026-12-26). So nothing is moved after one, only swept, see below.
//
// Another colony counts however short its load was: the old one is what lies around then, 700 MB of a small one.
// And while the phone runs short (AwayMemory.Short) so does any loading screen that asked for much: the first look at the
// planet asks for 450 MB in two seconds, and 300 MB of that stayed taken from the phone afterwards (cloud, 2026-12-26).
// A sweep doesn't get those back, they lie between large objects that live.
//
// Not when there is nothing to close: the start ends with a full collection of the game's own, 0.5 s on an
// S25, and a second one right after it held everything for another 0.25 s and gave nothing back (787 -> 802
// MB, 2026-12-23). So when .NET has just done one and little of the heap is empty, what is dropped below goes
// with a collection in the background instead.
//
// After a load it first lets go of two things nobody uses any more:
//  - .NET's shared pool of byte buffers keeps what texture decoding borrowed (51 MB in 11 buffers), and so does
//    every thread for itself (103 MB on a big colony). Buffers of 1 MB and more go; a later borrower simply
//    gets a new one.
//  - Verse.TKeySystem.treatAsList, filled and read while the defs load and emptied only by the next full
//    load, holds the XML of every def (38 MB with its strings).
//
// While playing, a sweep that nobody sees: opening the world map asks for up to 500 MB in two seconds and a
// save for 100, nearly all of it for a moment only. .NET lets the heap grow over that and cleans up when the
// next need is even bigger: 490 MB after loading became 1322 MB in five minutes with two world maps and two
// saves (S25, 2026-12-22), 537 MB of it dead. So a few seconds after such a burst it asks for a full
// collection in the background, which stops the game for a few milliseconds only, and the next burst reuses
// the space. Nothing is moved and nothing is handed back at once. RIMVERSE_HEAP_SWEEP=0 turns only this off.
//
// The same sweep while loading, when the phone itself runs short (AwayMemory.Short): pictures
// that are already on the graphics chip only let go of their bytes once .NET has looked twice, 320 MB of them
// at the end of a start (Galaxy A15, 2026-12-24), and Android closed the game on a moto g04 with 4 GB while its last pictures loaded.
//
// And while the phone runs short .NET hands back what its collections empty (tools/dotnet-runtime, patch 0006). It keeps
// big blocks for the next need otherwise: 150 MB while a small colony loads (cloud, 2026-12-26), and a player's phone with
// 4 GB had 780 MB taken for 390 MB of objects. RIMVERSE_HAND_BACK=0 turns only this off, =1 does it on every phone.
//
// Every 30 s a line in $HOME/memory.log says how big the heap is and how much of it is empty.
// RIMVERSE_HEAP_TIDY=0 (or "heaptidy" in the phone list) turns the tidying off, not the lines. Compared on
// an S25 (2026-12-22): the same stutters with and without, 554 MB less one minute into a colony.
using System;
using System.Collections;
using System.Diagnostics;
using System.Reflection;
using System.Runtime;
using System.Runtime.InteropServices;
using System.Threading;

internal static class HeapTidy
{
    const int PollMs = 150;
    const double MinLoadSeconds = 3;
    const double BackgroundSeconds = 5;
    const double SaveSeconds = 10;      // how long an unanswered save on leaving is waited for
    const long BurstPerSecond = 24L << 20, BurstTotal = 96L << 20;   // play itself allocates about 1 MB a second
    const double BurstOverSeconds = 3, SweepEverySeconds = 20;
    const double ShortEverySeconds = 6; // while loading on a phone that runs short
    const long ShortNews = 48L << 20;   // and at least this much asked for since
    const double RushSeconds = 1.5;     // sooner after a rush: opening a small colony asks for 300 MB in its first second
    const long Rush = 192L << 20;       // and is done with nearly all of it right away
    const long WorthIt = 64L << 20;     // in the background: only after this much was allocated since the last time
    const long MuchAsked = 192L << 20;  // a short loading screen that asked for this much is cleaned up after too while the phone is short
    const long FewHoles = 96L << 20;    // after a load: less than this is not worth holding the game for
    const long QuickMs = 300;           // a phone whose clean-up after a load took longer has slow processors: see OutOfSight
    const double SweepWaitSeconds = 20;
    const long JustDone = 256L << 20;   // and .NET's own is recent as long as no more than this was asked for since (S25: 104 MB, soon gone)

    [DllImport("clrhost")]
    static extern int rd_clr_in_background();

    [DllImport("clrhost")]
    static extern int rd_clr_save_pending();

    [DllImport("clrhost")]
    static extern void rd_clr_memory_line(string text);

    [DllImport("clrhost")]
    static extern int rd_clr_hand_back(int on);

    [DllImport("c")]
    static extern int gettid();

    [DllImport("c")]
    static extern int setpriority(int which, int who, int prio);

    static int started;
    static Assembly game;
    static FieldInfo currentEvent, eventQueue, whenFinished, colony, scribeMode;
    static WeakReference<object> lastColony;
    static bool tidy;
    static long allocatedAtTidy, heldMs = long.MaxValue;

    static double loadingSince = -1;   // seconds on Run's clock, -1 when nothing loads
    static long fullIndex, allocatedAtFull;   // the last collection that held the game, as Run saw it
    static bool saved;                 // what runs is a save
    static double savedAt;             // when it was last seen writing
    const double SaveOver = 3;         // seconds: what still runs then is a load that began with a save
    static bool cleared;               // the colony before is cleaned up already
    static long allocatedAtLoad;
    static bool sweep;
    static double burstCheckAt, burstAt, sweptAt = -SweepEverySeconds;
    static long burst, allocatedSeen, sweepIndex, sweepFrom, sweepBurst;
    static int fullsAtBurst;
    static long allocatedAtShort;
    static bool sweepShort;
    static string handBack;            // the switch, "0" also when this .NET can't
    static bool handsBack;
    static double handBackAt;

    internal static void Log(string s) { PerfProbe.LogLine("heap: " + s); }

    /// <summary>From StartupHook.OnAssemblyLoad when the game's own assembly arrives.</summary>
    public static void Start(Assembly gameAssembly)
    {
        if (Interlocked.Exchange(ref started, 1) != 0) return;
        game = gameAssembly;
        tidy = Environment.GetEnvironmentVariable("RIMVERSE_HEAP_TIDY") != "0";
        sweep = tidy && Environment.GetEnvironmentVariable("RIMVERSE_HEAP_SWEEP") != "0";
        handBack = tidy ? Environment.GetEnvironmentVariable("RIMVERSE_HAND_BACK") : "0";
        AwayMemory.Start();
        KeptProfile.Start();
        RoomGuard.Start();
        HoldTest.Start();
        var t = new Thread(Run) { IsBackground = true, Name = "Rimverse heap" };
        t.Start();
    }

    // The game's queue of loads: something runs now, waits, or still has its closing steps to do.
    static bool Loading()
    {
        return currentEvent.GetValue(null) != null
            || (eventQueue?.GetValue(null) as ICollection)?.Count > 0
            || (whenFinished?.GetValue(null) as ICollection)?.Count > 0;
    }

    // The colony on screen is another one than after the last load, or there is none any more.
    static bool OtherColony()
    {
        object now = colony?.GetValue(null), before = null;
        lastColony?.TryGetTarget(out before);
        if (now == before) return false;
        lastColony = now == null ? null : new WeakReference<object>(now);
        return true;
    }

    // The colony of the last load has just been let go of, and the next one is about to be made.
    static bool ColonyGone() { return lastColony != null && lastColony.TryGetTarget(out object before) && colony?.GetValue(null) != before; }

    // Verse.LoadSaveMode.Saving
    static bool SavingNow() { return scribeMode != null && Convert.ToInt32(scribeMode.GetValue(null)) == 1; }

    // After a load, before the collection. Only what the comment at the top names, each on its own.
    static string DropLeftovers()
    {
        string dropped = "";
        try
        {
            const BindingFlags inst = BindingFlags.Instance | BindingFlags.NonPublic;
            object pool = System.Buffers.ArrayPool<byte>.Shared;
            var buckets = pool.GetType().GetField("_buckets", inst)?.GetValue(pool) as Array;   // bucket i: buffers of 16 << i
            int n = 0;
            for (int i = 16; buckets != null && i < buckets.Length; i++)
            {
                if (buckets.GetValue(i) == null) continue;
                buckets.SetValue(null, i);   // the pool reads each entry once per call and makes a new one when it is null
                n++;
            }
            if (n > 0) dropped = ", " + n + " sizes of idle buffers dropped";
            long own = DropThreadBuffers(pool, inst);
            if (own > 0) dropped += ", " + Mb(own) + " MB of idle buffers that threads kept for themselves";
        }
        catch (Exception e) { Log("buffer pool left alone: " + e.GetType().Name); }
        try
        {
            object nodes = game.GetType("Verse.TKeySystem")?.GetField("treatAsList", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic)?.GetValue(null);
            int count = nodes == null ? 0 : (int)nodes.GetType().GetProperty("Count").GetValue(nodes);
            if (count > 0)
            {
                nodes.GetType().GetMethod("Clear", Type.EmptyTypes).Invoke(nodes, null);
                dropped += ", " + count + " def nodes dropped";
            }
        }
        catch (Exception e) { Log("def XML left alone: " + e.GetType().Name); }
        return dropped;
    }

    // Before that shelf, every thread keeps the last buffer of each size it gave back for itself. .NET lets go of those
    // only when full collections come 30 s apart. A big colony of five expansions (2026-12-24): 103 MB, one of them 64 MB.
    // Clearing a place is what the pool's own Trim does, and the thread that owns it copes with an empty one at any time.
    static long DropThreadBuffers(object pool, BindingFlags inst)
    {
        var threads = pool.GetType().GetField("_allTlsBuckets", inst)?.GetValue(pool) as IEnumerable;
        if (threads == null) return 0;
        long bytes = 0;
        PropertyInfo key = null;
        FieldInfo buffer = null;
        foreach (object pair in threads)
        {
            key ??= pair.GetType().GetProperty("Key");
            var places = key.GetValue(pair) as Array;   // place i: a buffer of 16 << i and when it was put there
            for (int i = 16; places != null && i < places.Length; i++)
            {
                object place = places.GetValue(i);
                buffer ??= place.GetType().GetField("Array", inst | BindingFlags.Public);
                if (!(buffer.GetValue(place) is byte[] b)) continue;
                bytes += b.Length;
                places.SetValue(Activator.CreateInstance(place.GetType()), i);
            }
        }
        return bytes;
    }

    static bool Bind()
    {
        const BindingFlags any = BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic;
        Type handler = game.GetType("Verse.LongEventHandler");
        colony = game.GetType("Verse.Current")?.GetField("gameInt", any);
        scribeMode = game.GetType("Verse.Scribe")?.GetField("mode", any);
        currentEvent = handler?.GetField("currentEvent", any);
        eventQueue = handler?.GetField("eventQueue", any);
        whenFinished = handler?.GetField("toExecuteWhenFinished", any);
        return currentEvent != null;
    }

    static void Run()
    {
        bool bound = false;
        try { bound = Bind(); } catch { }
        Log(!tidy ? "tidying off (RIMVERSE_HEAP_TIDY=0)" : bound ? "tidied after long loads and in the background"
            : "tidied in the background only (the game's LongEventHandler was not understood)");
        var clock = Stopwatch.StartNew();
        double awaySince = -1, nextLine = 30;
        bool doneAway = false, background = true, shortAway = false;
        int quiet = 0, polls = 0;
        Func<bool> stillLoading = () => Loading() && !SavingNow(), playing = () => !Loading() && !Away();
        while (true)
        {
            Thread.Sleep(awaySince >= 0 && doneAway ? 1000 : PollMs);
            try
            {
                double now = clock.Elapsed.TotalSeconds;
                if (now >= nextLine) { nextLine = now + 30; Line(); }
                KeptProfile.Poll(now, bound && Loading());
                if (!tidy) { Thread.Sleep(1000); continue; }

                bool loading = bound && Loading();
                if (handBack != "0" && now >= handBackAt) HandBack(now + (loading ? 1 : 5));
                if (loading)
                {
                    if (loadingSince < 0) { loadingSince = now; fullIndex = GC.GetGCMemoryInfo(GCKind.FullBlocking).Index; allocatedAtFull = -1; saved = cleared = false; allocatedAtLoad = GC.GetTotalAllocatedBytes(false); }
                    quiet = 0;
                    if (SavingNow()) { saved = true; savedAt = now; }
                    else if (saved && now - savedAt > SaveOver) { saved = false; loadingSince = savedAt; }
                    if (!saved)
                    {
                        RoomGuard.Load(now, now - loadingSince, stillLoading);
                        if (!cleared && RoomGuard.Clear() && ColonyGone()) { cleared = true; Tidy("before the next colony" + DropLeftovers()); }
                    }
                }
                if (loadingSince >= 0) SeeFull();
                if (!loading && loadingSince >= 0 && ++quiet >= 2)
                {
                    double took = now - loadingSince;
                    loadingSince = -1;
                    bool other = OtherColony();
                    long news = GC.GetTotalAllocatedBytes(false) - allocatedAtLoad;
                    if (!other && took < MinLoadSeconds && (saved || news < MuchAsked || !AwayMemory.Short(out _))) continue;
                    if (!other && saved)
                    {
                        if (sweep && sweepIndex == 0 && news >= BurstTotal) StartSweep(now, news);
                        continue;
                    }
                    AfterLoad(now, "after a load of " + took.ToString("0") + " s" + DropLeftovers());
                    GCMemoryInfo full = GC.GetGCMemoryInfo(GCKind.FullBlocking);   // ours, or .NET's own just before
                    if (full.Index > 0) heldMs = Held(full);
                    RoomGuard.Loaded();
                    string gave = AwayMemory.CHeapAfterLoad();
                    Log(gave);
                    File(gave);
                }

                if (sweep && awaySince < 0) Sweep(now, loading);

                if (!background || ++polls % 4 != 0 && awaySince < 0) continue;
                bool away;
                try { away = rd_clr_in_background() != 0; } catch { background = false; continue; }
                if (!away)
                {
                    awaySince = -1;
                    doneAway = false;
                    if (bound && !loading && loadingSince < 0) RoomGuard.Play(now, playing);
                }
                else if (awaySince < 0) { awaySince = now; shortAway = AwayMemory.On && AwayMemory.Wanted(); }
                else if (!doneAway && !loading && now - awaySince >= (shortAway ? AwayMemory.Seconds : BackgroundSeconds) && !Saving(now - awaySince))
                {
                    doneAway = true;
                    bool worth = GC.GetTotalAllocatedBytes(false) - allocatedAtTidy >= WorthIt;
                    if (!shortAway) { if (worth) OutOfSight(); continue; }
                    string did = AwayMemory.Pictures(Away);
                    if (worth && Away()) OutOfSight();
                    AwayMemory.CHeap();
                    string line = "in the background: " + did + ", " + AwayMemory.Compress(Away);
                    Log(line);
                    File(line);
                }
            }
            catch (Exception e)
            {
                Log("stopped: " + e.GetType().Name + ": " + e.Message);
                return;
            }
        }
    }

    // It costs nothing until something was emptied, and then the time to clear a page again when it is needed. So it follows the phone.
    static void HandBack(double next)
    {
        handBackAt = next;
        string left = "";
        bool on = handBack == "1" || AwayMemory.Short(out left);
        if (on == handsBack) return;
        try { if (rd_clr_hand_back(on ? 1 : 0) < 0) handBack = "0"; } catch { handBack = "0"; }   // Microsoft's .NET, or an older app
        handsBack = on;
        Log(handBack == "0" ? "this .NET keeps what it emptied" : on ? "handing back what is emptied, the phone has " + left : "keeping what is emptied again, the phone has " + left);
    }

    static bool Away() { return rd_clr_in_background() != 0; }

    // Closing the holes holds the game, and an app out of sight only gets the slow processors: what took 1 s after a load on
    // a moto g04 took 4 to 6 s here (2026-12-25), and who looked something up quickly came back to a frozen game. So on
    // such a phone it is the sweep, which holds nothing. The holes stay, and what lay in them goes to
    // compressed memory with the rest.
    static void OutOfSight()
    {
        string when = "in the background" + DropLeftovers();
        if (heldMs <= QuickMs) { Tidy(when); return; }
        GCMemoryInfo a = GC.GetGCMemoryInfo(GCKind.Any);
        long before = GC.GetGCMemoryInfo(GCKind.Background).Index;
        var clock = Stopwatch.StartNew();
        allocatedAtTidy = GC.GetTotalAllocatedBytes(false);
        GC.Collect(GC.MaxGeneration, GCCollectionMode.Forced, false, false);
        GCMemoryInfo b;
        while ((b = GC.GetGCMemoryInfo(GCKind.Background)).Index == before)
        {
            if (!Away() || clock.Elapsed.TotalSeconds > SweepWaitSeconds) return;
            Thread.Sleep(100);
        }
        string line = "swept " + when + ": " + Mb(a.HeapSizeBytes - a.FragmentedBytes) + " -> " + Mb(b.HeapSizeBytes - b.FragmentedBytes) + " MB in use, taken from the phone "
            + Mb(b.TotalCommittedBytes) + " MB, " + clock.ElapsedMilliseconds + " ms, held the game " + Held(b) + " ms";
        Log(line);
        File(line);
    }

    static long Held(GCMemoryInfo g)
    {
        double ms = 0;
        foreach (TimeSpan p in g.PauseDurations) ms += p.TotalMilliseconds;
        return (long)ms;
    }

    // The save on leaving goes first: Android may end the game at any moment now, and a collection would hold it up. Without our
    // mod nobody answers the request, so an unanswered one counts for ten seconds only.
    static bool Saving(double away)
    {
        int pending = 0;
        try { pending = rd_clr_save_pending(); } catch { }
        return pending == 2 || pending == 1 && away < SaveSeconds;
    }

    // While something loads: has .NET done a full collection that held the game, and what was allocated by then?
    static void SeeFull()
    {
        long index = GC.GetGCMemoryInfo(GCKind.FullBlocking).Index;
        if (index == fullIndex) return;
        fullIndex = index;
        allocatedAtFull = GC.GetTotalAllocatedBytes(false);
    }

    static void AfterLoad(double now, string when)
    {
        GCMemoryInfo g = GC.GetGCMemoryInfo(GCKind.FullBlocking);
        long allocated = GC.GetTotalAllocatedBytes(false);
        long empty = g.FragmentedBytes + Math.Max(0, g.TotalCommittedBytes - g.HeapSizeBytes);
        // While the phone runs short: what is taken from it by now. A new planet asked for 230 MB after the collection, which the
        // rule below calls little, and 220 of them stayed taken as long as the planet was looked at (cloud, 2026-12-26).
        if (AwayMemory.Short(out _)) empty = Math.Max(empty, GC.GetGCMemoryInfo(GCKind.Any).TotalCommittedBytes - g.HeapSizeBytes);
        if (allocatedAtFull < 0 || allocated - allocatedAtFull >= JustDone || empty >= FewHoles) { Tidy(when); return; }
        allocatedAtTidy = allocated;
        Log("not tidied " + when + ": .NET has just done it, " + Mb(g.HeapSizeBytes) + " MB with " + Mb(empty) + " MB empty");
        StartSweep(now, 0);
    }

    // Once a second. A load has its own clean-up at its end, so what it allocates does not count.
    static void Sweep(double now, bool loading)
    {
        if (now < burstCheckAt) return;
        burstCheckAt = now + 1;
        long allocated = GC.GetTotalAllocatedBytes(false), news = allocated - allocatedSeen;
        allocatedSeen = allocated;
        bool longLoad = loading && now - loadingSince >= MinLoadSeconds;
        if (longLoad && sweepIndex == 0)   // ends with a clean-up of its own, so only when the phone can't wait for it
        {
            burst = 0;
            long since = allocated - allocatedAtShort;
            if (since < ShortNews || now - sweptAt < (since < Rush ? ShortEverySeconds : RushSeconds) || !AwayMemory.Short(out string left)) return;
            long idle = 0;   // 119 MB while the picture sheets of a first start are made
            try { idle = DropThreadBuffers(System.Buffers.ArrayPool<byte>.Shared, BindingFlags.Instance | BindingFlags.NonPublic); } catch { }
            StartSweep(now, 0);
            sweepShort = true;
            Log("the phone has only " + left + " while loading: sweeping" + (idle > 0 ? ", with " + Mb(idle) + " MB of idle buffers" : ""));
            return;
        }
        if (sweepIndex != 0)
        {
            GCMemoryInfo g = GC.GetGCMemoryInfo(GCKind.Background);
            if (g.Index > sweepIndex)
            {
                sweepIndex = 0;
                string line = "swept after a " + (sweepShort ? "look at the phone's memory" : sweepBurst == 0 ? "load" : "burst of " + Mb(sweepBurst) + " MB") + ": " + Mb(sweepFrom) + " -> " + Mb(g.HeapSizeBytes - g.FragmentedBytes)
                    + " MB in use, taken from the phone " + Mb(g.TotalCommittedBytes) + " MB, stopped the game " + Held(g) + " ms";
                Log(line);
                File(line);
            }
            if (longLoad) { burst = 0; return; }
        }
        if (news >= BurstPerSecond) { burst += news; burstAt = now; fullsAtBurst = GC.CollectionCount(2); return; }
        if (burst < BurstTotal || loading || now - burstAt < BurstOverSeconds || now - sweptAt < SweepEverySeconds) return;
        long was = burst;
        burst = 0;
        if (GC.CollectionCount(2) > fullsAtBurst) return;   // .NET has done it by itself since
        StartSweep(now, was);
    }

    /// <summary>Asks for a full collection in the background. Sweep writes down what it did.</summary>
    static void StartSweep(double now, long after)
    {
        sweepShort = false;
        sweepBurst = after;
        sweptAt = now;
        allocatedAtShort = GC.GetTotalAllocatedBytes(false);
        GCMemoryInfo last = GC.GetGCMemoryInfo(GCKind.Any);
        sweepIndex = Math.Max(1, GC.GetGCMemoryInfo(GCKind.Background).Index);
        sweepFrom = last.HeapSizeBytes - last.FragmentedBytes;
        GC.Collect(GC.MaxGeneration, GCCollectionMode.Forced, false, false);
    }

    static void Tidy(string when)
    {
        GCMemoryInfo a = GC.GetGCMemoryInfo(GCKind.Any);
        TimeSpan pause = GC.GetTotalPauseDuration();
        MemberLists lists = null;
        string members = "";
        // A blocking collection runs on the thread that asks for it: not as a background thread, then.
        int tid = 0;
        try { tid = gettid(); setpriority(0, tid, -8); } catch { }
        try
        {
            lists = MemberLists.Take(game);
            GCSettings.LargeObjectHeapCompactionMode = GCLargeObjectHeapCompactionMode.CompactOnce;
            GC.Collect(GC.MaxGeneration, GCCollectionMode.Aggressive, true, true);
        }
        finally
        {
            if (lists != null) members = lists.PutBack();
            try { if (tid != 0) setpriority(0, tid, 0); } catch { }
        }
        allocatedAtTidy = GC.GetTotalAllocatedBytes(false);
        GCMemoryInfo b = GC.GetGCMemoryInfo(GCKind.Any);
        string line = "tidied " + when + ": " + Mb(a.HeapSizeBytes) + " -> " + Mb(b.HeapSizeBytes) + " MB, taken from the phone "
            + Mb(a.TotalCommittedBytes) + " -> " + Mb(b.TotalCommittedBytes) + " MB, held the game "
            + (long)(GC.GetTotalPauseDuration() - pause).TotalMilliseconds + " ms" + members;
        Log(line);
        File(line);
    }

    // As of the last collection; "empty" is what holes and dead objects not yet reused take.
    static void Line()
    {
        GCMemoryInfo g = GC.GetGCMemoryInfo(GCKind.Any);
        ReadOnlySpan<GCGenerationInfo> gen = g.GenerationInfo;
        if (g.Index == 0 || gen.Length < 5) return;
        File(Mb(g.HeapSizeBytes) + " MB (gen2 " + Mb(gen[2].SizeAfterBytes) + ", large " + Mb(gen[3].SizeAfterBytes) + "), empty "
            + Mb(g.FragmentedBytes) + " (gen2 " + Mb(gen[2].FragmentationAfterBytes) + ", large " + Mb(gen[3].FragmentationAfterBytes)
            + "), taken " + Mb(g.TotalCommittedBytes) + ", gc " + GC.CollectionCount(0) + "/" + GC.CollectionCount(1) + "/" + GC.CollectionCount(2));
    }

    internal static void File(string s) { try { rd_clr_memory_line(".NET heap " + s); } catch { } }

    static long Mb(long bytes) { return bytes >> 20; }
}
