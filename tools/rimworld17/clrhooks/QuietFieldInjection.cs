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
        if (!m.Success) return true;
        try
        {
            logMessage.Invoke(null, new object[] {
                "Field injection: " + m.Groups[1].Value + " injected field(s) requested. Rimverse Mobile's launcher "
                + "gave their accessors bodies before the game started (this runtime has no field injection), "
                + "so they work as usual."
            });
            log(4, "field injection note: the game's 'turned off' error was logged as a message");
            return false;
        }
        catch
        {
            return true;   // say nothing new rather than lose the game's line
        }
    }
}
