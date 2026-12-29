package com.rimdroid.premium;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.rimdroid.Haptics;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.CommunityRules;
import com.rimdroid.mods.ModFolders;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModPresets;
import com.rimdroid.mods.ModSorter;
import com.rimdroid.mods.ModUpdateUndo;
import com.rimdroid.mods.ModUpdates;
import com.rimdroid.mods.StrayMods;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mods: one switch per mod. The load order sorts itself after every change, and a mod's own
 * requirements are switched on with it, so there is nothing to arrange by hand.
 */
final class ModsPage {

    static final String MOBILE_UI = "ahar2611.rimworldmobileui";
    static final String HARMONY = "brrainz.harmony";
    private static final Pattern WORKSHOP_ID = Pattern.compile("(?:filedetails/\\?(?:[^#\\s]*&)?id=|CommunityFilePage/)(\\d{6,})");

    private final PremiumActivity host;
    private final Context c;
    private TextView count;
    private LinearLayout status;
    private TextView empty;
    /** Maintained versions for mods no longer updated: the offer, then Undo after a switch. */
    private LinearLayout offerCard;
    /** Portrait: the offer card is one slim line (title + one button) so the mod list keeps its room; the rest opens in a sheet. */
    private boolean slimOffer;
    private ScrollView list;
    private StayPut place;
    /** The list was brought to the first offered row once; later refreshes leave the scroll alone. */
    private boolean offerShown;
    /** The downloading rows' lines, counted up once a second while the download runs. */
    private final Map<ModSwitch.Pending, TextView> pendingSubs = new java.util.LinkedHashMap<>();
    private boolean following;
    /** A long list (more than {@link #SEARCH_FROM} mods) gets a search box over it. */
    private static final int SEARCH_FROM = 20;
    /** Names the missing-mods card lists before "+N more". */
    private static final int MISSING_NAMES = 4;
    private static final int MISSING_NAMES_SHEET = 12;
    private View searchBox;
    private android.widget.EditText search;
    private String filter = "";
    /** Every row of the last fill with what a search matches ("name author", lower case). */
    // ---- Mods in folders (L14) ----
    /** Folder colours, by ModFolders.Folder.color: blue, coral, green, amber, violet, stone. */
    static final int[] FOLDER_COLORS = {0xFF7CC4E8, 0xFFE8857A, 0xFF9FD08A, 0xFFEDB24C, 0xFFB79BE8, 0xFFB3ADA4};
    private static final String CHIP_ALL = "all", CHIP_ON = "on", CHIP_OFF = "off", CHIP_UPDATES = "updates";
    /** Landscape column picks besides a folder's id. */
    private static final String PICK_BUILT = "#built", PICK_LOOSE = "#loose";
    private static final String PREF_BUILT_OPEN = "pd_mods_built_open";
    private static final long UNDO_MS = 8000;

    /** One of the player's own mods (or a download on its way) as the list shows it. */
    private static final class Entry {
        ModList.Mod mod;            // null: a maintained version still downloading
        View row;
        android.widget.ImageView mark;   // the tick, while selecting
        String key;                 // what the search matches
        boolean on, outdated;
        String folder;              // its folder's id, null when in none
    }

    private final List<Entry> entries = new ArrayList<>();
    private ModFolders folders = new ModFolders();
    private State last;
    private String chip = CHIP_ALL;
    private boolean selecting;
    private final Set<String> picked = new java.util.LinkedHashSet<>();
    /** Mods deleted while their Undo still shows: hidden, their files still there. */
    private final Set<String> hidden = new HashSet<>();
    private FrameLayout frame;
    private LinearLayout folderBox, chipRow, navCol, builtHead;
    private View chipBox;
    private TextView selectButton, cancelButton, rowCancel;
    /** Ticking without folders: "Select all" sits in the Your mods line, beside Cancel (Lanney, Dec 21). */
    private LinearLayout rowAllSlot;
    private android.widget.ImageView moreButton;
    private boolean folderLayout;
    private String landPick;
    private View addBar;
    /** Portrait: the Browse / Paste link row (the Undo pill sits above it). */
    private View portAdd;
    private ActionGrid landBar, portBar;
    private float downX, downY;
    /** Load-order writes for many mods at once, one after another (a quick Undo lands after the change). */
    private static final java.util.concurrent.ExecutorService WRITES = java.util.concurrent.Executors.newSingleThreadExecutor();
    /** How many changes {@link #write} was asked for, so only the last of several shows the list again. */
    private static final java.util.concurrent.atomic.AtomicInteger ASKED = new java.util.concurrent.atomic.AtomicInteger();
    /** The mod preset that is on, above everything else in the list. */
    private PresetLine preset;
    /** The Built in card (Core + Extras) and its heading; hidden while a search is typed. */
    private LinearLayout builtWrap, builtCard, yourHead;
    private TextView builtCount, yourCount;

    ModsPage(PremiumActivity host) {
        this.host = host;
        this.c = host;
    }

    View build() {
        GameInstance gi = host.instance();
        if (gi != null) folders = ModFolders.load(new File(gi.getGamePath()));
        frame = new FrameLayout(c);
        frame.addView(buildInner(), new FrameLayout.LayoutParams(-1, -1));
        // Drag a mod onto a folder (L14): the page hears where the finger is, and when it lets go.
        frame.setOnDragListener((v, e) -> onDrag(v, e, null, null, null));
        frame.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                // Leaving the page: a pending delete goes through, the select bar goes away.
                finishUndo();
                if (selecting) { selecting = false; picked.clear(); selectChrome(false); }
            }
        });
        refresh();
        return frame;
    }

    /** Back while ticking mods leaves the ticks (true), else the page's own Back. */
    boolean back() {
        if (!selecting) return false;
        exitSelect();
        return true;
    }

    private View buildInner() {
        boolean port = PdUi.portrait(c);
        folderLayout = !port && !folders.isEmpty();
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout title = PdUi.titleRow(c, c.getString(R.string.pd_m_title), "");
        count = (TextView) title.getChildAt(1);
        // "…": share the list, or open one someone shared (L13). Ticking mods: Cancel in its place.
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        cancelButton = PdUi.ghostButton(c, c.getString(android.R.string.cancel), v -> exitSelect());
        cancelButton.setVisibility(View.GONE);
        header.addView(cancelButton, new LinearLayout.LayoutParams(-2, PdUi.dp(c, 44)));
        moreButton = PdUi.iconButton(c, R.drawable.ic_pd_more, c.getString(R.string.pd_more), v -> listMenu());
        LinearLayout.LayoutParams mrl = new LinearLayout.LayoutParams(PdUi.dp(c, 44), PdUi.dp(c, 44));
        mrl.setMarginStart(PdUi.dp(c, 10));
        header.addView(moreButton, mrl);
        root.addView(header);

        LinearLayout main = new LinearLayout(c);
        main.setOrientation(port ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, 0, 1f);
        mlp.topMargin = PdUi.dp(c, port ? 16 : 18);
        root.addView(main, mlp);

        // The list, with the load-order status under it.
        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        FrameLayout listBox = new FrameLayout(c);
        ScrollView sv = new ScrollView(c);
        list = sv;
        sv.setVerticalScrollBarEnabled(false);
        PdUi.fadeV(sv);
        // Built in (Core + Extras, folded into one row) on top, then the player's own mods.
        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        preset = new PresetLine(host, this);
        LinearLayout.LayoutParams prl = new LinearLayout.LayoutParams(-1, -2);
        prl.bottomMargin = PdUi.dp(c, 10);
        column.addView(preset.view(), prl);
        builtWrap = new LinearLayout(c);
        builtWrap.setOrientation(LinearLayout.VERTICAL);
        builtCount = PdUi.text(c, "", 12, 500, PdUi.MUTED);
        builtCard = PdUi.group(c);
        builtWrap.addView(builtCard, new LinearLayout.LayoutParams(-1, -2));
        column.addView(builtWrap, new LinearLayout.LayoutParams(-1, -2));
        yourCount = PdUi.text(c, "", 12, 500, PdUi.MUTED);
        yourHead = sectionHead(c.getString(R.string.pd_x_your_mods), yourCount);
        // Select: tick several mods to move, switch or delete them together.
        selectButton = PdUi.ghostButton(c, c.getString(R.string.pd_mf_select), v -> enterSelect(null));
        selectButton.setTextSize(14);
        PdUi.capScale(selectButton, 14, 1.3f);
        selectButton.setVisibility(View.GONE);
        if (folderLayout) {
            // Landscape with the folder column: no "Your mods" line (the column says it), so the
            // list starts level with the column and Select sits up in the header beside "…".
            header.addView(selectButton, header.indexOfChild(moreButton), new LinearLayout.LayoutParams(-2, PdUi.dp(c, 44)));
        } else {
            // Ticking: Cancel takes Select's place, and with no folders "Select all" sits just before
            // it, so nothing moves and the list doesn't jump (Lanney, Dec 21: "Why isnt cancel in the
            // same place as select?").
            rowAllSlot = new LinearLayout(c);
            rowAllSlot.setOrientation(LinearLayout.HORIZONTAL);
            rowAllSlot.setGravity(Gravity.CENTER_VERTICAL);
            rowAllSlot.setVisibility(View.GONE);
            LinearLayout.LayoutParams ral = new LinearLayout.LayoutParams(-2, PdUi.dp(c, 36));
            ral.setMarginStart(PdUi.dp(c, 4));
            yourHead.addView(rowAllSlot, ral);
            LinearLayout.LayoutParams sbl = new LinearLayout.LayoutParams(-2, PdUi.dp(c, 36));
            sbl.setMarginStart(PdUi.dp(c, 4));
            yourHead.addView(selectButton, sbl);
            rowCancel = PdUi.ghostButton(c, c.getString(android.R.string.cancel), v -> exitSelect());
            rowCancel.setTextSize(14);
            PdUi.capScale(rowCancel, 14, 1.3f);
            rowCancel.setVisibility(View.GONE);
            LinearLayout.LayoutParams rcl = new LinearLayout.LayoutParams(-2, PdUi.dp(c, 36));
            rcl.setMarginStart(PdUi.dp(c, 8));
            yourHead.addView(rowCancel, rcl);
        }
        LinearLayout.LayoutParams ylp = new LinearLayout.LayoutParams(-1, -2);
        ylp.topMargin = PdUi.dp(c, 20);
        column.addView(yourHead, ylp);
        android.widget.HorizontalScrollView chips = new android.widget.HorizontalScrollView(c);
        chips.setHorizontalScrollBarEnabled(false);
        chips.setHorizontalFadingEdgeEnabled(true);
        chips.setFadingEdgeLength(PdUi.dp(c, 24));
        chipRow = new LinearLayout(c);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chips.addView(chipRow);
        chipBox = chips;
        chips.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = PdUi.dp(c, 12);
        column.addView(chips, clp);
        folderBox = new LinearLayout(c);
        folderBox.setOrientation(LinearLayout.VERTICAL);
        column.addView(folderBox, new LinearLayout.LayoutParams(-1, -2));
        empty = PdUi.text(c, c.getString(R.string.pd_m_empty), 14, 400, PdUi.MUTED);
        empty.setPadding(PdUi.dp(c, 6), PdUi.dp(c, 4), PdUi.dp(c, 6), PdUi.dp(c, 8));
        empty.setVisibility(View.GONE);
        column.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        sv.addView(column, new FrameLayout.LayoutParams(-1, -2));
        place = new StayPut(sv, column);
        listBox.addView(sv, new FrameLayout.LayoutParams(-1, -2));
        searchBox = buildSearch();
        searchBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-1, PdUi.dp(c, 44));
        sblp.bottomMargin = PdUi.dp(c, 10);
        left.addView(searchBox, sblp);
        left.addView(listBox, new LinearLayout.LayoutParams(-1, 0, 1f));
        status = PdUi.status(c, "", true);
        status.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        // A line one can tap (the load order), so it is as high as a finger; the room comes out of the gaps around it.
        status.setPadding(PdUi.dp(c, 6), PdUi.dp(c, 10), PdUi.dp(c, 6), PdUi.dp(c, port ? 10 : 8));
        slp.topMargin = PdUi.dp(c, 2);
        left.addView(status, slp);
        // A small phone on its side: an even split, so the two buttons keep their labels whole.
        boolean small = c.getResources().getConfiguration().screenWidthDp < 720;
        navCol = null;
        if (folderLayout) {
            // Landscape with folders: the folders as a column on the left, the picked one's mods beside it.
            LinearLayout split = new LinearLayout(c);
            split.setOrientation(LinearLayout.HORIZONTAL);
            ScrollView ns = new ScrollView(c);
            ns.setVerticalScrollBarEnabled(false);
            PdUi.fadeV(ns);
            navCol = PdUi.group(c);
            navCol.setPadding(PdUi.dp(c, 6), PdUi.dp(c, 6), PdUi.dp(c, 6), PdUi.dp(c, 6));
            ns.addView(navCol, new FrameLayout.LayoutParams(-1, -2));
            split.addView(ns, new LinearLayout.LayoutParams(PdUi.dp(c, small ? 176 : 196), -1));
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, -1, 1f);
            llp.setMarginStart(PdUi.dp(c, 12));
            split.addView(left, llp);
            main.addView(split, new LinearLayout.LayoutParams(0, -1, small ? 1.5f : 1.9f));
        } else {
            main.addView(left, port ? new LinearLayout.LayoutParams(-1, 0, 1f) : new LinearLayout.LayoutParams(0, -1, small ? 1f : 1.25f));
        }
        offerCard = new LinearLayout(c);
        offerCard.setOrientation(LinearLayout.VERTICAL);
        offerCard.setBackground(PdUi.card(c));
        offerCard.setPadding(PdUi.dp(c, 18), PdUi.dp(c, 16), PdUi.dp(c, 18), PdUi.dp(c, 18));
        offerCard.setVisibility(View.GONE);
        slimOffer = port || folderLayout;
        if (port) {
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, -2);
            olp.topMargin = PdUi.dp(c, 4);
            main.addView(offerCard, olp);
        }

        // Getting more mods.
        // Portrait: the labels grow no further than 1.3 times (set before fitOneLine, which only shrinks from there).
        float cap = port ? 1.3f : 99f;
        TextView browse = PdUi.fitOneLine(PdUi.capScale(PdUi.ghostButton(c, c.getString(R.string.pd_m_browse), v -> host.openWorkshop(null)), 15, cap));
        TextView paste = PdUi.fitOneLine(PdUi.capScale(PdUi.primaryButton(c, c.getString(R.string.pd_m_paste), v -> pasteLink()), 15, cap));
        // What each label needs at its full size (fitOneLine shrinks it later on).
        float browseNeeds = PdUi.need(browse), pasteNeeds = PdUi.need(paste);
        int h = c.getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        landBar = null;
        portAdd = null;
        if (port) {
            TextView hint = PdUi.text(c, c.getString(R.string.pd_m_add_meta), 13, 400, PdUi.MUTED);
            hint.setLineSpacing(PdUi.dp(c, 2), 1f);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
            hlp.topMargin = PdUi.dp(c, 8);
            hlp.setMarginStart(PdUi.dp(c, 6));
            // A large system font: the two buttons already say it, and the list keeps the room.
            if (!PdUi.bigText(c)) main.addView(hint, hlp);
            LinearLayout bar = new PairBar(c, h, PdUi.dp(c, 10), 0.5f, browse, () -> browseNeeds, paste, () -> pasteNeeds);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
            blp.topMargin = PdUi.dp(c, 12);
            main.addView(bar, blp);
            portAdd = bar;
        } else {
            LinearLayout right = new LinearLayout(c);
            right.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, -2);
            olp.bottomMargin = PdUi.dp(c, 12);
            right.addView(offerCard, olp);
            // With the folder column there is room for the buttons only (the list says the rest).
            if (!folderLayout) {
                LinearLayout info = new LinearLayout(c);
                info.setOrientation(LinearLayout.VERTICAL);
                info.setBackground(PdUi.card(c));
                info.setPadding(PdUi.dp(c, 18), PdUi.dp(c, 16), PdUi.dp(c, 18), PdUi.dp(c, 18));
                info.addView(PdUi.text(c, c.getString(R.string.pd_m_add_title), 16, 700, PdUi.TEXT));
                TextView meta = PdUi.text(c, c.getString(R.string.pd_m_add_meta), 13, 400, PdUi.MUTED);
                meta.setPadding(0, PdUi.dp(c, 6), 0, 0);
                meta.setLineSpacing(PdUi.dp(c, 2), 1f);
                info.addView(meta);
                right.addView(info, new LinearLayout.LayoutParams(-1, -2));
            }
            right.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1f));
            LinearLayout bar;
            if (folderLayout) {
                bar = new LinearLayout(c);
                bar.setOrientation(LinearLayout.VERTICAL);
                bar.addView(browse, new LinearLayout.LayoutParams(-1, h));
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, h);
                plp.topMargin = PdUi.dp(c, 10);
                bar.addView(paste, plp);
            } else {
                bar = new PairBar(c, h, PdUi.dp(c, 10), 0.5f, browse, () -> browseNeeds, paste, () -> pasteNeeds);
            }
            right.addView(bar, new LinearLayout.LayoutParams(-1, -2));
            // Ticking mods: the actions take the buttons' place.
            landBar = selectActions();
            landBar.setVisibility(View.GONE);
            right.addView(landBar, new LinearLayout.LayoutParams(-1, -2));
            addBar = bar;
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -1, folderLayout ? 0.8f : 1f);
            rlp.setMarginStart(PdUi.dp(c, small ? 20 : folderLayout ? 24 : 40));
            main.addView(right, rlp);
        }
        return root;
    }

    private static final class State {
        File dir;
        boolean running;
        boolean editable;
        List<ModList.Mod> mods = new ArrayList<>();
        /** The mods really on: active in ModsConfig AND installed (ModList.loadedOrder). */
        Set<String> active = new HashSet<>();
        List<String> order;
        ModSorter.Result sorted;
        Map<String, ModList.Mod> byId;
        Map<String, String> workshopIds = new java.util.HashMap<>();   // packageId -> Workshop id
        Map<String, String> votes = java.util.Collections.emptyMap();
        ModNotes.Notes notes;
        List<ModSwitch.Offer> offers = new ArrayList<>();
        /** "1.7", from the game's Version.txt; empty when unknown. */
        String game = "";
        /** Mods that are on but made for another RimWorld version, and not kept on purpose (ModVersions). */
        List<ModVersions.Item> otherVersion = new ArrayList<>();
        /** Old mods put back because their maintained version never downloaded. */
        List<String> putBack = new ArrayList<>();
        /** Maintained versions still downloading after a switch: shown as rows meanwhile. */
        List<ModSwitch.Pending> pending = new ArrayList<>();
        /** On in ModsConfig.xml but not on the phone: the game skips them (MissingMods). */
        List<MissingMods.Entry> missing = new ArrayList<>();
        /** Mods with a newer Workshop version (ModUpdater's last check). */
        List<ModList.Mod> outdated = new ArrayList<>();
        /** The last update batch, while its earlier versions can still come back. */
        List<String> undoNames = new ArrayList<>();
        /** Installed folder to its Workshop version (Steam's time_updated), as the last update check knows it. */
        java.util.Map<String, Long> versionTimes = new java.util.HashMap<>();
        /** An update batch is downloading. */
        boolean updating;
        /** "Find the mod" (L17) has begun and waits for the player. */
        boolean searching;
        PresetLine.Read presets;
    }

    void refresh() {
        GameInstance gi = host.instance();
        if (gi == null) return;
        // A shared mod list link opened from outside (L13).
        String incoming = ModListLink.takeIncoming(c);
        if (incoming != null) openList(incoming);
        Context app = c.getApplicationContext();
        new Thread(() -> {
            State s;
            try {
                s = load(app, gi);
            } catch (RuntimeException | Error e) {   // a mod nobody thought of must not close the app
                host.runOnUiThread(() -> host.pageFailed(this, e));
                return;
            }
            host.runOnUiThread(() -> show(s));
            ModHistory.look(gi, s.byId);
            try {
                lookFurther(app, gi, s);
            } catch (RuntimeException | Error e) {   // the list is there, only what is newer about it isn't
                android.util.Log.e("RimDroid/ModsPage", "the list stays as it is", e);
            }
        }, "rd-mods").start();
    }

    /** Updates, missing mods and votes for a list that already shows. On the network: off the UI thread. */
    private void lookFurther(Context app, GameInstance gi, State s) {
        WorkshopDownload.get().sweepUnlessRunning(s.dir);
        // Workshop updates: Steam is asked at most every few hours (ModUpdater); with auto-update on
        // (and no mobile data) what it finds starts updating right away.
        if (s.editable && ModUpdater.due(app, s.dir) && !WorkshopDownload.get().isRunning()) {
            List<ModList.Mod> found = ModUpdater.check(app, s.dir);
            if (found != null) {
                boolean auto = ModUpdater.autoUpdate() && !found.isEmpty() && !DataGuard.metered(app);
                State again = load(app, gi);
                again.votes = s.votes;
                host.runOnUiThread(() -> {
                    if (auto && ModUpdater.update(host, gi, found)) { again.updating = true; followDownload(0); }
                    show(again);
                });
            }
        }
        // Missing mods with no Workshop id: search the Workshop by name; any match turns Find into Download.
        Map<String, String> names = new java.util.LinkedHashMap<>();
        for (MissingMods.Entry e : MissingMods.findable(s.missing))
            if (WorkshopLookup.worthSearching(app, e.packageId)) names.put(e.packageId, e.name);
        if (!names.isEmpty() && !WorkshopLookup.search(app, names).isEmpty()) {
            State again = load(app, gi);
            again.votes = s.votes;
            host.runOnUiThread(() -> show(again));
        }
        // Phone votes (D5): the kept copy shows at once; a newer one fills in when it arrives.
        Map<String, String> fresh = PhoneVotes.refresh(app);
        if (fresh != null) host.runOnUiThread(() -> { s.votes = fresh; show(s); });
    }

    private static State load(Context app, GameInstance gi) {
        LauncherCrash.pretend(app, "mods-list");
        State s = new State();
        s.dir = new File(gi.getGamePath());
        s.running = InstanceShortcuts.isGameRunning(app);
        // A new game copy has no ModsConfig.xml until the game's first start: write the one it would.
        if (!s.running) ModList.ensureConfig(s.dir);
        if (!s.running) StrayMods.bringHome(s.dir, () -> CommunityRules.load(app));
        // The launcher's own mod (and its Harmony) as Play would set them up: after an update, or a
        // broken copy, the list shows them right away instead of only after the next Play.
        if (!s.running) BundledMobileUiMod.sync(app, s.dir);
        if (!s.running) s.putBack = ModSwitch.settle(app, s.dir);
        if (!s.running && ModListLink.hasPlan(app)) ModListLink.settle(app, s.dir);
        List<ModList.Mod> all = ModList.installed(s.dir);
        s.byId = ModList.byId(all);
        s.order = ModList.activeOrder(s.dir);
        s.editable = !s.running && s.order != null;
        if (s.order != null) {
            s.active.addAll(ModList.loadedOrder(s.order, s.byId));
            s.sorted = ModSorter.sort(s.order, s.byId, CommunityRules.load(app));
        }
        // A fixed order (the built-in mod, then A to Z): a row never moves under the finger.
        for (ModList.Mod m : all) {
            if (m.official || ModList.BUILTIN.equals(m.packageId)) continue;
            s.mods.add(m);
            String ws = PhoneVotes.workshopId(m.folder);
            if (ws != null) s.workshopIds.put(m.packageId, ws);
        }
        if (PhoneVotes.switchedOn()) s.votes = PhoneVotes.cached(app);
        s.notes = ModNotes.load(app);
        if (s.editable && s.order != null)
            s.missing = MissingMods.find(SaveFiles.savesDir(gi), s.order, s.byId,
                    WorkshopLookup.known(app, s.notes == null ? null : s.notes.workshopByPackage));
        s.presets = new PresetLine.Read(s.dir, CrashWatch.ownOrder(gi), s.byId, s.editable);
        s.missing = s.presets.named(s.missing);
        if (s.editable) s.offers = ModSwitch.offers(s.mods, s.order, s.notes);
        s.game = ModList.gameVersion(s.dir);
        s.updating = WorkshopDownload.get().updating();
        s.searching = s.editable && FindMod.waiting(gi);
        if (s.editable) {
            long now = System.currentTimeMillis();
            ModUpdateUndo.expire(s.dir, now);
            s.outdated = ModUpdater.outdated(app, s.dir);
            s.versionTimes = ModUpdater.versionTimes(app, s.dir);
            if (ModUpdateUndo.available(s.dir, now)) s.undoNames = ModUpdateUndo.names(s.dir);
            // A mod with an update waiting may be made for this version after it; one with an offer has its card.
            List<ModList.Mod> on = new ArrayList<>();
            for (ModList.Mod m : s.mods) if (s.active.contains(m.packageId)) on.add(m);
            for (ModList.Mod o : s.outdated) on.removeIf(m -> m.folder.equals(o.folder));
            for (ModSwitch.Offer o : s.offers) on.remove(o.mod);
            s.otherVersion = ModVersions.among(app, on, s.game, s.notes, s.votes);
        }
        if (s.editable) {
            Set<Long> here = new HashSet<>();
            for (ModList.Mod m : s.mods) here.add(com.rimdroid.mods.ModUpdates.workshopId(m.folder));
            for (ModSwitch.Pending p : ModSwitch.downloading(app)) if (!here.contains(p.workshopId)) s.pending.add(p);
        }
        Collections.sort(s.mods, (a, b) -> {
            boolean ab = MOBILE_UI.equalsIgnoreCase(a.packageId), bb = MOBILE_UI.equalsIgnoreCase(b.packageId);
            if (ab != bb) return ab ? -1 : 1;
            return a.name.compareToIgnoreCase(b.name);
        });
        return s;
    }

    /** Search over a long list: name or author, as the player types. */
    private View buildSearch() {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(PdUi.dp(c, 14), 0, PdUi.dp(c, 4), 0);
        box.setBackground(GlassLook.of(c, PdUi.BUTTON_RADIUS));
        android.widget.ImageView icon = new android.widget.ImageView(c);
        icon.setImageResource(R.drawable.ic_pd_search);
        icon.setColorFilter(PdUi.MUTED);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(icon, new LinearLayout.LayoutParams(PdUi.dp(c, 18), PdUi.dp(c, 18)));
        search = new android.widget.EditText(c);
        search.setBackground(null);
        search.setHint(R.string.pd_m_search_hint);
        search.setHintTextColor(PdUi.FAINT);
        search.setTextColor(PdUi.TEXT);
        search.setTextSize(15);
        search.setTypeface(PdUi.inter(c, 500));
        search.setSingleLine(true);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setPadding(PdUi.dp(c, 10), 0, PdUi.dp(c, 4), 0);
        box.addView(search, new LinearLayout.LayoutParams(0, -1, 1f));
        android.widget.ImageView clear = new android.widget.ImageView(c);
        clear.setImageResource(R.drawable.ic_pd_close);
        clear.setColorFilter(PdUi.MUTED);
        clear.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        clear.setContentDescription(c.getString(R.string.pd_wb_clear_search));
        clear.setClickable(true);
        clear.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 14));
        clear.setVisibility(View.GONE);
        clear.setOnClickListener(v -> search.setText(""));
        box.addView(clear, new LinearLayout.LayoutParams(PdUi.dp(c, 40), PdUi.dp(c, 40)));
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int n) {}
            @Override public void onTextChanged(CharSequence t, int a, int b, int n) {}
            @Override public void afterTextChanged(android.text.Editable t) {
                clear.setVisibility(t.length() == 0 ? View.GONE : View.VISIBLE);
                filter = t.toString().trim().toLowerCase(Locale.ROOT);
                layoutList();
                list.scrollTo(0, 0);
            }
        });
        return box;
    }

    private void show(State s) {
        try {
            fill(s);
        } catch (RuntimeException | Error e) {
            host.pageFailed(this, e);
        }
    }

    private void fill(State s) {
        if (host.isFinishing()) return;
        last = s;
        entries.clear();
        pendingSubs.clear();
        int on = 0, own = 0, off = 0, ups = 0;
        View firstOffer = null;
        boolean dev = SettingsPage.devMode();
        List<View> coreRows = new ArrayList<>();
        List<ModSwitch.Pending> waiting = new ArrayList<>(s.pending);
        Set<String> present = new HashSet<>();
        for (ModList.Mod m : s.mods) {
            // A maintained version on its way sits where it will land, so the switch never looks like a loss.
            for (java.util.Iterator<ModSwitch.Pending> i = waiting.iterator(); i.hasNext(); ) {
                ModSwitch.Pending p = i.next();
                if (MOBILE_UI.equalsIgnoreCase(m.packageId) || p.name.compareToIgnoreCase(m.name) > 0) continue;
                entries.add(pendingEntry(p));
                on++;
                own++;
                i.remove();
            }
            if (hidden.contains(m.packageId)) continue;
            boolean active = s.active.contains(m.packageId);
            if (active) on++;
            // Rimverse Mobile UI and Harmony live in Built in > Core; Developer mode keeps their switches there.
            if (core(m)) {
                if (dev) coreRows.add(row(s, m, active, null));
                continue;
            }
            Entry e = new Entry();
            e.mod = m;
            e.on = active;
            for (ModList.Mod o : s.outdated) if (o.folder.equals(m.folder)) e.outdated = true;
            ModFolders.Folder f = folders.folderOf(m.packageId);
            e.folder = f == null ? null : f.id;
            e.key = (m.name + " " + (m.author == null ? "" : m.author)).toLowerCase(Locale.ROOT);
            e.row = row(s, m, active, e);
            if (active) own++; else off++;
            if (e.outdated) ups++;
            present.add(m.packageId);
            if (firstOffer == null) for (ModSwitch.Offer o : s.offers) if (o.mod == m) firstOffer = e.row;
            entries.add(e);
        }
        for (ModSwitch.Pending p : waiting) { entries.add(pendingEntry(p)); on++; own++; }
        picked.retainAll(present);
        fillBuiltIn(s, coreRows);
        preset.show(s.presets);
        yourCount.setText(own > 0 ? c.getString(R.string.pd_m_on, own) : "");
        searchBox.setVisibility(entries.size() > SEARCH_FROM || !filter.isEmpty() ? View.VISIBLE : View.GONE);
        layoutList();
        if (!pendingSubs.isEmpty() || s.updating) followDownload(0);
        WorkshopDownload.Result ur = s.updating ? null : WorkshopDownload.get().takeUpdateResult();
        if (ur != null && !ur.failed.isEmpty())
            host.say(c.getString(R.string.pd_mu_failed, String.join(", ", ur.failed)), Haptics.WARNING);
        // The first time the list has an offer, its row is brought fully into view, clear of the fade.
        if (firstOffer != null && !offerShown) {
            offerShown = true;
            View target = firstOffer;
            list.post(() -> {
                if (target.getParent() == null) return;
                int fade = PdUi.dp(c, 28);
                target.requestRectangleOnScreen(new android.graphics.Rect(0, -fade, target.getWidth(), target.getHeight() + fade), false);
            });
        }
        count.setText(on > 0 ? c.getString(R.string.pd_m_on, on) : "");
        selectChrome(selecting);
        setStatus(s);
        fillOffer(s);
        if (!s.putBack.isEmpty()) {
            host.say(c.getString(R.string.pd_ms_put_back, String.join(", ", s.putBack)), Haptics.WARNING);
            s.putBack.clear();
        }
    }

    private Entry pendingEntry(ModSwitch.Pending p) {
        Entry e = new Entry();
        e.on = true;
        e.row = pendingRow(p);
        e.key = p.name.toLowerCase(Locale.ROOT);
        return e;
    }

    // ---- the list, in folders (L14) ----

    private boolean matches(Entry e) {
        if (!filter.isEmpty() && !e.key.contains(filter)) return false;
        switch (chip) {
            case CHIP_ON: return e.on;
            case CHIP_OFF: return !e.on;
            case CHIP_UPDATES: return e.outdated;
            default: return true;
        }
    }

    private List<Entry> in(String folderId) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            String f = e.folder != null && folders.find(e.folder) == null ? null : e.folder;
            if (folderId == null ? f == null : folderId.equals(f)) out.add(e);
        }
        return out;
    }

    private List<Entry> matching(List<Entry> all) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : all) if (matches(e)) out.add(e);
        return out;
    }

    /**
     * Lays the rows out: a card per folder (open or shut), then the mods in no folder. In each card
     * the mods that are on come first, the ones that are off under a small OFF line. The search
     * and the chips narrow every card; a card with nothing left steps out of the way.
     */
    private void layoutList() {
        if (folderBox == null) return;
        folderBox.removeAllViews();
        boolean searching = !filter.isEmpty();
        boolean narrowed = searching || !CHIP_ALL.equals(chip);
        preset.searching(searching);
        List<ModFolders.Folder> fs = folders.folders();
        if (folderLayout) {
            boolean known = PICK_BUILT.equals(landPick) || PICK_LOOSE.equals(landPick) || folders.find(landPick) != null;
            if (!known) landPick = fs.isEmpty() ? PICK_LOOSE : fs.get(0).id;
            fillNav();
        }
        boolean builtOnly = folderLayout && !searching && PICK_BUILT.equals(landPick);
        // The chips count what the list can show: in landscape, the picked folder's mods.
        fillChips(folderLayout && !searching && !builtOnly ? in(PICK_LOOSE.equals(landPick) ? null : landPick) : entries);
        int shown = 0;
        for (ModFolders.Folder f : fs) {
            if (folderLayout && !searching && !f.id.equals(landPick)) continue;
            List<Entry> all = in(f.id), match = matching(all);
            if (narrowed && match.isEmpty()) continue;
            boolean open = folderLayout || narrowed || f.open;
            LinearLayout card = PdUi.group(c);
            LinearLayout head = folderHead(f, all, open);
            card.addView(head, new LinearLayout.LayoutParams(-1, -2));
            if (open) addRows(card, match);
            shown += open ? match.size() : all.size();
            dropTarget(card, f.id, head);
            addCard(card);
        }
        if (rowAllSlot != null) { rowAllSlot.removeAllViews(); rowAllSlot.setVisibility(View.GONE); }
        boolean showLoose = !folderLayout || searching || PICK_LOOSE.equals(landPick);
        List<Entry> loose = in(null), looseMatch = matching(loose);
        if (showLoose && !looseMatch.isEmpty()) {
            LinearLayout card = PdUi.group(c);
            boolean labelled = !fs.isEmpty() && !folderLayout;
            // No folders: their "Select all" is in the Your mods line (rowAllSlot), not a line of its own.
            boolean allInRow = selecting && rowAllSlot != null && fs.isEmpty();
            if (allInRow) {
                rowAllSlot.addView(selectAllButton(looseMatch), new LinearLayout.LayoutParams(-2, PdUi.dp(c, 34)));
                rowAllSlot.setVisibility(View.VISIBLE);
            }
            if (labelled || (selecting && !allInRow)) {
                // With folders: the rest sit under their own small line. Ticking: "Select all" for them too.
                LinearLayout lh = new LinearLayout(c);
                lh.setOrientation(LinearLayout.HORIZONTAL);
                lh.setGravity(Gravity.CENTER_VERTICAL);
                lh.setTag(LOOSE_HEAD);
                TextView label = PdUi.section(c, labelled ? c.getString(R.string.pd_mf_not_in_folder) : "");
                lh.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
                if (selecting) lh.addView(selectAllButton(looseMatch), new LinearLayout.LayoutParams(-2, PdUi.dp(c, 34)));
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
                llp.topMargin = folderBox.getChildCount() > 0 ? PdUi.dp(c, 20) : 0;
                llp.bottomMargin = PdUi.dp(c, selecting ? 6 : 0);
                folderBox.addView(lh, llp);
            }
            addRows(card, looseMatch);
            shown += looseMatch.size();
            if (!fs.isEmpty()) dropTarget(card, PICK_LOOSE, null);
            addCard(card);
        }
        if (builtOnly) shown = 1;
        if (entries.isEmpty()) empty.setText(R.string.pd_m_empty);
        else if (searching) empty.setText(c.getString(R.string.pd_m_no_match, filter));
        else empty.setText(R.string.pd_mf_filter_none);
        empty.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
        // A search is about your own mods: the Built in card steps out of the way meanwhile.
        builtWrap.setVisibility(searching ? View.GONE : folderLayout && !builtOnly ? View.GONE : View.VISIBLE);
        if (builtOnly) { builtWrap.setVisibility(View.VISIBLE); showBuilt(true); }
        else if (folderLayout) showBuilt(false);
        yourHead.setVisibility(searching || builtOnly || folderLayout ? View.GONE : View.VISIBLE);
        // Nothing above "Your mods" (landscape column): no gap above it either.
        if (yourHead.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams yl = (LinearLayout.LayoutParams) yourHead.getLayoutParams();
            int top = builtWrap.getVisibility() == View.VISIBLE ? PdUi.dp(c, 20) : 0;
            if (yl.topMargin != top) { yl.topMargin = top; yourHead.setLayoutParams(yl); }
        }
        chipBox.setVisibility(searching || builtOnly || !chipsWanted ? View.GONE : View.VISIBLE);
    }

    private void addCard(LinearLayout card) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (folderBox.getChildCount() > 0 && folderBox.getChildAt(folderBox.getChildCount() - 1).getTag() != LOOSE_HEAD)
            lp.topMargin = PdUi.dp(c, 10);
        folderBox.addView(card, lp);
    }

    /** The mods that are on, then an "OFF · n" line and the ones that are off. */
    private void addRows(LinearLayout card, List<Entry> list) {
        List<Entry> on = new ArrayList<>(), off = new ArrayList<>();
        for (Entry e : list) (e.on ? on : off).add(e);
        boolean line = !on.isEmpty() && !off.isEmpty();
        for (Entry e : on) addRow(card, e.row, card.getChildCount() > 0);
        if (line) {
            TextView t = PdUi.text(c, c.getString(R.string.pd_mf_off_line, off.size()).toUpperCase(Locale.ROOT), 11, 700, PdUi.MUTED);
            t.setLetterSpacing(0.1f);
            t.setPadding(PdUi.dp(c, 16), PdUi.dp(c, 10), PdUi.dp(c, 16), PdUi.dp(c, 2));
            View d = new View(c);
            d.setBackgroundColor(PdUi.DIVIDER);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, Math.max(1, PdUi.dp(c, 1)));
            dl.setMarginStart(PdUi.dp(c, 16));
            dl.setMarginEnd(PdUi.dp(c, 16));
            card.addView(d, dl);
            card.addView(t, new LinearLayout.LayoutParams(-1, -2));
        }
        for (int i = 0; i < off.size(); i++) {
            Entry e = off.get(i);
            // The mods that are off read quieter.
            e.row.setAlpha(selecting ? 1f : 0.62f);
            addRow(card, e.row, card.getChildCount() > 0 && !(line && i == 0));
        }
        for (Entry e : on) e.row.setAlpha(1f);
    }

    private void addRow(LinearLayout card, View row, boolean divider) {
        if (row.getParent() != null) ((android.view.ViewGroup) row.getParent()).removeView(row);
        if (divider) {
            View d = new View(c);
            d.setBackgroundColor(PdUi.DIVIDER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, PdUi.dp(c, 1)));
            lp.setMarginStart(PdUi.dp(c, 16));
            lp.setMarginEnd(PdUi.dp(c, 16));
            card.addView(d, lp);
        }
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private boolean chipsWanted;

    /** All / On / Off / Updates, with their counts (a short list needs none of them). */
    private void fillChips(List<Entry> scope) {
        chipRow.removeAllViews();
        int on = 0, off = 0, ups = 0;
        for (Entry e : scope) {
            if (e.on) on++; else off++;
            if (e.outdated) ups++;
        }
        int all = on + off;
        if (ups == 0 && CHIP_UPDATES.equals(chip)) chip = CHIP_ALL;
        chipsWanted = all >= 6 || !folders.isEmpty() || !CHIP_ALL.equals(chip);
        if (!chipsWanted) { chip = CHIP_ALL; return; }
        addChip(CHIP_ALL, R.string.pd_mf_chip_all, all);
        addChip(CHIP_ON, R.string.pd_mf_chip_on, on);
        addChip(CHIP_OFF, R.string.pd_mf_chip_off, off);
        if (ups > 0) addChip(CHIP_UPDATES, R.string.pd_mf_chip_updates, ups);
        chipRow.post(this::fitChips);
    }

    /**
     * Long words (Catalan, Greek) pushed Updates past the edge: when the chips don't fit the row,
     * they get tighter padding and gaps first; only a row that still doesn't fit scrolls (with its fade).
     */
    private void fitChips() {
        int avail = chipBox.getWidth();
        if (avail <= 0 || chipRow.getChildCount() == 0) return;
        chipRow.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        if (chipRow.getMeasuredWidth() <= avail) return;
        for (int i = 0; i < chipRow.getChildCount(); i++) {
            View v = chipRow.getChildAt(i);
            v.setPadding(PdUi.dp(c, 10), 0, PdUi.dp(c, 10), 0);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
            if (i > 0) lp.setMarginStart(PdUi.dp(c, 6));
            v.setLayoutParams(lp);
        }
    }

    private void addChip(String id, int label, int n) {
        boolean pickedChip = id.equals(chip);
        int ink = pickedChip ? PdUi.ON_PRIMARY : PdUi.TEXT;
        android.text.SpannableStringBuilder t = new android.text.SpannableStringBuilder(c.getString(label));
        int start = t.length();
        t.append("  ").append(String.valueOf(n));
        t.setSpan(new android.text.style.ForegroundColorSpan((ink & 0x00FFFFFF) | 0x99000000), start, t.length(), 0);
        TextView v = PdUi.oneLine(PdUi.text(c, t, 13, 600, ink));
        PdUi.capScale(v, 13, 1.3f);
        v.setGravity(Gravity.CENTER);
        v.setPadding(PdUi.dp(c, 14), 0, PdUi.dp(c, 14), 0);
        v.setMinHeight(PdUi.dp(c, 36));
        v.setBackground(PdUi.pressable(c, pickedChip ? PdUi.rounded(0xFFF3EFE6, 0, c, PdUi.BUTTON_RADIUS)
                : GlassLook.of(c, PdUi.BUTTON_RADIUS), PdUi.BUTTON_RADIUS));
        v.setClickable(true);
        v.setSelected(pickedChip);
        v.setOnClickListener(x -> {
            if (chip.equals(id)) return;
            Haptics.play(x, Haptics.SELECT);
            chip = id;
            // The buttons stay under the finger, also when only a few mods are left (Lanney, Dec 29).
            place.hold();
            if (last != null) fill(last);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, PdUi.dp(c, 36));
        if (chipRow.getChildCount() > 0) lp.setMarginStart(PdUi.dp(c, 8));
        chipRow.addView(v, lp);
    }

    /** A folder's colour tile with its folder mark. */
    private android.widget.ImageView folderTile(int color, int sizeDp) {
        android.widget.ImageView iv = new android.widget.ImageView(c);
        iv.setImageResource(R.drawable.ic_pd_s_folder);
        iv.setColorFilter(color);
        iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        int pad = PdUi.dp(c, sizeDp >= 36 ? 9 : 6);
        iv.setPadding(pad, pad, pad, pad);
        iv.setBackground(PdUi.rounded((color & 0x00FFFFFF) | 0x24000000, 0, c, sizeDp >= 36 ? 12 : 9));
        iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return iv;
    }

    private String folderSub(List<Entry> all) {
        int n = all.size(), on = 0;
        for (Entry e : all) if (e.on) on++;
        String mods = c.getResources().getQuantityString(R.plurals.pd_mf_mods, n, n);
        if (n == 0) return mods;
        String state = on == n ? c.getString(R.string.pd_mf_all_on) : on == 0 ? c.getString(R.string.pd_mf_all_off)
                : c.getString(R.string.pd_mf_n_on, on);
        return c.getString(R.string.pd_mf_head_sub, mods, state);
    }

    /**
     * A folder's header: colour tile, name, "4 mods · 3 on", the first mods' initials when shut,
     * its switch for all of them (half when only some are on), and the fold chevron. A tap opens or
     * shuts it; a long-press renames, recolours or removes it.
     */
    private LinearLayout folderHead(ModFolders.Folder f, List<Entry> all, boolean open) {
        int color = FOLDER_COLORS[Math.floorMod(f.color, FOLDER_COLORS.length)];
        int n = all.size(), on = 0;
        for (Entry e : all) if (e.on) on++;
        LinearLayout end = new LinearLayout(c);
        end.setOrientation(LinearLayout.HORIZONTAL);
        end.setGravity(Gravity.CENTER_VERTICAL);
        if (!open && n > 0 && !selecting && !PdUi.bigText(c)) {
            FrameLayout stack = new FrameLayout(c);
            int shown = Math.min(3, n);
            int size = PdUi.dp(c, 22), step = PdUi.dp(c, 18);
            for (int i = 0; i < shown; i++) {
                Entry e = all.get(i);
                TextView t = PdUi.text(c, initials(e.mod == null ? e.key : e.mod.name), 8, 700, PdUi.TEXT);
                t.setGravity(Gravity.CENTER);
                t.setIncludeFontPadding(false);
                t.setBackground(PdUi.rounded(initialsColor(e.key), 0xFF15120E, c, 6));
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
                lp.leftMargin = i * step;
                stack.addView(t, lp);
            }
            stack.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(size + step * (shown - 1), size);
            sl.setMarginEnd(PdUi.dp(c, 10));
            end.addView(stack, sl);
        }
        if (selecting) {
            end.addView(selectAllButton(all), new LinearLayout.LayoutParams(-2, PdUi.dp(c, 34)));
        } else {
            TriSwitch sw = new TriSwitch(c, n == 0 || on == 0 ? TriSwitch.OFF : on == n ? TriSwitch.ON : TriSwitch.HALF);
            sw.setEnabled(last != null && last.editable && n > 0);
            sw.setContentDescription(c.getString(R.string.pd_mf_folder_switch, f.name));
            sw.listen(allOn -> {
                List<ModList.Mod> mods = new ArrayList<>();
                for (Entry e : all) if (e.mod != null && e.on != allOn) mods.add(e.mod);
                setMany(mods, allOn);
            });
            // All off: as quiet as an off mod's switch (those rows are dimmed).
            if (n == 0 || on == 0) sw.setAlpha(0.62f);
            end.addView(sw);
        }
        if (!folderLayout) {
            android.widget.ImageView chev = new android.widget.ImageView(c);
            chev.setImageResource(R.drawable.ic_pd_s_chevron);
            chev.setColorFilter(PdUi.FAINT);
            chev.setRotation(open ? 180f : 0f);
            chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(PdUi.dp(c, 20), PdUi.dp(c, 20));
            cl.setMarginStart(PdUi.dp(c, 10));
            end.addView(chev, cl);
        }
        LinearLayout head = PdUi.row(c, f.name, folderSub(all), end);
        View name = head.getChildAt(0) instanceof LinearLayout ? ((LinearLayout) head.getChildAt(0)).getChildAt(0) : null;
        if (name instanceof TextView) ((TextView) name).setTypeface(PdUi.inter(c, 600));
        android.widget.ImageView tile = folderTile(color, 38);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(PdUi.dp(c, 38), PdUi.dp(c, 38));
        tl.setMarginEnd(PdUi.dp(c, 12));
        head.addView(tile, 0, tl);
        head.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
        head.setContentDescription(c.getString(R.string.pd_mf_folder_desc, f.name, folderSub(all)));
        if (!folderLayout) {
            head.setOnClickListener(v -> {
                f.open = !f.open;
                saveFolders();
                layoutList();
            });
            head.setStateDescription(c.getString(open ? R.string.pd_mf_open : R.string.pd_mf_shut));
        }
        head.setOnLongClickListener(v -> { Haptics.play(v, Haptics.LONG_PRESS); folderMenu(f); return true; });
        return head;
    }

    private static final Object LOOSE_HEAD = new Object();

    /** Ticking: "Select all" for a group of mods, or "Clear" once they are all ticked. */
    private TextView selectAllButton(List<Entry> all) {
        int n = 0;
        boolean every = true;
        for (Entry e : all) {
            if (e.mod == null) continue;
            n++;
            if (!picked.contains(e.mod.packageId)) every = false;
        }
        boolean allIn = every && n > 0;
        TextView b = PdUi.ghostButton(c, c.getString(allIn ? R.string.pd_mf_none_pick : R.string.pd_mf_select_all), v -> {
            for (Entry e : all) if (e.mod != null) { if (allIn) picked.remove(e.mod.packageId); else picked.add(e.mod.packageId); }
            Haptics.play(v, Haptics.SELECT);
            if (last != null) fill(last);
        });
        b.setTextSize(13);
        PdUi.capScale(b, 13, 1.3f);
        b.setEnabled(n > 0);
        b.setAlpha(n > 0 ? 1f : 0.4f);
        return b;
    }

    private static String initials(String name) {
        StringBuilder b = new StringBuilder();
        for (String w : name.trim().split("[\\s_\\-]+")) {
            if (w.isEmpty() || !Character.isLetterOrDigit(w.charAt(0))) continue;
            b.appendCodePoint(Character.toUpperCase(w.codePointAt(0)));
            if (b.length() >= 2) break;
        }
        if (b.length() == 0 && !name.isEmpty()) b.append(name.substring(0, 1).toUpperCase(Locale.ROOT));
        return b.toString();
    }

    private static int initialsColor(String key) {
        int[] tints = {0xFF5A4A2E, 0xFF34503E, 0xFF4A3A5A, 0xFF2E4656, 0xFF5A3630, 0xFF4E4832};
        return tints[Math.floorMod(key == null ? 0 : key.hashCode(), tints.length)];
    }

    // ---- landscape: the folder column ----

    private void fillNav() {
        if (navCol == null) return;
        navCol.removeAllViews();
        int extrasOn = last == null ? 0 : BuiltInExtras.onCount(last.active);
        navItem(PICK_BUILT, null, c.getString(R.string.pd_x_section),
                c.getString(R.string.pd_x_count, extrasOn, BuiltInExtras.GROUPS.length), PdUi.MUTED);
        for (ModFolders.Folder f : folders.folders())
            navItem(f.id, f, f.name, navSub(in(f.id)), FOLDER_COLORS[Math.floorMod(f.color, FOLDER_COLORS.length)]);
        navItem(PICK_LOOSE, null, c.getString(R.string.pd_mf_not_in_folder), navSub(in(null)), PdUi.MUTED);
        TextView add = PdUi.text(c, "+  " + c.getString(R.string.pd_mf_new_folder), 14, 600, PdUi.TEXT);
        add.setGravity(Gravity.CENTER_VERTICAL);
        add.setMinHeight(PdUi.dp(c, 44));
        add.setPadding(PdUi.dp(c, 12), 0, PdUi.dp(c, 8), 0);
        add.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 14));
        add.setClickable(true);
        add.setOnClickListener(v -> folderName(null, name -> { ModFolders.Folder f = folders.add(name); landPick = f.id; saveFolders(); layoutList(); }));
        navCol.addView(add, new LinearLayout.LayoutParams(-1, -2));
    }

    private String navSub(List<Entry> all) {
        int on = 0;
        for (Entry e : all) if (e.on) on++;
        if (all.isEmpty()) return "0";
        return all.size() + " · " + (on == all.size() ? c.getString(R.string.pd_mf_all_on) : c.getString(R.string.pd_mf_n_on, on));
    }

    private void navItem(String id, ModFolders.Folder f, String name, String sub, int color) {
        LinearLayout item = new LinearLayout(c);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setMinimumHeight(PdUi.dp(c, 52));
        item.setPadding(PdUi.dp(c, 8), PdUi.dp(c, 6), PdUi.dp(c, 8), PdUi.dp(c, 6));
        android.widget.ImageView tile = folderTile(color, 30);
        if (PICK_BUILT.equals(id)) tile.setImageResource(R.drawable.ic_pd_x_core_ui);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(PdUi.dp(c, 30), PdUi.dp(c, 30));
        tl.setMarginEnd(PdUi.dp(c, 10));
        item.addView(tile, tl);
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView t = PdUi.text(c, name, 14, 600, PdUi.TEXT);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        words.addView(t);
        TextView st = PdUi.text(c, sub, 12, 400, PdUi.MUTED);
        st.setSingleLine(true);
        st.setEllipsize(android.text.TextUtils.TruncateAt.END);
        words.addView(st);
        item.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        boolean on = id.equals(landPick);
        item.setBackground(PdUi.pressable(c, on ? PdUi.rounded(0x14F3EFE6, 0, c, 14) : new android.graphics.drawable.ColorDrawable(0), 14));
        item.setSelected(on);
        item.setClickable(true);
        item.setOnClickListener(v -> {
            if (id.equals(landPick)) return;
            Haptics.play(v, Haptics.SELECT);
            landPick = id;
            layoutList();
            list.scrollTo(0, 0);
        });
        if (f != null) item.setOnLongClickListener(v -> { Haptics.play(v, Haptics.LONG_PRESS); folderMenu(f); return true; });
        if (f != null || PICK_LOOSE.equals(id)) dropTarget(item, f == null ? PICK_LOOSE : f.id, null);
        navCol.addView(item, new LinearLayout.LayoutParams(-1, -2));
    }

    /** The offer card: switch the mods that have a maintained version, or Undo the last switch. */
    private void fillOffer(State s) {
        offerCard.removeAllViews();
        offerCard.setOnClickListener(null);
        offerCard.setClickable(false);
        offerCard.setPadding(PdUi.dp(c, 18), PdUi.dp(c, 16), PdUi.dp(c, 18), PdUi.dp(c, 18));
        int h = c.getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        if (s.searching) {
            Runnable on = () -> FindMod.open(host, host.instance());
            if (slimOffer) { slimRow(c.getString(R.string.pd_find_waiting), c.getString(R.string.pd_find_go), true, on); return; }
            offerCard.addView(PdUi.text(c, c.getString(R.string.pd_find_title), 16, 700, PdUi.TEXT));
            TextView meta = PdUi.text(c, c.getString(R.string.pd_find_waiting), 13, 400, PdUi.MUTED);
            meta.setPadding(0, PdUi.dp(c, 4), 0, 0);
            offerCard.addView(meta);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, h);
            sl.topMargin = PdUi.dp(c, 14);
            offerCard.addView(PdUi.fitOneLine(PdUi.primaryButton(c, c.getString(R.string.pd_find_go), v -> on.run())), sl);
            offerCard.setVisibility(View.VISIBLE);
            return;
        }
        List<String> last = s.editable && ModSwitch.canUndo(c) ? ModSwitch.lastNames(c) : java.util.Collections.emptyList();
        if (!last.isEmpty()) {
            if (slimOffer) {
                slimRow(switchedLine(last), c.getString(R.string.pd_ms_undo), false, this::undo);
                return;
            }
            offerCard.addView(PdUi.text(c, switchedLine(last), 16, 700, PdUi.TEXT));
            TextView undo = PdUi.fitOneLine(PdUi.ghostButton(c, c.getString(R.string.pd_ms_undo), v -> undo()));
            LinearLayout.LayoutParams ul = new LinearLayout.LayoutParams(-1, h);
            ul.topMargin = PdUi.dp(c, 14);
            offerCard.addView(undo, ul);
            offerCard.setVisibility(View.VISIBLE);
            return;
        }
        if (s.editable && !s.missing.isEmpty()) { fillMissing(s, h); return; }
        if (s.updating) { fillUpdating(h); return; }
        if (s.editable && !s.otherVersion.isEmpty()) { fillOtherVersion(s, h); return; }
        if (s.editable && !s.outdated.isEmpty()) { fillUpdates(s, h); return; }
        if (s.offers.isEmpty()) {
            if (s.editable && !s.undoNames.isEmpty()) { fillUpdateUndo(s, h); return; }
            offerCard.setVisibility(View.GONE);
            return;
        }
        int n = s.offers.size();
        String title = n == 1
                ? c.getString(R.string.pd_ms_offer_title_one, s.offers.get(0).mod.name)
                : c.getResources().getQuantityString(R.plurals.pd_ms_offer_title, n, n);
        if (slimOffer) {
            slimRow(title, c.getString(R.string.pd_ms_switch), true, () -> askSwitch(s, s.offers));
            return;
        }
        offerCard.addView(PdUi.text(c, title, 16, 700, PdUi.TEXT));
        TextView meta = PdUi.text(c, c.getString(R.string.pd_ms_offer_meta), 13, 400, PdUi.MUTED);
        meta.setPadding(0, PdUi.dp(c, 4), 0, 0);
        offerCard.addView(meta);
        String label = n == 2 ? c.getString(R.string.pd_ms_switch_both)
                : c.getResources().getQuantityString(R.plurals.pd_ms_switch_n, n, n);
        TextView go = PdUi.fitOneLine(PdUi.primaryButton(c, label, v -> askSwitch(s, s.offers)));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, h);
        gl.topMargin = PdUi.dp(c, 14);
        offerCard.addView(go, gl);
        offerCard.setVisibility(View.VISIBLE);
    }

    /** Where they come from: the mod preset that is on, or else a save's own list. */
    private static int missingMeta(State s) {
        for (MissingMods.Entry e : s.missing) if (!s.presets.brought(e.packageId)) return R.string.pd_mm_meta;
        return R.string.pd_mp_missing_meta;
    }

    /** Mods that are on but not on the phone: Download the Workshop ones, or take them all off the list. */
    private void fillMissing(State s, int h) {
        int n = s.missing.size();
        Map<Long, String> get = new java.util.LinkedHashMap<>();
        boolean busy = false;
        for (Map.Entry<Long, String> e : MissingMods.downloadable(s.missing).entrySet()) {
            if (WorkshopDownload.get().busyWith(e.getKey())) busy = true;
            else get.put(e.getKey(), e.getValue());
        }
        List<MissingMods.Entry> look = MissingMods.findable(s.missing);
        if (slimOffer) {
            boolean waiting = busy;
            String title = n == 1 ? c.getString(R.string.pd_mm_short_one, missingName(s.missing.get(0)))
                    : c.getResources().getQuantityString(R.plurals.pd_mm_short, n, n);
            slimRow(title, c.getString(R.string.pd_mm_fix), true, () -> missingSheet(s, get, waiting, look));
            return;
        }
        offerCard.addView(PdUi.text(c, missingTitle(s), 16, 700, PdUi.TEXT));
        TextView meta = PdUi.text(c, c.getString(missingMeta(s)), 13, 400, PdUi.MUTED);
        meta.setPadding(0, PdUi.dp(c, 4), 0, 0);
        offerCard.addView(meta);
        if (n > 1) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < Math.min(n, MISSING_NAMES); i++) names.add(missingName(s.missing.get(i)));
            String line = String.join(", ", names);
            if (n > MISSING_NAMES) line = c.getString(R.string.pd_mm_more, line, n - MISSING_NAMES);
            TextView list = PdUi.text(c, line, 13, 500, PdUi.TEXT);
            list.setPadding(0, PdUi.dp(c, 10), 0, 0);
            offerCard.addView(list);
        }
        if (busy) {
            TextView wait = PdUi.text(c, c.getString(R.string.pd_mm_downloading), 13, 500, PdUi.AMBER_TEXT);
            wait.setPadding(0, PdUi.dp(c, 12), 0, 0);
            offerCard.addView(wait);
        } else if (!get.isEmpty()) {
            int k = get.size();
            TextView go = PdUi.fitOneLine(PdUi.primaryButton(c,
                    downloadLabel(k, s.missing.size()), v -> downloadMissing(get)));
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, h);
            gl.topMargin = PdUi.dp(c, 14);
            offerCard.addView(go, gl);
        }
        boolean first = busy || get.isEmpty();
        if (!look.isEmpty()) {
            int k = look.size();
            TextView find = PdUi.fitOneLine(PdUi.ghostButton(c,
                    findLabel(k, s.missing.size()), v -> findMissing(look)));
            LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, h);
            fl.topMargin = PdUi.dp(c, first ? 14 : 8);
            offerCard.addView(find, fl);
            first = false;
        }
        TextView file = PdUi.fitOneLine(PdUi.ghostButton(c, c.getString(R.string.pd_m_add_file), v -> addFromFile()));
        LinearLayout.LayoutParams fil = new LinearLayout.LayoutParams(-1, h);
        fil.topMargin = PdUi.dp(c, first ? 14 : 8);
        offerCard.addView(file, fil);
        TextView remove = PdUi.fitOneLine(PdUi.ghostButton(c,
                c.getResources().getQuantityString(R.plurals.pd_mm_remove, n), v -> removeMissing(s)));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, h);
        rl.topMargin = PdUi.dp(c, 8);
        offerCard.addView(remove, rl);
        offerCard.setVisibility(View.VISIBLE);
    }

    /** One slim line in the offer card: what it is, and one button that opens the rest. */
    private TextView slimRow(CharSequence title, CharSequence button, boolean primary, Runnable action) {
        offerCard.setPadding(PdUi.dp(c, 18), PdUi.dp(c, 10), PdUi.dp(c, 10), PdUi.dp(c, 10));
        TextView t = PdUi.capScale(PdUi.text(c, title, 15, 700, PdUi.TEXT), 15, 1.3f);
        TextView b = primary ? PdUi.primaryButton(c, button, v -> action.run()) : PdUi.ghostButton(c, button, v -> action.run());
        PdUi.capScale(b, 15, 1.3f);
        b.setPadding(PdUi.dp(c, 20), 0, PdUi.dp(c, 20), 0);
        offerCard.addView(new OfferRow(c, t, b, PdUi.dp(c, 44), PdUi.dp(c, 12)), new LinearLayout.LayoutParams(-1, -2));
        offerCard.setOnClickListener(v -> action.run());
        offerCard.setVisibility(View.VISIBLE);
        return t;
    }

    // ---- Workshop updates (ModUpdater) ------------------------------------------------------------

    /** The update batch's line while it downloads; followDownload keeps it counting. */
    private TextView updateLine;

    private String updatingText() {
        WorkshopDownload d = WorkshopDownload.get();
        if (d.installing()) return c.getString(R.string.pd_mu_installing);
        return c.getString(R.string.pd_mu_updating, Math.max(1, d.index()), Math.max(1, d.total()), d.percent());
    }

    private void fillUpdating(int h) {
        Runnable cancel = () -> WorkshopDownload.get().cancel();
        if (slimOffer) {
            updateLine = slimRow(updatingText(), c.getString(android.R.string.cancel), false, cancel);
            return;
        }
        updateLine = PdUi.text(c, updatingText(), 16, 700, PdUi.TEXT);
        offerCard.addView(updateLine);
        TextView meta = PdUi.text(c, c.getString(R.string.pd_mu_meta), 13, 400, PdUi.MUTED);
        meta.setPadding(0, PdUi.dp(c, 4), 0, 0);
        offerCard.addView(meta);
        TextView stop = PdUi.fitOneLine(PdUi.ghostButton(c, c.getString(android.R.string.cancel), v -> cancel.run()));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, h);
        sl.topMargin = PdUi.dp(c, 14);
        offerCard.addView(stop, sl);
        offerCard.setVisibility(View.VISIBLE);
    }

    /** "3 mod updates · Update all". */
    private void fillUpdates(State s, int h) {
        int n = s.outdated.size();
        String title = n == 1 ? c.getString(R.string.pd_mu_title_one, s.outdated.get(0).name)
                : c.getResources().getQuantityString(R.plurals.pd_mu_title, n, n);
        String label = n == 1 ? c.getString(R.string.pd_mu_menu_update) : c.getResources().getQuantityString(R.plurals.pd_mu_update_n, n);
        Runnable go = () -> updateMods(s, s.outdated);
        if (slimOffer) { slimRow(title, label, true, go); return; }
        offerCard.addView(PdUi.text(c, title, 16, 700, PdUi.TEXT));
        TextView meta = PdUi.text(c, c.getString(R.string.pd_mu_meta), 13, 400, PdUi.MUTED);
        meta.setPadding(0, PdUi.dp(c, 4), 0, 0);
        offerCard.addView(meta);
        TextView b = PdUi.fitOneLine(PdUi.primaryButton(c, label, v -> go.run()));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, h);
        bl.topMargin = PdUi.dp(c, 14);
        offerCard.addView(b, bl);
        offerCard.setVisibility(View.VISIBLE);
    }

    // ---- mods made for another RimWorld version (ModVersions) ---------------------------------------

    private String otherVersionTitle(State s, List<ModVersions.Item> items) {
        if (items.size() > 1) return c.getString(R.string.pd_mv_title_many, items.size(), s.game);
        ModList.Mod m = items.get(0).mod;
        return c.getString(R.string.pd_mv_title_one, m.name, ModVersions.newestOf(m.supportedVersions));
    }

    /** "2 mods aren't made for RimWorld 1.7 · Review": they are on, and the player hasn't said to keep them. */
    private void fillOtherVersion(State s, int h) {
        String title = otherVersionTitle(s, s.otherVersion);
        Runnable go = () -> otherVersionSheet(s, s.otherVersion);
        if (slimOffer) { slimRow(title, c.getString(R.string.pd_st_review), true, go); return; }
        offerCard.addView(PdUi.text(c, title, 16, 700, PdUi.TEXT));
        TextView b = PdUi.fitOneLine(PdUi.primaryButton(c, c.getString(R.string.pd_st_review), v -> go.run()));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, h);
        bl.topMargin = PdUi.dp(c, 14);
        offerCard.addView(b, bl);
        offerCard.setVisibility(View.VISIBLE);
    }

    /** What is wrong with these mods: the one to use instead under each, where there is one. */
    private Sheet otherVersionBase(State s, List<ModVersions.Item> items) {
        StringBuilder msg = new StringBuilder(c.getString(R.string.pd_mv_meta, s.game));
        Sheet sheet = new Sheet(host, otherVersionTitle(s, items)).icon(R.drawable.ic_pd_warning, Sheet.TINT_WARN);
        if (items.size() == 1) {
            ModVersions.Newer to = items.get(0).newer;
            if (to != null) msg.append("\n\n").append(c.getString(R.string.pd_mv_newer, s.game, to.name));
        } else {
            LinearLayout rows = PdUi.group(c);
            for (ModVersions.Item i : items) PdUi.addRow(rows, PdUi.row(c, i.mod.name, i.newer != null
                    ? c.getString(R.string.pd_mv_newer, s.game, i.newer.name)
                    : c.getString(R.string.pd_wb_made_for, ModVersions.newestOf(i.mod.supportedVersions)), null));
            sheet.contentBelow(rows);
        }
        return sheet.message(msg);
    }

    private static List<ModSwitch.Offer> newerOffers(List<ModVersions.Item> items) {
        List<ModSwitch.Offer> out = new ArrayList<>();
        for (ModVersions.Item i : items)
            if (i.newer != null) out.add(new ModSwitch.Offer(i.mod, ModNotes.Note.newer(i.mod.name, i.newer)));
        return out;
    }

    private String useNewerLabel(State s, int n) {
        return c.getString(n == 1 ? R.string.pd_mv_use_one : R.string.pd_mv_use_many, s.game);
    }

    private void keepOtherVersion(State s, List<ModVersions.Item> items) {
        List<String> ids = new ArrayList<>();
        for (ModVersions.Item i : items) ids.add(i.mod.packageId);
        ModVersions.keep(c, ids, s.game);
    }

    /** For mods that are on already: use the newer ones, turn them off, or keep them (then it isn't asked again). */
    private void otherVersionSheet(State s, List<ModVersions.Item> items) {
        if (!s.editable || items.isEmpty()) return;
        int n = items.size();
        List<ModSwitch.Offer> newer = newerOffers(items);
        List<ModList.Mod> mods = new ArrayList<>();
        for (ModVersions.Item i : items) mods.add(i.mod);
        Sheet sheet = otherVersionBase(s, items);
        if (!newer.isEmpty()) sheet.item(R.drawable.ic_pd_s_download, useNewerLabel(s, newer.size()), () -> doSwitch(s, newer));
        sheet.item(R.drawable.ic_pd_s_power, c.getString(n == 1 ? R.string.pd_mv_off_one : R.string.pd_mv_off_many),
                () -> setMany(mods, false));
        sheet.other(c.getString(n == 1 ? R.string.pd_find_keep : R.string.pd_mv_keep_many), () -> {
            keepOtherVersion(s, items);
            refresh();
        }).show();
    }

    /**
     * Before turning mods on: when some aren't made for the player's RimWorld, says so and asks.
     * {@code turnOn} gets the mods to turn on. False when there is nothing to ask.
     */
    private boolean askOtherVersion(State s, List<ModList.Mod> wanted, java.util.function.Consumer<List<ModList.Mod>> turnOn) {
        List<ModList.Mod> all = new ArrayList<>(wanted);
        for (ModList.Mod m : wanted) for (String dep : requirements(m, s.byId, s.active)) {
            ModList.Mod d = s.byId.get(dep);
            if (d != null && !all.contains(d)) all.add(d);
        }
        all.removeIf(m -> s.active.contains(m.packageId));
        List<ModVersions.Item> items = ModVersions.among(c, all, s.game, s.notes, s.votes);
        if (items.isEmpty()) return false;
        // The others, without the ones that need a mod from the list.
        List<ModList.Mod> rest = new ArrayList<>(wanted);
        for (ModVersions.Item i : items) rest.removeIf(m -> m == i.mod || requirements(m, s.byId, s.active).contains(i.mod.packageId));
        List<ModSwitch.Offer> newer = newerOffers(items);
        // With the newer ones in place: also the mods that only needed one of those.
        List<ModList.Mod> also = new ArrayList<>(wanted);
        for (ModVersions.Item i : items) also.removeIf(m -> m == i.mod
                || i.newer == null && requirements(m, s.byId, s.active).contains(i.mod.packageId));
        Sheet sheet = otherVersionBase(s, items);
        if (!newer.isEmpty()) sheet.item(R.drawable.ic_pd_s_download, useNewerLabel(s, newer.size()), () -> doSwitch(s, newer, also));
        if (!rest.isEmpty()) sheet.item(R.drawable.ic_pd_s_check, c.getString(R.string.pd_mv_on_others), () -> turnOn.accept(rest));
        sheet.item(R.drawable.ic_pd_s_on, c.getString(R.string.pd_mv_on_anyway), () -> {
            keepOtherVersion(s, items);
            turnOn.accept(wanted);
        });
        sheet.cancelLabel(c.getString(R.string.pd_ms_not_now)).show();
        return true;
    }

    /** "Updated 3 mods · Undo", while the earlier versions are kept. */
    private void fillUpdateUndo(State s, int h) {
        int n = s.undoNames.size();
        String title = n == 1 ? c.getString(R.string.pd_mu_updated_one, s.undoNames.get(0))
                : c.getResources().getQuantityString(R.plurals.pd_mu_updated, n, String.valueOf(n));
        Runnable ask = () -> undoSheet(s);
        if (slimOffer) { slimRow(title, c.getString(R.string.pd_ms_undo), false, ask); return; }
        offerCard.addView(PdUi.text(c, title, 16, 700, PdUi.TEXT));
        TextView meta = PdUi.text(c, c.getString(R.string.pd_mu_undo_meta), 13, 400, PdUi.MUTED);
        meta.setPadding(0, PdUi.dp(c, 4), 0, 0);
        offerCard.addView(meta);
        TextView b = PdUi.fitOneLine(PdUi.ghostButton(c, c.getString(R.string.pd_ms_undo), v -> ask.run()));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, h);
        bl.topMargin = PdUi.dp(c, 14);
        offerCard.addView(b, bl);
        offerCard.setVisibility(View.VISIBLE);
    }

    private void updateMods(State s, List<ModList.Mod> mods) {
        GameInstance gi = host.instance();
        if (gi == null || !s.editable || mods.isEmpty()) return;
        if (WorkshopDownload.get().isRunning()) { host.say(c.getString(R.string.pd_mu_wait), Haptics.WARNING); return; }
        List<ModList.Mod> todo = new ArrayList<>(mods);
        DataGuard.check(host, -1, () -> {
            if (ModUpdater.update(host, gi, todo)) {
                Haptics.play(host, Haptics.SUCCESS);
                refresh();
            } else {
                host.say(c.getString(R.string.pd_mu_wait), Haptics.WARNING);
            }
        });
    }

    private void undoSheet(State s) {
        if (!s.editable || s.undoNames.isEmpty()) return;
        int n = s.undoNames.size();
        File dir = s.dir;
        Context app = c.getApplicationContext();
        new Sheet(host, c.getResources().getQuantityString(R.plurals.pd_mu_undo_title, n))
                .icon(R.drawable.ic_pd_s_restore, Sheet.TINT_AMBER)
                .message(String.join(", ", s.undoNames) + "\n\n" + c.getString(R.string.pd_mu_undo_sheet))
                .other(c.getString(R.string.pd_mu_keep), () -> new Thread(() -> {
                    ModUpdateUndo.clear(dir);
                    host.runOnUiThread(this::refresh);
                }, "rd-mod-update-keep").start())
                .confirm(c.getString(R.string.pd_ms_undo), false, () -> new Thread(() -> {
                    boolean ok = ModUpdater.undo(app, dir);
                    host.runOnUiThread(() -> {
                        host.say(c.getString(ok ? R.string.pd_mu_undone : R.string.pd_m_failed), ok ? Haptics.SUCCESS : Haptics.ERROR);
                        refresh();
                    });
                }, "rd-mod-update-undo").start())
                .show();
    }

    /** The mod menu's "Undo update": this mod alone goes back to its earlier version. */
    private void undoOne(State s, String oldFolder) {
        File dir = s.dir;
        Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean ok = ModUpdater.undoOne(app, dir, oldFolder);
            host.runOnUiThread(() -> {
                host.say(c.getString(ok ? R.string.pd_mu_undone_one : R.string.pd_m_failed), ok ? Haptics.SUCCESS : Haptics.ERROR);
                refresh();
            });
        }, "rd-mod-update-undo-one").start();
    }

    /** Portrait: the missing mods' names and the three ways out, in a sheet. */
    private void missingSheet(State s, Map<Long, String> get, boolean busy, List<MissingMods.Entry> look) {
        int n = s.missing.size();
        StringBuilder msg = new StringBuilder(c.getString(missingMeta(s)));
        if (n > 1) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < Math.min(n, MISSING_NAMES_SHEET); i++) names.add(missingName(s.missing.get(i)));
            String line = String.join(", ", names);
            if (n > MISSING_NAMES_SHEET) line = c.getString(R.string.pd_mm_more, line, n - MISSING_NAMES_SHEET);
            msg.append("\n\n").append(line);
        }
        if (busy) msg.append("\n\n").append(c.getString(R.string.pd_mm_downloading));
        Sheet sheet = new Sheet(host, missingTitle(s))
                .icon(R.drawable.ic_pd_warning, Sheet.TINT_AMBER)
                .message(msg);
        if (!busy && !get.isEmpty())
            sheet.item(R.drawable.ic_pd_s_download, downloadLabel(get.size(), n),
                    () -> downloadMissing(get));
        if (!look.isEmpty())
            sheet.item(R.drawable.ic_pd_search, findLabel(look.size(), n),
                    () -> findMissing(look));
        sheet.item(R.drawable.ic_pd_s_archive, c.getString(R.string.pd_m_add_file), this::addFromFile);
        sheet.danger(c.getResources().getQuantityString(R.plurals.pd_mm_remove, n), () -> removeMissing(s));
        sheet.cancelLabel(c.getString(R.string.pd_ms_not_now)).show();
    }

    /** "Download it" only when it is the one missing mod; one of several says "Download 1 mod". */
    private String downloadLabel(int k, int of) {
        return k == 1 && of > 1 ? c.getString(R.string.pd_mm_download_1) : c.getResources().getQuantityString(R.plurals.pd_mm_download, k, k);
    }

    private String findLabel(int k, int of) {
        return k == 1 && of > 1 ? c.getString(R.string.pd_mm_find_1) : c.getResources().getQuantityString(R.plurals.pd_mm_find, k, k);
    }

    // One mod goes by its name in a text of its own: Japanese, Korean, Chinese and Indonesian have no
    // singular, so their plural text would say "Harmony mods" for it.

    /** "Switched Harmony", "Switched 3 mods". */
    private String switchedLine(List<String> names) {
        int n = names.size();
        return n == 1 ? c.getString(R.string.pd_ms_switched_one, names.get(0))
                : c.getResources().getQuantityString(R.plurals.pd_ms_switched, n, String.valueOf(n));
    }

    /** "Harmony is on but not on this phone", "3 mods are on but not on this phone". */
    private String missingTitle(State s) {
        int n = s.missing.size();
        return n == 1 ? c.getString(R.string.pd_mm_title_one, missingName(s.missing.get(0)))
                : c.getResources().getQuantityString(R.plurals.pd_mm_title, n, String.valueOf(n));
    }

    private String missingName(MissingMods.Entry e) {
        return e.dlc ? c.getString(R.string.pd_mm_dlc, e.name) : e.name;
    }

    private void downloadMissing(Map<Long, String> get) {
        GameInstance gi = host.instance();
        if (gi == null || get.isEmpty()) return;
        WorkshopDownload.get().add(host, gi, get);
        Haptics.play(host, Haptics.SUCCESS);
        followDownload(0);
        refresh();
    }

    /** Each mod the saves gave no Workshop id: a tap searches the Workshop for its name. */
    private void findMissing(List<MissingMods.Entry> look) {
        GameInstance gi = host.instance();
        if (gi == null || look.isEmpty()) return;
        Sheet sheet = new Sheet(host, c.getResources().getQuantityString(R.plurals.pd_mm_find_title, look.size()))
                .icon(R.drawable.ic_pd_search, Sheet.TINT_AMBER)
                .message(c.getString(R.string.pd_mm_find_meta));
        for (MissingMods.Entry e : look)
            sheet.option(R.drawable.ic_pd_search, e.name, false, () -> WorkshopBrowser.openSearch(host, gi, e.name));
        sheet.cancelLabel(c.getString(R.string.pd_ms_not_now)).show();
    }

    private void removeMissing(State s) {
        if (!s.editable || s.order == null || s.missing.isEmpty()) return;
        int n = s.missing.size();
        List<String> keep = MissingMods.without(s.order, s.missing);
        new Thread(() -> {
            boolean ok = ModList.writeOrder(s.dir, keep);
            host.runOnUiThread(() -> {
                if (ok) host.say(c.getResources().getQuantityString(R.plurals.pd_mm_removed, n, n), Haptics.SUCCESS);
                else host.say(c.getString(R.string.pd_mm_failed), Haptics.ERROR);
                refresh();
            });
        }, "rd-mods-missing").start();
    }

    /** The question: each mod and its maintained version, each with its own switch. */
    private void askSwitch(State s, List<ModSwitch.Offer> offers) {
        if (!s.editable || offers.isEmpty()) return;
        List<ModSwitch.Offer> picked = new ArrayList<>(offers);
        LinearLayout rows = PdUi.group(c);
        for (ModSwitch.Offer o : offers) {
            MaterialSwitch sw = PdUi.toggle(c, true);
            sw.setOnCheckedChangeListener((b, on) -> { if (on) { if (!picked.contains(o)) picked.add(o); } else picked.remove(o); });
            String to = o.note.replacementName.isEmpty() ? o.mod.name : o.note.replacementName;
            LinearLayout row = PdUi.row(c, to, o.mod.name, sw);
            row.setOnClickListener(v -> sw.toggle());
            PdUi.addRow(rows, row);
        }
        int n = offers.size();
        new Sheet(host, c.getResources().getQuantityString(R.plurals.pd_ms_sheet_title, n))
                .icon(R.drawable.ic_pd_s_restore, Sheet.TINT_AMBER)
                .message(c.getString(R.string.pd_ms_sheet_meta))
                .content(rows)
                .cancelLabel(c.getString(R.string.pd_ms_not_now))
                .confirm(c.getString(R.string.pd_ms_switch), false, () -> doSwitch(s, picked))
                .show();
    }

    private void doSwitch(State s, List<ModSwitch.Offer> picked) { doSwitch(s, picked, Collections.emptyList()); }

    /** {@code also}: mods to turn on in the same step. */
    private void doSwitch(State s, List<ModSwitch.Offer> picked, List<ModList.Mod> also) {
        if (picked.isEmpty()) return;
        GameInstance gi = host.instance();
        if (gi == null) return;
        Context app = c.getApplicationContext();
        new Thread(() -> {
            Map<Long, String> needs = ModSwitch.needs(s.dir, picked);
            Map<Long, String> downloads = ModSwitch.apply(app, s.dir, picked);
            if (downloads != null && !downloads.isEmpty()) {
                needs.putAll(downloads);   // what a mod needs goes first
                downloads.clear();
                downloads.putAll(needs);
            }
            if (!also.isEmpty()) writeOn(app, s.dir, also);
            host.runOnUiThread(() -> {
                if (downloads == null) {
                    host.say(c.getString(R.string.pd_ms_failed), Haptics.ERROR);
                } else {
                    if (!downloads.isEmpty()) WorkshopDownload.get().add(host, gi, downloads);
                    Haptics.play(host, Haptics.SUCCESS);
                    followDownload(0);
                }
                refresh();
            });
        }, "rd-mod-switch").start();
    }

    /** A maintained version still downloading: its name, how far along, and a switch already on. */
    private View pendingRow(ModSwitch.Pending p) {
        MaterialSwitch sw = PdUi.toggle(c, true);
        sw.setEnabled(false);
        LinearLayout row = PdUi.row(c, p.name, pendingText(p), sw);
        if (row.getChildAt(0) instanceof LinearLayout) {
            LinearLayout words = (LinearLayout) row.getChildAt(0);
            if (words.getChildCount() > 1 && words.getChildAt(1) instanceof TextView) {
                TextView sub = (TextView) words.getChildAt(1);
                sub.setTextColor(PdUi.AMBER_TEXT);
                pendingSubs.put(p, sub);
            }
        }
        return row;
    }

    private String pendingText(ModSwitch.Pending p) {
        WorkshopDownload d = WorkshopDownload.get();
        if (d.installing()) return c.getString(R.string.pd_ms_installing);
        int percent = d.percentOf(p.workshopId);
        return percent < 0 ? c.getString(R.string.pd_ms_waiting) : c.getString(R.string.pd_ms_downloading, percent);
    }

    /** While the maintained versions download, their rows count up; the list catches up when they are in. */
    private void followDownload(int tick) {
        if (following && tick == 0) return;
        following = true;
        if (tick > 600 || folderBox == null) { following = false; return; }
        View anchor = folderBox;
        anchor.postDelayed(() -> {
            if (host.isFinishing() || anchor.getWindowToken() == null) { following = false; return; }
            if (WorkshopDownload.get().isRunning()) {
                for (Map.Entry<ModSwitch.Pending, TextView> e : pendingSubs.entrySet()) e.getValue().setText(pendingText(e.getKey()));
                if (updateLine != null && WorkshopDownload.get().updating()) updateLine.setText(updatingText());
                followDownload(tick + 1);
            } else {
                following = false;
                refresh();
            }
        }, 1000);
    }

    private void undo() {
        GameInstance gi = host.instance();
        if (gi == null) return;
        File dir = new File(gi.getGamePath());
        Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean ok = ModSwitch.undoLast(app, dir);
            host.runOnUiThread(() -> {
                host.say(c.getString(ok ? R.string.pd_ms_undone : R.string.pd_m_failed), ok ? Haptics.SUCCESS : Haptics.ERROR);
                refresh();
            });
        }, "rd-mod-unswitch").start();
    }

    private static boolean core(ModList.Mod m) {
        return MOBILE_UI.equalsIgnoreCase(m.packageId) || HARMONY.equalsIgnoreCase(m.packageId)
                || BundledMobileUiMod.isBundledCopy(m.folder);
    }

    /** "BUILT IN" / "YOUR MODS" with a small count at the end. */
    private LinearLayout sectionHead(String label, TextView countView) {
        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = PdUi.section(c, label);
        t.setPadding(PdUi.dp(c, 6), 0, 0, 0);
        countView.setPadding(PdUi.dp(c, 8), 0, PdUi.dp(c, 6), 0);
        head.addView(new StackRow(c, t, countView, true), new LinearLayout.LayoutParams(0, -2, 1f));
        head.setPadding(0, 0, 0, PdUi.dp(c, 8));
        return head;
    }

    /**
     * Built in, folded into one row (L14): "Mobile UI, Harmony · 7 of 7 extras on". Opened, Core
     * (no switch, or the real switches in Developer mode), then the Extras with theirs.
     */
    private void fillBuiltIn(State s, List<View> devCoreRows) {
        builtCard.removeAllViews();
        android.widget.ImageView chev = new android.widget.ImageView(c);
        chev.setImageResource(R.drawable.ic_pd_s_chevron);
        chev.setColorFilter(PdUi.FAINT);
        chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        chev.setLayoutParams(new LinearLayout.LayoutParams(PdUi.dp(c, 20), PdUi.dp(c, 20)));
        builtHead = PdUi.row(c, c.getString(R.string.pd_x_section), builtSub(s), chev);
        builtHead.setTag(chev);
        View name = builtHead.getChildAt(0) instanceof LinearLayout ? ((LinearLayout) builtHead.getChildAt(0)).getChildAt(0) : null;
        if (name instanceof TextView) ((TextView) name).setTypeface(PdUi.inter(c, 600));
        withIcon(builtHead, R.drawable.ic_pd_x_core_ui);
        builtHead.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
        builtHead.setOnClickListener(v -> {
            boolean open = !builtOpen();
            c.getSharedPreferences("rd_mods_page", Context.MODE_PRIVATE).edit().putBoolean(PREF_BUILT_OPEN, open).apply();
            showBuilt(open);
        });
        builtCard.addView(builtHead, new LinearLayout.LayoutParams(-1, -2));
        builtCard.addView(subLabel(c.getString(R.string.pd_x_core), true));
        if (!devCoreRows.isEmpty()) {
            boolean first = true;
            for (View r : devCoreRows) { addInCard(r, first); first = false; }
        } else {
            addInCard(coreRow(R.drawable.ic_pd_x_core_ui, R.string.pd_x_core_ui, R.string.pd_x_core_ui_sub,
                    R.string.pd_m_always_on), true);
            addInCard(coreRow(R.drawable.ic_pd_x_core_harmony, R.string.pd_x_core_harmony, R.string.pd_x_core_harmony_sub,
                    R.string.pd_m_needed_on), false);
        }
        builtCard.addView(subLabel(c.getString(R.string.pd_x_extras), true));
        boolean first = true;
        for (BuiltInExtras.Group g : BuiltInExtras.GROUPS) {
            addInCard(extraRow(s, g), first);
            first = false;
        }
        builtCount.setText(c.getString(R.string.pd_x_count, BuiltInExtras.onCount(s.active), BuiltInExtras.GROUPS.length));
        showBuilt(folderLayout ? PICK_BUILT.equals(landPick) : builtOpen());
    }

    private String builtSub(State s) {
        return c.getString(R.string.pd_mf_built_sub,
                c.getString(R.string.pd_x_count, BuiltInExtras.onCount(s.active), BuiltInExtras.GROUPS.length));
    }

    private boolean builtOpen() {
        return c.getSharedPreferences("rd_mods_page", Context.MODE_PRIVATE).getBoolean(PREF_BUILT_OPEN, false);
    }

    /** Opens or folds the Built in card (landscape with folders: always open when picked, no header). */
    private void showBuilt(boolean open) {
        if (builtHead == null) return;
        for (int i = 0; i < builtCard.getChildCount(); i++) {
            View v = builtCard.getChildAt(i);
            // With no header (landscape column), the line under it would sit alone on top.
            boolean headLine = i == 1 && folderLayout;
            if (v != builtHead) v.setVisibility(open && !headLine ? View.VISIBLE : View.GONE);
        }
        builtHead.setVisibility(folderLayout ? View.GONE : View.VISIBLE);
        if (builtHead.getTag() instanceof View) ((View) builtHead.getTag()).setRotation(open ? 180f : 0f);
        builtHead.setStateDescription(c.getString(open ? R.string.pd_mf_open : R.string.pd_mf_shut));
    }

    private TextView subLabel(String text, boolean divider) {
        TextView t = PdUi.text(c, text.toUpperCase(Locale.ROOT), 11, 700, PdUi.MUTED);
        t.setLetterSpacing(0.1f);
        t.setPadding(PdUi.dp(c, 16), PdUi.dp(c, divider ? 14 : 12), PdUi.dp(c, 16), PdUi.dp(c, 2));
        if (divider) {
            View d = new View(c);
            d.setBackgroundColor(PdUi.DIVIDER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, PdUi.dp(c, 1)));
            lp.setMarginStart(PdUi.dp(c, 16));
            lp.setMarginEnd(PdUi.dp(c, 16));
            lp.topMargin = PdUi.dp(c, 4);
            builtCard.addView(d, lp);
        }
        return t;
    }

    private void addInCard(View row, boolean first) {
        if (!first) {
            View d = new View(c);
            d.setBackgroundColor(PdUi.DIVIDER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, PdUi.dp(c, 1)));
            lp.setMarginStart(PdUi.dp(c, 66));
            lp.setMarginEnd(PdUi.dp(c, 16));
            builtCard.addView(d, lp);
        }
        if (row.getParent() != null) ((android.view.ViewGroup) row.getParent()).removeView(row);
        builtCard.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    /** A two-tone icon on a soft tile, put in front of a {@link PdUi#row}. */
    private void withIcon(LinearLayout row, int icon) {
        android.widget.ImageView iv = new android.widget.ImageView(c);
        iv.setImageResource(icon);
        iv.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        iv.setBackground(PdUi.rounded(0x12F3EFE6, 0, c, 12));
        iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int size = PdUi.dp(c, 38);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.setMarginEnd(PdUi.dp(c, 12));
        row.addView(iv, 0, lp);
    }

    private View coreRow(int icon, int name, int sub, int tapSays) {
        TextView badge = PdUi.badge(c, c.getString(R.string.pd_m_built_in), PdUi.AMBER_TEXT);
        boolean below = PdUi.bigText(c);
        LinearLayout row = PdUi.row(c, c.getString(name), c.getString(sub), below ? null : badge);
        if (below && row.getChildAt(0) instanceof LinearLayout) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.topMargin = PdUi.dp(c, 6);
            ((LinearLayout) row.getChildAt(0)).addView(badge, blp);
        }
        withIcon(row, icon);
        row.setOnClickListener(v -> host.say(c.getString(tapSays), Haptics.TAP));
        row.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
        return row;
    }

    private View extraRow(State s, BuiltInExtras.Group g) {
        String name = c.getString(g.name);
        String aside = BuiltInExtras.asideFor(g, s.active);
        MaterialSwitch sw = PdUi.toggle(c, aside == null && BuiltInExtras.on(g));
        sw.setContentDescription(name);
        LinearLayout row = PdUi.row(c, name, c.getString(g.credit), sw);
        if (aside != null) {
            // The real mod is on: ours steps aside. The switch shows off and can't be turned on meanwhile.
            sw.setEnabled(false);
            sw.setContentDescription(name + ", " + c.getString(R.string.pd_x_aside, aside));
            if (row.getChildAt(0) instanceof LinearLayout) {
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
                blp.topMargin = PdUi.dp(c, 6);
                ((LinearLayout) row.getChildAt(0)).addView(PdUi.badge(c, c.getString(R.string.pd_x_aside, aside), PdUi.AMBER_TEXT), blp);
            }
        }
        withIcon(row, g.icon);
        sw.setOnCheckedChangeListener((b, checked) -> {
            BuiltInExtras.set(g, checked);
            builtCount.setText(c.getString(R.string.pd_x_count, BuiltInExtras.onCount(s.active), BuiltInExtras.GROUPS.length));
            if (builtHead != null) PdUi.setSubtitle(builtHead, builtSub(s));
        });
        row.setOnClickListener(v -> showExtra(s, g, sw, aside));
        row.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
        return row;
    }

    /** What a group adds, with its switch. */
    private void showExtra(State s, BuiltInExtras.Group g, MaterialSwitch rowSwitch, String aside) {
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(PdUi.section(c, c.getString(R.string.pd_x_adds)));
        LinearLayout list = PdUi.group(c);
        for (String line : c.getResources().getStringArray(g.details)) {
            LinearLayout r = new LinearLayout(c);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(PdUi.dp(c, 46));
            r.setPadding(PdUi.dp(c, 16), PdUi.dp(c, 8), PdUi.dp(c, 16), PdUi.dp(c, 8));
            View dot = new View(c);
            dot.setBackground(PdUi.rounded(PdUi.AMBER, 0, c, 3));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(PdUi.dp(c, 6), PdUi.dp(c, 6));
            dlp.setMarginEnd(PdUi.dp(c, 12));
            r.addView(dot, dlp);
            r.addView(PdUi.text(c, line, 14, 400, PdUi.TEXT), new LinearLayout.LayoutParams(0, -2, 1f));
            PdUi.addRow(list, r);
        }
        body.addView(list, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout swCard = PdUi.group(c);
        MaterialSwitch sw = PdUi.toggle(c, rowSwitch.isChecked());
        sw.setEnabled(rowSwitch.isEnabled());
        sw.setContentDescription(c.getString(g.name));
        sw.setOnCheckedChangeListener((b, checked) -> rowSwitch.setChecked(checked));
        LinearLayout swRow = PdUi.row(c, c.getString(R.string.pd_x_on), null, sw);
        swRow.setOnClickListener(v -> { if (sw.isEnabled()) sw.toggle(); });
        PdUi.addRow(swCard, swRow);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = PdUi.dp(c, 14);
        body.addView(swCard, clp);
        if (g.asideNames.length > 0) {
            TextView note = PdUi.text(c, c.getString(R.string.pd_x_aside_note, aside != null ? aside : g.asideNames[0]), 12, 400, PdUi.MUTED);
            note.setPadding(PdUi.dp(c, 6), PdUi.dp(c, 10), PdUi.dp(c, 6), 0);
            body.addView(note);
        }
        new Sheet(host, c.getString(g.name))
                .icon(g.icon, Sheet.TINT_AMBER)
                .message(c.getString(g.fullCredit))
                .content(body)
                .cancelLabel(c.getString(R.string.pd_x_close))
                .show();
    }

    private View row(State s, ModList.Mod m, boolean active, Entry entry) {
        boolean builtIn = MOBILE_UI.equalsIgnoreCase(m.packageId) || BundledMobileUiMod.isBundledCopy(m.folder);
        // One rule for every row: who made it. On or off is the switch's job.
        String sub = m.author.isEmpty() ? null : c.getString(R.string.pd_m_by, m.author);

        LinearLayout end = new LinearLayout(c);
        end.setOrientation(LinearLayout.HORIZONTAL);
        end.setGravity(Gravity.CENTER_VERTICAL);
        // A large system font: the badge goes under the name (beside the switch it broke the name in two).
        boolean badgeBelow = builtIn && PdUi.bigText(c);
        if (builtIn && !badgeBelow) {
            TextView b = PdUi.badge(c, c.getString(R.string.pd_m_built_in), PdUi.AMBER_TEXT);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginEnd(PdUi.dp(c, 10));
            end.addView(b, lp);
        }
        // Rimverse Mobile and Harmony stay on for players; only Developer mode can switch them off.
        // (Off only when the launcher couldn't switch it on: then the switch still turns it on.)
        boolean locked = active && BundledMobileUiMod.lockedOn(m.packageId);
        MaterialSwitch sw = PdUi.toggle(c, active);
        // A locked switch is drawn as a normal ON switch (a disabled one reads as off); a tap on it
        // falls through to the row, which says why it stays on.
        sw.setEnabled(s.editable);
        if (locked) { sw.setClickable(false); sw.setFocusable(false); }
        // TalkBack reads the mod's name with the switch ("Camera+, switch, on"), not just "Switch, on".
        sw.setContentDescription(m.name);
        end.addView(sw);
        LinearLayout row = PdUi.row(c, m.name, sub, end);
        if (badgeBelow && row.getChildAt(0) instanceof LinearLayout) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.topMargin = PdUi.dp(c, 6);
            ((LinearLayout) row.getChildAt(0)).addView(PdUi.badge(c, c.getString(R.string.pd_m_built_in), PdUi.AMBER_TEXT), blp);
        }
        String ws = s.workshopIds.get(m.packageId);
        String vote = ws != null && PhoneVotes.switchedOn() ? s.votes.get(ws) : null;
        // One phone tag: from players' games, or our own check.
        boolean ours = s.notes != null && s.notes.tested(ws);
        Long vt = s.versionTimes.get(m.folder.getName());
        boolean since = ours && s.notes.updatedSince(ws, vt == null ? 0 : vt);
        String voteText = PhoneVotes.badge(c, vote, ours, since);
        ModNotes.Note note = s.notes == null ? null : s.notes.find(ws, m.packageId);
        String noteText = ModNotes.badge(c, note);
        int noteColor = ModNotes.color(note);
        // Made for another RimWorld: that says more than "No longer updated", and sits in its place.
        String fit = ModVersions.other(m, s.game, s.notes, s.votes)
                ? c.getString(R.string.pd_wb_made_for, ModVersions.newestOf(m.supportedVersions)) : null;
        if (fit != null && (note == null || note.abandoned())) { noteText = fit; noteColor = PdUi.WARN; fit = null; }
        if ((voteText != null || noteText != null) && row.getChildAt(0) instanceof LinearLayout) {
            // One line of small labels under the name: how it does on phones, then what Rimverse covers.
            LinearLayout badges = new LinearLayout(c);
            badges.setOrientation(LinearLayout.HORIZONTAL);
            if (voteText != null) badges.addView(PdUi.badge(c, voteText, PhoneVotes.color(vote, ours, since)));
            if (noteText != null) {
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, -2);
                if (voteText != null) nlp.setMarginStart(PdUi.dp(c, 6));
                badges.addView(PdUi.badge(c, noteText, noteColor), nlp);
            }
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-2, -2);
            vlp.topMargin = PdUi.dp(c, 6);
            ((LinearLayout) row.getChildAt(0)).addView(badges, vlp);
        }
        if (fit != null && row.getChildAt(0) instanceof LinearLayout) {
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-2, -2);
            vlp.topMargin = PdUi.dp(c, 6);
            ((LinearLayout) row.getChildAt(0)).addView(PdUi.badge(c, fit, PdUi.WARN), vlp);
        }
        // No longer updated, and a maintained version exists: one tap to switch just this mod.
        ModSwitch.Offer offer = null;
        for (ModSwitch.Offer o : s.offers) if (o.mod == m) offer = o;
        if (offer != null && row.getChildAt(0) instanceof LinearLayout) {
            List<ModSwitch.Offer> one = Collections.singletonList(offer);
            TextView found = PdUi.text(c, c.getString(R.string.pd_ms_found), 13, 600, PdUi.AMBER_TEXT);
            found.setMinHeight(PdUi.dp(c, 32));
            found.setGravity(Gravity.CENTER_VERTICAL);
            found.setOnClickListener(v -> askSwitch(s, one));
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, -2);
            flp.topMargin = PdUi.dp(c, 2);
            ((LinearLayout) row.getChildAt(0)).addView(found, flp);
        }
        // On, made for another RimWorld, and somebody published one for this version.
        for (ModVersions.Item i : s.otherVersion) if (i.mod == m && i.newer != null && row.getChildAt(0) instanceof LinearLayout) {
            TextView found = PdUi.text(c, c.getString(R.string.pd_mv_found, s.game), 13, 600, PdUi.AMBER_TEXT);
            found.setMinHeight(PdUi.dp(c, 32));
            found.setGravity(Gravity.CENTER_VERTICAL);
            found.setOnClickListener(v -> otherVersionSheet(s, Collections.singletonList(i)));
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, -2);
            flp.topMargin = PdUi.dp(c, 2);
            ((LinearLayout) row.getChildAt(0)).addView(found, flp);
        }
        // A newer Workshop version: one tap updates just this mod.
        if (row.getChildAt(0) instanceof LinearLayout && s.editable) {
            boolean outdated = false;
            for (ModList.Mod o : s.outdated) if (o.folder.equals(m.folder)) outdated = true;
            long wid = ModUpdates.workshopId(m.folder);
            boolean busy = s.updating && wid > 0 && WorkshopDownload.get().busyWith(wid);
            if (outdated || busy) {
                TextView up = PdUi.text(c, c.getString(busy ? R.string.pd_mu_row_updating : R.string.pd_mu_row_ready), 13, 600, PdUi.AMBER_TEXT);
                up.setMinHeight(PdUi.dp(c, 32));
                up.setGravity(Gravity.CENTER_VERTICAL);
                if (!busy) up.setOnClickListener(v -> updateMods(s, Collections.singletonList(m)));
                LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-2, -2);
                ulp.topMargin = PdUi.dp(c, 2);
                ((LinearLayout) row.getChildAt(0)).addView(up, ulp);
            }
        }
        // A mod that fights the touch UI stays off for players (Developer mode may still try it).
        boolean blocked = note != null && note.conflict() && !SettingsPage.devMode();
        boolean[] quiet = {false};
        sw.setOnCheckedChangeListener((b, checked) -> {
            if (checked && blocked) {
                b.setChecked(false);
                host.say(c.getString(R.string.pd_mn_stays_off, m.name), Haptics.WARNING);
                return;
            }
            if (quiet[0]) return;
            // Not made for this RimWorld: the switch goes back and the sheet asks first.
            if (checked && s.editable && askOtherVersion(s, Collections.singletonList(m), mods -> toggle(s, m, true))) {
                quiet[0] = true;
                b.setChecked(false);
                quiet[0] = false;
                return;
            }
            toggle(s, m, checked);
        });
        // Where the finger went down: a long-press lifts the row from there (L14 drag).
        row.setOnTouchListener((v, ev) -> {
            if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) { downX = ev.getRawX(); downY = ev.getRawY(); }
            return false;
        });
        if (entry != null && selecting) {
            // Ticking mods: a round tick in front, the switch steps aside, a tap ticks.
            sw.setVisibility(View.GONE);
            android.widget.ImageView mark = new android.widget.ImageView(c);
            entry.mark = mark;
            markLook(mark, picked.contains(m.packageId));
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(PdUi.dp(c, 24), PdUi.dp(c, 24));
            ml.setMarginEnd(PdUi.dp(c, 14));
            row.addView(mark, 0, ml);
            TouchHaptics.kind(row, TouchHaptics.NONE);
            row.setOnClickListener(v -> {
                boolean now = !picked.contains(m.packageId);
                if (now) picked.add(m.packageId); else picked.remove(m.packageId);
                Haptics.play(v, Haptics.SELECT);
                markLook(mark, now);
                row.setSelected(now);
                selectChrome(true);
            });
            row.setSelected(picked.contains(m.packageId));
            row.setOnLongClickListener(null);
            row.setLongClickable(false);
        } else {
            // Hold: with folders, lift the row to drop it on one; let go where it was for the menu
            // (Update / Undo update / Workshop page / Move / Select / Remove; Lanney, Dec 19: keep it).
            row.setOnLongClickListener(v -> {
                if (entry != null && s.editable && !folders.isEmpty() && startDrag(v, s, m)) return true;
                Haptics.play(v, Haptics.LONG_PRESS);
                showActions(v, s, m);
                return true;
            });
            row.setOnClickListener(v -> {
                if (locked) host.say(c.getString(MOBILE_UI.equalsIgnoreCase(m.packageId) ? R.string.pd_m_always_on : R.string.pd_m_needed_on), Haptics.TAP);
                else if (s.editable) sw.toggle();
            });
        }
        row.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
        return row;
    }

    /** Switch one mod; one switched on brings what it needs, then the order sorts itself. */
    private void toggle(State s, ModList.Mod m, boolean on) {
        if (!s.editable) return;
        Context app = c.getApplicationContext();
        write(dir -> {
            List<String> order = ModList.activeOrder(dir);
            if (order == null) return false;
            order.remove(m.packageId);
            if (on) {
                order.add(m.packageId);
                for (String dep : requirements(m, s.byId, order)) if (!order.contains(dep)) order.add(dep);
            }
            return ModList.writeOrder(dir, sorted(app, dir, order, s.byId));
        }, null);
    }

    interface Work { boolean run(File dir); }

    /**
     * One change to the list, off the main thread and after every earlier one, with the player's own list back in
     * place (a test game has it aside). The page then shows what is there now; {@code done} runs if it worked.
     */
    void write(Work work, Runnable done) {
        GameInstance gi = host.instance();
        if (gi == null) return;
        Context app = c.getApplicationContext();
        int mine = ASKED.incrementAndGet();
        WRITES.execute(() -> {
            boolean running = InstanceShortcuts.isGameRunning(app), ok = false;
            if (!running) {
                CrashWatch.restoreMods(gi);
                ok = work.run(new File(gi.getGamePath()));
            }
            boolean worked = ok;
            // Several switches in a row: the last one shows them all, or a switch would jump back for a moment.
            State next = ASKED.get() == mine ? load(app, gi) : null;
            host.runOnUiThread(() -> {
                if (host.isFinishing()) return;
                if (next != null && ASKED.get() == mine) fill(next);
                if (running) host.say(c.getString(R.string.pd_m_running), Haptics.WARNING);
                else if (!worked) host.say(c.getString(R.string.pd_m_failed), Haptics.ERROR);
                else if (done != null) done.run();
            });
        });
    }

    /** After every change asked for so far, off the main thread; the page stays as it is. */
    void later(java.util.function.Consumer<GameInstance> work) {
        GameInstance gi = host.instance();
        if (gi != null) WRITES.execute(() -> work.accept(gi));
    }

    /** By the rules, or exactly as in the mod preset that is on when these are its mods again (a switch flipped back). */
    private static List<String> sorted(Context app, File dir, List<String> order, Map<String, ModList.Mod> byId) {
        Map<String, CommunityRules.Rule> rules = CommunityRules.load(app);
        List<String> sorted = ModSorter.sort(order, byId, rules).order, own = ModPresets.load(dir).again(sorted);
        return own == sorted || !ModSorter.sort(own, byId, rules).movers.isEmpty() ? sorted : own;
    }

    /** The installed mods this one needs, and what they need in turn. */
    private static List<String> requirements(ModList.Mod m, Map<String, ModList.Mod> byId, java.util.Collection<String> on) {
        List<String> out = new ArrayList<>();
        List<ModList.Mod> todo = new ArrayList<>();
        todo.add(m);
        while (!todo.isEmpty()) {
            ModList.Mod cur = todo.remove(0);
            for (ModList.Dependency d : cur.dependencies) {
                String id = d.among(on) != null ? d.among(on) : d.among(byId.keySet());
                ModList.Mod dep = byId.get(id);
                if (dep == null || out.contains(id) || dep.official) continue;
                out.add(id);
                todo.add(dep);
            }
        }
        return out;
    }

    private void setStatus(State s) {
        String text;
        boolean good, order = false;
        int on = 0;
        for (ModList.Mod m : s.mods) if (s.active.contains(m.packageId)) on++;
        if (s.running) {
            text = c.getString(R.string.pd_m_running);
            good = false;
        } else if (on == 0) {
            text = c.getString(R.string.pd_m_none_on);
            good = false;
        } else if (s.sorted != null && !s.sorted.missing.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (ModList.Dependency d : s.sorted.missing) names.add(d.displayName.isEmpty() ? d.packageId : d.displayName);
            text = c.getString(R.string.pd_m_missing, String.join(", ", names));
            good = false;
        } else if (s.sorted != null && !s.sorted.incompatible.isEmpty()) {
            text = c.getString(R.string.pd_m_incompatible, s.sorted.incompatible.get(0));
            good = false;
        } else if (s.sorted != null && !s.sorted.movers.isEmpty()) {
            // The game's own mod screen, a save's mods or newer rules: the list isn't in the order the rules ask for.
            int n = s.sorted.movers.size();
            text = c.getResources().getQuantityString(R.plurals.pd_lo_out, n, n);
            good = false;
            order = true;
        } else {
            text = c.getResources().getQuantityString(R.plurals.pd_m_sorted_n, on, on);
            good = true;
            order = s.sorted != null;
        }
        // Rebuilt rather than edited: the leading mark changes between a check and a dot.
        LinearLayout fresh = PdUi.status(c, text, good);
        // A large system font: the line under the list grows no further than 1.3 times, so the list keeps its room.
        if (PdUi.portrait(c)) PdUi.capScale(fresh.findViewWithTag("status"), 13, 1.3f);
        status.removeAllViews();
        while (fresh.getChildCount() > 0) {
            View v = fresh.getChildAt(0);
            fresh.removeViewAt(0);
            status.addView(v);
        }
        if (order) {
            TextView chev = PdUi.text(c, "›", 18, 400, PdUi.FAINT);
            chev.setPadding(PdUi.dp(c, 8), 0, PdUi.dp(c, 2), PdUi.dp(c, 2));
            chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            status.addView(chev);
            status.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 12));
            status.setOnClickListener(v -> showOrder());
        } else {
            status.setBackground(null);
            status.setOnClickListener(null);
        }
        status.setClickable(order);
        status.setVisibility(View.VISIBLE);
    }

    /** The mods in load order, each with the rule that puts it there. */
    private void showOrder() {
        State s = last;
        if (s == null || s.sorted == null) return;
        LoadOrderSheet.show(host, s.sorted, s.byId, s.editable ? () -> sortNow(s) : null);
    }

    /** Sorts the list as it stands now, with a way back. */
    private void sortNow(State s) {
        Context app = c.getApplicationContext();
        List<String> before = new ArrayList<>();
        write(dir -> {
            List<String> order = ModList.activeOrder(dir);
            if (order == null) return false;
            before.addAll(order);
            return ModList.writeOrder(dir, ModSorter.sort(order, s.byId, CommunityRules.load(app)).order);
        }, () -> showUndo(c.getString(R.string.pd_lo_done), () -> putOrderBack(before), null));
    }

    private void showActions(View anchor, State s, ModList.Mod m) {
        long wid = ModUpdates.workshopId(m.folder);
        ModNotes.Note note = s.notes == null ? null : s.notes.find(s.workshopIds.get(m.packageId), m.packageId);
        // The launcher's own copies (Mobile UI, the Harmony it needs) would only come back on Play.
        boolean removable = m.canDelete() && s.editable && !BundledMobileUiMod.isBundledCopy(m.folder);
        // Its own update, and Undo while the earlier version is kept (Lanney, Dec 19).
        boolean outdated = false;
        for (ModList.Mod o : s.outdated) if (o.folder.equals(m.folder)) outdated = true;
        boolean busy = s.updating && wid > 0 && WorkshopDownload.get().busyWith(wid);
        String undoFolder = s.editable ? ModUpdateUndo.oldFolderFor(s.dir, m.folder.getName()) : null;
        boolean mine = s.editable && !core(m);
        if (wid <= 0 && !removable && note == null && undoFolder == null && !mine) return;
        Sheet sheet = new Sheet(host, m.name);
        if (note != null && !note.note.isEmpty()) sheet.message(note.note);
        if (outdated && !busy && s.editable) sheet.item(R.drawable.ic_pd_s_download, c.getString(R.string.pd_mu_menu_update),
                () -> updateMods(s, Collections.singletonList(m)));
        if (undoFolder != null && !busy) sheet.item(R.drawable.ic_pd_s_restore, c.getString(R.string.pd_mu_menu_undo),
                () -> undoOne(s, undoFolder));
        // Folders (L14): this one to a folder, or start ticking with it.
        if (mine) sheet.item(R.drawable.ic_pd_s_folder_move, c.getString(R.string.pd_mf_move_menu),
                () -> moveSheet(Collections.singletonList(m.packageId)));
        if (mine) sheet.item(R.drawable.ic_pd_s_on, c.getString(R.string.pd_mf_select), () -> enterSelect(m.packageId));
        if (wid > 0) sheet.item(R.drawable.ic_pd_s_link, c.getString(R.string.pd_m_workshop_page),
                () -> host.openWorkshop("https://steamcommunity.com/sharedfiles/filedetails/?id=" + wid));
        String ws = wid > 0 ? String.valueOf(wid) : null;
        if (LooksWrong.offered(ws)) {
            boolean wrong = !LooksWrong.told(ws);
            sheet.item(R.drawable.ic_pd_s_flag, c.getString(LooksWrong.text(!wrong)), () -> {
                LooksWrong.tell(c, host.instance(), ws, wrong);
                host.say(c.getString(LooksWrong.answer(wrong)), Haptics.SUCCESS);
                refresh();   // the tag goes, or comes back
            });
        }
        if (removable) sheet.danger(c.getString(R.string.pd_m_remove), () -> new Sheet(host, c.getString(R.string.pd_m_remove_title, m.name)).icon(R.drawable.ic_pd_s_trash, Sheet.TINT_WARN)
                .message(c.getString(R.string.pd_m_remove_meta))
                .confirm(c.getString(R.string.pd_m_remove), true, () -> new Thread(() -> {
                    boolean ok = ModList.delete(s.dir, m);
                    host.runOnUiThread(() -> {
                        if (!ok) host.say(c.getString(R.string.pd_m_failed), Haptics.ERROR);
                        refresh();
                    });
                }, "rd-mod-remove").start())
                .show());
        sheet.show();
    }

    // ---- selecting several mods (L14) ----

    /** The round tick: cream with a dark tick when picked, an empty ring when not. */
    private void markLook(android.widget.ImageView mark, boolean on) {
        mark.setImageResource(on ? R.drawable.ic_pd_s_check : 0);
        mark.setColorFilter(PdUi.ON_PRIMARY);
        int pad = PdUi.dp(c, 4);
        mark.setPadding(pad, pad, pad, pad);
        mark.setBackground(on ? PdUi.rounded(0xFFF3EFE6, 0, c, 12) : PdUi.rounded(0, 0x59F4F1EA, c, 12));
    }

    private void enterSelect(String first) {
        if (last == null || !last.editable) return;
        selecting = true;
        picked.clear();
        if (first != null) picked.add(first);
        fill(last);
    }

    private void exitSelect() {
        if (!selecting) return;
        selecting = false;
        picked.clear();
        if (last != null) fill(last); else selectChrome(false);
    }

    /** Title, header buttons and the action bar for ticking (or back to normal). */
    private void selectChrome(boolean on) {
        if (count == null) return;
        if (on) count.setText(c.getString(R.string.pd_mf_selected, picked.size()));
        boolean canSelect = last != null && last.editable && !entries.isEmpty();
        if (folderLayout) {
            // Landscape with the folder column: Select is in the header, so Cancel is there too, in its
            // place ("…" only hides, so Cancel ends where Select's right edge was).
            cancelButton.setVisibility(on ? View.VISIBLE : View.GONE);
            moreButton.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
            selectButton.setVisibility(!canSelect || on ? View.GONE : View.VISIBLE);
        } else {
            // Cancel (and with no folders "Select all") in the Your mods line, where Select was.
            cancelButton.setVisibility(View.GONE);
            moreButton.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
            selectButton.setVisibility(!canSelect ? View.GONE : on ? View.GONE : View.VISIBLE);
            if (rowCancel != null) rowCancel.setVisibility(on && canSelect ? View.VISIBLE : View.GONE);
            boolean rowAll = on && rowAllSlot != null && rowAllSlot.getChildCount() > 0;
            if (rowAllSlot != null) {
                rowAllSlot.setVisibility(rowAll ? View.VISIBLE : View.GONE);
                if (!on) rowAllSlot.removeAllViews();
            }
            // The "17 on" count makes room for Select all and Cancel.
            if (yourCount != null) yourCount.setVisibility(on ? View.GONE : View.VISIBLE);
        }
        if (landBar != null) {
            landBar.setVisibility(on ? View.VISIBLE : View.GONE);
            if (addBar != null) addBar.setVisibility(on ? View.GONE : View.VISIBLE);
            barEnabled(landBar);
        } else {
            View nav = host.findViewById(R.id.pd_nav);
            android.widget.FrameLayout content = host.findViewById(R.id.pd_content);
            if (on && portBar == null && content != null) {
                portBar = selectActions();
                android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
                lp.setMarginStart(PdUi.dp(c, 20));
                lp.setMarginEnd(PdUi.dp(c, 20));
                lp.bottomMargin = PdUi.dp(c, 18);
                content.addView(portBar, lp);
                portBar.setAlpha(0f);
                portBar.setTranslationY(PdUi.dp(c, 12));
                portBar.animate().alpha(1f).translationY(0).setDuration(Motion.ms(c, 180)).setInterpolator(Motion.GLIDE).start();
                if (nav != null) nav.animate().alpha(0f).setDuration(Motion.ms(c, 120)).withEndAction(() -> nav.setVisibility(View.INVISIBLE)).start();
            } else if (!on && portBar != null) {
                View bar = portBar;
                portBar = null;
                bar.animate().alpha(0f).setDuration(Motion.ms(c, 120)).withEndAction(() -> {
                    if (bar.getParent() != null) ((android.view.ViewGroup) bar.getParent()).removeView(bar);
                }).start();
                if (nav != null) {
                    nav.animate().cancel();
                    nav.setVisibility(View.VISIBLE);
                    nav.animate().alpha(1f).setDuration(Motion.ms(c, 180)).start();
                }
            }
            if (portBar != null) barEnabled(portBar);
        }
    }

    /** Move, Turn on, Turn off, Delete: an icon over its word, in a glass bar like the tab bar (two rows for long words). */
    private ActionGrid selectActions() {
        ActionGrid bar = new ActionGrid(c);
        bar.setPadding(PdUi.dp(c, 6), PdUi.dp(c, 6), PdUi.dp(c, 6), PdUi.dp(c, 6));
        bar.setBackground(PdUi.card(c));
        bar.setClickable(true);   // taps between buttons don't reach the list under it
        barButton(bar, R.drawable.ic_pd_s_folder_move, R.string.pd_mf_move, PdUi.TEXT, () -> moveSheet(new ArrayList<>(picked)));
        barButton(bar, R.drawable.ic_pd_s_on, R.string.pd_mf_turn_on, PdUi.TEXT, () -> { setMany(pickedMods(), true); exitSelect(); });
        barButton(bar, R.drawable.ic_pd_s_power, R.string.pd_mf_turn_off, PdUi.TEXT, () -> { setMany(pickedMods(), false); exitSelect(); });
        barButton(bar, R.drawable.ic_pd_s_trash, R.string.pd_mf_delete, PdUi.WARN, () -> deleteMany(pickedMods()));
        return bar;
    }

    private void barButton(ActionGrid bar, int icon, int label, int ink, Runnable action) {
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setMinimumHeight(PdUi.dp(c, 56));
        b.setPadding(PdUi.dp(c, 2), PdUi.dp(c, 6), PdUi.dp(c, 2), PdUi.dp(c, 6));
        android.widget.ImageView iv = new android.widget.ImageView(c);
        iv.setImageResource(icon);
        iv.setColorFilter(ink);
        iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        b.addView(iv, new LinearLayout.LayoutParams(PdUi.dp(c, 22), PdUi.dp(c, 22)));
        TextView t = PdUi.oneLine(PdUi.text(c, c.getString(label), 12, 600, ink));
        PdUi.capScale(t, 12, 1.3f);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.topMargin = PdUi.dp(c, 4);
        b.addView(t, tl);
        b.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 16));
        b.setClickable(true);
        b.setFocusable(true);
        b.setContentDescription(c.getString(label));
        b.setOnClickListener(v -> {
            if (picked.isEmpty()) { host.say(c.getString(R.string.pd_mf_pick_some), Haptics.WARNING); return; }
            action.run();
        });
        bar.addView(b);
    }

    private void barEnabled(ActionGrid bar) {
        for (int i = 0; i < bar.getChildCount(); i++) bar.getChildAt(i).setAlpha(picked.isEmpty() ? 0.4f : 1f);
    }

    private List<ModList.Mod> pickedMods() {
        List<ModList.Mod> out = new ArrayList<>();
        for (Entry e : entries) if (e.mod != null && picked.contains(e.mod.packageId)) out.add(e.mod);
        return out;
    }

    /** Turns several mods on (with what they need) or off at once; many off at once offers Undo. */
    private void setMany(List<ModList.Mod> mods, boolean on) { setMany(mods, on, true); }

    /** Turns {@code mods} on beside a switch, off the main thread. */
    static boolean writeOn(Context app, File dir, List<ModList.Mod> mods) {
        List<String> order = ModList.activeOrder(dir);
        if (order == null) return false;
        Map<String, ModList.Mod> byId = ModList.byId(ModList.installed(dir));
        for (ModList.Mod m : mods) {
            if (!order.contains(m.packageId)) order.add(m.packageId);
            for (String dep : requirements(m, byId, order)) if (!order.contains(dep)) order.add(dep);
        }
        return ModList.writeOrder(dir, sorted(app, dir, order, byId));
    }

    /** {@code ask}: say first which of them aren't made for this RimWorld (ModVersions). */
    private void setMany(List<ModList.Mod> mods, boolean on, boolean ask) {
        State s = last;
        if (s == null || !s.editable || mods.isEmpty()) return;
        List<ModList.Mod> todo = new ArrayList<>();
        for (ModList.Mod m : mods) {
            ModNotes.Note note = s.notes == null ? null : s.notes.find(s.workshopIds.get(m.packageId), m.packageId);
            // A mod that fights the touch UI stays off for players, in a folder too.
            if (on && note != null && note.conflict() && !SettingsPage.devMode()) {
                host.say(c.getString(R.string.pd_mn_stays_off, m.name), Haptics.WARNING);
                continue;
            }
            if (!core(m)) todo.add(m);
        }
        if (todo.isEmpty()) { fill(s); return; }
        // The switches show what is really on while the sheet asks.
        if (on && ask && askOtherVersion(s, todo, picked -> setMany(picked, true, false))) { fill(s); return; }
        Context app = c.getApplicationContext();
        List<String> before = new ArrayList<>();
        int[] changed = new int[1];
        write(dir -> {
            List<String> order = ModList.activeOrder(dir);
            if (order == null) return false;
            before.addAll(order);
            for (ModList.Mod m : todo) {
                if (on) {
                    if (!order.contains(m.packageId)) { order.add(m.packageId); changed[0]++; }
                    for (String dep : requirements(m, s.byId, order)) if (!order.contains(dep)) order.add(dep);
                } else if (order.removeAll(Collections.singleton(m.packageId))) changed[0]++;
            }
            return ModList.writeOrder(dir, sorted(app, dir, order, s.byId));
        }, () -> {
            int n = changed[0];
            if (!on && n >= 2) showUndo(c.getResources().getQuantityString(R.plurals.pd_mf_turned_off, n, n), () -> putOrderBack(before), null);
        });
    }

    private void putOrderBack(List<String> order) { write(dir -> ModList.writeOrder(dir, order), null); }

    /** Asks once, with the names; the mods leave the list at once and their files go when Undo fades. */
    private void deleteMany(List<ModList.Mod> mods) {
        State s = last;
        if (s == null || !s.editable) return;
        List<ModList.Mod> gone = new ArrayList<>();
        for (ModList.Mod m : mods) if (m.canDelete() && !core(m) && !BundledMobileUiMod.isBundledCopy(m.folder)) gone.add(m);
        if (gone.isEmpty()) return;
        int n = gone.size();
        LinearLayout names = new LinearLayout(c);
        names.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < Math.min(n, 8); i++) {
            ModList.Mod m = gone.get(i);
            LinearLayout r = new LinearLayout(c);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            TextView chipView = PdUi.text(c, initials(m.name), 8, 700, PdUi.TEXT);
            chipView.setGravity(Gravity.CENTER);
            chipView.setBackground(PdUi.rounded(initialsColor(m.name.toLowerCase(Locale.ROOT)), 0, c, 6));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(PdUi.dp(c, 22), PdUi.dp(c, 22));
            cl.setMarginEnd(PdUi.dp(c, 10));
            r.addView(chipView, cl);
            TextView t = PdUi.text(c, m.name, 15, 500, PdUi.TEXT);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
            rl.topMargin = PdUi.dp(c, i == 0 ? 0 : 8);
            names.addView(r, rl);
        }
        if (n > 8) {
            TextView more = PdUi.text(c, "+" + (n - 8), 13, 600, PdUi.MUTED);
            more.setPadding(PdUi.dp(c, 32), PdUi.dp(c, 8), 0, 0);
            names.addView(more);
        }
        TextView meta = PdUi.text(c, c.getResources().getQuantityString(R.plurals.pd_mf_delete_meta, n), 13, 400, PdUi.MUTED);
        meta.setLineSpacing(PdUi.dp(c, 2), 1f);
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
        ml.topMargin = PdUi.dp(c, 14);
        names.addView(meta, ml);
        names.setPadding(PdUi.dp(c, 4), 0, PdUi.dp(c, 4), 0);
        new Sheet(host, c.getResources().getQuantityString(R.plurals.pd_mf_delete_title, n, n))
                .icon(R.drawable.ic_pd_s_trash, Sheet.TINT_WARN)
                .content(names)
                .cancelLabel(c.getString(R.string.pd_mf_keep))
                .confirm(c.getString(R.string.pd_mf_delete), true, () -> deleteNow(s, gone))
                .show();
    }

    private void deleteNow(State s, List<ModList.Mod> gone) {
        List<String> ids = new ArrayList<>();
        for (ModList.Mod m : gone) ids.add(m.packageId);
        hidden.addAll(ids);
        selecting = false;
        picked.clear();
        fill(s);
        Context app = c.getApplicationContext();
        File dir = s.dir;
        // Off at once (Play right after must not load them); the files wait for the Undo to fade.
        List<String> before = s.order == null ? null : new ArrayList<>(s.order);
        WRITES.execute(() -> {
            List<String> order = ModList.activeOrder(dir);
            if (order != null) {
                order.removeAll(ids);
                ModList.writeOrder(dir, order);
            }
            GameInstance gi = host.instance();
            State next = gi == null ? null : load(app, gi);
            host.runOnUiThread(() -> { if (next != null && !host.isFinishing()) fill(next); });
        });
        int n = gone.size();
        showUndo(c.getResources().getQuantityString(R.plurals.pd_mf_deleted, n, n), () -> {
            hidden.removeAll(ids);
            if (before != null) putOrderBack(before);
            else refresh();
        }, () -> WRITES.execute(() -> {
            boolean ok = true;
            for (ModList.Mod m : gone) ok &= ModList.delete(dir, m);
            boolean all = ok;
            host.runOnUiThread(() -> {
                hidden.removeAll(ids);
                if (!all && !host.isFinishing()) host.say(c.getString(R.string.pd_m_failed), Haptics.ERROR);
                if (frame != null && frame.isAttachedToWindow()) refresh();
            });
        }));
    }

    // ---- Undo (L14) ----

    private static final class Undo {
        View view;
        Runnable back, commit;
        boolean done;
    }

    private Undo undo;

    /** "2 mods deleted · Undo" for 8 seconds; then {@code commit} runs (or at once when the page goes). */
    void showUndo(CharSequence text, Runnable back, Runnable commit) {
        finishUndo();
        android.widget.FrameLayout content = host.findViewById(R.id.pd_content);
        if (content == null) { if (commit != null) commit.run(); return; }
        Undo u = new Undo();
        u.back = back;
        u.commit = commit;
        Glass pill = new Glass(host, 24);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setMinimumHeight(PdUi.dp(c, 52));
        pill.setPadding(PdUi.dp(c, 18), PdUi.dp(c, 6), PdUi.dp(c, 6), PdUi.dp(c, 6));
        pill.setElevation(PdUi.dp(c, 12));
        pill.setClickable(true);
        TextView t = PdUi.text(c, text, 14, 600, PdUi.TEXT);
        pill.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView b = PdUi.oneLine(PdUi.text(c, "↶  " + c.getString(R.string.pd_mf_undo), 14, 700, PdUi.ON_PRIMARY));
        b.setGravity(Gravity.CENTER);
        b.setPadding(PdUi.dp(c, 16), 0, PdUi.dp(c, 16), 0);
        b.setBackground(PdUi.pressable(c, PdUi.rounded(0xFFF3EFE6, 0, c, PdUi.BUTTON_RADIUS), PdUi.BUTTON_RADIUS));
        b.setClickable(true);
        b.setOnClickListener(v -> { Haptics.play(v, Haptics.CONFIRM); finish(u, true); });
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, PdUi.dp(c, 40));
        bl.setMarginStart(PdUi.dp(c, 12));
        pill.addView(b, bl);
        pill.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        boolean port = PdUi.portrait(c);
        int screen = c.getResources().getDisplayMetrics().widthPixels;
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                Math.min(screen - PdUi.dp(c, 40), PdUi.dp(c, 440)), -2,
                (port ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL);
        // Portrait: just above Browse / Paste link (never over them); landscape: top centre, clear of the title.
        if (port) lp.bottomMargin = aboveAddBar(content); else lp.topMargin = PdUi.dp(c, 18);
        content.addView(pill, lp);
        u.view = pill;
        pill.setAlpha(0f);
        pill.setTranslationY(PdUi.dp(c, port ? 10 : -10));
        pill.animate().alpha(1f).translationY(0).setDuration(Motion.ms(c, 200)).setInterpolator(Motion.GLIDE).start();
        undo = u;
        pill.postDelayed(() -> finish(u, false), UNDO_MS);
    }

    private int aboveAddBar(android.widget.FrameLayout content) {
        int fallback = PdUi.dp(c, 96);
        View bar = portAdd;
        if (bar == null || !bar.isAttachedToWindow() || bar.getVisibility() != View.VISIBLE || content.getHeight() == 0) return fallback;
        int[] b = new int[2], f = new int[2];
        bar.getLocationInWindow(b);
        content.getLocationInWindow(f);
        int fromBottom = content.getHeight() - (b[1] - f[1]) + PdUi.dp(c, 10);
        return fromBottom > 0 && fromBottom < content.getHeight() / 2 ? fromBottom : fallback;
    }

    private void finish(Undo u, boolean takeBack) {
        if (u.done) return;
        u.done = true;
        if (undo == u) undo = null;
        View v = u.view;
        if (v != null) v.animate().alpha(0f).setDuration(Motion.ms(c, 160)).withEndAction(() -> {
            if (v.getParent() != null) ((android.view.ViewGroup) v.getParent()).removeView(v);
        }).start();
        if (takeBack) { if (u.back != null) u.back.run(); }
        else if (u.commit != null) u.commit.run();
    }

    private void finishUndo() {
        if (undo != null) finish(undo, false);
    }

    // ---- folders: move, name, colour, remove (L14) ----

    private void saveFolders() {
        GameInstance gi = host.instance();
        if (gi == null) return;
        if (!folders.save(new File(gi.getGamePath()))) host.say(c.getString(R.string.pd_m_failed), Haptics.ERROR);
    }

    /** After a folder comes or goes: landscape swaps between the plain page and the folder column. */
    private void foldersChanged() {
        saveFolders();
        boolean wantColumn = !PdUi.portrait(c) && !folders.isEmpty();
        if (wantColumn != folderLayout && frame != null) {
            filter = "";
            frame.removeAllViews();
            frame.addView(buildInner(), new FrameLayout.LayoutParams(-1, -1));
            if (last != null) fill(last); else refresh();
        } else if (last != null) fill(last);
    }

    /** "Move 2 mods to": the folders with their counts, Not in a folder, and New folder. */
    private void moveSheet(List<String> ids) {
        if (ids.isEmpty()) return;
        String same = null;
        boolean one = true;
        for (String id : ids) {
            ModFolders.Folder f = folders.folderOf(id);
            String fid = f == null ? "" : f.id;
            if (same == null) same = fid; else if (!same.equals(fid)) one = false;
        }
        String now = one ? same : null;
        int n = ids.size();
        Sheet sheet = new Sheet(host, c.getResources().getQuantityString(R.plurals.pd_mf_move_title, n, n));
        for (ModFolders.Folder f : folders.folders()) {
            String label = f.name + "  ·  " + c.getResources().getQuantityString(R.plurals.pd_mf_mods, in(f.id).size(), in(f.id).size());
            if (f.id.equals(now)) continue;   // where they already are
            sheet.item(R.drawable.ic_pd_s_folder, label, () -> moveTo(ids, f.id));
        }
        if (!folders.isEmpty() && !"".equals(now)) sheet.item(R.drawable.ic_pd_s_folder, c.getString(R.string.pd_mf_not_in_folder), () -> moveTo(ids, null));
        sheet.item(R.drawable.ic_pd_plus, c.getString(R.string.pd_mf_new_folder),
                () -> folderName(null, name -> { ModFolders.Folder f = folders.add(name); moveTo(ids, f.id); }));
        sheet.show();
    }

    private void moveTo(List<String> ids, String folderId) {
        folders.move(ids, folderId);
        ModFolders.Folder f = folders.find(folderId);
        if (f != null) { f.open = true; if (folderLayout) landPick = f.id; }
        selecting = false;
        picked.clear();
        foldersChanged();
        Haptics.play(host, Haptics.SUCCESS);
        host.say(c.getString(R.string.pd_mf_moved, f == null ? c.getString(R.string.pd_mf_not_in_folder) : f.name), -1);
    }

    interface Named { void name(String name); }

    /** A name for a new folder, or a new name for one. */
    private void folderName(ModFolders.Folder f, Named done) {
        nameSheet(new Sheet(host, c.getString(f == null ? R.string.pd_mf_new_folder : R.string.pd_mf_rename))
                .icon(R.drawable.ic_pd_s_folder, Sheet.TINT_AMBER), R.string.pd_mf_name_hint, f == null ? "" : f.name,
                f == null ? R.string.pd_mf_create : R.string.pd_mf_save, done);
    }

    /** Puts a field for a name on {@code sheet}, with Cancel and {@code ok}, and shows it. */
    android.widget.EditText nameSheet(Sheet sheet, int hint, String text, int ok, Named done) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(PdUi.dp(c, 14), 0, PdUi.dp(c, 14), 0);
        box.setBackground(GlassLook.of(c, PdUi.BUTTON_RADIUS));
        android.widget.EditText field = new android.widget.EditText(c);
        field.setBackground(null);
        field.setHint(hint);
        field.setHintTextColor(PdUi.FAINT);
        field.setTextColor(PdUi.TEXT);
        field.setTextSize(16);
        field.setTypeface(PdUi.inter(c, 500));
        field.setSingleLine(true);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setText(text);
        field.setSelection(field.length());
        box.addView(field, new LinearLayout.LayoutParams(-1, PdUi.dp(c, 52)));
        Runnable go = () -> {
            String name = field.getText().toString().trim();
            if (name.isEmpty()) return;
            done.name(name);
        };
        sheet.typing().content(box).confirm(c.getString(ok), false, go);
        field.setOnEditorActionListener((v, action, ev) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            sheet.dismiss();
            go.run();
            return true;
        });
        sheet.show();
        field.postDelayed(() -> {
            field.requestFocus();
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(field, 0);
        }, 250);
        return field;
    }

    /** A folder's long-press: Rename, Colour, Remove folder (its mods go to Not in a folder). */
    private void folderMenu(ModFolders.Folder f) {
        new Sheet(host, f.name)
                .item(R.drawable.ic_pd_s_edit, c.getString(R.string.pd_mf_rename),
                        () -> folderName(f, name -> { f.name = name; foldersChanged(); }))
                .item(R.drawable.ic_pd_s_palette, c.getString(R.string.pd_mf_color), () -> colorSheet(f))
                .danger(R.drawable.ic_pd_s_trash, c.getString(R.string.pd_mf_remove_folder), () ->
                        new Sheet(host, c.getString(R.string.pd_mf_remove_folder_title, f.name))
                                .icon(R.drawable.ic_pd_s_folder, Sheet.TINT_WARN)
                                .message(c.getString(R.string.pd_mf_remove_folder_meta))
                                .confirm(c.getString(R.string.pd_mf_remove_folder), true, () -> {
                                    folders.remove(f.id);
                                    if (f.id.equals(landPick)) landPick = null;
                                    foldersChanged();
                                })
                                .show())
                .show();
    }

    private void colorSheet(ModFolders.Folder f) {
        LinearLayout dots = new LinearLayout(c);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        Sheet[] sheet = new Sheet[1];
        for (int i = 0; i < FOLDER_COLORS.length; i++) {
            int index = i;
            android.widget.ImageView dot = folderTile(FOLDER_COLORS[i], 44);
            boolean now = f.color == i;
            if (now) dot.setBackground(PdUi.rounded((FOLDER_COLORS[i] & 0x00FFFFFF) | 0x40000000, FOLDER_COLORS[i], c, 14));
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            dot.setContentDescription(c.getString(R.string.pd_mf_color) + " " + (i + 1));
            dot.setSelected(now);
            dot.setClickable(true);
            dot.setOnClickListener(v -> {
                Haptics.play(v, Haptics.SELECT);
                f.color = index;
                if (sheet[0] != null) sheet[0].dismiss();
                foldersChanged();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(PdUi.dp(c, 44), PdUi.dp(c, 44));
            lp.setMarginStart(PdUi.dp(c, i == 0 ? 0 : 10));
            dots.addView(dot, lp);
        }
        sheet[0] = new Sheet(host, c.getString(R.string.pd_mf_color)).icon(R.drawable.ic_pd_s_palette, Sheet.TINT_AMBER).content(dots);
        sheet[0].show();
    }

    // ---- drag a mod onto a folder (L14) ----

    private static final class Lifted {
        final State s;
        final ModList.Mod mod;
        final View row;
        Lifted(State s, ModList.Mod mod, View row) { this.s = s; this.mod = mod; this.row = row; }
    }

    private float dragFromX, dragFromY;
    private boolean dragMoved;
    private int scrollDir;
    private final Runnable edgeScroll = new Runnable() {
        @Override public void run() {
            if (scrollDir == 0 || list == null) return;
            list.scrollBy(0, scrollDir * PdUi.dp(c, 10));
            list.postDelayed(this, 16);
        }
    };

    /** Lifts the row under the finger. False when Android won't start a drag (the menu opens instead). */
    private boolean startDrag(View row, State s, ModList.Mod m) {
        dragFromX = downX;
        dragFromY = downY;
        dragMoved = false;
        boolean ok;
        try {
            ok = row.startDragAndDrop(null, new LiftShadow(row, m.name), new Lifted(s, m, row), View.DRAG_FLAG_OPAQUE);
        } catch (RuntimeException e) {
            ok = false;
        }
        if (!ok) return false;
        Haptics.play(row, Haptics.LONG_PRESS);
        row.animate().alpha(0.3f).setDuration(Motion.ms(c, 120)).start();
        return true;
    }

    /**
     * The lifted mod: a small pill with its name, floating just above the finger, so the folder
     * under the finger stays in sight and lit (Lanney, Dec 20: the full-size card covered the
     * folder it was dropped on, leaving only a sliver of its outline). Transparent below the pill.
     */
    private final class LiftShadow extends View.DragShadowBuilder {
        private final android.text.TextPaint ink = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final String label;
        private final int pillH, padX, gap, maxW;
        private int pillW;

        LiftShadow(View v, String name) {
            super(v);
            ink.setColor(PdUi.TEXT);
            ink.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 15,
                    c.getResources().getDisplayMetrics()));
            ink.setTypeface(PdUi.inter(c, 600));
            pillH = PdUi.dp(c, 44);
            padX = PdUi.dp(c, 18);
            gap = PdUi.dp(c, 36);
            maxW = Math.max(pillH * 2, Math.round(v.getWidth() * 0.72f));
            label = android.text.TextUtils.ellipsize(name == null ? "" : name, ink, maxW - 2f * padX,
                    android.text.TextUtils.TruncateAt.END).toString();
            pillW = Math.min(maxW, Math.round(ink.measureText(label)) + 2 * padX);
        }

        @Override public void onProvideShadowMetrics(android.graphics.Point size, android.graphics.Point touch) {
            size.set(Math.max(1, pillW), pillH + gap);
            touch.set(pillW / 2, pillH + gap - 1);
        }

        @Override public void onDrawShadow(android.graphics.Canvas canvas) {
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            float r = pillH / 2f;
            p.setColor(0xFF202226);
            canvas.drawRoundRect(0, 0, pillW, pillH, r, r, p);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            float sw = Math.max(1, PdUi.dp(c, 1));
            p.setStrokeWidth(sw);
            p.setColor((PdUi.AMBER & 0x00FFFFFF) | 0x99000000);
            canvas.drawRoundRect(sw / 2, sw / 2, pillW - sw / 2, pillH - sw / 2, r, r, p);
            android.graphics.Paint.FontMetrics fm = ink.getFontMetrics();
            canvas.drawText(label, padX, pillH / 2f - (fm.ascent + fm.descent) / 2f, ink);
        }
    }

    /** A folder (its card, or its item in the landscape column) takes a dropped mod. */
    private void dropTarget(View target, String folderId, LinearLayout head) {
        target.setOnDragListener((v, e) -> onDrag(v, e, folderId, target, head));
    }

    private boolean onDrag(View v, android.view.DragEvent e, String folderId, View target, LinearLayout head) {
        if (!(e.getLocalState() instanceof Lifted)) return false;
        Lifted d = (Lifted) e.getLocalState();
        switch (e.getAction()) {
            case android.view.DragEvent.ACTION_DRAG_STARTED:
                return true;
            case android.view.DragEvent.ACTION_DRAG_LOCATION:
                track(v, e.getX(), e.getY());
                return true;
            case android.view.DragEvent.ACTION_DRAG_ENTERED:
                if (folderId != null) { lit(target, head, true); Haptics.play(v, Haptics.SELECT); }
                return true;
            case android.view.DragEvent.ACTION_DRAG_EXITED:
                if (folderId != null) lit(target, head, false);
                return true;
            case android.view.DragEvent.ACTION_DROP:
                if (folderId == null) return false;
                lit(target, head, false);
                ModFolders.Folder now = folders.folderOf(d.mod.packageId);
                String to = PICK_LOOSE.equals(folderId) ? null : folderId;
                if (to == null ? now == null : now != null && now.id.equals(to)) return true;
                v.post(() -> moveTo(Collections.singletonList(d.mod.packageId), to));
                return true;
            case android.view.DragEvent.ACTION_DRAG_ENDED:
                if (folderId != null) { lit(target, head, false); return true; }
                scrollDir = 0;
                boolean wasOn = last != null && last.active.contains(d.mod.packageId);
                d.row.animate().alpha(wasOn || selecting ? 1f : 0.62f).setDuration(Motion.ms(c, 120)).start();
                // Held and let go where it was: the row's menu, as before folders.
                if (!e.getResult() && !dragMoved) v.post(() -> showActions(d.row, d.s, d.mod));
                return true;
            default:
                return true;
        }
    }

    /** Where the finger is: past a small slop it's a real drag; near the list's ends the list scrolls. */
    private void track(View v, float x, float y) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        float rx = at[0] + x, ry = at[1] + y;
        if (Math.hypot(rx - dragFromX, ry - dragFromY) > PdUi.dp(c, 16)) dragMoved = true;
        if (list == null) return;
        int[] la = new int[2];
        list.getLocationOnScreen(la);
        int edge = PdUi.dp(c, 56);
        int dir = ry < la[1] + edge ? -1 : ry > la[1] + list.getHeight() - edge ? 1 : 0;
        if (rx < la[0] || rx > la[0] + list.getWidth()) dir = 0;
        // A row picked up near an end doesn't scroll the list by itself: only a finger that has
        // moved toward that end does (Dec 20 re-shoot: the list jumped ~650 px at the lift).
        int toward = PdUi.dp(c, 12);
        if (!dragMoved || (dir < 0 && ry > dragFromY - toward) || (dir > 0 && ry < dragFromY + toward)) dir = 0;
        if (dir != scrollDir) {
            scrollDir = dir;
            list.removeCallbacks(edgeScroll);
            if (dir != 0) list.post(edgeScroll);
        }
    }

    /** A folder lit as a drop place: an amber edge, and its line says "Drop to move it here". */
    private void lit(View target, LinearLayout head, boolean on) {
        target.setForeground(on ? PdUi.rounded((PdUi.AMBER & 0x00FFFFFF) | 0x10000000, (PdUi.AMBER & 0x00FFFFFF) | 0xCC000000, c, target == null || target.getParent() == navCol ? 14 : PdUi.CARD_RADIUS) : null);
        if (head == null) return;
        View sub = head.findViewWithTag("subtitle");
        if (!(sub instanceof TextView)) return;
        TextView t = (TextView) sub;
        if (on) {
            if (t.getTag(R.id.pd_mf_was) == null) t.setTag(R.id.pd_mf_was, t.getText());
            t.setText(R.string.pd_mf_drop_here);
            t.setTextColor(PdUi.AMBER_TEXT);
        } else if (t.getTag(R.id.pd_mf_was) instanceof CharSequence) {
            t.setText((CharSequence) t.getTag(R.id.pd_mf_was));
            t.setTag(R.id.pd_mf_was, null);
            t.setTextColor(PdUi.MUTED);
        }
    }

    /** A Workshop link copied in Steam opens straight on that mod, ready to download. */
    private String clipboardText() {
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence t = clip.getItemAt(0).coerceToText(c);
                if (t != null) return t.toString();
            }
        }
        return null;
    }

    /** The "…" menu: share the mods that are on, or open a list someone shared (a link that lost its app link). */
    private void listMenu() {
        GameInstance gi = host.instance();
        Sheet sh = new Sheet(host, c.getString(R.string.pd_ml_menu_title));
        if (last != null && last.editable) sh.item(R.drawable.ic_pd_s_list, c.getString(R.string.pd_mp_save_new), () -> preset.saveNew());
        if (gi != null && FindMod.possible(gi))
            sh.item(R.drawable.ic_pd_search, c.getString(R.string.pd_find_title), () -> FindMod.open(host, gi));
        if (last != null && last.sorted != null)
            sh.item(R.drawable.ic_pd_s_order, c.getString(R.string.mods_sort_title), this::showOrder);
        if (gi != null) sh.item(R.drawable.ic_pd_s_restore, c.getString(R.string.pd_mh_title), () -> ModHistorySheet.open(host, gi));
        sh.item(R.drawable.ic_pd_s_share, c.getString(R.string.pd_ml_share), this::shareList)
                // A mod or an expansion the player has as a ZIP (from GOG, a PC, a friend): the install page.
                .item(R.drawable.ic_pd_s_archive, c.getString(R.string.pd_m_add_file), this::addFromFile)
                .item(R.drawable.ic_pd_s_link, c.getString(R.string.pd_ml_paste), () -> {
                    String text = clipboardText();
                    if (ModListLink.parse(text) == null) host.say(c.getString(R.string.pd_ml_paste_none), Haptics.WARNING);
                    else openList(text);
                })
                .show();
    }

    /** Mods or expansions from ZIP files (the install page; In-Game UI, Dec 16: the new app had no way there). */
    private void addFromFile() { host.pickZips(false); }

    /** The mods that are on, as a link, through Android's share sheet. */
    private void shareList() {
        shareList((dir, byId) -> ModListLink.fromLoaded(ModList.loadedOrder(ModList.activeOrder(dir), byId), byId));
    }

    interface Listed { List<ModListLink.Entry> of(File dir, Map<String, ModList.Mod> byId); }

    void shareList(Listed what) {
        GameInstance gi = host.instance();
        if (gi == null) return;
        File dir = new File(gi.getGamePath());
        new Thread(() -> {
            List<ModListLink.Entry> list = what.of(dir, ModList.byId(ModList.installed(dir)));
            host.runOnUiThread(() -> {
                if (host.isFinishing()) return;
                if (list.isEmpty()) { host.say(c.getString(R.string.pd_ml_share_none), Haptics.WARNING); return; }
                String text = c.getResources().getQuantityString(R.plurals.pd_ml_share_text, list.size(), list.size())
                        + "\n" + ModListLink.link(list);
                android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, text);
                try {
                    host.startActivity(android.content.Intent.createChooser(send, c.getString(R.string.pd_ml_share)));
                } catch (RuntimeException e) {
                    host.say(c.getString(R.string.pd_ml_share_failed), Haptics.ERROR);
                }
            });
        }, "rd-mods-share").start();
    }

    /** A shared list from a link or pasted text; a cut-off one says so. */
    private void openList(String text) {
        List<ModListLink.Entry> list = ModListLink.parse(text);
        if (list == null) { host.say(c.getString(R.string.pd_ml_bad_link), Haptics.WARNING); return; }
        new ModListSheet(host, list, this::refresh).show();
    }

    private void pasteLink() {
        String text = clipboardText();
        // A shared mod list on the clipboard opens as a list.
        if (ModListLink.parse(text) != null) { openList(text); return; }
        Matcher mt = text == null ? null : WORKSHOP_ID.matcher(text);
        if (mt == null || !mt.find()) {
            host.say(c.getString(R.string.pd_m_paste_none), Haptics.WARNING);
            return;
        }
        host.openWorkshop("https://steamcommunity.com/sharedfiles/filedetails/?id=" + mt.group(1));
    }
}
