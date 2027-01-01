package com.rimdroid;

import androidx.annotation.NonNull;

import in.dragonbra.javasteam.util.log.DefaultLogListener;
import in.dragonbra.javasteam.util.log.LogListener;
import in.dragonbra.javasteam.util.log.LogManager;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * What Steam's library writes to its log. The library keeps its listeners in a plain list and walks it from every
 * thread, so ours go in once, before the first client, and stay.
 */
public final class SteamLog {
    private static final List<Consumer<String>> UNANSWERED = new CopyOnWriteArrayList<>();
    private static boolean on;

    private SteamLog() { }

    /** The library's own lines in logcat. */
    public static synchronized void on() {
        if (on) return;
        on = true;
        LogManager.addListener(new DefaultLogListener());
        LogManager.addListener(new LogListener() {
            @Override public void onLog(@NonNull Class<?> from, String message, Throwable t) { }
            @Override public void onError(@NonNull Class<?> from, String message, Throwable t) {
                if (unanswered(message)) for (Consumer<String> c : UNANSWERED) c.accept(message);
            }
        });
    }

    /**
     * Told when a server didn't give a piece of a download. The library then asks the next one, for as long as it
     * takes, and nothing but its log says so (DepotDownloader 1.8.0).
     */
    static void whenUnanswered(Consumer<String> c) { UNANSWERED.add(c); }
    static void forget(Consumer<String> c) { UNANSWERED.remove(c); }

    static boolean unanswered(String message) { return message != null && message.startsWith("Encountered "); }
}
