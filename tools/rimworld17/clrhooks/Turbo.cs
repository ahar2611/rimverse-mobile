// Turbo ticks (2026-12-21): at 3x and faster, a phone that cannot keep up spends part of every second
// drawing frames instead of simulating. RimWorld runs as many ticks per frame as fit, so drawing fewer
// frames gives the simulation the time. Lanney's rule: the fps the player sees never drops below what
// their preset promises. So by default this only trims frames above 60 (Smooth on a 90-120 Hz screen);
// RIMVERSE_TURBO=30 (the opt-in "Faster game at 3x") goes down to 30, RIMVERSE_TURBO=0 turns it off.
//
// Once a second, from the perf probe's thread: the game's speed and ticks so far are read from its
// TickManager (plain field reads, no game code run). At Fast or Superfast, not forced back to normal
// speed by combat, and below 90% of that speed's ticks per second for 3 seconds in a row, the fps cap
// floor goes to libclrhost (rd_clr_set_turbo), which the mod's frame-target poll picks up as a lower
// cap. Pausing, slowing down or leaving the game lifts it. Lines "turbo:" under RimDroid/clrhooks give
// the ticks per second before and after, which is the A/B.
using System;
using System.Reflection;
using System.Runtime.InteropServices;

internal static class Turbo
{
    [DllImport("clrhost")]
    static extern void rd_clr_set_turbo(int fps);

    static int floorFps = -1;          // -1: not read yet; 0: off
    static Assembly game;
    static PropertyInfo findTickManager;
    static FieldInfo speedField, ticksField, slowerField, forceUntilField;
    static bool broken;

    static int lastTicks = -1, behindSeconds, engaged, speedWhenEngaged;
    static double tpsBefore, tpsSum;
    static int tpsSamples;

    public static void SetGame(Assembly a) { game = a; }

    static void Log(string s) { PerfProbe.LogLine("turbo: " + s); }

    static bool Bind()
    {
        if (findTickManager != null) return true;
        if (game == null || broken) return false;
        try
        {
            Type find = game.GetType("Verse.Find"), tm = game.GetType("Verse.TickManager"), slower = game.GetType("Verse.TimeSlower");
            const BindingFlags inst = BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic;
            findTickManager = find?.GetProperty("TickManager", BindingFlags.Static | BindingFlags.Public);
            speedField = tm?.GetField("curTimeSpeed", inst);
            ticksField = tm?.GetField("ticksGameInt", inst);
            slowerField = tm?.GetField("slower", inst);
            forceUntilField = slower?.GetField("forceNormalSpeedUntil", inst);
            if (findTickManager == null || speedField == null || ticksField == null)
            {
                broken = true;
                findTickManager = null;
                Log("off: the game's TickManager fields were not found");
                return false;
            }
            Log("on, floor " + floorFps + " fps" + (forceUntilField == null ? " (combat slow-down not readable)" : ""));
            return true;
        }
        catch (Exception e) { broken = true; Log("off: " + e.GetType().Name); return false; }
    }

    static void Set(int fps)
    {
        try { rd_clr_set_turbo(fps); }
        catch (Exception e) { broken = true; Log("off: no rd_clr_set_turbo (" + e.GetType().Name + ")"); }
    }

    static void Release(string why)
    {
        if (engaged == 0) return;
        Set(0);
        Log("cap lifted (" + why + "): " + tpsBefore.ToString("0") + " tps before, "
            + (tpsSamples > 0 ? (tpsSum / tpsSamples).ToString("0") : "?") + " tps while on");
        engaged = 0;
    }

    /// <summary>Once a second from the perf probe.</summary>
    public static void Tick()
    {
        if (floorFps < 0)
        {
            string v = Environment.GetEnvironmentVariable("RIMVERSE_TURBO");
            floorFps = string.IsNullOrEmpty(v) ? 60 : int.TryParse(v, out int f) && f >= 0 ? (f == 0 ? 0 : Math.Max(20, f)) : 60;
            if (floorFps == 0) Log("off (RIMVERSE_TURBO=0)");
        }
        if (floorFps == 0 || broken || !Bind()) return;

        object tm;
        try { tm = findTickManager.GetValue(null); } catch { tm = null; }   // no game yet: throws or null
        if (tm == null) { lastTicks = -1; behindSeconds = 0; Release("no game"); return; }

        int speed = Convert.ToInt32(speedField.GetValue(tm));   // 0 paused, 1 normal, 2 fast (3x), 3 superfast (6x)
        int ticks = (int)ticksField.GetValue(tm);
        bool forced = false;
        if (forceUntilField != null && slowerField != null)
        {
            object slower = slowerField.GetValue(tm);
            if (slower != null) forced = (int)forceUntilField.GetValue(slower) > ticks;
        }
        int tps = lastTicks >= 0 && ticks >= lastTicks ? ticks - lastTicks : -1;
        lastTicks = ticks;
        int wanted = speed == 2 ? 180 : speed == 3 ? 360 : 0;
        if (wanted == 0 || forced || tps < 0)
        {
            behindSeconds = 0;
            Release(speed == 0 ? "paused" : forced ? "combat slow-down" : "normal speed");
            return;
        }
        if (engaged != 0)
        {
            if (speed != speedWhenEngaged) { Release("speed changed"); return; }
            tpsSum += tps;
            if (++tpsSamples % 30 == 0) Log("on at " + engaged + " fps: " + (tpsSum / tpsSamples).ToString("0") + " tps (was " + tpsBefore.ToString("0") + ")");
            return;
        }
        if (tps < wanted * 0.9)
        {
            tpsBefore = behindSeconds == 0 ? tps : (tpsBefore * behindSeconds + tps) / (behindSeconds + 1);
            if (++behindSeconds >= 3)
            {
                engaged = floorFps;
                speedWhenEngaged = speed;
                tpsSum = 0;
                tpsSamples = 0;
                Set(floorFps);
                Log((speed == 2 ? "3x" : "6x") + " at " + tpsBefore.ToString("0") + " of " + wanted + " tps: fps capped at " + floorFps);
            }
        }
        else behindSeconds = 0;
    }
}
