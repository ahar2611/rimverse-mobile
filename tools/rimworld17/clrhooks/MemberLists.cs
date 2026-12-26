// MemberLists: lets go of .NET's lists of every type's members after a load (2026-12-26).
//
// The first question about a type's methods or fields makes .NET write down all of them, one object each, and keep
// them for as long as anybody holds a single one. Harmony holds every method a mod changes, so a changed method of Pawn keeps the
// 378 others of Pawn, with their names and parameters. Loading asks about nearly every type, playing about very few. Small colony with
// all expansions: 73,000 methods, 26,000 fields, 15 MB; with 63 mods 168,000 and 35 MB, a tenth of everything .NET holds.
//
// So the clean-up after a load (HeapTidy.Tidy) takes the lists away before its collection and afterwards puts back exactly the members
// somebody still holds. Those have to stay the same objects: Harmony finds a method's changes by the object, and
// mods compare them with ==. .NET's own code copes with a list that isn't complete: it asks again and takes the
// objects it finds there (MemberInfoCache.Insert, MergeWithGlobalList).
//
// Each type gets a new, empty list, locked until its members are back. A thread that wants to add to it meanwhile waits
// for the lock, as it does behind another thread's question; one that still reads the old list keeps that. Only complete
// lists are taken: .NET never adds to one of those again, so a thread that is still busy with the old one can't come
// away with an object the new one doesn't know. It holds the old list, and with it every member, over the collection.
//
// Harmony's own notebook of looked-up names goes too (MonoMod's ResolveReflectionCache: one text of 200 letters for each
// name in a changed method, 5 MB, with 63 mods 12). It is only there to be quicker the second time.
//
// RIMVERSE_MEMBER_LISTS=0 (or "memberlists" in the phone list) turns it off.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;

internal sealed class MemberLists
{
    const BindingFlags Inst = BindingFlags.Instance | BindingFlags.NonPublic | BindingFlags.Public;
    const BindingFlags Stat = BindingFlags.Static | BindingFlags.NonPublic | BindingFlags.Public;
    const int Few = 4;   // members: a shorter list isn't worth the look

    static readonly bool on = Environment.GetEnvironmentVariable("RIMVERSE_MEMBER_LISTS") != "0";
    static Kind[] kinds;
    static FieldInfo cacheOfType;
    static bool failed;

    /// <summary>One of the five lists a type has: methods, constructors, fields, properties, events.</summary>
    sealed class Kind
    {
        public FieldInfo Place, Members, Complete;
        public ConstructorInfo Make;
        public Type Element;
    }

    struct List
    {
        public Kind Kind;
        public object New;
        public int From, Count;
    }

    readonly List<List> lists = new List<List>(4096);
    readonly List<GCHandle> members = new List<GCHandle>(65536);
    readonly Stopwatch clock = new Stopwatch();
    int kept;

    /// <summary>Right before a full collection. Null when there is nothing to do; otherwise PutBack has to follow.</summary>
    public static MemberLists Take(Assembly game)
    {
        if (!on || failed) return null;
        var m = new MemberLists();
        m.clock.Start();
        try
        {
            if (kinds == null) Bind();
            var types = new HashSet<Type>();
            // The game's own list of all types, its and the mods'. Not Assembly.GetTypes: that would load the ones nobody has used.
            if (game.GetType("Verse.GenTypes")?.GetField("allTypesCached", Stat)?.GetValue(null) is ICollection all)
            {
                var copy = new Type[all.Count];
                all.CopyTo(copy, 0);
                foreach (Type t in copy) if (t != null) types.Add(t);
            }
            foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies())
            {
                if (a.IsDynamic || a.GetName().Name is not ("0Harmony" or "MonoMod.Utils")) continue;
                Changed(a, types);
                Forget(a);
            }
            foreach (Type t in types) m.Empty(t);
        }
        catch (Exception e)
        {
            failed = true;
            HeapTidy.Log("member lists left alone: " + e.GetType().Name + ": " + e.Message);
        }
        m.clock.Stop();
        return m;
    }

    static void Bind()
    {
        Type type = typeof(Type).Assembly.GetType("System.RuntimeType", true);
        cacheOfType = type.GetField("m_cache", Inst);
        Type cache = type.GetNestedType("RuntimeTypeCache", BindingFlags.NonPublic);
        if (cacheOfType.FieldType != typeof(IntPtr)) throw new MissingFieldException("m_cache");
        string[] names = { "m_methodInfoCache", "m_constructorInfoCache", "m_fieldInfoCache", "m_propertyInfoCache", "m_eventInfoCache" };
        var found = new Kind[names.Length];
        for (int i = 0; i < names.Length; i++)
        {
            FieldInfo place = cache.GetField(names[i], Inst);
            FieldInfo members = place.FieldType.GetField("m_allMembers", Inst), complete = place.FieldType.GetField("m_cacheComplete", Inst);
            ConstructorInfo make = place.FieldType.GetConstructor(Inst, null, new[] { cache }, null);
            if (make == null) throw new MissingMethodException(names[i]);
            if (complete.FieldType != typeof(bool)) throw new MissingFieldException("m_cacheComplete");
            found[i] = new Kind { Place = place, Members = members, Complete = complete, Make = make, Element = members.FieldType.GetElementType() };
        }
        kinds = found;
    }

    /// <summary>The types of all changed methods: the engine's are not in the game's list.</summary>
    static void Changed(Assembly harmony, HashSet<Type> types)
    {
        if (harmony.GetType("HarmonyLib.Harmony")?.GetMethod("GetAllPatchedMethods", Stat)?.Invoke(null, null) is not IEnumerable all) return;
        foreach (object o in all)
            if (o is MethodBase { ReflectedType: { } t }) types.Add(t);
    }

    static void Forget(Assembly monomod)
    {
        if (monomod.GetType("MonoMod.Utils.ReflectionHelper")?.GetField("ResolveReflectionCache", Stat)?.GetValue(null) is not Dictionary<string, WeakReference> notes) return;
        lock (notes) { notes.Clear(); notes.TrimExcess(); }
    }

    void Empty(Type t)
    {
        if (t.Assembly == typeof(object).Assembly) return;   // .NET's own: what happens in here asks them itself
        var handle = (IntPtr)cacheOfType.GetValue(t);
        if (handle == IntPtr.Zero) return;
        object cache = GCHandle.FromIntPtr(handle).Target;
        if (cache == null) return;
        foreach (Kind k in kinds)
        {
            object old = k.Place.GetValue(cache);
            if (old == null || !Monitor.TryEnter(old)) continue;   // somebody is writing into it: the next clean-up will do
            try
            {
                if (!(bool)k.Complete.GetValue(old) || k.Members.GetValue(old) is not object[] has || has.Length < Few) continue;
                var list = new List { Kind = k, New = k.Make.Invoke(new[] { cache }), From = members.Count };
                foreach (object member in has)
                {
                    if (member == null) break;   // the rest is room for later ones
                    members.Add(GCHandle.Alloc(member, GCHandleType.Weak));
                }
                list.Count = members.Count - list.From;
                Monitor.Enter(list.New);
                lists.Add(list);
                k.Place.SetValue(cache, list.New);
            }
            finally { Monitor.Exit(old); }
        }
    }

    /// <summary>After the collection: what is still held goes back, in its old order, and the lists are open again.</summary>
    public string PutBack()
    {
        clock.Start();
        var alive = new List<object>();
        foreach (List list in lists)
        {
            try
            {
                alive.Clear();
                for (int i = 0; i < list.Count; i++)
                    if (members[list.From + i].Target is { } member) alive.Add(member);
                if (alive.Count == 0) continue;
                Array back = Array.CreateInstance(list.Kind.Element, alive.Count);
                for (int i = 0; i < alive.Count; i++) back.SetValue(alive[i], i);
                list.Kind.Members.SetValue(list.New, back);
                kept += alive.Count;
            }
            catch (Exception e)
            {
                // No memory left, most likely. Every list has to be opened again all the same, or the next question about its type waits for good.
                if (!failed) HeapTidy.Log("a member list not put back: " + e.GetType().Name + ": " + e.Message);
                failed = true;
            }
            finally { Monitor.Exit(list.New); }
        }
        foreach (GCHandle h in members) h.Free();
        string did = ", " + (members.Count - kept) + " of " + members.Count + " noted members of " + lists.Count + " lists let go, " + clock.ElapsedMilliseconds + " ms";
        lists.Clear();   // whoever still holds this one must not hold them
        members.Clear();
        return did;
    }
}
