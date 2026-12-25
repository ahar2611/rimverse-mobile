// A made-up game that starts, "loads" and then does what madeup.txt in its folder says. Written for this check.
//   fails: the loading throws, and the main menu comes up anyway   |  slow: loads in two steps, like a mod with its own progress bar
//   steps:5,25,60,8: says how far it is like the real mod, that many seconds in each step, then the menu for 12 s
//   fine: loads, reaches the menu, quits after 8 s                 |  dies: loads, reaches the menu, crashes   |  stays: until it's killed
// A line "check.a=dies" counts only while that mod is on, "check.a+check.b=fails" only with both; the first line that fits wins.
// What the launcher handed over goes to madeup-got.txt.
using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;
using System.Threading;
using Verse;

static class Program
{
    [DllImport("clrhost")] static extern void rd_clr_set_mod_flags(int flags);
    [DllImport("clrhost")] static extern void rd_clr_set_mod_bridge_version(int version);

    static void Menu() { rd_clr_set_mod_bridge_version(5); rd_clr_set_mod_flags(1 << 10); Console.WriteLine("madeup: main menu, start done"); }

    static HashSet<string> Mods()
    {
        try
        {
            string xml = File.ReadAllText("unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml").Split("</activeMods>")[0];
            return new HashSet<string>(Regex.Matches(xml, "<li>([^<]*)</li>").Select(m => m.Groups[1].Value));
        }
        catch { return new HashSet<string>(); }
    }

    static int Main(string[] args)
    {
        HashSet<string> on = Mods();
        string what = "fine";
        try
        {
            foreach (string line in File.ReadAllLines("madeup.txt"))
            {
                string[] w = line.Trim().Split('=');
                if (w[0].Length > 0 && (w.Length == 1 || w[0].Split('+').All(on.Contains))) { what = w[^1]; break; }
            }
        }
        catch { }
        var got = new List<string> { "does: " + what, "mods: " + string.Join(" ", on), "args: " + string.Join(" ", args), "folder: " + Directory.GetCurrentDirectory() };
        foreach (DictionaryEntry e in Environment.GetEnvironmentVariables())
            if (((string)e.Key).StartsWith("RIMVERSE")) got.Add("env: " + e.Key + "=" + e.Value);
        got.Sort();
        try { File.WriteAllLines("madeup-got.txt", got); } catch { }
        Console.WriteLine("madeup: " + what + ", " + on.Count + " mods");

        if (what.StartsWith("steps:"))
        {
            int[] sec = what.Substring(6).Split(',').Select(int.Parse).ToArray();
            rd_clr_set_mod_bridge_version(5);
            int all = Math.Max(1, sec.Sum()), gone = 0;
            for (int step = 0; step < 4; step++)
                for (int i = 0; i < sec[step]; i++, gone++)
                {
                    rd_clr_set_mod_flags(1 | step << 24 | (8 + 90 * gone / all) << 16);
                    Thread.Sleep(1000);
                }
            rd_clr_set_mod_flags(1 | 1 << 10 | 3 << 24 | 100 << 16);
            Console.WriteLine("madeup: main menu, start done");
            Thread.Sleep(12000);
            return 0;
        }

        object loading = new object();
        LongEventHandler.Now(loading);
        try { PlayDataLoader.LoadAllPlayData(what != "fails" && what != "slow"); }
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
        if (what == "fails" || what == "stays") Thread.Sleep(120000);
        Thread.Sleep(what == "dies" ? 1500 : 8000);
        if (what == "dies") Environment.FailFast("madeup: crash");
        Console.WriteLine("madeup: quit");
        return 0;
    }
}
