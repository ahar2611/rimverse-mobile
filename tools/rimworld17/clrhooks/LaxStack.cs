// Values a transpiler forgot on the evaluation stack, as WaylithClr takes them, for mods on stock .NET (2026-12-23).
//
// A transpiler that takes a call out has to take every one of its arguments off the stack. Vanilla
// Gravship Expanded's GravshipLandingMarker.DrawAt transpiler leaves one: a single pop for
// GenDraw.DrawFieldEdges(cells, 2900). The game's WaylithClr runtime lets the forgotten value lie there;
// stock .NET refuses the whole method: "InvalidProgramException: Common Language Runtime detected
// an invalid program". The mod's constructor stops at that patch, so on a phone all its later patches
// (109 of 173) were missing: landing, launch, fuel, research, saved data.
//
// Such a value is dead: a try block starts from an empty stack and a return from an empty one or the
// result alone. So it is dropped right there, after a method's transpilers have run and before Harmony
// builds the method (a postfix on CodeTranspiler.GetResult, Harmony 2.4 and 3.0). It sits here and not in
// a mod, because the hook has to be in before the first mod patches anything, wherever it stands in the list.
// Methods without such a value go through untouched, and so does code this cannot follow: different
// stack depths meeting in one place are refused by Harmony itself, on a PC too.
//
// Checked without the game by tools/rimworld17/laxstack-test.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using System.Reflection.Emit;

public static class RimDroidLaxStack
{
    static bool patched;
    static Action<int, string> log;
    static ConstructorInfo newCode;
    static Func<object, OpCode> opcodeOf;
    static Func<object, object> operandOf, labelsOf, blocksOf;
    static Func<object, int> blockTypeOf;
    static FieldInfo operandField;
    static int blockBegin, blockCatch, blockFilter, blockFault, blockFinally, blockEnd;

    internal static void Install(Assembly harmony, Action<int, string> logger)
    {
        if (patched) return;
        log = logger;
        try
        {
            Type harmonyType = harmony.GetType("HarmonyLib.Harmony", true);
            Type harmonyMethod = harmony.GetType("HarmonyLib.HarmonyMethod", true);
            Type transpiler = harmony.GetType("HarmonyLib.CodeTranspiler", true);
            Type code = harmony.GetType("HarmonyLib.CodeInstruction", true);
            Type block = harmony.GetType("HarmonyLib.ExceptionBlock", true);
            Type kind = harmony.GetType("HarmonyLib.ExceptionBlockType", true);
            blockBegin = Convert.ToInt32(Enum.Parse(kind, "BeginExceptionBlock"));
            blockCatch = Convert.ToInt32(Enum.Parse(kind, "BeginCatchBlock"));
            blockFilter = Convert.ToInt32(Enum.Parse(kind, "BeginExceptFilterBlock"));
            blockFault = Convert.ToInt32(Enum.Parse(kind, "BeginFaultBlock"));
            blockFinally = Convert.ToInt32(Enum.Parse(kind, "BeginFinallyBlock"));
            blockEnd = Convert.ToInt32(Enum.Parse(kind, "EndExceptionBlock"));
            newCode = code.GetConstructor(new[] { typeof(OpCode), typeof(object) });
            operandField = code.GetField("operand");
            opcodeOf = Reader<OpCode>(code, "opcode");
            operandOf = Reader<object>(code, "operand");
            labelsOf = Reader<object>(code, "labels");
            blocksOf = Reader<object>(code, "blocks");
            blockTypeOf = Reader<int>(block, "blockType");
            // List<CodeInstruction> GetResult(ILGenerator generator, MethodBase method)
            MethodInfo result = transpiler.GetMethod("GetResult", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
            if (newCode == null || result == null) { log(5, "lax stack: CodeTranspiler.GetResult not found"); return; }
            MethodInfo patch = null;
            foreach (MethodInfo m in harmonyType.GetMethods(BindingFlags.Public | BindingFlags.Instance))
            {
                ParameterInfo[] p = m.GetParameters();
                if (m.Name == "Patch" && p.Length >= 3 && p[0].ParameterType == typeof(MethodBase)) { patch = m; break; }
            }
            if (patch == null) { log(5, "lax stack: Harmony.Patch not found"); return; }
            object instance = Activator.CreateInstance(harmonyType, "rimdroid.laxstack");
            object[] args = new object[patch.GetParameters().Length];
            args[0] = result;
            args[2] = Activator.CreateInstance(harmonyMethod, typeof(RimDroidLaxStack).GetMethod(nameof(After)));   // (original, prefix, postfix, ...)
            patch.Invoke(instance, args);
            patched = true;
            log(4, "lax stack: CodeTranspiler.GetResult patched (Harmony " + harmony.GetName().Version + ")");
        }
        catch (Exception e)
        {
            log(5, "lax stack: cannot patch: " + (e.InnerException ?? e).Message);
        }
    }

    // A field read without reflection: this runs for every instruction of every method a transpiler touched.
    static Func<object, T> Reader<T>(Type type, string field)
    {
        FieldInfo f = type.GetField(field) ?? throw new MissingFieldException(type.Name, field);
        DynamicMethod d = new DynamicMethod("read_" + field, typeof(T), new[] { typeof(object) }, typeof(RimDroidLaxStack).Module, true);
        ILGenerator il = d.GetILGenerator();
        il.Emit(OpCodes.Ldarg_0);
        il.Emit(type.IsValueType ? OpCodes.Unbox : OpCodes.Castclass, type);
        il.Emit(OpCodes.Ldfld, f);
        il.Emit(OpCodes.Ret);
        return (Func<object, T>)d.CreateDelegate(typeof(Func<object, T>));
    }

    // Postfix on CodeTranspiler.GetResult: __0 is the generator, __1 the original method.
    public static void After(IList __result, IList ___transpilers, ILGenerator __0, MethodBase __1)
    {
        if (__result == null || ___transpilers == null || ___transpilers.Count == 0) return;
        try
        {
            int n = Repair(__result, __1, __0);
            if (n > 0) log(4, "lax stack: " + Name(__1) + ": " + n + " value(s) left on the stack dropped (changed by " + By(___transpilers) + ")");
        }
        catch (Exception e)
        {
            log(5, "lax stack: " + Name(__1) + ": " + e.Message);
        }
    }

    static string Name(MethodBase m) => m == null ? "?" : m.DeclaringType?.FullName + "." + m.Name;

    static string By(IList transpilers)
    {
        List<string> names = new List<string>();
        foreach (object t in transpilers)
        {
            string name = (t as MethodInfo)?.DeclaringType?.Assembly.GetName().Name;
            if (name != null && name != "0Harmony" && !names.Contains(name)) names.Add(name);
        }
        return string.Join(", ", names);
    }

    // One instruction, read once.
    sealed class Code
    {
        public object it;
        public OpCode op;
        public object operand;
        public List<Label> labels;
        public bool begins, ends;   // a try block starts here, the last of its handlers ends here
        public int nested;          // begins less ends
        public int handler = -1;    // stack depth a handler starts with: 1 for a catch, 0 for a finally
        public bool plain;          // no block starts or ends here
    }

    static Code Read(object it)
    {
        Code c = new Code { it = it, op = opcodeOf(it), operand = operandOf(it), labels = (List<Label>)labelsOf(it) };
        IList blocks = (IList)blocksOf(it);
        c.plain = blocks == null || blocks.Count == 0;
        if (c.plain) return c;
        foreach (object b in blocks)
        {
            int kind = blockTypeOf(b);
            if (kind == blockBegin) { c.begins = true; c.nested++; }
            else if (kind == blockEnd) { c.ends = true; c.nested--; }
            else if (kind == blockCatch || kind == blockFilter) c.handler = 1;
            else if (kind == blockFinally || kind == blockFault) c.handler = 0;
        }
        return c;
    }

    // How many values were dropped. The list is changed in place.
    static int Repair(IList list, MethodBase method, ILGenerator generator)
    {
        List<Code> codes = new List<Code>(list.Count);
        foreach (object it in list) codes.Add(Read(it));
        Type back = method is MethodInfo m ? m.ReturnType : typeof(void);
        int dropped = 0;
        for (int round = 0; round < 64; round++)
        {
            int[] depth = Depths(codes);
            if (depth == null) return dropped;
            int at = -1, extra = 0;
            for (int i = 0; i < codes.Count && at < 0; i++)
            {
                if (codes[i].begins) extra = depth[i];
                else if (codes[i].op == OpCodes.Ret && codes[i].plain) extra = depth[i] - (back == typeof(void) ? 0 : 1);
                if (extra > 0) at = i;
            }
            if (at < 0) return dropped;
            List<Code> add = new List<Code>();
            for (int i = 0; i < extra; i++) add.Add(New(OpCodes.Pop, null));
            if (!codes[at].begins)
            {
                if (back != typeof(void))
                {
                    LocalBuilder keep = generator.DeclareLocal(back);
                    add.Insert(0, New(OpCodes.Stloc, keep));
                    add.Add(New(OpCodes.Ldloc, keep));
                }
                add[0].labels.AddRange(codes[at].labels);
                codes[at].labels.Clear();
            }
            else Redirect(codes, at, add[0], generator);
            codes.InsertRange(at, add);
            for (int i = 0; i < add.Count; i++) list.Insert(at + i, add[i].it);
            dropped += extra;
        }
        return dropped;
    }

    static Code New(OpCode op, object operand) => Read(newCode.Invoke(new[] { op, operand }));

    // Jumps to the start of a try block from outside it go to the new code in front; jumps from inside it can't leave it and stay.
    static void Redirect(List<Code> codes, int start, Code front, ILGenerator generator)
    {
        List<Label> mine = codes[start].labels;
        if (mine.Count == 0) return;
        int end = codes.Count - 1, open = 0;
        for (int i = start; i < codes.Count; i++)
        {
            open += codes[i].nested;
            if (open > 0) continue;
            end = i;
            break;
        }
        Label? to = null;
        for (int i = 0; i < codes.Count; i++)
        {
            if (i >= start && i <= end) continue;
            Code c = codes[i];
            if (c.operand is Label one && mine.Contains(one)) Set(c, to ??= generator.DefineLabel());
            else if (c.operand is Label[] many && Array.Exists(many, mine.Contains))
            {
                Label front2 = to ??= generator.DefineLabel();
                Set(c, Array.ConvertAll(many, l => mine.Contains(l) ? front2 : l));
            }
        }
        if (to != null) front.labels.Add(to.Value);
    }

    static void Set(Code c, object operand)
    {
        c.operand = operand;
        operandField.SetValue(c.it, operand);
    }

    // The values on the stack before each instruction, along every way through the code (-1: never
    // reached), or null for code this can't follow.
    static int[] Depths(List<Code> codes)
    {
        int[] depth = new int[codes.Count];
        Dictionary<Label, int> place = new Dictionary<Label, int>();
        Stack<(int at, int d)> open = new Stack<(int at, int d)>();
        if (codes.Count > 0) open.Push((0, 0));
        for (int i = 0; i < codes.Count; i++)
        {
            depth[i] = -1;
            foreach (Label l in codes[i].labels) place[l] = i;
            if (codes[i].handler >= 0) open.Push((i, codes[i].handler));
        }
        while (open.Count > 0)
        {
            (int i, int d) = open.Pop();
            if (i >= codes.Count) return null;
            if (depth[i] == d) continue;
            if (depth[i] >= 0) return null;   // two ways in with different stacks: there is no one place to mend
            depth[i] = d;
            Code c = codes[i];
            if (c.op == OpCodes.Ret || c.op == OpCodes.Jmp) continue;
            if (!Change(c, out int pops, out int pushes) || pops > d) return null;
            d = c.op == OpCodes.Leave || c.op == OpCodes.Leave_S ? 0 : d - pops + pushes;
            if (c.operand is Label one)
            {
                if (!place.TryGetValue(one, out int to)) return null;
                open.Push((to, d));
            }
            else if (c.operand is Label[] many)
            {
                foreach (Label l in many)
                {
                    if (!place.TryGetValue(l, out int to)) return null;
                    open.Push((to, d));
                }
            }
            FlowControl flow = c.op.FlowControl;
            if (flow != FlowControl.Branch && flow != FlowControl.Throw && flow != FlowControl.Return && !c.ends) open.Push((i + 1, d));
        }
        return depth;
    }

    static bool Change(Code c, out int pops, out int pushes)
    {
        pops = -Of(c.op.StackBehaviourPop);
        pushes = Of(c.op.StackBehaviourPush);
        if (c.op.StackBehaviourPop != StackBehaviour.Varpop && c.op.StackBehaviourPush != StackBehaviour.Varpush) return true;
        if (!(c.operand is MethodBase m) || (m.CallingConvention & CallingConventions.VarArgs) == CallingConventions.VarArgs) return false;   // calli and the like
        pops = m.GetParameters().Length + (!m.IsStatic && c.op != OpCodes.Newobj ? 1 : 0);
        pushes = c.op == OpCodes.Newobj || m is MethodInfo i && i.ReturnType != typeof(void) ? 1 : 0;
        return true;
    }

    static int Of(StackBehaviour b)
    {
        switch (b)
        {
            case StackBehaviour.Pop1: case StackBehaviour.Popi: case StackBehaviour.Popref: return -1;
            case StackBehaviour.Pop1_pop1: case StackBehaviour.Popi_pop1: case StackBehaviour.Popi_popi: case StackBehaviour.Popi_popi8:
            case StackBehaviour.Popi_popr4: case StackBehaviour.Popi_popr8: case StackBehaviour.Popref_pop1: case StackBehaviour.Popref_popi: return -2;
            case StackBehaviour.Popi_popi_popi: case StackBehaviour.Popref_popi_popi: case StackBehaviour.Popref_popi_popi8:
            case StackBehaviour.Popref_popi_popr4: case StackBehaviour.Popref_popi_popr8: case StackBehaviour.Popref_popi_popref:
            case StackBehaviour.Popref_popi_pop1: return -3;
            case StackBehaviour.Push1: case StackBehaviour.Pushi: case StackBehaviour.Pushi8: case StackBehaviour.Pushr4:
            case StackBehaviour.Pushr8: case StackBehaviour.Pushref: return 1;
            case StackBehaviour.Push1_push1: return 2;
            default: return 0;
        }
    }
}
