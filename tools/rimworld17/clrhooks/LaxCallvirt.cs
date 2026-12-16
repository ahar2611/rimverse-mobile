// "callvirt" on a static method, as Mono and WaylithClr took it, for mods on stock .NET (2026-12-15).
//
// A transpiler that swaps a call for one to its own static helper often keeps the original
// opcode: callvirt. Mono ran that as a plain call, and the game's WaylithClr runtime does the same
// (WaylithClr.LaxCallvirt in RimWorld.runtimeconfig.json). Stock .NET rejects it when the patched
// method is compiled: "MissingMethodException: Method not found: '?'". Hospitality's MakeDowned
// transpiler failed that way on the phone, so the whole mod's patches were lost.
//
// A callvirt on a static method can only mean a call, so when 0Harmony loads, the step that emits
// a patched method's final instructions (MethodCreatorTools.EmitCodes, Harmony 2.4 and 3.0) gets a
// prefix that turns callvirt into call wherever the target is static. Instance calls are left as
// they are.
using System;
using System.Collections;
using System.Reflection;
using System.Reflection.Emit;

public static class RimDroidLaxCallvirt
{
    static bool patched;
    static int fixedCount;
    static Action<int, string> log;
    static FieldInfo opcodeField, operandField;

    internal static void Install(Assembly harmony, Action<int, string> logger)
    {
        if (patched) return;
        log = logger;
        try
        {
            Type harmonyType = harmony.GetType("HarmonyLib.Harmony");
            Type harmonyMethod = harmony.GetType("HarmonyLib.HarmonyMethod");
            Type tools = harmony.GetType("HarmonyLib.MethodCreatorTools");
            Type code = harmony.GetType("HarmonyLib.CodeInstruction");
            if (harmonyType == null || harmonyMethod == null || tools == null || code == null)
            {
                log(5, "lax callvirt: Harmony types not found");
                return;
            }
            opcodeField = code.GetField("opcode", BindingFlags.Public | BindingFlags.Instance);
            operandField = code.GetField("operand", BindingFlags.Public | BindingFlags.Instance);
            if (opcodeField == null || operandField == null) { log(5, "lax callvirt: CodeInstruction fields not found"); return; }
            // EmitCodes(this MethodCreator _, Emitter emitter, List<CodeInstruction> codeInstructions)
            MethodInfo emitCodes = null;
            foreach (MethodInfo m in tools.GetMethods(BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.DeclaredOnly))
            {
                ParameterInfo[] p = m.GetParameters();
                if (m.Name == "EmitCodes" && p.Length == 3 && typeof(IList).IsAssignableFrom(p[2].ParameterType)) { emitCodes = m; break; }
            }
            if (emitCodes == null) { log(5, "lax callvirt: MethodCreatorTools.EmitCodes not found"); return; }
            MethodInfo patch = null;
            foreach (MethodInfo m in harmonyType.GetMethods(BindingFlags.Public | BindingFlags.Instance))
            {
                ParameterInfo[] p = m.GetParameters();
                if (m.Name == "Patch" && p.Length >= 3 && p[0].ParameterType == typeof(MethodBase)) { patch = m; break; }
            }
            if (patch == null) { log(5, "lax callvirt: Harmony.Patch not found"); return; }
            object instance = Activator.CreateInstance(harmonyType, "rimdroid.laxcallvirt");
            object prefix = Activator.CreateInstance(harmonyMethod, typeof(RimDroidLaxCallvirt).GetMethod(nameof(Prefix)));
            object[] args = new object[patch.GetParameters().Length];
            args[0] = emitCodes;
            args[1] = prefix;   // (original, prefix, postfix, ...)
            patch.Invoke(instance, args);
            patched = true;
            log(4, "lax callvirt: MethodCreatorTools.EmitCodes patched (Harmony " + harmony.GetName().Version + ")");
        }
        catch (Exception e)
        {
            log(5, "lax callvirt: cannot patch: " + (e.InnerException ?? e).Message);
        }
    }

    // Prefix on EmitCodes: __2 is the final instruction list, by position.
    public static void Prefix(IList __2)
    {
        if (__2 == null || opcodeField == null) return;
        try
        {
            foreach (object ci in __2)
            {
                if (ci == null) continue;
                if ((OpCode)opcodeField.GetValue(ci) != OpCodes.Callvirt) continue;
                if (!(operandField.GetValue(ci) is MethodInfo m) || !m.IsStatic) continue;
                opcodeField.SetValue(ci, OpCodes.Call);
                if (fixedCount++ < 5)
                    log?.Invoke(4, "lax callvirt: callvirt on static " + m.DeclaringType?.FullName + "." + m.Name + " made a call");
            }
        }
        catch (Exception e)
        {
            log?.Invoke(5, "lax callvirt: " + e.Message);
        }
    }
}
