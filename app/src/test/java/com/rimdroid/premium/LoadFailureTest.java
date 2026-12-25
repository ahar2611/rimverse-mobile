package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LoadFailureTest {
    private static final String RECIPE = "Exception from asynchronous event: System.NullReferenceException: Object reference not set to an instance of an object.\n"
            + "[Ref DF8BE97A]\n"
            + "   at Verse.ThingFilter.SetAllow(ThingDef thingDef, Boolean allow)\n"
            + "   at RimWorld.RecipeDefGenerator.SetIngredients(RecipeDef r, ThingDef def, Int32 adjustedCount)\n"
            + "   at Verse.PlayDataLoader.DoPlayLoad()\n";

    @Test public void aRecipeThatNamesNothing() {
        LoadFailure f = new LoadFailure(RECIPE);
        assertEquals("NullReferenceException in Verse.ThingFilter.SetAllow", f.where());
        assertEquals("Loading failed: NullReferenceException in ThingFilter.SetAllow", f.summary());
    }

    /** The error inside the error is the one that says something, and .NET's own methods don't. */
    @Test public void theInnermostError() {
        LoadFailure f = new LoadFailure("Exception from asynchronous event: System.TypeInitializationException: The type initializer for 'Some.Mod' threw an exception.\n"
                + " ---> System.Collections.Generic.KeyNotFoundException: The given key 'x' was not present in the dictionary.\n"
                + "   at System.Collections.Generic.Dictionary`2.get_Item(TKey key)\n"
                + "   at Some.Mod.Settings..cctor()\n"
                + "   --- End of inner exception stack trace ---\n"
                + "   at Verse.PlayDataLoader.DoPlayLoad()\n");
        assertEquals("KeyNotFoundException in Some.Mod.Settings..cctor", f.where());
    }

    @Test public void aPatchedMethodKeepsItsName() {
        LoadFailure f = new LoadFailure("Exception from asynchronous event: System.InvalidOperationException: no\n"
                + "   at .Verse.DefGenerator.GenerateImpliedDefs_PreResolve_Patch2(Boolean hotReload)\n");
        assertEquals("InvalidOperationException in Verse.DefGenerator.GenerateImpliedDefs_PreResolve", f.where());
    }

    @Test public void nothingKnown() {
        for (String s : new String[] { null, "", "something else" }) {
            LoadFailure f = new LoadFailure(s);
            assertEquals("", f.where());
            assertEquals("Loading failed", f.summary());
        }
    }
}
