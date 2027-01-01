package com.rimdroid;

import java.util.Locale;

/**
 * When the game's download from Steam is tried again after a failed attempt, and when it has to give up.
 * An attempt goes on where the last one stopped, so one that brought something starts the counting anew.
 */
public final class DownloadTries {
    /** This many attempts in a row that brought nothing are enough. */
    static final int IN_ROW = 3;
    /** And this many in all, whatever they brought: something is wrong that trying doesn't cure. */
    static final int MOST = 12;

    private int inRow, all;
    private boolean notOurs;

    /**
     * @param why  what the attempt ended with
     * @param came it brought a piece of the game
     * @return how long to wait before the next attempt, in ms, or -1: give up
     */
    long failed(String why, boolean came) {
        all++;
        inRow = came ? 1 : inRow + 1;
        // Asked twice, because the list of what an account owns can come late.
        boolean sameNo = notOurs && notOurs(why);
        notOurs = notOurs(why);
        if (sameNo || noRoom(why) || inRow >= IN_ROW || all >= MOST) return -1;
        return inRow == 1 ? 5_000 : 15_000;
    }

    /** Steam's no: RimWorld isn't among the games of this account. */
    public static boolean notOurs(String why) {
        return why != null && why.toLowerCase(Locale.ROOT).contains("not available from this account");
    }

    private static boolean noRoom(String why) {
        return why != null && (why.contains("ENOSPC") || why.contains("No space left"));
    }
}
