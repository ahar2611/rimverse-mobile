// The game's "field injection is turned off" error, said as what really happens here (Dec 20).
//
// With a mod that declares injected fields (VEF: 15 of them), the game asks the runtime to inject
// them, finds WaylithClr.FieldInjection unsupported (our stand-in, WaylithClrStubs.cs) and logs, at
// every start:
//     ERROR Field injection: 15 injected field(s) requested, but field injection is turned off in
//     the runtime (WaylithClr.FieldInjection). Their accessors will throw.
// On a phone that is not true: before the game starts, the launcher's patcher gives every such
// accessor a body (app: game/AccessChecks.injectFields, clrhooks/InjectedFields.cs), so they work.
// Players read the red line as the cause of whatever went wrong. A prefix on the game's
// PrepatcherCompat.Report turns that one line into a plain message saying so; every other line of
// the game's injection log is left as it was.
//
// The same for "free patches" (Dec 24), changes of the game's own code before the start, which only the
// PC game's .NET can make:
//     ERROR [PrepatcherCompat] Free patches: 2 free patches found but not running WaylithCLR.
// Of 500 mods looked at, one has any: Vanilla Skills Expanded, for how its passions go into a save. Our mod
// does that part (RimWorldMobileUI.V2.MobileSkillsExpanded). When it is there and nobody else has a
// free patch, the line is a plain message as well.
using System;
using System.Reflection;
using System.Text.RegularExpressions;

public static class RimDroidQuietFieldInjection
{
    static bool patched;
    static MethodInfo logMessage;
    static Action<int, string> log;

    internal static void Install(Assembly harmony, Action<int, string> logger)
    {
        if (patched) return;
        log = logger;
        try
        {
            // When Harmony was ready before any mod (EarlyHarmony.cs) the game hasn't asked for this library yet, so
            // it is loaded here; the game gets the same one later. An older game build doesn't have it.
            try { Assembly.Load("RimWorldWaylith.PrepatcherCompat"); } catch { }
            MethodInfo report = null;
            foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies())
            {
                if (a.IsDynamic) continue;
                Type compat = a.GetType("RimWorldWaylith.PrepatcherCompat", false);
                if (compat == null) continue;
                foreach (MethodInfo m in compat.GetMethods(BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance | BindingFlags.DeclaredOnly))
                {
                    ParameterInfo[] p = m.GetParameters();
                    if (m.Name == "Report" && p.Length == 2 && p[1].ParameterType == typeof(string) && p[1].Name == "text")
                    {
                        report = m;
                        break;
                    }
                }
                if (report != null) break;
            }
            if (report == null) { log(4, "field injection note: PrepatcherCompat.Report not found (older game build)"); return; }
            foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies())
            {
                if (a.IsDynamic) continue;
                Type verseLog = a.GetType("Verse.Log", false);
                if (verseLog == null) continue;
                logMessage = verseLog.GetMethod("Message", BindingFlags.Public | BindingFlags.Static, null, new[] { typeof(string) }, null);
                if (logMessage != null) break;
            }
            if (logMessage == null) { log(5, "field injection note: Verse.Log.Message not found"); return; }
            Type harmonyType = harmony.GetType("HarmonyLib.Harmony");
            Type harmonyMethod = harmony.GetType("HarmonyLib.HarmonyMethod");
            MethodInfo patch = null;
            foreach (MethodInfo m in harmonyType.GetMethods(BindingFlags.Public | BindingFlags.Instance))
            {
                ParameterInfo[] p = m.GetParameters();
                if (m.Name == "Patch" && p.Length >= 3 && p[0].ParameterType == typeof(MethodBase)) { patch = m; break; }
            }
            if (patch == null) { log(5, "field injection note: Harmony.Patch not found"); return; }
            object instance = Activator.CreateInstance(harmonyType, "rimdroid.quietfieldinjection");
            object prefix = Activator.CreateInstance(harmonyMethod, typeof(RimDroidQuietFieldInjection).GetMethod(nameof(Prefix)));
            object[] args = new object[patch.GetParameters().Length];
            args[0] = report;
            args[1] = prefix;   // (original, prefix, postfix, ...)
            patch.Invoke(instance, args);
            patched = true;
            log(4, "field injection note: PrepatcherCompat.Report patched");
        }
        catch (Exception e)
        {
            log(5, "field injection note: cannot patch: " + (e.InnerException ?? e).Message);
        }
    }

    static readonly Regex TurnedOff = new Regex(
        @"^Field injection: (\d+) injected field\(s\) requested, but field injection is turned off in the runtime");

    // Harmony binds by name: the game's parameter is "text". False skips the game's red line.
    public static bool Prefix(string text)
    {
        if (text == null) return true;
        Match m = TurnedOff.Match(text);
        if (!m.Success) return !(NotRun.IsMatch(text) && Covered() && Say(
            "Free patches: Vanilla Skills Expanded changes how passions are saved. Rimverse Mobile does that here, so they are kept as on a PC."));
        return !Say(
            "Field injection: " + m.Groups[1].Value + " injected field(s) requested. Rimverse Mobile's launcher "
            + "gave their accessors bodies before the game started (this runtime has no field injection), "
            + "so they work as usual.");
    }

    static readonly Regex NotRun = new Regex(@"^\[PrepatcherCompat\] Free patches: \d+ free patches found but not running");

    /// Every mod with a free patch is one that our mod stands in for.
    static bool Covered()
    {
        bool ours = false, theirs = false;
        foreach (Assembly a in AppDomain.CurrentDomain.GetAssemblies())
        {
            if (a.IsDynamic) continue;
            string name = a.GetName().Name;
            if (name == "RimWorldMobileUI") ours |= a.GetType("RimWorldMobileUI.V2.MobileSkillsExpanded", false) != null;
            else if (name == "VSE") theirs = true;
            else if (HasFreePatch(a)) return false;
        }
        return ours && theirs;
    }

    /// As the game looks for them: static methods of static classes that wear the attribute.
    static bool HasFreePatch(Assembly a)
    {
        bool knows = a.GetName().Name == "RimWorldWaylith.PrepatcherCompat";
        if (knows) return false;   // where the attribute itself lives
        foreach (AssemblyName r in a.GetReferencedAssemblies())
            if (r.Name == "0PrepatcherAPI" || r.Name == "0Prepatcher" || r.Name == "RimWorldWaylith.PrepatcherCompat") knows = true;
        if (!knows) return false;
        Type[] types;
        try { types = a.GetTypes(); }
        catch (ReflectionTypeLoadException e) { types = e.Types; }
        foreach (Type t in types)
        {
            if (t == null || !t.IsAbstract || !t.IsSealed) continue;
            foreach (MethodInfo m in t.GetMethods(BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.DeclaredOnly))
                foreach (CustomAttributeData d in m.GetCustomAttributesData())
                    if (d.AttributeType.Name.StartsWith("FreePatch", StringComparison.Ordinal)) return true;
        }
        return false;
    }

    /// False (and nothing said) if it couldn't: rather the game's own line than none.
    static bool Say(string text)
    {
        try
        {
            logMessage.Invoke(null, new object[] { text });
            log(4, "field injection note: a red line of the game was logged as a message");
            return true;
        }
        catch
        {
            return false;
        }
    }
}
