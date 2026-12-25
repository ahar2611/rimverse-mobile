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

    /** What a mod logged because the keys were never loaded (from a run with a mod that breaks the loading). */
    private static final String[] AFTERMATH = {
            "2026-12-24 17:44:15.402 ERROR [Verse] Could not execute post-long-event action. Exception: System.NullReferenceException: Object reference not set to an instance of an object.",
            "    at Verse.KeyBindingDef.get_MainKey() [0x0]",
            "    at Big.Mod.Shapes.LoadDefs() [0x0]"};
    private static final String[] LOADING = {
            "2026-12-24 17:44:20.101 ERROR [Verse] Exception from asynchronous event: System.NullReferenceException: Object reference not set to an instance of an object.",
            "[Ref DF8BE97A]",
            "   at Verse.ThingFilter.SetAllow(ThingDef thingDef, Boolean allow)",
            "   at RimWorld.RecipeDefGenerator.DefsFromRecipeMakers(Boolean hotReload)+MoveNext()",
            "   at Verse.PlayDataLoader.DoPlayLoad()"};

    private static String[] join(String[]... parts) {
        return java.util.Arrays.stream(parts).flatMap(java.util.Arrays::stream).toArray(String[]::new);
    }

    @Test public void aFailedLoadingBlamesNobodyForWhatFollows() throws IOException {
        assertEquals("big", find(AFTERMATH));   // on its own it is a mod's error like any other
        assertNull(find(join(AFTERMATH, LOADING)));
        assertNull(find(join(LOADING, AFTERMATH)));
    }

    @Test public void aFailedLoadingThatNamesItsMod() throws IOException {
        String[] named = LOADING.clone();
        named[2] = "   at LunarFramework.Patching.Run()";
        assertEquals("m00nl1ght.framework", find(join(AFTERMATH, named)));
        assertEquals("m00nl1ght.framework", find(join(named, AFTERMATH)));
    }

    @Test public void aModThatDidNotStartBeforeAFailedLoading() throws IOException {
        String[] ctor = {"Error while instantiating a mod of type VanillaGravshipExpanded.GravshipsMod: System.TypeLoadException: x"};
        assertEquals("vanillaexpanded.gravship", find(join(ctor, AFTERMATH, LOADING)));
    }

    /** The same words from a save that doesn't open: nothing to do with the loading at the start. */
    @Test public void anotherEventIsNoFailedLoading() throws IOException {
        assertEquals("big", find(join(AFTERMATH, new String[]{LOADING[0], "   at Verse.SavedGameLoaderNow.LoadGameFromSaveFileNow(String fileName)"})));
    }
}
