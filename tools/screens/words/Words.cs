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

    /** An error the stand-in catches itself: into its log the way the game's looks, then an exit code. */
    static void OwnError()
    {
        string dir = Path.Combine(Environment.GetEnvironmentVariable("HOME") ?? ".", "unity3d", "Ludeon Studios", "RimWorld by Ludeon Studios", "Logs");
        Directory.CreateDirectory(dir);
        string now = DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss.fff");
        try { Sound.Device.Open("the speaker"); }
        catch (Exception e)
        {
            File.WriteAllText(Path.Combine(dir, "Player.log"), now + "  INFO Started\n" + now + "  CRIT [Crash] === CRASH ===\nCrash report written to: "
                + dir + "/crash.txt\n" + e + "\n" + now + "  INFO Log closed.\n");
        }
    }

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
                if (line == "leave") Environment.Exit(0);    // as the game does it: through .NET and the app's exit handler
                if (line == "fail") Environment.Exit(1);
                if (line == "error") { OwnError(); Environment.Exit(1); }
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

namespace Sound { static class Device { [System.Runtime.CompilerServices.MethodImpl(System.Runtime.CompilerServices.MethodImplOptions.NoInlining)]
    internal static void Open(string what) { throw new InvalidOperationException("the sound did not start (-2)"); } } }
