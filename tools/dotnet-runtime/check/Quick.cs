// The fifth patch: dynamic methods named in DOTNET_QuickDynamicMethods are compiled quickly. check.dll <report> <name> quick,
// with DOTNET_QuickDynamicMethods=ParseAnd: the same code under two names, taken in turns. Both must compute the same, also with
// exceptions, structs and generic calls in it; the report has how long each kind took to compile.
using System.Globalization;
using System.Reflection;
using System.Reflection.Emit;
using System.Runtime;

static class Quick
{
    static readonly MethodInfo parse = typeof(int).GetMethod("Parse", new[] { typeof(string), typeof(NumberStyles), typeof(IFormatProvider) });
    static readonly MethodInfo add = typeof(List<int>).GetMethod("Add"), count = typeof(List<int>).GetProperty("Count").GetMethod, item = typeof(List<int>).GetProperty("Item").GetMethod;

    /// <summary>Reads every text as a number, skips what isn't one, adds them up with a loop and a branch per field.</summary>
    static Func<string[], long> Make(string name, int fields)
    {
        var m = new DynamicMethod(name, typeof(long), new[] { typeof(string[]) }, typeof(Quick).Module, true);
        ILGenerator il = m.GetILGenerator();
        LocalBuilder list = il.DeclareLocal(typeof(List<int>)), i = il.DeclareLocal(typeof(int)), sum = il.DeclareLocal(typeof(long)), when = il.DeclareLocal(typeof(DateTime));
        il.Emit(OpCodes.Newobj, typeof(List<int>).GetConstructor(Type.EmptyTypes)); il.Emit(OpCodes.Stloc, list);
        for (int f = 0; f < fields; f++)
        {
            Label skip = il.DefineLabel();
            il.Emit(OpCodes.Ldarg_0); il.Emit(OpCodes.Ldlen); il.Emit(OpCodes.Conv_I4); il.Emit(OpCodes.Ldc_I4, f); il.Emit(OpCodes.Ble, skip);
            il.BeginExceptionBlock();
            il.Emit(OpCodes.Ldloc, list); il.Emit(OpCodes.Ldarg_0); il.Emit(OpCodes.Ldc_I4, f); il.Emit(OpCodes.Ldelem_Ref);
            il.Emit(OpCodes.Ldc_I4, (int)NumberStyles.Integer); il.Emit(OpCodes.Call, typeof(CultureInfo).GetProperty("InvariantCulture").GetMethod); il.Emit(OpCodes.Call, parse); il.Emit(OpCodes.Callvirt, add);
            il.BeginCatchBlock(typeof(FormatException));
            il.Emit(OpCodes.Pop); il.Emit(OpCodes.Ldloc, list); il.Emit(OpCodes.Ldc_I4, -f); il.Emit(OpCodes.Callvirt, add);
            il.EndExceptionBlock();
            il.MarkLabel(skip);
        }
        Label test = il.DefineLabel(), body = il.DefineLabel();
        il.Emit(OpCodes.Ldc_I4_0); il.Emit(OpCodes.Stloc, i); il.Emit(OpCodes.Br, test);
        il.MarkLabel(body);
        il.Emit(OpCodes.Ldloc, sum); il.Emit(OpCodes.Ldc_I4_3); il.Emit(OpCodes.Conv_I8); il.Emit(OpCodes.Mul); il.Emit(OpCodes.Ldloc, list); il.Emit(OpCodes.Ldloc, i); il.Emit(OpCodes.Callvirt, item); il.Emit(OpCodes.Conv_I8); il.Emit(OpCodes.Add); il.Emit(OpCodes.Stloc, sum);
        il.Emit(OpCodes.Ldloc, i); il.Emit(OpCodes.Ldc_I4_1); il.Emit(OpCodes.Add); il.Emit(OpCodes.Stloc, i);
        il.MarkLabel(test);
        il.Emit(OpCodes.Ldloc, i); il.Emit(OpCodes.Ldloc, list); il.Emit(OpCodes.Callvirt, count); il.Emit(OpCodes.Blt, body);
        // A struct of 8 bytes made and read, as the game's parsers do with ranges and colours.
        il.Emit(OpCodes.Ldloca, when); il.Emit(OpCodes.Ldc_I4, 77); il.Emit(OpCodes.Conv_I8); il.Emit(OpCodes.Call, typeof(DateTime).GetConstructor(new[] { typeof(long) }));
        il.Emit(OpCodes.Ldloc, sum); il.Emit(OpCodes.Ldloca, when); il.Emit(OpCodes.Call, typeof(DateTime).GetProperty("Ticks").GetMethod); il.Emit(OpCodes.Add); il.Emit(OpCodes.Ret);
        return m.CreateDelegate<Func<string[], long>>();
    }

    static long Expected(string[] texts, int fields)
    {
        long sum = 0;
        for (int f = 0; f < Math.Min(fields, texts.Length); f++) sum = sum * 3 + (int.TryParse(texts[f], NumberStyles.Integer, CultureInfo.InvariantCulture, out int v) ? v : -f);
        return sum + 77;
    }

    public static bool Run(TextWriter report)
    {
        string[] texts = { "12", "-7", "no number", "2147483647", "", "5", "x", "900", "41", "-1", "0", "33" };
        Make("Warm", 12)(texts); // what the methods call is compiled now, not on the first one's account
        TimeSpan usual = default, quick = default;
        int wrong = 0;
        for (int n = 0; n < 300; n++)
            foreach (string name in new[] { "Other" + n, "ParseAnd" + n })
            {
                int fields = 4 + n % 24;
                Func<string[], long> made = Make(name, fields);
                TimeSpan before = JitInfo.GetCompilationTime(true);
                long first = made(texts);
                TimeSpan took = JitInfo.GetCompilationTime(true) - before;
                if (name[0] == 'O') usual += took; else quick += took;
                for (int again = 0; again < 40; again++) if (made(texts) != first) wrong++;
                if (first != Expected(texts, fields)) wrong++;
            }
        report.WriteLine($"  300 parsers compiled\tusual names {usual.TotalMilliseconds:F0} ms, \"ParseAnd...\" {quick.TotalMilliseconds:F0} ms (DOTNET_QuickDynamicMethods={Environment.GetEnvironmentVariable("DOTNET_QuickDynamicMethods")})");
        return wrong == 0;
    }
}
