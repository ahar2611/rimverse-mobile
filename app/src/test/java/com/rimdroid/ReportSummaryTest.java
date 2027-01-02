package com.rimdroid;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReportSummaryTest {
    private static final String PKG = "com.rimverse.mobile";

    @Test
    public void onlyTheAppsOwnProcessesCount() {
        assertTrue(ReportSummary.isOurs(PKG, PKG));
        assertTrue(ReportSummary.isOurs(PKG, PKG + ":clr"));
        assertTrue(ReportSummary.isOurs(PKG, null));   // Android gave no name
        assertFalse(ReportSummary.isOurs(PKG, "lshal"));
        assertFalse(ReportSummary.isOurs(PKG, "/system/bin/lshal"));
        assertFalse(ReportSummary.isOurs(PKG, PKG + ".test"));
    }

    private static boolean patchFailed(String line) {
        return java.util.regex.Pattern.compile(ReportSummary.PATCH_FAILED).matcher("INFO before\n" + line + "\nINFO after").find();
    }

    @Test
    public void onlyARealFailureOfAPatchCounts() {
        assertTrue(patchFailed(" ---> HarmonyLib.HarmonyException: Patching exception in method null"));
        assertTrue(patchFailed("HarmonyLib.Public.Patching.InvalidHarmonyPatchArgumentException: unreadable"));
        assertTrue(patchFailed("ERROR [Verse] [SomeMod] Harmony patching failed: no such method"));
        assertTrue(patchFailed("HarmonyLib.HarmonyException"));
        assertTrue(patchFailed("[SomeMod] Harmony: applied 21 patch class(es), 2 failed."));
        assertTrue(patchFailed("[SomeMod] Harmony: applied 21 patch class(es), 10 failed."));
        assertTrue(patchFailed("Exception from patch SomeMod.Patch_Thing"));

        assertFalse(patchFailed("INFO [Verse] [SomeMod] Harmony: applied 23 patch class(es), 0 failed."));
        assertFalse(patchFailed("INFO [Verse] [SomeMod] Harmony patches applied without errors"));
        assertFalse(patchFailed("    at HarmonyLib.PatchClassProcessor.RunMethod(Exception& exception, Object[] parameters) [0x45]"));
        assertFalse(patchFailed("    at HarmonyLib.PatchClassProcessor.ReportException(Exception exception)"));
        assertFalse(patchFailed("    at HarmonyLib.HarmonyException.Create(Exception ex)"));
        assertFalse(patchFailed("    at HarmonyLib.PatchClassProcessor.ReportException(Exception exception, MethodBase original)"));
    }
}
