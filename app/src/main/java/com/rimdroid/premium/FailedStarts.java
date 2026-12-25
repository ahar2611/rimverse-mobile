package com.rimdroid.premium;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * L19, "the third try is different" (Dec 24, Lanney): two testers pressed Play eight times each and got the
 * same crash every time. Two starts in a row that never got anywhere lead to one light start (only the core
 * mods and the smallest pictures); when that fails too, the card says so and stops suggesting things.
 *
 * <p>What is counted, and what follows from it. No Android here: unit-tested. {@link CrashWatch} feeds it.
 */
final class FailedStarts {
    /** A crash this soon after Play is a failed start, whether or not the game got to its menu. */
    static final long QUICK_MS = 2 * 60_000;
    /** This many failed starts in a row, and the card changes. */
    static final int ENOUGH = 2;

    /** What the crash card offers. */
    enum Step {
        /** One crash: back to the autosave, or once with only the core mods. */
        USUAL,
        /** Two failed starts: one light start. */
        LIGHT,
        /** The same, but a light start got in before: so it is the mods. */
        LIGHT_AGAIN,
        /** The light start failed too, or nothing was left to make lighter, and the game never got to its menu here. */
        PHONE_CANT,
        /** The same on a phone where the game did get to its menu before. */
        NOT_NOW;

        /** From its own name, as kept in the preferences. */
        static Step named(String name) {
            for (Step s : values()) if (s.name().equals(name)) return s;
            return USUAL;
        }

        boolean light() { return this == LIGHT || this == LIGHT_AGAIN; }

        boolean last() { return this == PHONE_CANT || this == NOT_NOW; }
    }

    /** How a game ended. */
    static final class End {
        final boolean crashed, menu, menuKnown, light;
        final long ms;

        /**
         * @param ms from Play to its end
         * @param menu it got to the main menu, or into the colony Continue asked for
         * @param menuKnown Mobile UI was on, which tells us about the menu; without it only the time counts
         * @param light it was a light start
         */
        End(boolean crashed, long ms, boolean menu, boolean menuKnown, boolean light) {
            this.crashed = crashed;
            this.ms = ms;
            this.menu = menu;
            this.menuKnown = menuKnown;
            this.light = light;
        }

        boolean failed() { return crashed && (ms < QUICK_MS || menuKnown && !menu); }

        /** It got in. A game left while it was loading neither failed nor got in. */
        boolean gotIn() { return !failed() && (menu || !menuKnown && ms >= QUICK_MS); }
    }

    int count;
    boolean lightWorked, lightFailed;
    /** What the count is for: the app, the game build and the game copy, and the same with its mod list. */
    String game, of;

    static FailedStarts read(String json) {
        FailedStarts s = new FailedStarts();
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            s.count = o.get("count").getAsInt();
            s.lightWorked = o.get("worked").getAsBoolean();
            s.lightFailed = o.get("failed").getAsBoolean();
            if (o.has("of")) s.of = o.get("of").getAsString();
            if (o.has("game")) s.game = o.get("game").getAsString();
        } catch (RuntimeException ignored) { }   // none yet
        return s;
    }

    String write() {
        JsonObject o = new JsonObject();
        o.addProperty("count", count);
        o.addProperty("worked", lightWorked);
        o.addProperty("failed", lightFailed);
        if (of != null) o.addProperty("of", of);
        if (game != null) o.addProperty("game", game);
        return o.toString();
    }

    /**
     * Play. Another version of the app or the game starts a fresh count. Another mod list doesn't: taking a few
     * mods out is what people try first, and a 4 GB phone was closed with 74, then 70, then 66 mods on Dec 25
     * without ever being offered the light start. Only when that failed too, other mods are worth a fresh look.
     *
     * @param game the app, the game build and the game copy
     * @param of the same and the player's own mod list
     */
    void starting(String game, String of) {
        if (of.equals(this.of)) return;
        boolean same = game.equals(this.game);
        this.game = game;
        this.of = of;
        if (same && !lightFailed) return;
        count = 0;
        lightWorked = lightFailed = false;
    }

    /** That game is over. */
    void ended(End e) {
        if (e.failed()) {
            count++;
            lightFailed |= e.light;
        } else if (e.gotIn()) {
            count = 0;
            lightFailed = false;
            lightWorked = e.light;   // the player's own list got in: nothing left to say about the mods
        }
    }

    /**
     * What the card offers after a crash.
     * @param lighter extra mods or bigger pictures are still there to leave out
     * @param menuEver the game got to its menu on this phone at least once
     */
    Step step(End e, boolean lighter, boolean menuEver) {
        if (!e.failed() || count < ENOUGH && !lightFailed) return Step.USUAL;
        if (lightFailed || !lighter) return menuEver ? Step.NOT_NOW : Step.PHONE_CANT;
        return lightWorked ? Step.LIGHT_AGAIN : Step.LIGHT;
    }
}
