// A made-up game that starts, "loads" and then does what madeup.txt in its folder says. Written for this check.
//   fails: the loading throws, and the main menu comes up anyway   |  slow: loads in two steps, like a mod with its own progress bar
//   fine: loads, reaches the menu, quits after 8 s                 |  dies: loads, reaches the menu, crashes
using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using Verse;

static class Program
{
    [DllImport("clrhost")] static extern void rd_clr_set_mod_flags(int flags);
    [DllImport("clrhost")] static extern void rd_clr_set_mod_bridge_version(int version);

    static void Menu() { rd_clr_set_mod_bridge_version(5); rd_clr_set_mod_flags(1 << 10); Console.WriteLine("madeup: main menu, start done"); }

    static int Main()
    {
        string what = "fine";
        try { what = File.ReadAllText("madeup.txt").Trim(); } catch { }
        Console.WriteLine("madeup: " + what);
        object loading = new object();
        LongEventHandler.Now(loading);
        try { PlayDataLoader.LoadAllPlayData(what == "fine" || what == "dies"); }
        catch (Exception e)
        {
            if (what == "fails") Log.Error("Exception from asynchronous event: " + e);
        }
        if (what == "slow")
        {
            LongEventHandler.Later(new object());
            LongEventHandler.Next();
            Thread.Sleep(5000);
            typeof(PlayDataLoader).GetField("loadedInt", System.Reflection.BindingFlags.Static | System.Reflection.BindingFlags.NonPublic).SetValue(null, true);
        }
        LongEventHandler.Next();
        Menu();
        if (what == "fails") Thread.Sleep(60000);
        Thread.Sleep(8000);
        if (what == "dies") Environment.FailFast("madeup: crash");
        Console.WriteLine("madeup: quit");
        return 0;
    }
}
