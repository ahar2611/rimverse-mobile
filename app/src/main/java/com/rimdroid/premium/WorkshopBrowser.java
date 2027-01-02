package com.rimdroid.premium;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.Html;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.chip.ChipGroup;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.rimdroid.Haptics;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModUpdates;

import java.io.File;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Steam Workshop drawn by the app itself (Lanney, Dec 11): Steam's lists, search and every filter
 * its website has, through {@link WorkshopApi}, plus our own: how a mod does on phones and hiding the
 * mods you already have. A mod's page shows what it needs, and Add brings those along. Downloads go
 * through {@link WorkshopDownload} like before. Steam's own page stays one tap away.
 */
public class WorkshopBrowser extends AppCompatActivity implements WorkshopDownload.Watcher {
    static final String EXTRA_INSTANCE = WorkshopActivity.EXTRA_INSTANCE;
    /** A Workshop id: open straight on that mod's page. */
    static final String EXTRA_ITEM = "item";
    /** Words to search for on opening (a missing mod's name). */
    static final String EXTRA_SEARCH = "search";

    private static final int PAGE = 30;
    private static final int[] WINDOW_DAYS = { 1, 7, 30, 90, 180, 365, 0 };
    private static final int[] WINDOW_LABELS = { R.string.pd_wb_day, R.string.pd_wb_week, R.string.pd_wb_month,
            R.string.pd_wb_3months, R.string.pd_wb_6months, R.string.pd_wb_year, R.string.pd_wb_all_time };
    private static final String[] VERSIONS = { "1.6", "1.5", "1.4", "1.3", "1.2", "1.1", "1.0", "0.19", "0.18",
            "0.17", "0.16", "0.15", "0.14" };
    // Our list, not Steam's: My mods.
    private static final int SORT_MINE = -1;

    private TouchHaptics touchHaptics;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();

    // What is shown: Steam's search, and our own filters on top.
    private WorkshopApi.Query query = new WorkshopApi.Query();
    private int phoneFilter;           // 0 any, 1 works, 2 not tested
    private boolean hideMine, ownedOnly;
    private int lastSort = WorkshopApi.SORT_POPULAR;

    // The game the mods go into, what it has, and what it can run.
    private GameInstance game;
    private volatile Set<Long> mine = Collections.emptySet();
    static final long HARMONY_WORKSHOP_ID = 2009463077L;
    // Names too: a mod copied in by hand has no Workshop id but is still there.
    private volatile Set<String> mineNames = Collections.emptySet();
    private volatile boolean[] owned = { true, true, true, true, true };
    private volatile String gameVersion = "";
    private volatile Map<String, String> votes = Collections.emptyMap();
    private boolean infoLoaded;

    // L6: the "Runs well on phones" shelf above the front page's list.
    private final List<WorkshopApi.Item> shelfItems = new ArrayList<>();
    private boolean shelfAsked;

    // The list.
    private final List<WorkshopApi.Item> loaded = new ArrayList<>();
    private final List<WorkshopApi.Item> shown = new ArrayList<>();
    private String cursor = "*";
    private int total = -1, generation, emptyPagesInARow;
    private boolean loading, endReached, loadFailed;
    /** "Can't reach Steam" stands where the list would be. */
    private boolean offline;
    /** The mod whose page couldn't be opened without a network: "Try again" opens it too. */
    private long missed;

    private boolean port;
    private FrameLayout content;
    private RecyclerView list;
    private Adapter adapter;
    private TextView countLine, filtersButton, windowChip;
    private EditText search;
    private LinearLayout sortBox;
    private final List<TextView> sortViews = new ArrayList<>();
    private View emptyBox;
    private TextView emptyTitle, emptyMeta;
    private LinearLayout runBar;
    private TextView runTitle, runMeta;
    private ProgressBar runProgress;
    private View detail;
    private Glass note;
    private TextView noteText;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (touchHaptics == null) touchHaptics = new TouchHaptics(getWindow().getDecorView());
        touchHaptics.onTouch(e);
        return super.dispatchTouchEvent(e);
    }

    @Override
    protected void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        port = PdUi.portrait(this);
        String name = getIntent().getStringExtra(EXTRA_INSTANCE);
        game = name == null ? null : com.rimdroid.game.GameInstanceManager.requireSingleton().getByName(name);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0E0F11);
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setImageResource(HomeBackground.frosted(this));
        art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(art, new FrameLayout.LayoutParams(-1, -1));
        View dim = new View(this);
        dim.setBackgroundColor(0x8C0D0C0B);
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        GlassLook.scene(root, art, dim);
        content.addView(port ? buildPortrait() : buildLandscape(), new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            content.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, ime.bottom));
            return insets;
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (detail != null) closeDetail();
                else finish();
            }
        });

        loadGameInfo();
        long item = getIntent().getLongExtra(EXTRA_ITEM, -1);
        if (item > 0) openDetailById(item);
        String asked = getIntent().getStringExtra(EXTRA_SEARCH);
        if (item <= 0 && asked != null && !asked.trim().isEmpty() && search != null) {
            search.setText(asked.trim());
            runSearch();
        } else {
            reload();
        }
    }

    /** Turning the phone swaps between the rail-and-grid layout and the thumb layout, keeping the list and any open page. */
    @Override public void onConfigurationChanged(@NonNull android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        boolean nowPort = PdUi.portrait(this);
        if (nowPort == port) return;
        port = nowPort;
        String typed = search != null ? search.getText().toString() : query.text;
        WorkshopApi.Item open = detailItem;
        if (detail != null) content.removeView(detail);
        detail = null;
        detailItem = null;
        content.removeViewAt(0);
        windowChip = null;
        content.addView(port ? buildPortrait() : buildLandscape(), 0, new FrameLayout.LayoutParams(-1, -1));
        search.setText(typed);
        updateCount();
        // The new layout starts with an empty list: it says again what the old one said.
        if (offline) showOffline();
        else if (shown.isEmpty()) { if (loading) showSkeleton(); else showNothing(); }
        onDownloadChanged();
        if (open != null) openDetail(open);
        if (note != null) note.bringToFront();
    }

    /** The add waiting for the answer to Android's notification prompt. */
    private Runnable afterAsk;

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != PdUi.ASK_NOTIFICATIONS || afterAsk == null) return;
        Runnable go = afterAsk;
        afterAsk = null;
        if (!isFinishing()) go.run();   // allowed or not, the download goes ahead
    }

    @Override protected void onResume() {
        super.onResume();
        WorkshopDownload.get().setView(this);
        onDownloadChanged();
    }

    @Override protected void onPause() {
        WorkshopDownload.get().clearView(this);
        super.onPause();
    }

    @Override protected void onDestroy() {
        work.shutdownNow();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            FullScreen.hideBars(getWindow());
        }
    }

    private int dp(float v) { return PdUi.dp(this, v); }

    // ---- Layout ----

    /** Landscape: the browse rail on the left, search and the cards on the right. */
    private View buildLandscape() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBaselineAligned(false);

        Glass rail = new Glass(this, PdUi.CARD_RADIUS);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setPadding(dp(10), dp(8), dp(10), dp(12));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = PdUi.iconButton(this, R.drawable.ic_pd_back, getString(R.string.pd_back), v -> finish());
        back.setBackground(PdUi.pressable(this, new android.graphics.drawable.ColorDrawable(0), PdUi.BUTTON_RADIUS));
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        backLp.setMarginEnd(PdUi.dp(this, 6));   // a gap, so the pressed tile never touches the title
        head.addView(back, backLp);
        TextView title = PdUi.oneLine(PdUi.text(this, getString(R.string.pd_wb_title), 18, 700, PdUi.TEXT));
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        rail.addView(head);
        ScrollView railScroll = new ScrollView(this);
        railScroll.setVerticalScrollBarEnabled(false);
        PdUi.fadeV(railScroll);
        LinearLayout railBody = new LinearLayout(this);
        railBody.setOrientation(LinearLayout.VERTICAL);
        TextView label = PdUi.section(this, getString(R.string.pd_wb_browse));
        label.setPadding(dp(8), dp(10), 0, dp(6));
        railBody.addView(label);
        sortBox = new LinearLayout(this);
        sortBox.setOrientation(LinearLayout.VERTICAL);
        railBody.addView(sortBox);
        railScroll.addView(railBody);
        rail.addView(railScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        filtersButton = PdUi.ghostButton(this, getString(R.string.pd_wb_filters), v -> showFilters());
        filtersButton.setCompoundDrawablesRelative(tinted(R.drawable.ic_pd_filter, PdUi.TEXT, 18), null, null, null);
        filtersButton.setCompoundDrawablePadding(dp(8));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, dp(44));
        flp.topMargin = dp(8);
        rail.addView(filtersButton, flp);
        row.addView(rail, new LinearLayout.LayoutParams(dp(212), -1));

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(buildSearch(), new LinearLayout.LayoutParams(0, dp(48), 1f));
        windowChip = chip("", false, v -> pickWindow());
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-2, dp(48));
        wlp.setMarginStart(dp(10));
        top.addView(windowChip, wlp);
        main.addView(top);
        countLine = PdUi.oneLine(PdUi.text(this, "", 13, 500, PdUi.MUTED));
        countLine.setPadding(dp(6), dp(10), dp(6), dp(8));
        main.addView(countLine);
        main.addView(buildListArea(), new LinearLayout.LayoutParams(-1, 0, 1f));
        main.addView(buildRunBar());
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, -1, 1f);
        mlp.setMarginStart(dp(14));
        row.addView(main, mlp);
        fillSorts();
        return row;
    }

    /** Portrait: the title on top, the list, and sorts and search at the bottom where the thumb is. */
    private View buildPortrait() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(8), dp(4), dp(12), 0);
        ImageView back = PdUi.iconButton(this, R.drawable.ic_pd_back, getString(R.string.pd_back), v -> finish());
        back.setBackground(PdUi.pressable(this, new android.graphics.drawable.ColorDrawable(0), PdUi.BUTTON_RADIUS));
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        backLp.setMarginEnd(PdUi.dp(this, 6));   // a gap, so the pressed tile never touches the title
        head.addView(back, backLp);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(PdUi.oneLine(PdUi.text(this, getString(R.string.pd_wb_title), 22, 700, PdUi.TEXT)));
        countLine = PdUi.oneLine(PdUi.text(this, "", 13, 500, PdUi.MUTED));
        words.addView(countLine);
        head.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(head);
        col.addView(buildListArea(), new LinearLayout.LayoutParams(-1, 0, 1f));
        col.addView(buildRunBar());

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(12), dp(8), dp(12), dp(12));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        PdUi.fadeH(hs);
        sortBox = new LinearLayout(this);
        sortBox.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(sortBox);
        bottom.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout sr = new LinearLayout(this);
        sr.setOrientation(LinearLayout.HORIZONTAL);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        sr.addView(buildSearch(), new LinearLayout.LayoutParams(0, dp(52), 1f));
        filtersButton = PdUi.ghostButton(this, "", v -> showFilters());
        filtersButton.setCompoundDrawablesRelative(tinted(R.drawable.ic_pd_filter, PdUi.TEXT, 20), null, null, null);
        filtersButton.setContentDescription(getString(R.string.pd_wb_filters));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, dp(52));
        flp.setMarginStart(dp(10));
        sr.addView(filtersButton, flp);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(10);
        bottom.addView(sr, slp);
        col.addView(bottom);
        fillSorts();
        return col;
    }

    private View buildSearch() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(14), 0, dp(6), 0);
        box.setBackground(GlassLook.of(this, PdUi.BUTTON_RADIUS));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_pd_search);
        icon.setColorFilter(PdUi.MUTED);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        search = new EditText(this);
        search.setBackground(null);
        search.setHint(R.string.pd_wb_search_hint);
        search.setHintTextColor(PdUi.FAINT);
        search.setTextColor(PdUi.TEXT);
        search.setTextSize(15);
        search.setTypeface(PdUi.inter(this, 500));
        search.setSingleLine(true);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setPadding(dp(10), 0, dp(4), 0);
        search.setText(query.text);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, -1, 1f);
        box.addView(search, elp);
        ImageView clear = new ImageView(this);
        clear.setImageResource(R.drawable.ic_pd_close);
        clear.setColorFilter(PdUi.MUTED);
        clear.setScaleType(ImageView.ScaleType.CENTER);
        clear.setContentDescription(getString(R.string.pd_wb_clear_search));
        clear.setClickable(true);
        clear.setBackground(PdUi.pressable(this, new android.graphics.drawable.ColorDrawable(0), 14));
        clear.setVisibility(query.text.isEmpty() ? View.GONE : View.VISIBLE);
        clear.setOnClickListener(v -> {
            search.setText("");
            runSearch();
        });
        box.addView(clear, new LinearLayout.LayoutParams(dp(40), dp(40)));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { clear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE); }
        });
        search.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN)) {
                runSearch();
                return true;
            }
            return false;
        });
        return box;
    }

    private void runSearch() {
        String t = search.getText().toString().trim();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
        boolean had = !query.text.isEmpty();
        query.text = t;
        // Steam sorts a search by best match; back to the list it was on once the words are gone.
        if (!t.isEmpty() && !had && !sortIsMine()) { lastSort = query.sort; query.sort = WorkshopApi.SORT_RELEVANCE; }
        if (t.isEmpty() && query.sort == WorkshopApi.SORT_RELEVANCE) query.sort = lastSort == WorkshopApi.SORT_RELEVANCE
                ? WorkshopApi.SORT_POPULAR : lastSort;
        fillSorts();
        reload();
    }

    private boolean sortIsMine() { return query.sort == SORT_MINE; }

    /** The sorts as Steam has them (plus Best match while searching, and My mods). */
    private void fillSorts() {
        sortBox.removeAllViews();
        sortViews.clear();
        List<int[]> sorts = new ArrayList<>();
        if (!query.text.isEmpty()) sorts.add(new int[] { WorkshopApi.SORT_RELEVANCE, R.string.pd_wb_relevance });
        sorts.add(new int[] { WorkshopApi.SORT_POPULAR, R.string.pd_wb_popular });
        sorts.add(new int[] { WorkshopApi.SORT_SUBSCRIBED, R.string.pd_wb_subscribed });
        sorts.add(new int[] { WorkshopApi.SORT_NEWEST, R.string.pd_wb_newest });
        sorts.add(new int[] { WorkshopApi.SORT_UPDATED, R.string.pd_wb_updated });
        sorts.add(new int[] { SORT_MINE, R.string.pd_wb_mine });
        for (int[] s : sorts) {
            boolean on = query.sort == s[0];
            String label = getString(s[1]);
            if (port && s[0] == WorkshopApi.SORT_POPULAR && on) label = label + " · " + windowLabel() + " ▾";
            View v = port ? chip(label, on, x -> pickSort(s[0])) : railItem(label, on, x -> pickSort(s[0]));
            if (port) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(40));
                if (sortBox.getChildCount() > 0) lp.setMarginStart(dp(8));
                sortBox.addView(v, lp);
            } else {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(2);
                sortBox.addView(v, lp);
            }
        }
        if (windowChip != null) {
            windowChip.setVisibility(query.sort == WorkshopApi.SORT_POPULAR ? View.VISIBLE : View.GONE);
            windowChip.setText(windowLabel() + "  ▾");
        }
        updateFiltersButton();
    }

    private String windowLabel() {
        for (int i = 0; i < WINDOW_DAYS.length; i++) if (WINDOW_DAYS[i] == query.days) return getString(WINDOW_LABELS[i]);
        return getString(R.string.pd_wb_all_time);
    }

    private void pickSort(int sort) {
        if (query.sort == sort) {
            if (sort == WorkshopApi.SORT_POPULAR) pickWindow();
            return;
        }
        Haptics.play(sortBox, Haptics.SELECT);
        query.sort = sort;
        fillSorts();
        reload();
    }

    private void pickWindow() {
        Sheet s = new Sheet(this, getString(R.string.pd_wb_popular_for));
        for (int i = 0; i < WINDOW_DAYS.length; i++) {
            int days = WINDOW_DAYS[i];
            s.option(getString(WINDOW_LABELS[i]), query.days == days, () -> {
                query.days = days;
                query.sort = WorkshopApi.SORT_POPULAR;
                fillSorts();
                reload();
            });
        }
        s.show();
    }

    private void updateFiltersButton() {
        if (filtersButton == null) return;
        int n = query.filterCount() + (phoneFilter != 0 ? 1 : 0) + (hideMine ? 1 : 0) + (ownedOnly ? 1 : 0);
        if (port) {
            filtersButton.setText(n > 0 ? String.valueOf(n) : "");
            filtersButton.setCompoundDrawablePadding(n > 0 ? dp(6) : 0);
        } else {
            filtersButton.setText(n > 0 ? getString(R.string.pd_wb_filters_n, n) : getString(R.string.pd_wb_filters));
        }
        filtersButton.setTextColor(n > 0 ? PdUi.AMBER_TEXT : PdUi.TEXT);
    }

    /** A rail row: cream when it is the list shown. */
    private TextView railItem(String label, boolean on, View.OnClickListener click) {
        TextView t = PdUi.lines(PdUi.text(this, label, 15, on ? 700 : 500, on ? PdUi.ON_PRIMARY : PdUi.TEXT), 2);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(dp(44));
        t.setPadding(dp(14), dp(4), dp(10), dp(4));
        t.setBackground(PdUi.pressable(this, PdUi.rounded(on ? 0xFFF3EFE6 : 0, 0, this, PdUi.BUTTON_RADIUS), PdUi.BUTTON_RADIUS));
        t.setClickable(true);
        t.setSelected(on);
        t.setOnClickListener(click);
        return t;
    }

    /** A pill: cream when picked, glass when not. */
    private TextView chip(String label, boolean on, View.OnClickListener click) {
        TextView t = PdUi.oneLine(PdUi.text(this, label, 14, 600, on ? PdUi.ON_PRIMARY : PdUi.TEXT));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), 0, dp(16), 0);
        t.setMinHeight(dp(38));
        t.setBackground(PdUi.pressable(this, on ? PdUi.rounded(0xFFF3EFE6, 0, this, PdUi.BUTTON_RADIUS)
                : GlassLook.of(this, PdUi.BUTTON_RADIUS), PdUi.BUTTON_RADIUS));
        t.setClickable(true);
        t.setSelected(on);
        t.setOnClickListener(click);
        return t;
    }

    private android.graphics.drawable.Drawable tinted(int res, int color, int sizeDp) {
        android.graphics.drawable.Drawable d = getDrawable(res);
        if (d == null) return null;
        d = d.mutate();
        d.setTint(color);
        d.setBounds(0, 0, dp(sizeDp), dp(sizeDp));
        return d;
    }

    private FrameLayout listArea;
    private int listSpan = 1;
    private WorkshopSkeleton skeleton;
    /** Until this time, newly bound items rise in, staggered, as the placeholders fade out. */
    private long revealUntil;

    private View buildListArea() {
        FrameLayout area = new FrameLayout(this);
        listArea = area;
        list = new RecyclerView(this) {
            // Cards scroll on into the bottom padding, so the fade runs to the list's own edge
            // (by default it stops where the padding starts and leaves a hard band under it).
            @Override protected boolean isPaddingOffsetRequired() { return true; }
            @Override protected int getTopPaddingOffset() { return -getPaddingTop(); }
            @Override protected int getBottomPaddingOffset() { return getPaddingBottom(); }
        };
        list.setClipToPadding(false);
        PdUi.fadeV(list);
        list.setPadding(port ? dp(12) : 0, 0, port ? dp(12) : 0, dp(12));
        int span = port ? 1 : (getResources().getConfiguration().screenWidthDp >= 1200 ? 4 : 3);
        listSpan = span;
        GridLayoutManager glm = new GridLayoutManager(this, span);
        glm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int position) { return adapter.getItemViewType(position) == Adapter.CARD ? 1 : span; }
        });
        list.setLayoutManager(glm);
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setItemAnimator(null);   // cards rise in by themselves (riseIn)
        list.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(@NonNull android.graphics.Rect out, @NonNull View v,
                                                 @NonNull RecyclerView parent, @NonNull RecyclerView.State s) {
                int gap = dp(port ? 8 : 10);
                out.set(gap / 2, gap / 2, gap / 2, gap / 2);
            }
        });
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                int last = glm.findLastVisibleItemPosition();
                if (last >= shown.size() - 6) loadMore();
            }
        });
        area.addView(list, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout empty = new LinearLayout(this);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(24), 0, dp(24), 0);
        emptyTitle = PdUi.text(this, "", 18, 700, PdUi.TEXT);
        emptyTitle.setGravity(Gravity.CENTER);
        empty.addView(emptyTitle);
        emptyMeta = PdUi.text(this, "", 14, 400, PdUi.MUTED);
        emptyMeta.setGravity(Gravity.CENTER);
        emptyMeta.setPadding(0, dp(6), 0, 0);
        empty.addView(emptyMeta);
        // Shown only when Steam couldn't be reached: one tap starts the search again.
        emptyRetry = PdUi.ghostButton(this, getString(R.string.pd_ws_retry), v -> tryAgain());
        emptyRetry.setMinWidth(dp(180));   // wider where the words are longer
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, dp(48));
        rlp.topMargin = dp(18);
        empty.addView(emptyRetry, rlp);
        emptyRetry.setVisibility(View.GONE);
        empty.setVisibility(View.GONE);
        emptyBox = empty;
        area.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        return area;
    }

    private View buildRunBar() {
        runBar = new Glass(this, PdUi.CARD_RADIUS);
        runBar.setOrientation(LinearLayout.HORIZONTAL);
        runBar.setGravity(Gravity.CENTER_VERTICAL);
        runBar.setPadding(dp(16), dp(10), dp(8), dp(10));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        runTitle = PdUi.oneLine(PdUi.text(this, "", 14, 700, PdUi.TEXT));
        line.addView(runTitle, new LinearLayout.LayoutParams(-2, -2));
        runMeta = PdUi.oneLine(PdUi.text(this, "", 13, 400, PdUi.MUTED));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -2, 1f);
        rlp.setMarginStart(dp(10));
        line.addView(runMeta, rlp);
        texts.addView(line);
        runProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        runProgress.setProgressDrawable(getDrawable(R.drawable.pd_progress));
        runProgress.setMax(100);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, dp(5));
        plp.topMargin = dp(8);
        texts.addView(runProgress, plp);
        runBar.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView stop = PdUi.ghostButton(this, getString(R.string.pd_ws_stop), v -> WorkshopDownload.get().cancel());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, dp(44));
        clp.setMarginStart(dp(12));
        runBar.addView(stop, clp);
        runBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(port ? dp(12) : 0, dp(8), port ? dp(12) : 0, 0);
        runBar.setLayoutParams(lp);
        return runBar;
    }

    // ---- What the game has ----

    private void loadGameInfo() {
        Context app = getApplicationContext();
        GameInstance gi = game;
        new Thread(() -> {
            Set<Long> ids = new HashSet<>();
            Set<String> names = new HashSet<>();
            boolean[] have = new boolean[WorkshopApi.DLC_PACKAGES.length];
            String ver = "";
            if (gi != null) {
                File dir = new File(gi.getGamePath());
                ver = ModList.gameVersion(dir);
                for (ModList.Mod m : ModList.installed(dir)) {
                    if (m.official) {
                        for (int i = 0; i < have.length; i++) if (WorkshopApi.DLC_PACKAGES[i].equals(m.packageId)) have[i] = true;
                        continue;
                    }
                    long wid = ModUpdates.workshopId(m.folder);
                    if (wid > 0) ids.add(wid);
                    if (m.name != null && !m.name.trim().isEmpty()) names.add(nameKey(m.name));
                }
            } else {
                java.util.Arrays.fill(have, true);
            }
            // Harmony is built in and kept at its latest release: never something to download.
            ids.add(HARMONY_WORKSHOP_ID);
            Map<String, String> v = PhoneVotes.switchedOn() ? PhoneVotes.cached(app) : Collections.emptyMap();
            String fver = ver;
            ui.post(() -> {
                mine = ids;
                mineNames = names;
                owned = have;
                gameVersion = fver;
                votes = v;
                infoLoaded = true;
                if (sortIsMine() || hideMine || phoneFilter != 0) refilter();
                else adapter.notifyDataSetChanged();
                if (detail != null) {
                    bindDetailAction();   // "In your mods" once its add is through
                    if (!detailItem.collection) bindDetailTag(detailItem);
                }
            });
            Map<String, String> latest = v;
            if (PhoneVotes.switchedOn()) {
                Map<String, String> fresh = PhoneVotes.refresh(app);
                if (fresh != null) {
                    latest = fresh;
                    ui.post(() -> tags(fresh));
                }
            }
            loadShelf(app, latest);
        }, "rd-wb-info").start();
    }

    /** L6: the shelf, only mods whose badge says "Works on phone" (PhoneVotes.shelfIds). Worker thread. */
    private void loadShelf(Context app, Map<String, String> v) {
        ModNotes.Notes notes = ModNotes.load(app);
        if (shelfAsked || !PhoneVotes.shelfOn()) return;
        shelfAsked = true;
        List<Long> want = new ArrayList<>();
        for (String id : PhoneVotes.shelfIds(notes, v, 40)) {
            try { want.add(Long.parseLong(id)); } catch (NumberFormatException ignored) {}
        }
        List<WorkshopApi.Item> got;
        try { got = WorkshopApi.get().details(want); }
        catch (Exception e) { android.util.Log.i("RimDroid/Workshop", "shelf not loaded: " + e); return; }
        Map<Long, WorkshopApi.Item> byId = new java.util.HashMap<>();
        for (WorkshopApi.Item it : got) byId.put(it.id, it);
        List<WorkshopApi.Item> ordered = new ArrayList<>();
        for (Long id : want) {
            WorkshopApi.Item it = byId.get(id);
            if (it == null || it.collection) continue;
            // Updated since our check: off the shelf, unless players' votes put it there.
            if (notes.updatedSince(String.valueOf(id), it.timeUpdated) && !PhoneVotes.WORKS.equals(v.get(String.valueOf(id)))) continue;
            ordered.add(it);
        }
        ui.post(() -> {
            if (isFinishing()) return;
            shelfItems.clear();
            shelfItems.addAll(ordered);
            adapter.notifyDataSetChanged();
        });
    }

    /** The shelf shows on the front page only: no search, no filters, not My mods. */
    private boolean shelfShown() {
        return !shelfItems.isEmpty() && PhoneVotes.shelfOn() && !sortIsMine() && query.text.isEmpty()
                && query.filterCount() == 0 && phoneFilter == 0 && !hideMine && !ownedOnly;
    }

    private String vote(WorkshopApi.Item it) { return votes.get(String.valueOf(it.id)); }

    /** We checked this mod ourselves and it works: counts as a Works vote in the one phone badge. */
    private boolean checked(WorkshopApi.Item it) {
        return !it.collection && ModNotes.load(this).testedNow(String.valueOf(it.id), it.timeUpdated);
    }

    /** We checked an older version: the Workshop's newest came out after our check. */
    private boolean updatedSince(WorkshopApi.Item it) {
        return !it.collection && ModNotes.load(this).updatedSince(String.valueOf(it.id), it.timeUpdated);
    }

    // ---- Loading ----

    private void reload() {
        generation++;
        loaded.clear();
        shown.clear();
        cursor = "*";
        total = -1;
        endReached = false;
        loadFailed = false;
        offline = false;
        missed = 0;
        loading = false;
        emptyPagesInARow = 0;
        adapter.notifyDataSetChanged();
        list.scrollToPosition(0);
        emptyBox.setVisibility(View.GONE);
        showSkeleton();
        updateCount();
        if (sortIsMine()) loadMine();
        else loadMore();
    }

    private void tryAgain() {
        long mod = missed;
        reload();
        if (mod > 0) openDetailById(mod);
    }

    /** The first page is on its way: glass placeholders shaped like the page, with a shimmer. */
    private void showSkeleton() {
        if (listArea == null) return;
        if (skeleton != null) listArea.removeView(skeleton);
        boolean shelf = PhoneVotes.shelfOn() && !sortIsMine() && query.text.isEmpty() && query.filterCount() == 0
                && phoneFilter == 0 && !hideMine && !ownedOnly;
        skeleton = new WorkshopSkeleton(this, port, listSpan, shelf);
        // Above the list, below the empty / offline message.
        listArea.addView(skeleton, 1, new FrameLayout.LayoutParams(-1, -1));
        list.setVisibility(View.INVISIBLE);
    }

    /** Mods arrived: the placeholders fade out top to bottom as the real items rise in. */
    private void revealList() {
        if (skeleton == null) return;
        WorkshopSkeleton s = skeleton;
        skeleton = null;
        list.setVisibility(View.VISIBLE);
        revealUntil = Motion.on(this) ? android.os.SystemClock.uptimeMillis() + 600 : 0;
        s.reveal(() -> listArea.removeView(s));
    }

    /** Nothing to show (offline, or no results): the message replaces the placeholders at once. */
    private void dropSkeleton() {
        if (skeleton != null) listArea.removeView(skeleton);
        skeleton = null;
        list.setVisibility(View.VISIBLE);
    }

    private void loadMore() {
        if (loading || endReached || loadFailed || sortIsMine()) return;
        loading = true;
        int gen = generation;
        WorkshopApi.Query q = query.copy();
        if (ownedOnly) for (int i = 0; i < q.dlc.length; i++) if (!owned[i] && q.dlc[i] == 0) q.dlc[i] = -1;
        String at = cursor;
        adapter.notifyFooter();
        work.execute(() -> {
            WorkshopApi.Page p = null;
            Exception err = null;
            try { p = WorkshopApi.get().query(q, at, PAGE); }
            catch (Exception e) { err = e; }
            WorkshopApi.Page page = p;
            Exception failed = err;
            ui.post(() -> {
                if (gen != generation || isFinishing()) return;
                loading = false;
                if (page == null) {
                    android.util.Log.w("RimDroid/Workshop", "query failed: " + failed);
                    loadFailed = true;
                    if (shown.isEmpty()) showOffline();
                    adapter.notifyFooter();
                    return;
                }
                total = page.total;
                boolean same = page.nextCursor == null || page.nextCursor.isEmpty() || page.nextCursor.equals(cursor);
                cursor = page.nextCursor;
                if (page.items.isEmpty() || same) endReached = true;
                // A mod that moved down the ranking meanwhile comes again with the next page.
                Set<Long> there = new HashSet<>();
                for (WorkshopApi.Item it : loaded) there.add(it.id);
                int before = shown.size();
                for (WorkshopApi.Item it : page.items) {
                    if (!there.add(it.id)) continue;
                    loaded.add(it);
                    if (passes(it)) shown.add(it);
                }
                int added = shown.size() - before;
                if (!shown.isEmpty()) revealList();
                adapter.notifyDataSetChanged();
                updateCount();
                // Our own filters can leave a page nearly empty: fetch on, a few pages at most.
                emptyPagesInARow = added < 6 ? emptyPagesInARow + 1 : 0;
                boolean more = !endReached && shown.size() < 18 && emptyPagesInARow < 8;
                if (shown.isEmpty() && !more) showNothing();
                else emptyBox.setVisibility(View.GONE);
                if (more) loadMore();
            });
        });
    }

    private void loadMine() {
        loading = true;
        int gen = generation;
        adapter.notifyFooter();
        work.execute(() -> {
            // The list of what the game has comes first.
            for (int i = 0; i < 50 && !infoLoaded; i++) {
                try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            }
            List<Long> ids = new ArrayList<>(mine);
            List<WorkshopApi.Item> got = null;
            Exception err = null;
            try { got = WorkshopApi.get().details(ids); }
            catch (Exception e) { err = e; }
            List<WorkshopApi.Item> items = got;
            Exception failed = err;
            ui.post(() -> {
                if (gen != generation || isFinishing()) return;
                loading = false;
                endReached = true;
                if (items == null) {
                    android.util.Log.w("RimDroid/Workshop", "details failed: " + failed);
                    showOffline();
                    adapter.notifyFooter();
                    return;
                }
                List<WorkshopApi.Item> sorted = new ArrayList<>(items);
                sorted.sort((a, b) -> a.title.compareToIgnoreCase(b.title));
                loaded.addAll(sorted);
                total = sorted.size();
                String words = query.text.toLowerCase(Locale.ROOT);
                for (WorkshopApi.Item it : sorted) {
                    if (!words.isEmpty() && !it.title.toLowerCase(Locale.ROOT).contains(words)) continue;
                    if (passes(it)) shown.add(it);
                }
                if (!shown.isEmpty()) revealList();
                adapter.notifyDataSetChanged();
                updateCount();
                if (shown.isEmpty()) showNothing();
            });
        });
    }

    /** Our own filters (Steam has no idea how a mod does on phones). */
    private boolean passes(WorkshopApi.Item it) {
        if (hideMine && !sortIsMine() && have(it)) return false;
        if (phoneFilter == 0) return true;
        return phoneFilter == 1 ? PhoneVotes.works(vote(it), checked(it)) : PhoneVotes.untested(vote(it), checked(it));
    }

    private void refilter() {
        if (sortIsMine() || loadFailed) { reload(); return; }
        shown.clear();
        for (WorkshopApi.Item it : loaded) if (passes(it)) shown.add(it);
        adapter.notifyDataSetChanged();
        updateCount();
        if (shown.isEmpty() && endReached) showNothing();
        else {
            emptyBox.setVisibility(View.GONE);
            if (shown.isEmpty()) showSkeleton(); else revealList();
        }
        if (!endReached && shown.size() < 18) { emptyPagesInARow = 0; loadMore(); }
    }

    private TextView emptyRetry;

    private void showEmpty(String title, String meta) {
        dropSkeleton();
        emptyTitle.setText(title);
        emptyMeta.setText(meta);
        emptyRetry.setVisibility(View.GONE);
        emptyBox.setVisibility(View.VISIBLE);
    }

    /** The list came, and nothing in it is to be shown. */
    private void showNothing() {
        if (sortIsMine() && loaded.isEmpty()) showEmpty(getString(R.string.pd_wb_mine_empty), getString(R.string.pd_wb_mine_empty_meta));
        else showEmpty(getString(R.string.pd_wb_empty), getString(R.string.pd_wb_empty_meta));
    }

    /** Steam couldn't be reached: say so in the header too (not "Loading…"), with a retry. */
    private void showOffline() {
        offline = true;
        showEmpty(getString(R.string.pd_ws_offline), getString(R.string.pd_ws_offline_meta));
        emptyRetry.setVisibility(View.VISIBLE);
        if (countLine != null) countLine.setText(getString(R.string.pd_ws_offline));
    }

    private void updateCount() {
        if (countLine == null) return;
        if (sortIsMine()) {
            countLine.setText(total < 0 ? getString(R.string.pd_wb_loading) : getString(R.string.pd_wb_mine_count, total));
            return;
        }
        if (total < 0) { countLine.setText(getString(R.string.pd_wb_looking)); return; }
        String n = total == 1 ? getString(R.string.pd_wb_one_result)
                : getString(R.string.pd_wb_results, NumberFormat.getIntegerInstance().format(total));
        countLine.setText(n);
    }

    // ---- The cards ----

    private static String compact(long n) {
        if (n >= 1_000_000) return trim(n / 1_000_000f) + "M";
        if (n >= 1_000) return trim(n / 1_000f) + "K";
        return String.valueOf(n);
    }

    private static String trim(float v) {
        return v >= 100 ? String.valueOf(Math.round(v)) : String.format(Locale.US, "%.1f", v).replace(".0", "");
    }

    private static String stars(WorkshopApi.Item it) {
        return "★ " + String.format(Locale.US, "%.1f", Math.max(0f, Math.min(1f, it.score)) * 5f);
    }

    private static String size(long bytes) {
        if (bytes <= 0) return "";
        if (bytes >= 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f GB", bytes / (1024f * 1024 * 1024));
        if (bytes >= 1024L * 1024) return String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024));
        return Math.max(1, bytes / 1024) + " kB";
    }

    /** "★ 4.8 · 980K players", or the collection's size. */
    private String meta(WorkshopApi.Item it) {
        if (it.collection) return getString(R.string.pd_wb_collection, it.children.size());
        return stars(it) + " · " + getString(R.string.pd_wb_players, compact(it.subscriptions));
    }

    /** The phone line under a card: the tally's verdict, or "not tested yet". */
    private void bindPhone(TextView t, WorkshopApi.Item it) {
        // Made for another RimWorld: the first thing to know before its + is tapped.
        if (otherVersion(it)) {
            t.setVisibility(View.VISIBLE);
            t.setText(versionFit(it));
            t.setTextColor(PdUi.WARN);
            return;
        }
        // No longer updated says more than any phone verdict: the list shows it as the detail page does.
        ModNotes.Note gone = it.collection ? null : ModNotes.load(this).find(String.valueOf(it.id), null);
        if (gone != null && gone.abandoned()) {
            t.setVisibility(View.VISIBLE);
            t.setText(ModNotes.badge(this, gone));
            t.setTextColor(ModNotes.color(gone));
            return;
        }
        if (!PhoneVotes.switchedOn() || it.collection) { t.setVisibility(View.GONE); return; }
        String v = vote(it);
        boolean since = updatedSince(it), ours = checked(it) || since;
        String badge = PhoneVotes.badge(this, v, ours, since);
        // Harmony ships inside the app, so it runs on every phone: no "not tested yet" for it.
        // And none for a mod whose reports are being checked.
        if (badge == null && (it.id == HARMONY_WORKSHOP_ID || PhoneVotes.HOLD.equals(v))) { t.setVisibility(View.GONE); return; }
        t.setVisibility(View.VISIBLE);
        // One phone badge: a mod nobody has run on a phone yet says so, on our list or not.
        if (badge == null) {
            t.setText(R.string.pd_wb_untested);
            t.setTextColor(PdUi.FAINT);
        } else {
            t.setText(badge);
            t.setTextColor(PhoneVotes.color(v, ours, since));
        }
    }

    private static final int STATE_ADD = 0, STATE_BUSY = 1, STATE_HAVE = 2;

    private int state(WorkshopApi.Item it) {
        if (it.id == HARMONY_WORKSHOP_ID) return STATE_HAVE;   // built in, kept at its latest release
        if (WorkshopDownload.get().busyWith(it.id)) return STATE_BUSY;
        if (have(it)) return STATE_HAVE;
        return STATE_ADD;
    }

    private boolean have(WorkshopApi.Item it) {
        return mine.contains(it.id) || (it.title != null && mineNames.contains(nameKey(it.title)));
    }

    private static String nameKey(String name) {
        return name.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
    }

    /** The round button on a card: +, a spinner while it downloads, a tick once it is in. */
    private void bindAddButton(FrameLayout holder, WorkshopApi.Item it) {
        int st = state(it);
        String shows = it.id + ":" + st;
        if (shows.equals(holder.getTag())) return;   // a running download asks at every percent
        holder.setTag(shows);
        holder.removeAllViews();
        holder.setContentDescription(st == STATE_HAVE ? getString(R.string.pd_wb_have_it)
                : st == STATE_BUSY ? getString(R.string.pd_wb_adding) : getString(R.string.pd_wb_add_short) + " " + it.title);
        if (st == STATE_BUSY) {
            holder.setBackground(PdUi.rounded(0xE6202226, 0x26FFFFFF, this, 100));
            ProgressBar pb = new ProgressBar(this);
            pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(PdUi.TEXT));
            holder.addView(pb, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
            holder.setOnClickListener(null);
            holder.setClickable(false);
            return;
        }
        ImageView ic = new ImageView(this);
        ic.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        ic.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (st == STATE_HAVE) {
            holder.setBackground(PdUi.rounded(0xE6202226, 0x408FD28A, this, 100));
            ic.setImageResource(R.drawable.ic_pd_check);
            holder.setOnClickListener(v -> openDetail(it));
        } else {
            holder.setBackground(PdUi.pressable(this, PdUi.rounded(0xFFF3EFE6, 0, this, 100), 100));
            ic.setImageResource(R.drawable.ic_pd_plus);
            ic.setColorFilter(PdUi.ON_PRIMARY);
            holder.setOnClickListener(v -> add(it));
        }
        holder.setClickable(true);
        holder.addView(ic, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
    }

    private final class Holder extends RecyclerView.ViewHolder {
        final ImageView image;
        final TextView title, meta, phone;
        final FrameLayout addButton;
        /** The mod on it now. */
        WorkshopApi.Item item;
        Holder(View v, ImageView image, TextView title, TextView meta, TextView phone, FrameLayout addButton) {
            super(v);
            this.image = image; this.title = title; this.meta = meta; this.phone = phone; this.addButton = addButton;
        }
    }

    /** A 16:10 picture box. */
    private static final class Frame16x10 extends FrameLayout {
        Frame16x10(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(width * 10 / 16, MeasureSpec.EXACTLY));
        }
    }

    private final class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        static final int CARD = 0, FOOTER = 1, SHELF = 2;

        // A card stays with its mod when the list is bound again, and so does its picture.
        Adapter() { setHasStableIds(true); }

        @Override public long getItemId(int position) {
            int type = getItemViewType(position);
            return type == CARD ? shown.get(position - off()).id : -1 - type;
        }

        private int off() { return shelfShown() ? 1 : 0; }

        @Override public int getItemCount() { return off() + shown.size() + (footerShown() ? 1 : 0); }

        private boolean footerShown() { return !shown.isEmpty() && (loading || loadFailed); }

        void notifyFooter() { notifyDataSetChanged(); }

        @Override public int getItemViewType(int position) {
            int o = off();
            if (position < o) return SHELF;
            return position - o < shown.size() ? CARD : FOOTER;
        }

        @NonNull @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            if (type == SHELF) return makeShelf();
            if (type == FOOTER) {
                TextView t = PdUi.text(WorkshopBrowser.this, "", 14, 500, PdUi.MUTED);
                t.setGravity(Gravity.CENTER);
                t.setMinHeight(dp(56));
                t.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
                return new RecyclerView.ViewHolder(t) {};
            }
            return port ? makeRow(parent) : makeCard(parent);
        }

        @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder vh, int position) {
            riseIn(vh.itemView, position);
            if (vh instanceof Shelf) { bindShelf((Shelf) vh); return; }
            if (!(vh instanceof Holder)) {
                TextView t = (TextView) vh.itemView;
                t.setText(loadFailed ? getString(R.string.pd_wb_load_failed) : getString(R.string.pd_wb_loading));
                t.setOnClickListener(loadFailed ? v -> { loadFailed = false; loadMore(); } : null);
                return;
            }
            Holder h = (Holder) vh;
            WorkshopApi.Item it = shown.get(position - off());
            h.item = it;
            h.title.setText(it.title);
            h.meta.setText(meta(it));
            bindPhone(h.phone, it);
            WorkshopImages.load(h.image, it.preview, port ? dp(140) : Math.max(dp(320), list.getWidth() / listSpan));
            bindAddButton(h.addButton, it);
            h.itemView.setOnClickListener(v -> openDetail(it));
        }

        /** A card kept aside while it was off the screen missed what its button should say by now. */
        @Override public void onViewAttachedToWindow(@NonNull RecyclerView.ViewHolder vh) { freshButton(vh); }
    }

    /** Only the + on the cards: a running download changes nothing else in the list. */
    private void freshButtons() {
        if (list == null) return;
        for (int i = 0; i < list.getChildCount(); i++) freshButton(list.getChildViewHolder(list.getChildAt(i)));
    }

    private void freshButton(RecyclerView.ViewHolder vh) {
        if (vh instanceof Holder) {
            Holder h = (Holder) vh;
            if (h.item != null) bindAddButton(h.addButton, h.item);
        } else if (vh instanceof Shelf) {
            for (Holder h : ((Shelf) vh).cards) bindAddButton(h.addButton, h.item);
        }
    }

    /**
     * Right after the first page lands, the first items rise in (Motion's list rule: 22 dp on Smooth,
     * 25 ms apart, at most 8; off when easing off).
     */
    private void riseIn(View v, int position) {
        Motion.stop(v);
        if (android.os.SystemClock.uptimeMillis() > revealUntil || !Motion.extras(this)) {
            v.setAlpha(1f);
            v.setTranslationY(0f);
            return;
        }
        int line = port ? position : position / Math.max(1, listSpan);
        if (line >= Motion.ROW_MAX) {
            v.setAlpha(1f);
            v.setTranslationY(0f);
            return;
        }
        v.setAlpha(0f);
        v.setTranslationY(dp(Motion.ROW_RISE_DP));
        long delay = Motion.ROW_GAP_MS * line;
        Motion.spring(v, Motion.SMOOTH).setStartDelay(delay).translationY(0f).start();
        Motion.fadeAlong(v, 1f, delay);
    }

    /** L6: a title and a row of small cards that scrolls sideways. */
    private static final class Shelf extends RecyclerView.ViewHolder {
        final LinearLayout row;
        /** The cards in the row, in their order. */
        final List<Holder> cards = new ArrayList<>();
        Shelf(View v, LinearLayout row) { super(v); this.row = row; }
    }

    private Shelf makeShelf() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
        TextView title = PdUi.text(this, getString(R.string.pd_wb_shelf), 17, 700, PdUi.TEXT);
        title.setPadding(dp(4), dp(4), dp(4), dp(8));
        box.addView(title);
        android.widget.HorizontalScrollView sc = new android.widget.HorizontalScrollView(this);
        sc.setHorizontalScrollBarEnabled(false);
        PdUi.fadeH(sc);
        sc.setClipToPadding(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        sc.addView(row, new FrameLayout.LayoutParams(-2, -2));
        box.addView(sc, new LinearLayout.LayoutParams(-1, -2));
        return new Shelf(box, row);
    }

    private void bindShelf(Shelf shelf) {
        LinearLayout row = shelf.row;
        List<Holder> cards = shelf.cards;
        // Wider with larger text, so a card holds as many words as before.
        int w = Math.round(dp(port ? 168 : 200) * Math.max(1f, Math.min(1.3f, getResources().getConfiguration().fontScale)));
        // The cards stay and only say what is new: forty built again with every change held the list up.
        while (cards.size() > shelfItems.size()) row.removeView(cards.remove(cards.size() - 1).itemView);
        for (int i = 0; i < shelfItems.size(); i++) {
            WorkshopApi.Item it = shelfItems.get(i);
            Holder h;
            if (i < cards.size()) h = cards.get(i);
            else {
                h = makeCard(row);
                h.itemView.setLayoutParams(new LinearLayout.LayoutParams(w, -1));   // all as tall as the tallest
                ((LinearLayout.LayoutParams) h.itemView.getLayoutParams()).setMarginEnd(dp(10));
                cards.add(h);
                row.addView(h.itemView);
            }
            h.item = it;
            h.title.setText(it.title);
            ModNotes.Note note = ModNotes.load(this).find(String.valueOf(it.id), null);
            // No longer updated goes on the phone line (bindPhone), not twice.
            String nb = note != null && note.abandoned() ? null : ModNotes.badge(this, note);
            h.meta.setText(nb != null ? nb : meta(it));
            h.meta.setTextColor(nb != null ? ModNotes.color(note) : PdUi.MUTED);
            bindPhone(h.phone, it);
            WorkshopImages.load(h.image, it.preview, w);
            bindAddButton(h.addButton, it);
            h.itemView.setOnClickListener(v -> openDetail(it));
        }
    }

    private Holder makeCard(ViewGroup parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(GlassLook.pressable(this, PdUi.CARD_RADIUS));
        card.setClipToOutline(true);
        card.setClickable(true);
        card.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
        Frame16x10 pic = new Frame16x10(this);
        pic.setBackgroundColor(0xFF22252A);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        pic.addView(image, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout add = new FrameLayout(this);
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP | Gravity.END);
        alp.setMargins(0, dp(8), dp(8), 0);
        pic.addView(add, alp);
        card.addView(pic, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(12), dp(10), dp(12), dp(12));
        TextView title = PdUi.oneLine(PdUi.text(this, "", 15, 700, PdUi.TEXT));
        words.addView(title);
        TextView meta = PdUi.lines(PdUi.text(this, "", 12.5f, 500, PdUi.MUTED), 2);
        meta.setPadding(0, dp(3), 0, 0);
        words.addView(meta);
        TextView phone = PdUi.lines(PdUi.text(this, "", 12, 600, PdUi.FAINT), 2);
        phone.setPadding(0, dp(3), 0, 0);
        words.addView(phone);
        card.addView(words);
        return new Holder(card, image, title, meta, phone, add);
    }

    private Holder makeRow(ViewGroup parent) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(8), dp(12), dp(8));
        row.setBackground(GlassLook.pressable(this, PdUi.CARD_RADIUS));
        row.setClickable(true);
        row.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
        FrameLayout pic = new FrameLayout(this);
        pic.setBackground(PdUi.rounded(0xFF22252A, 0, this, 14));
        pic.setClipToOutline(true);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        pic.addView(image, new FrameLayout.LayoutParams(-1, -1));
        row.addView(pic, new LinearLayout.LayoutParams(dp(112), dp(70)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(12), 0, dp(10), 0);
        TextView title = PdUi.text(this, "", 15, 700, PdUi.TEXT);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        words.addView(title);
        TextView meta = PdUi.lines(PdUi.text(this, "", 12.5f, 500, PdUi.MUTED), 2);
        meta.setPadding(0, dp(3), 0, 0);
        words.addView(meta);
        // Three lines: a row leaves little room beside its picture on a small phone with large text.
        TextView phone = PdUi.lines(PdUi.text(this, "", 12, 600, PdUi.FAINT), 3);
        phone.setPadding(0, dp(2), 0, 0);
        words.addView(phone);
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        FrameLayout add = new FrameLayout(this);
        row.addView(add, new LinearLayout.LayoutParams(dp(40), dp(40)));
        return new Holder(row, image, title, meta, phone, add);
    }

    // ---- Filters ----

    /** Every filter Steam's Workshop page has, and ours, in one sheet. Changes apply on Show results. */
    private void showFilters() {
        WorkshopApi.Query draft = query.copy();
        int[] phone = { phoneFilter };
        boolean[] mineOff = { hideMine }, ownOnly = { ownedOnly };
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(4), 0, dp(4), 0);
        Runnable[] redraw = new Runnable[1];
        redraw[0] = () -> {
            box.removeAllViews();
            if (!draft.text.isEmpty()) {
                section(box, R.string.pd_wb_in_search);
                ChipGroup g = group(box);
                int[] labels = { R.string.pd_wb_in_all, R.string.pd_wb_in_title, R.string.pd_wb_in_description };
                for (int i = 0; i < 3; i++) {
                    int target = i;
                    g.addView(chip(getString(labels[i]), draft.textTarget == i, v -> { draft.textTarget = target; redraw[0].run(); }));
                }
            }
            section(box, R.string.pd_wb_type);
            ChipGroup types = group(box);
            String[] typeTags = { "Mod", "Translation", "Scenario" };
            int[] typeLabels = { R.string.pd_wb_type_mod, R.string.pd_wb_type_translation, R.string.pd_wb_type_scenario };
            for (int i = 0; i < typeTags.length; i++) {
                String tag = typeTags[i];
                types.addView(chip(getString(typeLabels[i]), draft.tags.contains(tag), v -> { toggleTag(draft, tag); redraw[0].run(); }));
            }
            section(box, R.string.pd_wb_version);
            ChipGroup vers = group(box);
            for (String ver : versions()) {
                vers.addView(chip(ver, draft.tags.contains(ver), v -> { toggleTag(draft, ver); redraw[0].run(); }));
            }
            section(box, R.string.pd_wb_expansions);
            TextView hint = PdUi.text(this, getString(R.string.pd_wb_expansions_meta), 12.5f, 400, PdUi.FAINT);
            hint.setPadding(dp(6), 0, 0, dp(8));
            box.addView(hint);
            ChipGroup dlc = group(box);
            for (int i = 0; i < WorkshopApi.DLC_NAMES.length; i++) {
                int idx = i;
                String nm = WorkshopApi.DLC_NAMES[i];
                int st = draft.dlc[i];
                String label = st > 0 ? getString(R.string.pd_wb_needs_x, nm) : st < 0 ? getString(R.string.pd_wb_without_x, nm) : nm;
                TextView c = chip(label, st > 0, v -> {
                    draft.dlc[idx] = draft.dlc[idx] == 0 ? 1 : draft.dlc[idx] > 0 ? -1 : 0;
                    redraw[0].run();
                });
                if (st < 0) {
                    c.setBackground(PdUi.pressable(this, PdUi.rounded(0x2EE8A07A, 0x66E8A07A, this, PdUi.BUTTON_RADIUS), PdUi.BUTTON_RADIUS));
                    c.setTextColor(PdUi.WARN);
                }
                dlc.addView(c);
            }
            box.addView(toggleRow(R.string.pd_wb_owned_only, ownOnly[0], on -> ownOnly[0] = on));
            section(box, R.string.pd_wb_show);
            ChipGroup show = group(box);
            show.addView(chip(getString(R.string.pd_wb_items), !draft.collections, v -> { draft.collections = false; redraw[0].run(); }));
            show.addView(chip(getString(R.string.pd_wb_collections), draft.collections, v -> { draft.collections = true; redraw[0].run(); }));
            box.addView(toggleRow(R.string.pd_wb_incompatible, draft.incompatibleOnly, on -> draft.incompatibleOnly = on));
            dateSection(box, R.string.pd_wb_created, draft, true, redraw);
            dateSection(box, R.string.pd_wb_updated_when, draft, false, redraw);
            if (PhoneVotes.switchedOn()) {
                section(box, R.string.pd_wb_on_phones);
                ChipGroup ph = group(box);
                int[] labels = { R.string.pd_wb_phone_any, R.string.pd_wb_phone_works, R.string.pd_wb_phone_untested };
                for (int i = 0; i < labels.length; i++) {
                    int pick = i;
                    ph.addView(chip(getString(labels[i]), phone[0] == i, v -> { phone[0] = pick; redraw[0].run(); }));
                }
            }
            box.addView(toggleRow(R.string.pd_wb_hide_mine, mineOff[0], on -> mineOff[0] = on));
            TextView reset = PdUi.ghostButton(this, getString(R.string.pd_wb_reset), v -> {
                WorkshopApi.Query fresh = new WorkshopApi.Query();
                draft.tags.clear();
                java.util.Arrays.fill(draft.dlc, 0);
                draft.collections = false;
                draft.incompatibleOnly = false;
                draft.createdFrom = draft.createdTo = draft.updatedFrom = draft.updatedTo = 0;
                draft.textTarget = fresh.textTarget;
                phone[0] = 0;
                mineOff[0] = false;
                ownOnly[0] = false;
                redraw[0].run();
            });
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, dp(44));
            rl.topMargin = dp(18);
            box.addView(reset, rl);
        };
        redraw[0].run();
        new Sheet(this, getString(R.string.pd_wb_filters))
                .icon(R.drawable.ic_pd_filter, Sheet.TINT_AMBER)
                .content(box)
                .wide()
                .confirm(getString(R.string.pd_wb_apply), false, () -> {
                    draft.text = query.text;
                    draft.sort = query.sort;
                    draft.days = query.days;
                    query = draft;
                    phoneFilter = phone[0];
                    hideMine = mineOff[0];
                    ownedOnly = ownOnly[0];
                    updateFiltersButton();
                    reload();
                })
                .show();
    }

    /** The game's own version first, then the rest, newest first. */
    private List<String> versions() {
        List<String> out = new ArrayList<>();
        out.add("1.7");
        for (String v : VERSIONS) out.add(v);
        if (!gameVersion.isEmpty() && !out.contains(gameVersion)) out.add(0, gameVersion);
        return out;
    }

    private static void toggleTag(WorkshopApi.Query q, String tag) {
        if (!q.tags.remove(tag)) q.tags.add(tag);
    }

    private void section(LinearLayout box, int label) {
        TextView t = PdUi.section(this, getString(label));
        t.setPadding(dp(6), dp(16), 0, dp(8));
        box.addView(t);
    }

    private ChipGroup group(LinearLayout box) {
        ChipGroup g = new ChipGroup(this);
        g.setChipSpacingHorizontal(dp(8));
        g.setChipSpacingVertical(dp(8));
        box.addView(g, new LinearLayout.LayoutParams(-1, -2));
        return g;
    }

    private interface OnToggle { void set(boolean on); }

    private View toggleRow(int label, boolean on, OnToggle onToggle) {
        MaterialSwitch sw = PdUi.toggle(this, on);
        sw.setOnCheckedChangeListener((b, v) -> onToggle.set(v));
        LinearLayout row = PdUi.row(this, getString(label), null, sw);
        row.setOnClickListener(v -> sw.toggle());
        LinearLayout g = PdUi.group(this);
        PdUi.addRow(g, row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        g.setLayoutParams(lp);
        return g;
    }

    /** Made / Updated: quick windows, or two dates from a calendar, as Steam's date filter. */
    private void dateSection(LinearLayout box, int label, WorkshopApi.Query q, boolean created, Runnable[] redraw) {
        section(box, label);
        ChipGroup g = group(box);
        long now = System.currentTimeMillis() / 1000;
        long from = created ? q.createdFrom : q.updatedFrom, to = created ? q.createdTo : q.updatedTo;
        long[] spans = { 0, 7, 30, 90, 365 };
        int[] labels = { R.string.pd_wb_any_time, R.string.pd_wb_past_week, R.string.pd_wb_past_month,
                R.string.pd_wb_past_3months, R.string.pd_wb_past_year };
        boolean matched = false;
        for (int i = 0; i < spans.length; i++) {
            long days = spans[i];
            boolean on = days == 0 ? from == 0 && to == 0 : to == 0 && from > 0 && Math.abs((now - from) / 86400 - days) <= 1;
            matched |= on;
            g.addView(chip(getString(labels[i]), on, v -> {
                long f = days == 0 ? 0 : now - days * 86400;
                if (created) { q.createdFrom = f; q.createdTo = 0; } else { q.updatedFrom = f; q.updatedTo = 0; }
                redraw[0].run();
            }));
        }
        String custom = matched ? getString(R.string.pd_wb_pick_dates)
                : DateUtils.formatDateRange(this, from * 1000, Math.max(from, to > 0 ? to : now) * 1000,
                        DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_SHOW_YEAR);
        g.addView(chip(custom, !matched, v -> {
            MaterialDatePicker<androidx.core.util.Pair<Long, Long>> picker = MaterialDatePicker.Builder.dateRangePicker()
                    .setTitleText(getString(label))
                    .build();
            picker.addOnPositiveButtonClickListener(sel -> {
                if (sel == null || sel.first == null) return;
                long f = sel.first / 1000, t = (sel.second != null ? sel.second : sel.first) / 1000 + 86399;
                if (created) { q.createdFrom = f; q.createdTo = t; } else { q.updatedFrom = f; q.updatedTo = t; }
                redraw[0].run();
            });
            picker.show(getSupportFragmentManager(), "wb-dates");
        }));
    }

    // ---- Adding ----

    private boolean gameOpen() {
        if (!InstanceShortcuts.isGameRunning(this)) return false;
        new Sheet(this, getString(R.string.pd_ws_game_running)).icon(R.drawable.ic_pd_s_alert, Sheet.TINT_AMBER)
                .message(getString(R.string.pd_ws_game_running_meta))
                .ok(getString(android.R.string.ok), null).show();
        return true;
    }

    /** A mod its author never marked for the player's RimWorld, as far as anybody knows not working on it. */
    private boolean otherVersion(WorkshopApi.Item it) {
        return !it.collection && ModVersions.other(it.tags, gameVersion,
                ModVersions.works(String.valueOf(it.id), ModNotes.load(this), votes));
    }

    /** Add; a mod made for another RimWorld asks first, and offers the one for this version (ModVersions). */
    private void add(WorkshopApi.Item it) {
        if (game == null || gameOpen()) return;
        if (!otherVersion(it) || ModVersions.isKept(this, it.id, gameVersion)) { addNow(it); return; }
        ModNotes.Note to = maintainedInstead(it);
        String msg = getString(R.string.pd_mv_meta, gameVersion);
        if (to != null) msg += "\n\n" + getString(R.string.pd_mv_newer, gameVersion, to.replacementName);
        Sheet s = new Sheet(this, getString(R.string.pd_mv_title_one, it.title, newestVersion(it)))
                .icon(R.drawable.ic_pd_warning, Sheet.TINT_WARN)
                .message(msg);
        if (to != null) s.item(R.drawable.ic_pd_s_download, getString(R.string.pd_mv_use_one, gameVersion), () -> addById(to.replacementId));
        s.item(R.drawable.ic_pd_s_on, getString(R.string.pd_ms_get_anyway), () -> addAnyway(it));
        s.cancelLabel(getString(R.string.pd_ms_not_now)).show();
    }

    /** The player wants this one although it is made for another RimWorld: not asked again. */
    private void addAnyway(WorkshopApi.Item it) {
        if (otherVersion(it)) ModVersions.keep(this, Collections.singletonList(String.valueOf(it.id)), gameVersion);
        addNow(it);
    }

    /** The mod, and what it needs that the game does not have yet. */
    private void addNow(WorkshopApi.Item it) {
        if (game == null || gameOpen()) return;
        if (it.collection) {
            new Sheet(this, getString(R.string.pd_wb_add_collection_q))
                    .icon(R.drawable.ic_pd_s_download, Sheet.TINT_AMBER)
                    .message(it.title + "\n" + getString(R.string.pd_wb_collection_meta, it.children.size()))
                    .confirm(getString(R.string.pd_wb_add_collection), false, () -> startAdd(single(it), -1))
                    .show();
            return;
        }
        List<Long> missing = new ArrayList<>();
        for (Long c : it.children) if (!mine.contains(c) && !WorkshopDownload.get().busyWith(c)) missing.add(c);
        if (missing.isEmpty()) { startAdd(single(it), it.fileSize); return; }
        Haptics.play(list, Haptics.TAP);
        work.execute(() -> {
            List<WorkshopApi.Item> needs;
            try { needs = WorkshopApi.get().details(missing); }
            catch (Exception e) { needs = null; }
            List<WorkshopApi.Item> got = needs;
            ui.post(() -> {
                if (isFinishing()) return;
                if (got == null) { note(getString(R.string.pd_ws_offline), Haptics.ERROR); return; }
                List<WorkshopApi.Item> left = new ArrayList<>();
                for (WorkshopApi.Item n : got) if (!have(n)) left.add(n);
                askWithNeeds(it, left);
            });
        });
    }

    private Map<Long, String> single(WorkshopApi.Item it) {
        Map<Long, String> m = new LinkedHashMap<>();
        m.put(it.id, it.title);
        return m;
    }

    private void askWithNeeds(WorkshopApi.Item it, List<WorkshopApi.Item> needs) {
        if (needs.isEmpty()) { startAdd(single(it), it.fileSize); return; }
        String msg = needs.size() == 1 ? getString(R.string.pd_wb_needs_one, needs.get(0).title)
                : getString(R.string.pd_wb_needs_many, needs.size());
        LinearLayout rows = PdUi.group(this);
        List<WorkshopApi.Item> all = new ArrayList<>();
        all.add(it);
        all.addAll(needs);
        for (WorkshopApi.Item n : all) {
            TextView sz = PdUi.text(this, size(n.fileSize), 13, 500, PdUi.MUTED);
            PdUi.addRow(rows, PdUi.row(this, n.title, otherVersion(n) ? versionFit(n) : null, sz));
        }
        new Sheet(this, getString(R.string.pd_wb_add_q, it.title))
                .icon(R.drawable.ic_pd_s_download, Sheet.TINT_AMBER)
                .message(msg)
                .content(rows)
                .confirm(needs.size() == 1 ? getString(R.string.pd_wb_add_both) : getString(R.string.pd_wb_add_all_n, all.size()), false, () -> {
                    Map<Long, String> m = new LinkedHashMap<>();
                    for (WorkshopApi.Item n : needs) m.put(n.id, n.title);   // what it needs goes first
                    m.put(it.id, it.title);
                    long bytes = 0;
                    for (WorkshopApi.Item n : all) bytes += Math.max(0, n.fileSize);
                    startAdd(m, bytes);
                })
                .show();
    }

    /** Starts the download; a big one over mobile data asks first (L11). bytes < 0: not known. */
    private void startAdd(Map<Long, String> wanted, long bytes) {
        // Android's notification prompt pauses this screen: the add starts once it's answered,
        // so the tap that brought the prompt is never lost.
        if (PdUi.askNotificationsOnce(this)) { afterAsk = () -> startAdd(wanted, bytes); return; }
        Context app = getApplicationContext();
        GameInstance gi = game;
        // The zip and the unpacked mod sit side by side for a moment: about twice the size, plus some.
        long free = gi == null ? -1 : new java.io.File(gi.getGamePath()).getUsableSpace();
        if (bytes > 0 && free >= 0 && free < bytes * 2 + 100_000_000L) {
            note(getString(R.string.pd_wb_no_room, android.text.format.Formatter.formatShortFileSize(this, free)), Haptics.WARNING);
            return;
        }
        DataGuard.check(this, bytes, () -> {
            if (!WorkshopDownload.get().add(isFinishing() ? app : this, gi, wanted)) return;
            if (isFinishing()) return;
            Haptics.play(list, Haptics.SUCCESS);
            onDownloadChanged();
        });
    }

    @Override
    public void onDownloadChanged() {
        WorkshopDownload d = WorkshopDownload.get();
        boolean run = d.isRunning();
        if (runBar != null) runBar.setVisibility(run ? View.VISIBLE : View.GONE);
        if (run) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            int i = Math.max(1, d.index()), n = Math.max(i, d.total());
            boolean installing = d.installing();
            runTitle.setText(installing ? getString(R.string.pd_ws_installing) : getString(R.string.pd_ws_downloading, i, n));
            runMeta.setText(d.current() != null ? d.current() : "");
            runProgress.setIndeterminate(installing);
            if (!installing) runProgress.setProgress(d.percent());
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            WorkshopDownload.Result r = d.takeResult();
            if (r != null) showResult(r);
        }
        freshButtons();
        if (detail != null && detailItem != null) bindDetailAction();
    }

    private void showResult(WorkshopDownload.Result r) {
        List<String> got = new ArrayList<>(r.added);
        got.addAll(r.updated);
        if (!got.isEmpty()) loadGameInfo();   // the ticks on the cards
        if (!got.isEmpty() && r.failed.isEmpty() && r.otherVersion.isEmpty()) {
            String text = r.notSwitchedOn ? getString(R.string.pd_wb_added_off)
                    : got.size() == 1 ? getString(R.string.pd_wb_added_one, got.get(0))
                    : getString(R.string.pd_wb_added_many, got.size());
            if (!r.current.isEmpty()) text += "\n" + getString(R.string.pd_wb_current_n, r.current.size());
            note(text, Haptics.SUCCESS);
            return;
        }
        if (r.cancelled && got.isEmpty()) { note(getString(R.string.pd_ws_stopped), Haptics.SOFT); return; }
        if (got.isEmpty() && r.failed.isEmpty() && !r.current.isEmpty()) {
            note(getString(R.string.pd_wb_current_all), Haptics.SUCCESS);
            return;
        }
        Haptics.play(this, !got.isEmpty() ? Haptics.SUCCESS : Haptics.ERROR);
        StringBuilder msg = new StringBuilder();
        if (!got.isEmpty()) msg.append(String.join(", ", got)).append('\n')
                .append(getString(r.notSwitchedOn ? R.string.pd_ws_added_off : R.string.pd_ws_added_on));
        if (!r.current.isEmpty()) {
            if (msg.length() > 0) msg.append("\n\n");
            msg.append(getString(R.string.pd_wb_current_n, r.current.size()));
        }
        if (!r.otherVersion.isEmpty())
            msg.append("\n\n").append(getString(R.string.pd_mv_added, r.game, String.join(", ", r.otherVersion)));
        if (!r.failed.isEmpty()) {
            if (msg.length() > 0) msg.append("\n\n");
            msg.append(getString(R.string.pd_ws_failed, String.join(", ", r.failed)));
        }
        Sheet s = new Sheet(this, !got.isEmpty() ? getResources().getQuantityString(R.plurals.pd_ws_added, got.size(), got.size())
                : getString(R.string.pd_ws_none));
        s.icon(!got.isEmpty() ? R.drawable.ic_pd_s_check : R.drawable.ic_pd_s_alert, !got.isEmpty() ? Sheet.TINT_OK : Sheet.TINT_WARN);
        s.message(msg).ok(getString(android.R.string.ok), null).show();
    }

    /** A short notice, the app's glass pill. */
    private void note(CharSequence text, int haptic) {
        if (haptic >= 0) Haptics.play(this, haptic);
        if (note == null) {
            note = new Glass(this, 24);
            note.setOrientation(LinearLayout.HORIZONTAL);
            note.setGravity(Gravity.CENTER_VERTICAL);
            note.setMinimumHeight(dp(48));
            note.setPadding(dp(18), dp(10), dp(18), dp(10));
            note.setElevation(dp(12));
            noteText = PdUi.text(this, "", 14, 600, PdUi.TEXT);
            noteText.setMaxWidth(getResources().getDisplayMetrics().widthPixels - dp(80));
            note.addView(noteText);
            note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2,
                    (port ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL);
            if (port) lp.bottomMargin = dp(150); else lp.topMargin = dp(20);
            content.addView(note, lp);
        }
        noteText.setText(text);
        noteText.setTextColor(haptic == Haptics.ERROR ? PdUi.WARN : PdUi.TEXT);
        note.bringToFront();
        Motion.stop(note);
        note.setAlpha(0f);
        note.setTranslationY(-dp(10));
        Motion.spring(note, Motion.SMOOTH).translationY(0f).start();
        Motion.fadeAlong(note, 1f, 0);
        ui.removeCallbacks(hideNote);
        ui.postDelayed(hideNote, 3200);
    }

    private final Runnable hideNote = () -> {
        if (note == null) return;
        Motion.spring(note, Motion.QUICK).translationY(-dp(8)).start();
        Motion.fadeAlong(note, 0f, 0);
    };

    // ---- A mod's page ----

    private WorkshopApi.Item detailItem;
    private TextView detailAction;
    /** "Get this one anyway", under the main button when a maintained version is offered instead. */
    private TextView detailAlt;
    /** Beside the better one's name on an old mod's page: whether it is in the mods by now. */
    private TextView detailBetter;
    private LinearLayout needsBox;
    /** The mods listed in it, and which of them are there already. */
    private List<Object> needsShown;

    private void openDetailById(long id) {
        work.execute(() -> {
            List<WorkshopApi.Item> got;
            try { got = WorkshopApi.get().details(Collections.singletonList(id)); }
            catch (Exception e) { got = null; }
            List<WorkshopApi.Item> items = got;
            ui.post(() -> {
                if (isFinishing()) return;
                if (items == null) { missed = id; note(getString(R.string.pd_ws_offline), Haptics.ERROR); return; }
                if (items.isEmpty()) { note(getString(R.string.pd_wb_mod_gone), Haptics.WARNING); return; }
                openDetail(items.get(0));
            });
        });
    }

    private void openDetail(WorkshopApi.Item it) {
        if (detail != null) content.removeView(detail);
        detailItem = it;
        detail = buildDetail(it);
        content.addView(detail, new FrameLayout.LayoutParams(-1, -1));
        // A mod's page floats up 30 dp on Smooth, fading in, like the launcher's pages.
        detail.setAlpha(0f);
        detail.setTranslationY(dp(30));
        Motion.spring(detail, Motion.SMOOTH).translationY(0).start();
        Motion.fadeAlong(detail, 1f, 0);
        if (note != null) note.bringToFront();
        // The full page: the long description, every picture and what it needs.
        work.execute(() -> {
            List<WorkshopApi.Item> got;
            try { got = WorkshopApi.get().details(Collections.singletonList(it.id)); }
            catch (Exception e) { got = null; }
            List<WorkshopApi.Item> full = got;
            List<WorkshopApi.Item> needs = null;
            if (full != null && !full.isEmpty() && !full.get(0).children.isEmpty()) {
                try { needs = WorkshopApi.get().details(full.get(0).children); }
                catch (Exception ignored) { }
            }
            List<WorkshopApi.Item> kids = needs;
            ui.post(() -> {
                if (detailItem != it || full == null || full.isEmpty()) return;
                fillDetail(full.get(0), kids);
            });
        });
    }

    private void closeDetail() {
        // Opened straight on this mod (from the Mods page): back goes back there, not into the list.
        long asked = getIntent().getLongExtra(EXTRA_ITEM, -1);
        if (asked > 0 && detailItem != null && detailItem.id == asked) { finish(); return; }
        View d = detail;
        detail = null;
        detailItem = null;
        if (d == null) return;
        Motion.spring(d, Motion.QUICK).translationY(dp(30)).start();
        android.animation.Animator f = Motion.fadeAlong(d, 0f, 0);
        if (f != null) Motion.after(f, () -> content.removeView(d)); else content.removeView(d);
        if (getIntent().getLongExtra(EXTRA_ITEM, -1) > 0 && loaded.isEmpty() && !loading) reload();
    }

    private ImageView hero;
    private LinearLayout thumbs;
    private TextView descView, chipsLine;

    /** The open page's phone tag; gone where there is nothing to say. */
    private TextView detailTag;

    private void bindDetailTag(WorkshopApi.Item it) {
        String v = vote(it);
        boolean since = updatedSince(it), ours = checked(it) || since;
        String b = PhoneVotes.badge(this, v, ours, since);
        boolean show = PhoneVotes.switchedOn() && (b != null || it.id != HARMONY_WORKSHOP_ID && !PhoneVotes.HOLD.equals(v));
        // Once shown it keeps its place: the button under it must not move away from the finger that tapped it.
        detailTag.setVisibility(show ? View.VISIBLE : detailTag.getVisibility() == View.GONE ? View.GONE : View.INVISIBLE);
        if (show) PdUi.badge(detailTag, b != null ? b : getString(R.string.pd_wb_untested),
                b != null ? PhoneVotes.color(v, ours, since) : PdUi.MUTED);
    }

    /** The player said "looks wrong", or took it back: the tag goes or comes back on the page and in the list. */
    private void tagsAgain() {
        Context app = getApplicationContext();
        new Thread(() -> {
            Map<String, String> v = PhoneVotes.cached(app);
            ui.post(() -> tags(v));
        }, "rd-wb-tags").start();
    }

    private void tags(Map<String, String> v) {
        votes = v;
        if (phoneFilter != 0) refilter();
        else adapter.notifyDataSetChanged();
        if (detail != null && detailItem != null && !detailItem.collection) bindDetailTag(detailItem);
    }

    /** The large picture takes the whole width on an upright phone, else not quite half of it. */
    private int heroWidth() {
        int screen = dp(getResources().getConfiguration().screenWidthDp);
        return port ? Math.max(dp(400), screen) : Math.max(dp(560), screen * 46 / 100);
    }

    private View buildDetail(WorkshopApi.Item it) {
        FrameLayout page = new FrameLayout(this);
        page.setClickable(true);   // nothing under it takes touches
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setImageResource(HomeBackground.frosted(this));
        page.addView(art, new FrameLayout.LayoutParams(-1, -1));
        View dim = new View(this);
        dim.setBackgroundColor(0xB30D0C0B);
        page.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        GlassLook.scene(page, art, dim);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        page.addView(col, new FrameLayout.LayoutParams(-1, -1));

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setFillViewport(true);
        // The text fades out above the buttons instead of stopping in a hard line.
        PdUi.fadeV(sv);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(port ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        body.setPadding(dp(14), dp(14), dp(14), dp(14));
        body.setBaselineAligned(false);

        // Pictures.
        LinearLayout pics = new LinearLayout(this);
        pics.setOrientation(LinearLayout.VERTICAL);
        FrameLayout heroBox = new Frame16x10(this);
        heroBox.setBackground(PdUi.rounded(0xFF22252A, 0, this, PdUi.CARD_RADIUS));
        heroBox.setClipToOutline(true);
        hero = new ImageView(this);
        hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        heroBox.addView(hero, new FrameLayout.LayoutParams(-1, -1));
        ImageView back = PdUi.iconButton(this, R.drawable.ic_pd_back, getString(R.string.pd_back), v -> closeDetail());
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP | Gravity.START);
        blp.setMargins(dp(10), dp(10), 0, 0);
        heroBox.addView(back, blp);
        pics.addView(heroBox, new LinearLayout.LayoutParams(-1, -2));
        WorkshopImages.load(hero, it.preview, heroWidth());
        HorizontalScrollView ts = new HorizontalScrollView(this);
        ts.setHorizontalScrollBarEnabled(false);
        PdUi.fadeH(ts);
        thumbs = new LinearLayout(this);
        thumbs.setOrientation(LinearLayout.HORIZONTAL);
        ts.addView(thumbs);
        LinearLayout.LayoutParams tsl = new LinearLayout.LayoutParams(-1, -2);
        tsl.topMargin = dp(8);
        pics.addView(ts, tsl);
        body.addView(pics, port ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 0.46f));

        // Words.
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView title = PdUi.text(this, it.title, 22, 700, PdUi.TEXT);
        title.setMaxLines(3);
        words.addView(title);
        String when = it.timeUpdated > 0 ? getString(R.string.pd_wb_updated_ago,
                DateUtils.getRelativeTimeSpanString(it.timeUpdated * 1000L, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS)) : "";
        TextView sub = PdUi.text(this, when, 13, 500, PdUi.MUTED);
        sub.setPadding(0, dp(4), 0, 0);
        words.addView(sub);
        ChipGroup chips = new ChipGroup(this);
        chips.setChipSpacingHorizontal(dp(6));
        chips.setChipSpacingVertical(dp(6));
        if (!it.collection) {
            chips.addView(PdUi.badge(this, stars(it), PdUi.AMBER_TEXT));
            chips.addView(PdUi.badge(this, getString(R.string.pd_wb_players, compact(it.subscriptions)), PdUi.TEXT));
            if (it.fileSize > 0) chips.addView(PdUi.badge(this, size(it.fileSize), PdUi.TEXT));
            String fit = versionFit(it);
            if (fit != null) chips.addView(PdUi.badge(this, fit, versionColor(it)));
            chips.addView(detailTag = PdUi.badge(this, getString(R.string.pd_votes_works_checked), PdUi.TEXT));
            // Said to look wrong earlier: "Undo" brings the tag back, so its place is there already.
            detailTag.setVisibility(LooksWrong.told(String.valueOf(it.id)) ? View.INVISIBLE : View.GONE);
            bindDetailTag(it);
            ModNotes.Note note = ModNotes.load(this).find(String.valueOf(it.id), null);
            String nb = ModNotes.badge(this, note);
            if (nb != null) chips.addView(PdUi.badge(this, nb, ModNotes.color(note)));
        } else {
            chips.addView(PdUi.badge(this, getString(R.string.pd_wb_collection, it.children.size()), PdUi.TEXT));
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.topMargin = dp(12);
        words.addView(chips, cl);
        String wrongId = String.valueOf(it.id);
        if (!it.collection && LooksWrong.offered(wrongId)) {
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-2, -2);
            wl.topMargin = dp(10);
            words.addView(LooksWrong.button(this, game, wrongId, wrong -> {
                note(getString(LooksWrong.answer(wrong)), Haptics.SUCCESS);
                tagsAgain();
            }), wl);
        }
        // What Rimverse already covers, or why it keeps this mod off: one plain line under the labels.
        ModNotes.Note pageNote = it.collection ? null : ModNotes.load(this).find(String.valueOf(it.id), null);
        if (pageNote != null && !pageNote.note.isEmpty() && !pageNote.hasReplacement()) {
            TextView nt = PdUi.text(this, pageNote.note, 13, 500, ModNotes.color(pageNote));
            nt.setLineSpacing(dp(2), 1f);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
            nl.topMargin = dp(10);
            words.addView(nt, nl);
        }
        // No longer updated, and a maintained version exists: say so, with the way to it. The same for
        // a mod made for another RimWorld when somebody published one for this version.
        ModNotes.Note instead = betterOne(it);
        detailBetter = null;
        if (instead != null) {
            boolean newer = instead != pageNote;
            LinearLayout notice = new LinearLayout(this);
            notice.setOrientation(LinearLayout.VERTICAL);
            notice.setBackground(PdUi.card(this));
            notice.setPadding(dp(16), dp(14), dp(16), dp(12));
            notice.addView(PdUi.text(this, newer ? getString(R.string.pd_mv_found, gameVersion)
                    : getString(R.string.pd_ms_notice_title), 15, 700, PdUi.TEXT));
            TextView nm = PdUi.text(this, newer ? getString(R.string.pd_mv_meta, gameVersion)
                    : getString(R.string.pd_ms_notice_meta), 13, 400, PdUi.MUTED);
            nm.setPadding(0, dp(4), 0, dp(4));
            notice.addView(nm);
            long rid = instead.replacementId;
            String rname = instead.replacementName.isEmpty() ? getString(R.string.pd_ms_found) : instead.replacementName;
            LinearLayout to = PdUi.linkRow(this, rname, "", v -> openDetailById(rid));
            detailBetter = to.findViewWithTag("value");
            detailBetter.setTextColor(PdUi.OK);
            notice.addView(to);
            LinearLayout.LayoutParams ql = new LinearLayout.LayoutParams(-1, -2);
            ql.topMargin = dp(12);
            words.addView(notice, ql);
        }
        descView = PdUi.text(this, it.shortDescription, 14, 400, 0xD9F4F1EA);
        descView.setLineSpacing(dp(3), 1f);
        descView.setLinkTextColor(PdUi.AMBER_TEXT);
        descView.setMovementMethod(LinkMovementMethod.getInstance());
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
        dl.topMargin = dp(14);
        needsBox = new LinearLayout(this);
        needsBox.setOrientation(LinearLayout.VERTICAL);
        words.addView(needsBox, new LinearLayout.LayoutParams(-1, -2));
        TextView about = PdUi.section(this, getString(R.string.pd_wb_about));
        about.setPadding(dp(2), dp(18), 0, 0);
        words.addView(about);
        words.addView(descView, dl);
        LinearLayout.LayoutParams wl = port ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 0.54f);
        if (port) wl.topMargin = dp(16); else wl.setMarginStart(dp(18));
        body.addView(words, wl);
        sv.addView(body);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        // The actions, at the bottom.
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(8), dp(14), dp(12));
        int h = getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        ImageView more = PdUi.iconButton(this, R.drawable.ic_pd_more, getString(R.string.pd_more), v -> detailMore(it));
        bar.addView(more, new LinearLayout.LayoutParams(h, h));
        detailAction = PdUi.primaryButton(this, "", v -> {
            ModNotes.Note rn = maintainedInstead(it);
            if (rn != null) addById(rn.replacementId); else add(it);
        });
        PdUi.fitOneLine(detailAction);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(0, h, 1f);
        al.setMarginStart(dp(10));
        bar.addView(detailAction, al);
        detailAlt = PdUi.ghostButton(this, getString(R.string.pd_ms_get_anyway), v -> addAnyway(it));
        detailAlt.setVisibility(View.GONE);
        LinearLayout.LayoutParams altl = new LinearLayout.LayoutParams(-1, dp(48));
        altl.setMargins(dp(14), dp(8), dp(14), 0);
        col.addView(detailAlt, altl);
        col.addView(bar);
        bindDetailAction();
        return page;
    }

    /**
     * Which RimWorld version the mod is for, never about phones: "For RimWorld 1.7" when it names the
     * game's own version, "Only for RimWorld 1.5" when it names only others.
     */
    @Nullable
    private String versionFit(WorkshopApi.Item it) {
        if (!gameVersion.isEmpty() && it.tags.contains(gameVersion)) return getString(R.string.pd_wb_works_with_game, gameVersion);
        String best = newestVersion(it);
        if (best == null) return null;
        // Without the game's own version (not read yet, or no Version.txt) the newest one the mod names still helps.
        return getString(gameVersion.isEmpty() ? R.string.pd_wb_works_with_game : R.string.pd_wb_made_for, best);
    }

    private int versionColor(WorkshopApi.Item it) {
        if (gameVersion.isEmpty()) return PdUi.MUTED;
        return it.tags.contains(gameVersion) ? PdUi.OK : PdUi.WARN;
    }

    @Nullable
    private static String newestVersion(WorkshopApi.Item it) {
        String best = null;
        for (String t : it.tags) {
            if (!t.matches("\\d+\\.\\d+")) continue;
            if (best == null || compareVersions(t, best) > 0) best = t;
        }
        return best;
    }

    private static int compareVersions(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < 2; i++) {
            int c = Integer.compare(Integer.parseInt(x[i]), Integer.parseInt(y[i]));
            if (c != 0) return c;
        }
        return 0;
    }

    /** The maintained version of this mod, or the one made for the player's RimWorld; null when there is none. */
    @Nullable
    private ModNotes.Note betterOne(WorkshopApi.Item it) {
        if (it == null || it.collection) return null;
        ModNotes.Note n = ModNotes.load(this).find(String.valueOf(it.id), null);
        if (n != null && n.hasReplacement()) return n;
        ModVersions.Newer to = otherVersion(it) ? ModVersions.newest(this).find(it.id, gameVersion) : null;
        return to == null ? null : ModNotes.Note.newer(it.title, to);
    }

    /** {@link #betterOne} while this mod could be added and the better one isn't here yet. */
    @Nullable
    private ModNotes.Note maintainedInstead(WorkshopApi.Item it) {
        ModNotes.Note n = betterOne(it);
        if (n == null || mine.contains(n.replacementId)
                || WorkshopDownload.get().busyWith(n.replacementId)) return null;
        return state(it) == STATE_ADD ? n : null;
    }

    /** Adds a mod known only by its Workshop id (the maintained version of the one on screen). */
    private void addById(long id) {
        work.execute(() -> {
            List<WorkshopApi.Item> got;
            try { got = WorkshopApi.get().details(Collections.singletonList(id)); }
            catch (Exception e) { got = null; }
            List<WorkshopApi.Item> items = got;
            ui.post(() -> {
                if (isFinishing()) return;
                if (items == null) { note(getString(R.string.pd_ws_offline), Haptics.ERROR); return; }
                if (items.isEmpty()) { note(getString(R.string.pd_wb_mod_gone), Haptics.WARNING); return; }
                add(items.get(0));
                bindDetailAction();
            });
        });
    }

    private void bindDetailAction() {
        if (detailAction == null || detailItem == null) return;
        int st = state(detailItem);
        ModNotes.Note better = betterOne(detailItem);
        boolean here = better != null && mine.contains(better.replacementId);
        if (detailBetter != null) detailBetter.setText(here ? getString(R.string.pd_wb_already_have) : "");
        // An old mod that could be added: the big button is about the better one, this one stays below.
        boolean instead = better != null && st == STATE_ADD;
        boolean coming = instead && !here && WorkshopDownload.get().busyWith(better.replacementId);
        boolean can = st == STATE_ADD && !(instead && (here || coming));
        if (detailAlt != null) detailAlt.setVisibility(instead && !coming ? View.VISIBLE : View.GONE);
        detailAction.setText(coming ? getString(R.string.pd_wb_adding)
                : st == STATE_HAVE && detailItem.id != HARMONY_WORKSHOP_ID || instead && here ? getString(R.string.pd_wb_have_it)
                : instead ? better != ModNotes.load(this).find(String.valueOf(detailItem.id), null)
                        ? getString(R.string.pd_mv_use_one, gameVersion) : getString(R.string.pd_ms_get_maintained)
                : detailItem.id == HARMONY_WORKSHOP_ID ? getString(R.string.pd_wb_built_in)
                : st == STATE_BUSY ? busyText()
                : detailItem.collection ? getString(R.string.pd_wb_add_collection) : getString(R.string.pd_wb_add));
        detailAction.setEnabled(can);
        detailAction.setAlpha(can ? 1f : 0.55f);
        if (needsBox != null && needsBox.getTag() instanceof List) fillNeeds(castItems(needsBox.getTag()));
    }

    /** A collection takes a while: how far it is. The bar that says so lies under this page. */
    private String busyText() {
        WorkshopDownload d = WorkshopDownload.get();
        if (detailItem.collection && d.installing()) return getString(R.string.pd_ws_installing);
        if (!detailItem.collection || d.total() < 2 || d.index() < 1) return getString(R.string.pd_wb_adding);
        return getString(R.string.pd_ws_downloading, d.index(), Math.max(d.index(), d.total()));
    }

    @SuppressWarnings("unchecked")
    private static List<WorkshopApi.Item> castItems(Object o) { return (List<WorkshopApi.Item>) o; }

    private void fillDetail(WorkshopApi.Item full, @Nullable List<WorkshopApi.Item> needs) {
        String bb = full.description == null || full.description.isEmpty() ? full.shortDescription : full.description;
        descView.setText(bbcode(bb));
        thumbs.removeAllViews();
        List<String> pics = new ArrayList<>();
        if (full.preview != null && !full.preview.isEmpty()) pics.add(full.preview);
        pics.addAll(full.previews);
        if (pics.size() > 1) {
            for (String url : pics) {
                FrameLayout f = new FrameLayout(this);
                f.setBackground(PdUi.rounded(0xFF22252A, 0, this, 12));
                f.setClipToOutline(true);
                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                f.setClickable(true);
                f.setOnClickListener(v -> WorkshopImages.load(hero, url, heroWidth()));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(96), dp(60));
                if (thumbs.getChildCount() > 0) lp.setMarginStart(dp(8));
                thumbs.addView(f, lp);
                WorkshopImages.load(iv, url, dp(110));
            }
        }
        if (needs != null) {
            needsBox.setTag(needs);
            fillNeeds(needs);
        }
    }

    /** NEEDS: each required mod, and whether it is there already or comes along. */
    private void fillNeeds(List<WorkshopApi.Item> needs) {
        if (detailItem == null) return;
        List<Object> shows = new ArrayList<>();
        for (WorkshopApi.Item n : needs) { shows.add(n.id); shows.add(have(n)); }
        if (shows.equals(needsShown) && needsBox.getChildCount() > 0) return;   // asked at every percent of a download
        needsShown = shows;
        needsBox.removeAllViews();
        if (needs.isEmpty()) return;
        TextView label = PdUi.section(this, getString(detailItem.collection ? R.string.pd_wb_in_collection : R.string.pd_wb_needs));
        label.setPadding(dp(2), dp(18), 0, dp(8));
        needsBox.addView(label);
        LinearLayout g = PdUi.group(this);
        for (WorkshopApi.Item n : needs) {
            boolean have = have(n);
            TextView st = PdUi.text(this, getString(have ? R.string.pd_wb_already_have : R.string.pd_wb_comes_along), 12.5f, 600,
                    have ? PdUi.OK : PdUi.AMBER_TEXT);
            LinearLayout row = PdUi.row(this, n.title, null, detailItem.collection ? null : st);
            row.setOnClickListener(v -> openDetail(n));
            PdUi.addRow(g, row);
        }
        needsBox.addView(g, new LinearLayout.LayoutParams(-1, -2));
    }

    private void detailMore(WorkshopApi.Item it) {
        String url = "https://steamcommunity.com/sharedfiles/filedetails/?id=" + it.id;
        new Sheet(this, null)
                .item(R.drawable.ic_pd_steam, getString(R.string.pd_wb_open_steam), () -> {
                    Intent i = new Intent(this, WorkshopActivity.class)
                            .putExtra(WorkshopActivity.EXTRA_INSTANCE, getIntent().getStringExtra(EXTRA_INSTANCE))
                            .putExtra(WorkshopActivity.EXTRA_URL, url);
                    startActivity(i);
                })
                .item(R.drawable.ic_pd_s_link, getString(R.string.pd_wb_copy_link), () -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(it.title, url));
                    note(getString(R.string.pd_wb_link_copied), Haptics.SUCCESS);
                })
                .show();
    }

    /** Steam's BBCode as styled text: headings, bold, lists and links; pictures left out. */
    static Spanned bbcode(String s) {
        if (s == null) s = "";
        String h = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        h = h.replaceAll("(?is)\\[img\\].*?\\[/img\\]", "");
        h = h.replaceAll("(?is)\\[previewyoutube=[^\\]]*\\].*?\\[/previewyoutube\\]", "");
        h = h.replaceAll("(?is)\\[h[1-3]\\]", "<br><b><big>").replaceAll("(?is)\\[/h[1-3]\\]", "</big></b><br>");
        h = h.replaceAll("(?is)\\[b\\]", "<b>").replaceAll("(?is)\\[/b\\]", "</b>");
        h = h.replaceAll("(?is)\\[i\\]", "<i>").replaceAll("(?is)\\[/i\\]", "</i>");
        h = h.replaceAll("(?is)\\[u\\]", "<u>").replaceAll("(?is)\\[/u\\]", "</u>");
        h = h.replaceAll("(?is)\\[strike\\]", "<strike>").replaceAll("(?is)\\[/strike\\]", "</strike>");
        h = h.replaceAll("(?is)\\[url=([^\\]\\s]+)\\](.*?)\\[/url\\]", "<a href=\"$1\">$2</a>");
        h = h.replaceAll("(?is)\\[url\\](.*?)\\[/url\\]", "<a href=\"$1\">$1</a>");
        h = h.replaceAll("(?is)\\[\\*\\]", "<br>• ");
        h = h.replaceAll("(?is)\\[/?(list|olist)\\]", "<br>");
        h = h.replaceAll("(?is)\\[hr\\]\\s*\\[/hr\\]|\\[hr\\]", "<br>");
        h = h.replaceAll("(?is)\\[/?[a-z0-9]+(=[^\\]]*)?\\]", "");
        h = h.replace("\r", "").replace("\n", "<br>");
        h = h.replaceAll("(<br>\\s*){3,}", "<br><br>");
        h = h.replaceAll("^(\\s*<br>)+", "");
        Spanned out = Html.fromHtml(h, Html.FROM_HTML_MODE_LEGACY);
        int a = 0, b = out.length();
        while (a < b && Character.isWhitespace(out.charAt(a))) a++;
        while (b > a && Character.isWhitespace(out.charAt(b - 1))) b--;
        return (Spanned) out.subSequence(a, b);
    }

    /** Opens the Workshop searching for {@code text}: ours, or Steam's own search page. */
    static void openSearch(android.app.Activity from, GameInstance gi, String text) {
        Intent i;
        if (SettingsPage.nativeWorkshop()) {
            i = new Intent(from, WorkshopBrowser.class).putExtra(EXTRA_INSTANCE, gi.getName()).putExtra(EXTRA_SEARCH, text);
        } else {
            String url = "https://steamcommunity.com/workshop/browse/?appid=294100&searchtext="
                    + android.net.Uri.encode(text);
            i = new Intent(from, WorkshopActivity.class).putExtra(WorkshopActivity.EXTRA_INSTANCE, gi.getName())
                    .putExtra(WorkshopActivity.EXTRA_URL, url);
        }
        from.startActivity(i, Motion.zoomFromTap(from));   // grows out of the button tapped
    }

    /** Opens the Workshop: ours, or Steam's own page when Settings says so. */
    static void open(android.app.Activity from, GameInstance gi, @Nullable String url) {
        long id = -1;
        if (url != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("[?&]id=(\\d+)").matcher(url);
            if (m.find()) {
                try { id = Long.parseLong(m.group(1)); } catch (NumberFormatException ignored) { }
            }
        }
        Intent i;
        if (SettingsPage.nativeWorkshop() && (url == null || id > 0)) {
            i = new Intent(from, WorkshopBrowser.class).putExtra(EXTRA_INSTANCE, gi.getName());
            if (id > 0) i.putExtra(EXTRA_ITEM, id);
        } else {
            i = new Intent(from, WorkshopActivity.class).putExtra(WorkshopActivity.EXTRA_INSTANCE, gi.getName());
            if (url != null) i.putExtra(WorkshopActivity.EXTRA_URL, url);
        }
        from.startActivity(i, Motion.zoomFromTap(from));   // grows out of the button tapped
    }
}
