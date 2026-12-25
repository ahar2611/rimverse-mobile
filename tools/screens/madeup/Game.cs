// A made-up game's Assembly-CSharp: only the few names the launcher's LoadWatch looks at, written for this check.
using System.Collections.Generic;

namespace Verse
{
    public class LogMessage { public string text; }

    public static class Log
    {
        static readonly List<LogMessage> list = new List<LogMessage>();
        public static IEnumerable<LogMessage> Messages => list;
        public static void Error(string text) { lock (list) list.Add(new LogMessage { text = text }); System.Console.WriteLine(text); }
    }

    public static class LoadedModManager { static List<object> runningMods = new List<object>(); public static void Fill() => runningMods.Add(new object()); }

    public static class LongEventHandler
    {
        static object currentEvent;
        static Queue<object> eventQueue = new Queue<object>();
        public static void Now(object e) => currentEvent = e;
        public static void Later(object e) => eventQueue.Enqueue(e);
        public static void Next() => currentEvent = eventQueue.Count > 0 ? eventQueue.Dequeue() : null;
    }

    public static class PlayDataLoader
    {
        static bool loadedInt;
        public static void LoadAllPlayData(bool works)
        {
            LoadedModManager.Fill();
            System.Threading.Thread.Sleep(4000);
            if (!works) CheckMod.Recipes.Read(null);
            loadedInt = true;
        }
    }
}

namespace CheckMod
{
    public static class Recipes { [System.Runtime.CompilerServices.MethodImpl(System.Runtime.CompilerServices.MethodImplOptions.NoInlining)] public static int Read(string name) { return name.Length; } }
}
