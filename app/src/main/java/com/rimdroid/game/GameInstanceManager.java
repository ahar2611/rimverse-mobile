package com.rimdroid.game;

import com.rimdroid.AppStorage;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

public class GameInstanceManager {

    private static GameInstanceManager singleton;
    /** Never changed once it is here, only replaced: Home, the store and an install read it on threads of their own. */
    private volatile List<GameInstance> instances = Collections.emptyList();

    private final Supplier<File> where;
    private final Predicate<GameInstance> installed;

    private GameInstanceManager() {
        this(() -> AppStorage.requireSingleton().getInstancesDir(), GameInstance::isInstalled);
    }

    GameInstanceManager(Supplier<File> where, Predicate<GameInstance> installed) {
        this.where = where;
        this.installed = installed;
        reload();
    }

    public static synchronized GameInstanceManager requireSingleton() {
        if (singleton == null) singleton = new GameInstanceManager();
        return singleton;
    }

    /** Looks for the installed games again. Whoever still holds the list from before keeps that one, whole. */
    public void reload() {
        File[] dirs = where.get().listFiles(File::isDirectory);
        List<GameInstance> found = new ArrayList<>();
        if (dirs != null) {
            for (File dir : dirs) {
                GameInstance gi = new GameInstance(dir.getName());
                if (installed.test(gi)) found.add(gi);
            }
        }
        instances = Collections.unmodifiableList(found);
    }

    public List<GameInstance> getInstances() { return instances; }

    public GameInstance getByName(String name) {
        for (GameInstance gi : instances) {
            if (gi.getName().equals(name)) return gi;
        }
        return null;
    }

    public boolean hasAny() { return !instances.isEmpty(); }
}
