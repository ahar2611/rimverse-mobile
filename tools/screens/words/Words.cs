// A stand-in for the game in the launcher checks (ui.py), nothing of RimWorld is in it. It does what words.txt says, a line each:
// a screen that could not be drawn is told to the app the way the mod tells it, "crash" ends the process badly, "quit" well.
using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;

static class Words
{
    [DllImport("clrhost")] static extern void rd_clr_set_ui_fault(IntPtr screen);
    [DllImport("libc")] static extern void _exit(int code);

    static void Main()
    {
        Console.WriteLine("words: up");
        // On a thread of .NET's own, like the game's: Java hasn't seen it before.
        var game = new Thread(() =>
        {
            foreach (string line in File.ReadAllLines(Path.Combine(Environment.GetEnvironmentVariable("HOME") ?? ".", "words.txt")))
            {
                if (line == "crash") Environment.FailFast("words: a crash was asked for");
                if (line == "quit") _exit(0);
                IntPtr p = Marshal.StringToCoTaskMemUTF8(line);
                try { rd_clr_set_ui_fault(p); Console.WriteLine("words: told"); }
                catch (EntryPointNotFoundException) { Console.WriteLine("words: this app doesn't know the call"); }
                Marshal.FreeCoTaskMem(p);
            }
            Console.WriteLine("words: done");
        });
        game.Start();
        Thread.Sleep(Timeout.Infinite);
    }
}
