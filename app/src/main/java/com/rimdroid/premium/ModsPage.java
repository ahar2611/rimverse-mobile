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
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModSorter;
import com.rimdroid.mods.ModUpdateUndo;
import com.rimdroid.mods.ModUpdates;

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
    private LinearLayout group;
    private TextView count;
    private LinearLayout status;
    private TextView empty;
    /** Maintained versions for mods no longer updated: the offer, then Undo after a switch. */
    private LinearLayout offerCard;
    /** Portrait: the offer card is one slim line (title + one button) so the mod list keeps its room; the rest opens in a sheet. */
    private boolean slimOffer;
    private ScrollView list;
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
    private final List<View> rows = new ArrayList<>();
    private final List<String> rowKeys = new ArrayList<>();
    /** The Built in card (Core + Extras) and its heading; hidden while a search is typed. */
    private LinearLayout builtWrap, builtCard, yourHead;
    private TextView builtCount, yourCount;

    ModsPage(PremiumActivity host) {
        this.host = host;
        this.c = host;
    }

    View build() {
        boolean port = PdUi.portrait(c);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout title = PdUi.titleRow(c, c.getString(R.string.pd_m_title), "");
        count = (TextView) title.getChildAt(1);
        // "…": share the list, or open one someone shared (L13).
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        android.widget.ImageView more = PdUi.iconButton(c, R.drawable.ic_pd_more, c.getString(R.string.pd_more), v -> listMenu());
        LinearLayout.LayoutParams mrl = new LinearLayout.LayoutParams(PdUi.dp(c, 44), PdUi.dp(c, 44));
        mrl.setMarginStart(PdUi.dp(c, 10));
        header.addView(more, mrl);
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
        // Built in (Core + Extras) on top, then the player's own mods.
        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        builtWrap = new LinearLayout(c);
        builtWrap.setOrientation(LinearLayout.VERTICAL);
        builtCount = PdUi.text(c, "", 12, 500, PdUi.MUTED);
        builtWrap.addView(sectionHead(c.getString(R.string.pd_x_section), builtCount));
        builtCard = PdUi.group(c);
        builtWrap.addView(builtCard, new LinearLayout.LayoutParams(-1, -2));
        column.addView(builtWrap, new LinearLayout.LayoutParams(-1, -2));
        yourCount = PdUi.text(c, "", 12, 500, PdUi.MUTED);
        yourHead = sectionHead(c.getString(R.string.pd_x_your_mods), yourCount);
        LinearLayout.LayoutParams ylp = new LinearLayout.LayoutParams(-1, -2);
        ylp.topMargin = PdUi.dp(c, 20);
        column.addView(yourHead, ylp);
        group = PdUi.group(c);
        column.addView(group, new LinearLayout.LayoutParams(-1, -2));
        empty = PdUi.text(c, c.getString(R.string.pd_m_empty), 14, 400, PdUi.MUTED);
        empty.setPadding(PdUi.dp(c, 6), PdUi.dp(c, 4), PdUi.dp(c, 6), PdUi.dp(c, 8));
        empty.setVisibility(View.GONE);
        column.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        sv.addView(column, new FrameLayout.LayoutParams(-1, -2));
        listBox.addView(sv, new FrameLayout.LayoutParams(-1, -2));
        searchBox = buildSearch();
        searchBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-1, PdUi.dp(c, 44));
        sblp.bottomMargin = PdUi.dp(c, 10);
        left.addView(searchBox, sblp);
        left.addView(listBox, new LinearLayout.LayoutParams(-1, 0, 1f));
        status = PdUi.status(c, "", true);
        status.setVisibility(View.INVISIBLE);
        // A large system font: the lines under the list grow no further than 1.3 times, so the list keeps its room.
        View statusText = status.findViewWithTag("status");
        if (port && statusText instanceof TextView) PdUi.capScale((TextView) statusText, 13, 1.3f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = PdUi.dp(c, 12);
        slp.setMarginStart(PdUi.dp(c, 6));
        left.addView(status, slp);
        // A small phone on its side: an even split, so the two buttons keep their labels whole.
        boolean small = c.getResources().getConfiguration().screenWidthDp < 720;
        main.addView(left, port ? new LinearLayout.LayoutParams(-1, 0, 1f) : new LinearLayout.LayoutParams(0, -1, small ? 1f : 1.25f));
        offerCard = new LinearLayout(c);
        offerCard.setOrientation(LinearLayout.VERTICAL);
        offerCard.setBackground(PdUi.card(c));
        offerCard.setPadding(PdUi.dp(c, 18), PdUi.dp(c, 16), PdUi.dp(c, 18), PdUi.dp(c, 18));
        offerCard.setVisibility(View.GONE);
        slimOffer = port;
        if (port) {
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, -2);
            olp.topMargin = PdUi.dp(c, 14);
            main.addView(offerCard, olp);
        }

        // Getting more mods.
        // Portrait: the labels grow no further than 1.3 times (set before fitOneLine, which only shrinks from there).
        float cap = port ? 1.3f : 99f;
        TextView browse = PdUi.fitOneLine(PdUi.capScale(PdUi.ghostButton(c, c.getString(R.string.pd_m_browse), v -> host.openWorkshop(null)), 15, cap));
        TextView paste = PdUi.fitOneLine(PdUi.capScale(PdUi.primaryButton(c, c.getString(R.string.pd_m_paste), v -> pasteLink()), 15, cap));
        int h = c.getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        if (port) {
            TextView hint = PdUi.text(c, c.getString(R.string.pd_m_add_meta), 13, 400, PdUi.MUTED);
            hint.setLineSpacing(PdUi.dp(c, 2), 1f);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
            hlp.topMargin = PdUi.dp(c, 18);
            hlp.setMarginStart(PdUi.dp(c, 6));
            // A large system font: the two buttons already say it, and the list keeps the room.
            if (!PdUi.bigText(c)) main.addView(hint, hlp);
            LinearLayout bar = new LinearLayout(c);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setBaselineAligned(false);   // else the two labels' baselines push one button down
            bar.addView(browse, new LinearLayout.LayoutParams(0, h, 1f));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, h, 1f);
            plp.setMarginStart(PdUi.dp(c, 10));
            bar.addView(paste, plp);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
            blp.topMargin = PdUi.dp(c, 12);
            main.addView(bar, blp);
        } else {
            LinearLayout right = new LinearLayout(c);
            right.setOrientation(LinearLayout.VERTICAL);
            LinearLayout info = new LinearLayout(c);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setBackground(PdUi.card(c));
            info.setPadding(PdUi.dp(c, 18), PdUi.dp(c, 16), PdUi.dp(c, 18), PdUi.dp(c, 18));
            info.addView(PdUi.text(c, c.getString(R.string.pd_m_add_title), 16, 700, PdUi.TEXT));
            TextView meta = PdUi.text(c, c.getString(R.string.pd_m_add_meta), 13, 400, PdUi.MUTED);
            meta.setPadding(0, PdUi.dp(c, 6), 0, 0);
            meta.setLineSpacing(PdUi.dp(c, 2), 1f);
            info.addView(meta);
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, -2);
            olp.bottomMargin = PdUi.dp(c, 12);
            right.addView(offerCard, olp);
            right.addView(info, new LinearLayout.LayoutParams(-1, -2));
            right.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1f));
            LinearLayout bar = new LinearLayout(c);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setBaselineAligned(false);   // else the two labels' baselines push one button down
            bar.addView(browse, new LinearLayout.LayoutParams(0, h, 1f));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, h, 1f);
            plp.setMarginStart(PdUi.dp(c, 10));
            bar.addView(paste, plp);
            right.addView(bar, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -1, 1f);
            rlp.setMarginStart(PdUi.dp(c, small ? 20 : 40));
            main.addView(right, rlp);
        }

        refresh();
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
        Map<String, PhoneVotes.Vote> votes = java.util.Collections.emptyMap();
        ModNotes.Notes notes;
        List<ModSwitch.Offer> offers = new ArrayList<>();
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
    }

    void refresh() {
        GameInstance gi = host.instance();
        if (gi == null) return;
        // A shared mod list link opened from outside (L13).
        String incoming = ModListLink.takeIncoming(c);
        if (incoming != null) openList(incoming);
        Context app = c.getApplicationContext();
        new Thread(() -> {
            State s = load(app, gi);
            host.runOnUiThread(() -> fill(s));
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
                        fill(again);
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
                host.runOnUiThread(() -> fill(again));
            }
            // Phone votes (D5): the kept copy shows at once; a newer one fills in when it arrives.
            Map<String, PhoneVotes.Vote> fresh = PhoneVotes.refresh(app);
            if (fresh != null) host.runOnUiThread(() -> { s.votes = fresh; fill(s); });
        }, "rd-mods").start();
    }

    private static State load(Context app, GameInstance gi) {
        State s = new State();
        s.dir = new File(gi.getGamePath());
        s.running = InstanceShortcuts.isGameRunning(app);
        // A new game copy has no ModsConfig.xml until the game's first start: write the one it would.
        if (!s.running) ModList.ensureConfig(s.dir);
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
        if (s.editable) s.offers = ModSwitch.offers(s.mods, s.order, s.notes);
        s.updating = WorkshopDownload.get().updating();
        if (s.editable) {
            long now = System.currentTimeMillis();
            ModUpdateUndo.expire(s.dir, now);
            s.outdated = ModUpdater.outdated(app, s.dir);
            s.versionTimes = ModUpdater.versionTimes(app, s.dir);
            if (ModUpdateUndo.available(s.dir, now)) s.undoNames = ModUpdateUndo.names(s.dir);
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
                applyFilter();
                list.scrollTo(0, 0);
            }
        });
        return box;
    }

    /** Puts back the rows the search matches (all of them when it's empty), with dividers between. */
    private void applyFilter() {
        group.removeAllViews();
        int shown = 0;
        for (int i = 0; i < rows.size(); i++) {
            if (!filter.isEmpty() && !rowKeys.get(i).contains(filter)) continue;
            View r = rows.get(i);
            if (r.getParent() != null) ((android.view.ViewGroup) r.getParent()).removeView(r);
            PdUi.addRow(group, r);
            shown++;
        }
        boolean none = shown == 0 && !rows.isEmpty();
        if (none) empty.setText(c.getString(R.string.pd_m_no_match, filter));
        else empty.setText(R.string.pd_m_empty);
        empty.setVisibility(rows.isEmpty() || none ? View.VISIBLE : View.GONE);
        group.setVisibility(rows.isEmpty() || none ? View.GONE : View.VISIBLE);
        // A search is about your own mods: the Built in card steps out of the way meanwhile.
        builtWrap.setVisibility(filter.isEmpty() ? View.VISIBLE : View.GONE);
        yourHead.setVisibility(filter.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void keep(View row, String name, String author) {
        rows.add(row);
        rowKeys.add((name + " " + (author == null ? "" : author)).toLowerCase(Locale.ROOT));
    }

    private void fill(State s) {
        if (host.isFinishing()) return;
        group.removeAllViews();
        rows.clear();
        rowKeys.clear();
        pendingSubs.clear();
        int on = 0, own = 0;
        View firstOffer = null;
        boolean dev = SettingsPage.devMode();
        List<View> coreRows = new ArrayList<>();
        List<ModSwitch.Pending> waiting = new ArrayList<>(s.pending);
        for (ModList.Mod m : s.mods) {
            // A maintained version on its way sits where it will land, so the switch never looks like a loss.
            for (java.util.Iterator<ModSwitch.Pending> i = waiting.iterator(); i.hasNext(); ) {
                ModSwitch.Pending p = i.next();
                if (MOBILE_UI.equalsIgnoreCase(m.packageId) || p.name.compareToIgnoreCase(m.name) > 0) continue;
                keep(pendingRow(p), p.name, null);
                on++;
                own++;
                i.remove();
            }
            boolean active = s.active.contains(m.packageId);
            if (active) on++;
            // Rimverse Mobile UI and Harmony live in Built in > Core; Developer mode keeps their switches there.
            if (core(m)) {
                if (dev) coreRows.add(row(s, m, active));
                continue;
            }
            if (active) own++;
            View r = row(s, m, active);
            if (firstOffer == null) for (ModSwitch.Offer o : s.offers) if (o.mod == m) firstOffer = r;
            keep(r, m.name, m.author);
        }
        for (ModSwitch.Pending p : waiting) { keep(pendingRow(p), p.name, null); on++; own++; }
        fillBuiltIn(s, coreRows);
        yourCount.setText(own > 0 ? c.getString(R.string.pd_m_on, own) : "");
        searchBox.setVisibility(rows.size() > SEARCH_FROM || !filter.isEmpty() ? View.VISIBLE : View.GONE);
        applyFilter();
        if (!pendingSubs.isEmpty() || s.updating) followDownload(0);
        WorkshopDownload.Result ur = s.updating ? null : WorkshopDownload.get().takeUpdateResult();
        if (ur != null && !ur.failed.isEmpty())
            host.say(c.getString(R.string.pd_mu_failed, String.join(", ", ur.failed)), Haptics.WARNING);
        // The first time the list has an offer, its row is brought fully into view, clear of the fade.
        if (firstOffer != null && !offerShown) {
            offerShown = true;
            View target = firstOffer;
            list.post(() -> {
                int fade = PdUi.dp(c, 28);
                target.requestRectangleOnScreen(new android.graphics.Rect(0, -fade, target.getWidth(), target.getHeight() + fade), false);
            });
        }
        count.setText(on > 0 ? c.getString(R.string.pd_m_on, on) : "");
        setStatus(s);
        fillOffer(s);
        if (!s.putBack.isEmpty()) {
            host.say(c.getString(R.string.pd_ms_put_back, String.join(", ", s.putBack)), Haptics.WARNING);
            s.putBack.clear();
        }
    }

    /** The offer card: switch the mods that have a maintained version, or Undo the last switch. */
    private void fillOffer(State s) {
        offerCard.removeAllViews();
        offerCard.setOnClickListener(null);
        offerCard.setClickable(false);
        offerCard.setPadding(PdUi.dp(c, 18), PdUi.dp(c, 16), PdUi.dp(c, 18), PdUi.dp(c, 18));
        int h = c.getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        List<String> last = s.editable && ModSwitch.canUndo(c) ? ModSwitch.lastNames(c) : java.util.Collections.emptyList();
        if (!last.isEmpty()) {
            int n = last.size();
            if (slimOffer) {
                slimRow(c.getResources().getQuantityString(R.plurals.pd_ms_switched, n,
                        n == 1 ? last.get(0) : String.valueOf(n)), c.getString(R.string.pd_ms_undo), false, this::undo);
                return;
            }
            offerCard.addView(PdUi.text(c, c.getResources().getQuantityString(R.plurals.pd_ms_switched, n,
                    n == 1 ? last.get(0) : String.valueOf(n)), 16, 700, PdUi.TEXT));
            TextView undo = PdUi.fitOneLine(PdUi.ghostButton(c, c.getString(R.string.pd_ms_undo), v -> undo()));
            LinearLayout.LayoutParams ul = new LinearLayout.LayoutParams(-1, h);
            ul.topMargin = PdUi.dp(c, 14);
            offerCard.addView(undo, ul);
            offerCard.setVisibility(View.VISIBLE);
            return;
        }
        if (s.editable && !s.missing.isEmpty()) { fillMissing(s, h); return; }
        if (s.updating) { fillUpdating(h); return; }
        if (s.editable && !s.outdated.isEmpty()) { fillUpdates(s, h); return; }
        if (s.offers.isEmpty()) {
            if (s.editable && !s.undoNames.isEmpty()) { fillUpdateUndo(s, h); return; }
            offerCard.setVisibility(View.GONE);
            return;
        }
        int n = s.offers.size();
        String title = n == 1
                ? c.getResources().getQuantityString(R.plurals.pd_ms_offer_title, 1, s.offers.get(0).mod.name)
                : c.getResources().getQuantityString(R.plurals.pd_ms_offer_title, n, n);
        if (slimOffer) {
            slimRow(title, c.getResources().getQuantityString(R.plurals.pd_ms_switch_n, 1, 1), true, () -> askSwitch(s, s.offers));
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
        offerCard.addView(PdUi.text(c, c.getResources().getQuantityString(R.plurals.pd_mm_title, n,
                n == 1 ? missingName(s.missing.get(0)) : String.valueOf(n)), 16, 700, PdUi.TEXT));
        TextView meta = PdUi.text(c, c.getString(R.string.pd_mm_meta), 13, 400, PdUi.MUTED);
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
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        TextView t = PdUi.capScale(PdUi.text(c, title, 15, 700, PdUi.TEXT), 15, 1.3f);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView b = primary ? PdUi.primaryButton(c, button, v -> action.run()) : PdUi.ghostButton(c, button, v -> action.run());
        PdUi.capScale(b, 15, 1.3f);
        b.setPadding(PdUi.dp(c, 20), 0, PdUi.dp(c, 20), 0);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, PdUi.dp(c, 44));
        bl.setMarginStart(PdUi.dp(c, 12));
        row.addView(b, bl);
        offerCard.addView(row, new LinearLayout.LayoutParams(-1, -2));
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
        String title = n == 1 ? c.getResources().getQuantityString(R.plurals.pd_mu_title, 1, s.outdated.get(0).name)
                : c.getResources().getQuantityString(R.plurals.pd_mu_title, n, n);
        String label = c.getResources().getQuantityString(R.plurals.pd_mu_update_n, n);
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

    /** "Updated 3 mods · Undo", while the earlier versions are kept. */
    private void fillUpdateUndo(State s, int h) {
        int n = s.undoNames.size();
        String title = n == 1 ? c.getResources().getQuantityString(R.plurals.pd_mu_updated, 1, s.undoNames.get(0))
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
        StringBuilder msg = new StringBuilder(c.getString(R.string.pd_mm_meta));
        if (n > 1) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < Math.min(n, MISSING_NAMES_SHEET); i++) names.add(missingName(s.missing.get(i)));
            String line = String.join(", ", names);
            if (n > MISSING_NAMES_SHEET) line = c.getString(R.string.pd_mm_more, line, n - MISSING_NAMES_SHEET);
            msg.append("\n\n").append(line);
        }
        if (busy) msg.append("\n\n").append(c.getString(R.string.pd_mm_downloading));
        Sheet sheet = new Sheet(host, c.getResources().getQuantityString(R.plurals.pd_mm_title, n,
                n == 1 ? missingName(s.missing.get(0)) : String.valueOf(n)))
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
                .confirm(c.getResources().getQuantityString(R.plurals.pd_ms_switch_n, 1, 1), false, () -> doSwitch(s, picked))
                .show();
    }

    private void doSwitch(State s, List<ModSwitch.Offer> picked) {
        if (picked.isEmpty()) return;
        GameInstance gi = host.instance();
        if (gi == null) return;
        Context app = c.getApplicationContext();
        new Thread(() -> {
            Map<Long, String> downloads = ModSwitch.apply(app, s.dir, picked);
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
        if (!p.name.equals(d.current())) return c.getString(R.string.pd_ms_waiting);
        if (d.installing()) return c.getString(R.string.pd_ms_installing);
        return c.getString(R.string.pd_ms_downloading, d.percent());
    }

    /** While the maintained versions download, their rows count up; the list catches up when they are in. */
    private void followDownload(int tick) {
        if (following && tick == 0) return;
        following = true;
        if (tick > 600 || group == null) { following = false; return; }
        group.postDelayed(() -> {
            if (host.isFinishing() || group.getWindowToken() == null) { following = false; return; }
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
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        countView.setPadding(PdUi.dp(c, 8), 0, PdUi.dp(c, 6), 0);
        head.addView(countView);
        head.setPadding(0, 0, 0, PdUi.dp(c, 8));
        return head;
    }

    /** Built in: Core (no switch, or the real switches in Developer mode), then the Extras with theirs. */
    private void fillBuiltIn(State s, List<View> devCoreRows) {
        builtCard.removeAllViews();
        builtCard.addView(subLabel(c.getString(R.string.pd_x_core), false));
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

    private View row(State s, ModList.Mod m, boolean active) {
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
        PhoneVotes.Vote vote = ws != null && PhoneVotes.switchedOn() ? s.votes.get(ws) : null;
        // One phone badge: players' votes, with our own checks counted as a Works result.
        boolean ours = s.notes != null && s.notes.tested(ws);
        Long vt = s.versionTimes.get(m.folder.getName());
        boolean since = ours && s.notes.updatedSince(ws, vt == null ? 0 : vt);
        String voteText = PhoneVotes.badge(c, vote, ours, since);
        ModNotes.Note note = s.notes == null ? null : s.notes.find(ws, m.packageId);
        String noteText = ModNotes.badge(c, note);
        if ((voteText != null || noteText != null) && row.getChildAt(0) instanceof LinearLayout) {
            // One line of small labels under the name: how it does on phones, then what Rimverse covers.
            LinearLayout badges = new LinearLayout(c);
            badges.setOrientation(LinearLayout.HORIZONTAL);
            if (voteText != null) badges.addView(PdUi.badge(c, voteText, PhoneVotes.color(vote, ours, since)));
            if (noteText != null) {
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, -2);
                if (voteText != null) nlp.setMarginStart(PdUi.dp(c, 6));
                badges.addView(PdUi.badge(c, noteText, ModNotes.color(note)), nlp);
            }
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-2, -2);
            vlp.topMargin = PdUi.dp(c, 6);
            ((LinearLayout) row.getChildAt(0)).addView(badges, vlp);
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
        sw.setOnCheckedChangeListener((b, checked) -> {
            if (checked && blocked) {
                b.setChecked(false);
                host.say(c.getString(R.string.pd_mn_stays_off, m.name), Haptics.WARNING);
                return;
            }
            toggle(s, m, checked);
        });
        row.setOnLongClickListener(v -> { Haptics.play(v, Haptics.LONG_PRESS); showActions(v, s, m); return true; });
        row.setOnClickListener(v -> {
            if (locked) host.say(c.getString(MOBILE_UI.equalsIgnoreCase(m.packageId) ? R.string.pd_m_always_on : R.string.pd_m_needed_on), Haptics.TAP);
            else if (s.editable) sw.toggle();
        });
        row.setBackground(PdUi.pressable(c, new android.graphics.drawable.ColorDrawable(0), 0));
        return row;
    }

    /** Switch one mod; one switched on brings what it needs, then the order sorts itself. */
    private void toggle(State s, ModList.Mod m, boolean on) {
        if (!s.editable) return;
        Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean ok = true;
            List<String> order = ModList.activeOrder(s.dir);
            if (order != null) {
                order.remove(m.packageId);
                if (on) {
                    order.add(m.packageId);
                    for (String dep : requirements(m, s.byId)) if (!order.contains(dep)) order.add(dep);
                }
                ModSorter.Result r = ModSorter.sort(order, s.byId, CommunityRules.load(app));
                ok = ModList.writeOrder(s.dir, r.order);
            } else ok = false;
            boolean done = ok;
            GameInstance gi = host.instance();
            State next = gi == null ? s : load(app, gi);
            host.runOnUiThread(() -> {
                if (!done) host.say(c.getString(R.string.pd_m_failed), Haptics.ERROR);
                fill(next);
            });
        }, "rd-mod-toggle").start();
    }

    /** The installed mods this one needs, and what they need in turn. */
    private static List<String> requirements(ModList.Mod m, Map<String, ModList.Mod> byId) {
        List<String> out = new ArrayList<>();
        List<ModList.Mod> todo = new ArrayList<>();
        todo.add(m);
        while (!todo.isEmpty()) {
            ModList.Mod cur = todo.remove(0);
            for (ModList.Dependency d : cur.dependencies) {
                String id = d.packageId.toLowerCase(Locale.ROOT);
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
        boolean good;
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
        } else {
            text = c.getResources().getQuantityString(R.plurals.pd_m_sorted_n, on, on);
            good = true;
        }
        // Rebuilt rather than edited: the leading mark changes between a check and a dot.
        LinearLayout fresh = PdUi.status(c, text, good);
        status.removeAllViews();
        while (fresh.getChildCount() > 0) {
            View v = fresh.getChildAt(0);
            fresh.removeViewAt(0);
            status.addView(v);
        }
        status.setVisibility(View.VISIBLE);
    }

    private void showActions(View anchor, State s, ModList.Mod m) {
        long wid = ModUpdates.workshopId(m.folder);
        ModNotes.Note note = s.notes == null ? null : s.notes.find(s.workshopIds.get(m.packageId), m.packageId);
        // The launcher's own copies (Mobile UI, the Harmony it needs) would only come back on Play.
        boolean removable = m.canDelete() && s.editable && !BundledMobileUiMod.isBundledCopy(m.folder);
        // Its own update, and Undo while the earlier version is kept (Arsen, Dec 19).
        boolean outdated = false;
        for (ModList.Mod o : s.outdated) if (o.folder.equals(m.folder)) outdated = true;
        boolean busy = s.updating && wid > 0 && WorkshopDownload.get().busyWith(wid);
        String undoFolder = s.editable ? ModUpdateUndo.oldFolderFor(s.dir, m.folder.getName()) : null;
        if (wid <= 0 && !removable && note == null && undoFolder == null) return;
        Sheet sheet = new Sheet(host, m.name);
        if (note != null && !note.note.isEmpty()) sheet.message(note.note);
        if (outdated && !busy && s.editable) sheet.item(R.drawable.ic_pd_s_download, c.getString(R.string.pd_mu_menu_update),
                () -> updateMods(s, Collections.singletonList(m)));
        if (undoFolder != null && !busy) sheet.item(R.drawable.ic_pd_s_restore, c.getString(R.string.pd_mu_menu_undo),
                () -> undoOne(s, undoFolder));
        if (wid > 0) sheet.item(R.drawable.ic_pd_s_link, c.getString(R.string.pd_m_workshop_page),
                () -> host.openWorkshop("https://steamcommunity.com/sharedfiles/filedetails/?id=" + wid));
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
        new Sheet(host, c.getString(R.string.pd_ml_menu_title))
                .item(R.drawable.ic_pd_s_share, c.getString(R.string.pd_ml_share), this::shareList)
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
    private void addFromFile() { host.openClassic("install_content"); }

    /** The mods that are on, as a link, through Android's share sheet. */
    private void shareList() {
        GameInstance gi = host.instance();
        if (gi == null) return;
        File dir = new File(gi.getGamePath());
        new Thread(() -> {
            Map<String, ModList.Mod> byId = ModList.byId(ModList.installed(dir));
            List<ModListLink.Entry> list = ModListLink.fromLoaded(ModList.loadedOrder(ModList.activeOrder(dir), byId), byId);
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
