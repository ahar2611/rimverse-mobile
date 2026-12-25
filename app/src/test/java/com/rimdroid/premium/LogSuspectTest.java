package com.rimdroid.premium;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

public class LogSuspectTest {
    private final Map<String, String> mods = new HashMap<>();
    { mods.put("vanillagravshipexpanded", "vanillaexpanded.gravship"); mods.put("lunarframework", "m00nl1ght.framework"); mods.put("big.mod", "big"); }

    private String find(String... lines) throws IOException {
        return LogSuspect.find(new BufferedReader(new StringReader(String.join("\n", lines))), mods);
    }

    /** From a player's report, shortened. */
    @Test public void aModThatFailsToStart() throws IOException {
        assertEquals("vanillaexpanded.gravship", find(
                "Error while instantiating a mod of type VanillaGravshipExpanded.GravshipsMod: System.Reflection.TargetInvocationException: Exception has been thrown by the target of an invocation.",
                " ---> HarmonyLib.HarmonyException: Patching exception in method virtual System.Void RimWorld.GravshipLandingMarker::DrawAt(UnityEngine.Vector3 drawLoc, System.Boolean flip)",
                "   at invoke RuntimeHelpers.CompileMethod(RuntimeMethodHandle )",
                "   at HarmonyLib.PatchClassProcessor.Patch()",
                "   at VanillaGravshipExpanded.GravshipsMod..ctor(ModContentPack content)"));
    }

    @Test public void anErrorInTheMiddleOfTheGame() throws IOException {
        assertEquals("big", find(
                "2026-12-20 15:37:23.021 ERROR [Verse] Error while generating pawn. Rethrowing. Exception: System.NullReferenceException: Object reference not set to an instance of an object.",
                "    at Verse.PawnGenerator.TryGenerate_Patch2(PawnGenerationRequest request) [0x10]",
                "    at Big.Mod.Pawns+<>c__DisplayClass1_0.<Make>b__0(Pawn p) [0x10]",
                "    at LunarFramework.Patching.Run() [0x0]"));
    }

    @Test public void severalModsAreNoGuess() throws IOException {
        assertNull(find(
                "2026-12-20 15:37:23.021 ERROR [Verse] One",
                "    at Big.Mod.Pawns.Make(Pawn p) [0x10]",
                "2026-12-20 15:37:24.021 ERROR [Verse] Two",
                "    at LunarFramework.Patching.Run() [0x0]"));
    }

    @Test public void onlyErrorsCount() throws IOException {
        assertNull(find(
                "2026-12-20 15:23:09.963 WARN [Verse] Something",
                "    at LunarFramework.Logging.LogContext.Log(String message, Exception exception) [0x0]",
                "2026-12-20 15:23:09.963 ERROR [Verse] Field injection: 15 injected field(s) requested",
                "    at LunarFramework.Logging.LogContext.Log(String message, Exception exception) [0x0]",
                "2026-12-20 15:23:10.963 ERROR [Verse] Unknown code",
                "    at Someone.Else.Run() [0x0]"));
    }
}
