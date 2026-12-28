package com.rimdroid.premium;

import android.util.Log;

import com.rimdroid.CloudSyncState;
import com.rimdroid.GogCloud;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps a saves folder in step with GOG's cloud, by {@link CloudMerge}'s rules: nothing is lost, and nothing is
 * deleted from the cloud unless the player asks for that very save. One record per GOG account, so signing in with
 * another one never looks as if every save had been deleted.
 */
final class GogCloudSync {
    private static final String TAG = "RimDroid/CloudSync";
    /** So many saves don't get deleted on a PC between two games: rather the list is wrong. They stay, and go up again. */
    static final int MANY = 10;

    private final GogCloud cloud;
    private final File saves, records, temp;
    private final CloudMerge.Keeper keeper;
    /** What the cloud held when it was compared: a save that has changed there since isn't replaced. */
    private final Map<String, String> compared = new HashMap<>();
    private CloudSyncState agreed;   // name -> the content both sides hold
    private CloudSyncState seen;     // name -> GOG's hash for that content

    /**
     * @param records the folder that holds the records
     * @param temp    room for downloads; emptied
     */
    GogCloudSync(GogCloud cloud, File saves, File records, File temp, CloudMerge.Keeper keeper) {
        this.cloud = cloud;
        this.saves = saves;
        this.records = records;
        this.temp = temp;
        this.keeper = keeper;
    }

    private void open() throws IOException {
        String account = cloud.user().replaceAll("[^A-Za-z0-9]", "");
        agreed = CloudSyncState.load(new File(records, "rd_cloud_sync_gog_" + account + ".json"));
        seen = CloudSyncState.load(new File(records, "rd_cloud_seen_gog_" + account + ".json"));
    }

    private void save() { agreed.save(); seen.save(); }

    /** The cloud's newer saves come down. */
    void pull(CloudSync.Result r) throws IOException {
        open();
        empty(temp);
        if (!temp.isDirectory() && !temp.mkdirs()) throw new IOException("no room for downloads");
        try {
            List<String> same = new ArrayList<>(), gone = new ArrayList<>();
            Map<String, String> came = new HashMap<>();
            for (GogCloud.Save s : cloud.list()) {
                compared.put(s.name, s.hash);
                File here = new File(saves, s.name);
                String mine = here.isFile() ? CloudMerge.sha1(here) : null;
                // Unchanged there since both sides agreed: nothing to fetch, whether or not it was played on here.
                if (mine != null && seen.matches(s.name, s.hash)) continue;
                File got = new File(temp, s.name);
                cloud.get(s, got);
                String theirs = CloudMerge.sha1(got);
                if (theirs == null) throw new IOException("a download can't be read");
                came.put(s.name, theirs);
                if (theirs.equalsIgnoreCase(mine)) {
                    same.add(s.name);
                    //noinspection ResultOfMethodCallIgnored
                    got.delete();
                }
            }
            for (String name : new ArrayList<>(agreed.knownNames())) if (!compared.containsKey(name)) gone.add(name);
            if (gone.size() > MANY || compared.isEmpty() && gone.size() > 1) {
                Log.w(TAG, "GOG lists " + gone.size() + " saves fewer than before: they stay here");
                for (String name : gone) { agreed.forget(name); seen.forget(name); }
                gone.clear();
            }
            cloud.inTime();
            if (!CloudMerge.merge(saves, temp, gone, same, agreed, keeper, r)) throw new IOException("no saves folder");
            for (String name : gone) seen.forget(name);
            // GOG's hash counts only for content that both sides hold now.
            for (Map.Entry<String, String> e : came.entrySet())
                if (agreed.matches(e.getKey(), e.getValue())) seen.remember(e.getKey(), compared.get(e.getKey()));
                else seen.forget(e.getKey());
            save();
            r.ran = true;
            Log.i(TAG, "GOG pull: " + r.moved + " save(s)");
        } finally {
            empty(temp);
        }
    }

    /** After {@link #pull} went through cleanly: this phone's newer saves go up. */
    void push(CloudSync.Result r) throws IOException {
        File[] here = saves.listFiles((d, n) -> n.endsWith(".rws"));
        if (here == null) here = new File[0];
        Map<String, String> now = new HashMap<>();
        for (GogCloud.Save s : cloud.list()) now.put(s.name, s.hash);
        int waits = 0;   // didn't go up now: the two sides aren't the same yet
        for (File f : here) {
            if (!WholeSave.is(f)) {
                Log.w(TAG, "GOG push: " + f.getName() + " was never written to its end; it stays here");
                continue;
            }
            String name = f.getName(), mine = CloudMerge.sha1(f), theirs = now.get(name);
            if (mine == null) { waits++; continue; }
            if (theirs != null && agreed.matches(name, mine) && seen.matches(name, theirs)) continue;
            if (!java.util.Objects.equals(theirs, compared.get(name))) {
                Log.i(TAG, "GOG push: " + name + " changed in the cloud meanwhile; next time");
                waits++;
                continue;
            }
            if (!temp.isDirectory() && !temp.mkdirs()) throw new IOException("no room for uploads");
            String hash = cloud.put(f, new File(temp, "up.gz"));
            agreed.remember(name, mine);
            seen.remember(name, hash);
            save();
            r.moved++;
        }
        r.ran = waits == 0;
        Log.i(TAG, "GOG push: " + r.moved + " save(s)");
    }

    /** The player deletes a save everywhere. True when the cloud no longer lists it. */
    boolean delete(String name) throws IOException {
        open();
        cloud.delete(name);
        for (GogCloud.Save s : cloud.list()) if (s.name.equals(name)) return false;
        agreed.forget(name);
        seen.forget(name);
        save();
        return true;
    }

    private static void empty(File dir) {
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }
}
