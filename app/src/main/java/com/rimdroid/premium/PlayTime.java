package com.rimdroid.premium;

/**
 * When Steam is told that RimWorld is being played, so that the hours count there: the decisions alone, without
 * Steam or Android (unit-tested). {@link SteamPlayService} does what {@link #next} says.
 *
 * <p>Steam lets one device play per account. Another one always goes first: while it plays nothing is said here,
 * and it is never pushed out. Play time is also never worth a failing start or a busy phone, so whatever goes
 * wrong is tried again later and with longer and longer waits, or not at all.
 */
final class PlayTime {
    /** What to do now. */
    enum Do { NOTHING, CONNECT, TELL, HANG_UP }

    /** Steam speaks up right after the sign-on when another device plays: so long nothing is said. */
    static final long LISTEN_MS = 4_000;
    /** A connection that isn't signed on after this long is dropped. */
    static final long GIVE_UP_MS = 60_000;
    /** After the first, second... failed try; the last one again and again. */
    private static final long[] WAITS_MS = {10_000, 30_000, 60_000, 120_000, 300_000};

    private boolean over, open, signedOn, owned, blocked, told;
    private long notBefore = Long.MIN_VALUE, openedAt;
    private int tries;

    /** The next step. Asked again and again; an answer other than NOTHING counts as done. */
    Do next(long now, boolean online) {
        if (over || now < notBefore) return Do.NOTHING;
        if (!open) {
            if (!online) return Do.NOTHING;
            open = true;
            openedAt = now;
            return Do.CONNECT;
        }
        if (!signedOn && now - openedAt >= GIVE_UP_MS) {
            lost(now);
            return Do.HANG_UP;
        }
        if (!signedOn || !owned || blocked || told) return Do.NOTHING;
        told = true;
        tries = 0;
        return Do.TELL;
    }

    void signedOn(long now) {
        signedOn = true;
        notBefore = now + LISTEN_MS;
    }

    /** Whether the game belongs to this account: somebody who has it from GOG gets no hours on Steam. */
    void owned(boolean yes) {
        owned = yes;
        if (!yes) over = true;
    }

    /** Steam's word on who plays: {@code elsewhere} = another device does, and Steam counts its time. */
    void playing(long now, boolean elsewhere) {
        if (blocked && !elsewhere) notBefore = now + LISTEN_MS;   // it has just stopped: it may only be restarting
        blocked = elsewhere;
        if (elsewhere) told = false;
    }

    /** The connection is gone: another try, later each time. */
    void lost(long now) {
        if (!open) return;
        open = signedOn = owned = blocked = told = false;
        notBefore = now + WAITS_MS[Math.min(tries, WAITS_MS.length - 1)];
        tries++;
    }

    /** Steam ended it for good: another device took over, or the sign-in isn't taken any more. */
    void end() {
        over = true;
        told = false;
    }

    boolean over() { return over; }

    /** Steam counts right now, as far as we know. */
    boolean told() { return told; }
}
