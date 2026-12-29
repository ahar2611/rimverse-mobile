package com.rimdroid.premium;

import java.io.IOException;

/**
 * One connection that several callers share. The first who needs it makes it, and whoever comes meanwhile waits
 * for that one. A call that failed gives up only the connection it went over, never a newer one that another
 * call has made since.
 *
 * @param <C> the connection's own object
 * @param <S> what callers talk to once it stands
 */
abstract class SharedLine<C, S> {
    /** One connection, from the first word to the last. */
    final class Line {
        private final long until;
        private C client;
        private S service;
        private String failure;
        private volatile boolean open = true;

        private Line(long until) { this.until = until; }

        C client() { return client; }
        S service() { return service; }
        /** How long ago it was asked for. */
        long ageMs() { return System.nanoTime() / 1_000_000 - (until - timeoutMs); }
        /** False once nobody wants it any more. */
        boolean open() { return open; }

        /** It stands: everybody who waits may talk. */
        void ready(S service) {
            synchronized (lock) {
                if (failure == null) this.service = service;
                lock.notifyAll();
            }
        }

        /** It could not be made, or it broke. The first reason counts. */
        void failed(String why) {
            synchronized (lock) {
                if (failure == null) failure = why;
                lock.notifyAll();
            }
        }
    }

    private final Object lock = new Object();
    private final long timeoutMs;
    private Line current;

    SharedLine(long timeoutMs) { this.timeoutMs = timeoutMs; }

    /** A new connection. It may take its time, and gives null once the line isn't {@link Line#open} any more. */
    protected abstract C create(Line line) throws IOException, InterruptedException;
    /** Starts to use it. {@link Line#ready} or {@link Line#failed} follows, from any thread. */
    protected abstract void dial(Line line) throws IOException;
    protected abstract boolean connected(C client);
    protected abstract void hangUp(C client);

    /** The connection, made first when there is none. Waits for it, but no longer than the time it has. */
    Line get() throws IOException, InterruptedException {
        Line line, broken = null;
        boolean mine = false;
        synchronized (lock) {
            line = current;
            if (line == null || line.failure != null || line.service != null && !connected(line.client)) {
                broken = line;
                current = line = new Line(System.nanoTime() / 1_000_000 + timeoutMs);
                mine = true;
            }
        }
        end(broken);
        if (mine) {
            try {
                C client = create(line);
                synchronized (lock) { line.client = client; }
                if (client == null) line.failed("disconnected");
                else if (line.open) dial(line);
                if (client != null && !line.open) hangUp(client);   // given up meanwhile, perhaps before there was anything to hang up
            } catch (IOException | RuntimeException e) {
                line.failed(String.valueOf(e.getMessage() != null ? e.getMessage() : e));
            } catch (InterruptedException e) {
                drop(line);   // the others who wait for it hear of it too
                throw e;
            }
        }
        String why;
        synchronized (lock) {
            while (line.service == null && line.failure == null) {
                long left = line.until - System.nanoTime() / 1_000_000;
                if (left <= 0) line.failure = "timed out";
                else lock.wait(left);
            }
            why = line.failure;
        }
        if (why == null) return line;
        drop(line);
        throw new IOException("Can't reach Steam: " + why);
    }

    /** Gives this one up; the next caller makes a new one. Nothing happens when that is long done. */
    void drop(Line line) {
        if (line == null) return;
        synchronized (lock) {
            if (current == line) current = null;
        }
        end(line);
    }

    /** Gives up whichever there is. */
    void drop() {
        Line line;
        synchronized (lock) { line = current; }
        drop(line);
    }

    private void end(Line line) {
        if (line == null) return;
        C client;
        synchronized (lock) {
            if (!line.open) return;
            line.open = false;
            if (line.failure == null) line.failure = "disconnected";
            lock.notifyAll();
            client = line.client;
        }
        if (client != null) hangUp(client);
    }
}
