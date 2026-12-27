package com.rimdroid.premium;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.rimdroid.InstanceShortcuts;
import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Steam Workshop in the launcher's own frame: Steam's pages in the middle, a slim title bar on
 * top and the actions at the bottom, where the thumb is. Mods picked here download straight into
 * the game and are switched on (see {@link WorkshopDownload}); no other screen is involved.
 */
public class WorkshopActivity extends AppCompatActivity implements WorkshopDownload.Watcher {
    /** The launcher's Tap on every pressable view (see TouchHaptics). */
    private TouchHaptics touchHaptics;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (touchHaptics == null) touchHaptics = new TouchHaptics(getWindow().getDecorView());
        touchHaptics.onTouch(e);
        return super.dispatchTouchEvent(e);
    }


    static final String EXTRA_URL = "url";
    /** The game copy the mods go into: the one Home plays. */
    static final String EXTRA_INSTANCE = "instance";
    private static final String START_URL = "https://steamcommunity.com/app/294100/workshop/";
    private static final String STATE_URL = "workshop_url";
    private static final Pattern ITEM_URL = Pattern.compile("/filedetails/\\?(?:[^#]*&)?id=(\\d+)");
    /** id -> title, in the order picked. Kept across visits in one app session. */
    private static final Map<Long, String> QUEUE = new LinkedHashMap<>();
    private static final String PREFS = "workshop";
    private static final String KEY_TEXT_ZOOM = "text_zoom";
    private static final int DEFAULT_TEXT_ZOOM = 80;

    private WebView web;
    private ProgressBar loading;
    private TextView title;
    private View offline;
    private boolean pageFailed;
    private String buttonsScript;
    private long currentId = -1;
    private String currentTitle;

    // The bottom bar: picking, or a download running.
    private LinearLayout pickBar, runBar;
    private TextView hint, toggle, download, runTitle, runMeta;
    private ProgressBar runProgress;

    @SuppressLint("SetJavaScriptEnabled")   // Steam's Workshop is a script-driven page
    @Override
    protected void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        HomeBackground.applyAccent(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        boolean port = PdUi.portrait(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0E0F11);

        // Title bar: read-only, apart from Back at its start.
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(PdUi.dp(this, 8), 0, PdUi.dp(this, 16), 0);
        ImageView back = PdUi.iconButton(this, R.drawable.ic_pd_back, getString(R.string.pd_back), v -> goBack());
        back.setBackground(PdUi.pressable(this, new android.graphics.drawable.ColorDrawable(0), PdUi.BUTTON_RADIUS));
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(PdUi.dp(this, 48), PdUi.dp(this, 48));
        backLp.setMarginEnd(PdUi.dp(this, 6));   // a gap, so the pressed tile never touches the title
        top.addView(back, backLp);
        title = PdUi.oneLine(PdUi.text(this, getString(R.string.pd_ws_title), 16, 700, PdUi.TEXT));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.setMarginStart(PdUi.dp(this, 4));
        top.addView(title, tlp);
        root.addView(top, new LinearLayout.LayoutParams(-1, PdUi.dp(this, 52)));

        loading = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        loading.setProgressDrawable(getDrawable(R.drawable.pd_progress));
        loading.setMax(100);
        root.addView(loading, new LinearLayout.LayoutParams(-1, PdUi.dp(this, 2)));

        FrameLayout middle = new FrameLayout(this);
        web = new WebView(this);
        web.setBackgroundColor(0xFF1B2838);
        middle.addView(web, new FrameLayout.LayoutParams(-1, -1));
        offline = buildOffline();
        offline.setVisibility(View.GONE);
        middle.addView(offline, new FrameLayout.LayoutParams(-1, -1));
        root.addView(middle, new LinearLayout.LayoutParams(-1, 0, 1f));

        FrameLayout bottom = new FrameLayout(this);
        bottom.setPadding(PdUi.dp(this, 12), PdUi.dp(this, 10), PdUi.dp(this, 12), PdUi.dp(this, port ? 14 : 10));
        pickBar = buildPickBar();
        runBar = buildRunBar();
        bottom.addView(pickBar, new FrameLayout.LayoutParams(-1, -2));
        bottom.addView(runBar, new FrameLayout.LayoutParams(-1, -2));
        root.addView(bottom, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });

        setUpWeb();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { goBack(); }
        });

        String url = saved != null ? saved.getString(STATE_URL) : null;
        String given = getIntent().getStringExtra(EXTRA_URL);
        if (url == null && given != null && given.startsWith("https://steamcommunity.com/")) url = given;
        web.loadUrl(url != null && url.startsWith("https://") ? url : START_URL);
        updateBar();
    }

    private View buildOffline() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFF0E0F11);
        box.setPadding(PdUi.dp(this, 32), 0, PdUi.dp(this, 32), 0);
        TextView t = PdUi.text(this, getString(R.string.pd_ws_offline), 18, 700, PdUi.TEXT);
        t.setGravity(Gravity.CENTER);
        box.addView(t);
        TextView m = PdUi.text(this, getString(R.string.pd_ws_offline_meta), 14, 400, PdUi.MUTED);
        m.setGravity(Gravity.CENTER);
        m.setPadding(0, PdUi.dp(this, 6), 0, PdUi.dp(this, 18));
        box.addView(m);
        TextView retry = PdUi.ghostButton(this, getString(R.string.pd_ws_retry), v -> {
            offline.setVisibility(View.GONE);
            String u = web.getUrl();
            if (u == null || u.startsWith("data:") || u.startsWith("about:")) web.loadUrl(START_URL);
            else web.reload();
        });
        retry.setMinWidth(PdUi.dp(this, 180));
        box.addView(retry, new LinearLayout.LayoutParams(-2, PdUi.dp(this, 48)));
        return box;
    }

    private LinearLayout buildPickBar() {
        int h = getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBaselineAligned(false);
        ImageView more = PdUi.iconButton(this, R.drawable.ic_pd_more, getString(R.string.pd_more), this::showMore);
        bar.addView(more, new LinearLayout.LayoutParams(h, h));

        FrameLayout mid = new FrameLayout(this);
        hint = PdUi.text(this, getString(R.string.pd_ws_hint), 13, 400, PdUi.MUTED);
        hint.setGravity(Gravity.CENTER_VERTICAL);
        hint.setMaxLines(3);
        hint.setPadding(PdUi.dp(this, 6), 0, PdUi.dp(this, 6), 0);
        // Long languages at a large system font: smaller letters rather than a cut line.
        int hintMax = Math.round(hint.getTextSize());
        hint.setAutoSizeTextTypeUniformWithConfiguration(Math.min(PdUi.dp(this, 11), hintMax - 1), hintMax, 1,
                android.util.TypedValue.COMPLEX_UNIT_PX);
        mid.addView(hint, new FrameLayout.LayoutParams(-1, -1));
        toggle = PdUi.ghostButton(this, "", v -> toggleCurrent());
        PdUi.oneLine(toggle);
        mid.addView(toggle, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, h, 1f);
        mlp.setMarginStart(PdUi.dp(this, 10));
        mlp.setMarginEnd(PdUi.dp(this, 10));
        bar.addView(mid, mlp);

        download = PdUi.primaryButton(this, "", v -> confirmDownload());
        download.setMinWidth(PdUi.dp(this, PdUi.portrait(this) ? 150 : 200));
        bar.addView(download, new LinearLayout.LayoutParams(-2, h));
        return bar;
    }

    private LinearLayout buildRunBar() {
        int h = getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBaselineAligned(false);
        bar.setVisibility(View.GONE);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(PdUi.dp(this, 6), 0, PdUi.dp(this, 6), 0);
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        runTitle = PdUi.oneLine(PdUi.text(this, "", 15, 700, PdUi.TEXT));
        line.addView(runTitle, new LinearLayout.LayoutParams(-2, -2));
        runMeta = PdUi.oneLine(PdUi.text(this, "", 13, 400, PdUi.MUTED));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -2, 1f);
        rlp.setMarginStart(PdUi.dp(this, 10));
        line.addView(runMeta, rlp);
        texts.addView(line);
        runProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        runProgress.setProgressDrawable(getDrawable(R.drawable.pd_progress));
        runProgress.setMax(100);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, PdUi.dp(this, 6));
        plp.topMargin = PdUi.dp(this, 10);
        texts.addView(runProgress, plp);
        bar.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView cancel = PdUi.ghostButton(this, getString(R.string.pd_ws_stop), v -> WorkshopDownload.get().cancel());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, h);
        clp.setMarginStart(PdUi.dp(this, 12));
        bar.addView(cancel, clp);
        return bar;
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void setUpWeb() {
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setTextZoom(prefs().getInt(KEY_TEXT_ZOOM, DEFAULT_TEXT_ZOOM));
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int p) {
                loading.setProgress(p);
                loading.setVisibility(p >= 100 ? View.INVISIBLE : View.VISIBLE);
            }
            @Override public void onReceivedTitle(WebView view, String t) {
                if (currentId > 0) {
                    currentTitle = cleanTitle(t);
                    updateBar();
                }
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String host = uri.getHost() == null ? "" : uri.getHost();
                if (host.endsWith("steamcommunity.com") || host.endsWith("steampowered.com")
                        || host.endsWith("steamstatic.com")) return false;
                // Links out of Steam (Discord, Ko-fi, GitHub in mod descriptions) go to the browser.
                try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
                catch (ActivityNotFoundException ignored) { /* no browser: stay put */ }
                return true;
            }
            @Override public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                onUrl(url, view.getTitle());
                injectButtons();   // Steam changes pages without reloading them
            }
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                pageFailed = false;
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request,
                                                  android.webkit.WebResourceError error) {
                if (request.isForMainFrame()) {
                    pageFailed = true;
                    offline.setVisibility(View.VISIBLE);
                }
            }
            @Override public void onPageFinished(WebView view, String url) {
                offline.setVisibility(pageFailed ? View.VISIBLE : View.GONE);
                injectButtons();
            }
        });
        // The download buttons on every card call back into this (assets/workshop/queue-buttons.js).
        web.addJavascriptInterface(new Bridge(), "RimDroidWorkshop");
        loadVotes();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        // Only the address: a WebView's saved state can pass the binder limit on Steam pages.
        if (web != null && web.getUrl() != null) out.putString(STATE_URL, web.getUrl());
    }

    @Override
    protected void onResume() {
        super.onResume();
        WorkshopDownload.get().setView(this);
        onDownloadChanged();
        injectButtons();
    }

    @Override
    protected void onPause() {
        WorkshopDownload.get().clearView(this);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.stopLoading();
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    private void goBack() {
        if (web != null && web.canGoBack()) web.goBack();
        else finish();
    }

    private void injectButtons() {
        if (web == null) return;
        String url = web.getUrl();
        String host = url == null ? null : Uri.parse(url).getHost();
        if (host == null || !host.endsWith("steamcommunity.com")) return;
        if (buttonsScript == null) {
            try (java.io.InputStream in = getAssets().open("workshop/queue-buttons.js")) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                buttonsScript = out.toString("UTF-8");
            } catch (java.io.IOException e) {
                android.util.Log.w("RimDroid/Workshop", "No queue-buttons.js", e);
                return;
            }
        }
        web.evaluateJavascript(buttonsScript, null);
    }

    /** "Works on phone" tallies (D5), read once per visit; the page asks per card. */
    private volatile Map<String, PhoneVotes.Vote> votes = java.util.Collections.emptyMap();

    private void loadVotes() {
        if (!PhoneVotes.switchedOn()) return;
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            votes = PhoneVotes.cached(app);
            Map<String, PhoneVotes.Vote> fresh = PhoneVotes.refresh(app);
            if (fresh != null) votes = fresh;
            runOnUiThread(this::injectButtons);
        }, "rd-ws-votes").start();
    }

    /** All the page can do through this is add or remove a Workshop id in our list, and read votes. */
    private final class Bridge {
        /** "works|Works on phone · 14", "slow|…", "broken|…", or "" for no badge. */
        @android.webkit.JavascriptInterface
        public String voteBadge(String id) {
            String key = id == null ? "" : id.trim();
            PhoneVotes.Vote v = votes.get(key);
            boolean ours = ModNotes.load(WorkshopActivity.this).tested(key);
            String text = PhoneVotes.badge(WorkshopActivity.this, v, ours);
            if (text == null) return "";
            return (PhoneVotes.works(v, ours) ? "works" : v.verdict) + "|" + text;
        }

        @android.webkit.JavascriptInterface
        public boolean isQueued(String id) {
            long n = parseId(id);
            synchronized (QUEUE) { return n > 0 && QUEUE.containsKey(n); }
        }

        @android.webkit.JavascriptInterface
        public boolean toggle(String id, String t) {
            long n = parseId(id);
            if (n <= 0) return false;
            boolean queued;
            synchronized (QUEUE) {
                if (QUEUE.containsKey(n)) {
                    QUEUE.remove(n);
                    queued = false;
                } else {
                    String clean = t == null ? "" : t.trim();
                    if (clean.length() > 120) clean = clean.substring(0, 120);
                    QUEUE.put(n, clean.isEmpty() ? String.valueOf(n) : clean);
                    queued = true;
                }
            }
            runOnUiThread(WorkshopActivity.this::updateBar);
            return queued;
        }

        private long parseId(String id) {
            try { return id == null ? -1 : Long.parseLong(id.trim()); }
            catch (NumberFormatException e) { return -1; }
        }
    }

    private void onUrl(String url, String pageTitle) {
        Matcher m = url == null ? null : ITEM_URL.matcher(url);
        if (m != null && m.find()) {
            try { currentId = Long.parseLong(m.group(1)); }
            catch (NumberFormatException e) { currentId = -1; }
            currentTitle = cleanTitle(pageTitle);
        } else {
            currentId = -1;
            currentTitle = null;
        }
        updateBar();
    }

    /** "Steam Workshop::Vanilla Expanded Framework" -> "Vanilla Expanded Framework". */
    @Nullable
    private static String cleanTitle(@Nullable String t) {
        if (t == null) return null;
        int sep = t.indexOf("::");
        String s = (sep >= 0 ? t.substring(sep + 2) : t).trim();
        return s.isEmpty() || s.startsWith("http") ? null : s;
    }

    private void toggleCurrent() {
        if (currentId <= 0) return;
        synchronized (QUEUE) {
            if (QUEUE.containsKey(currentId)) QUEUE.remove(currentId);
            else QUEUE.put(currentId, currentTitle != null ? currentTitle : String.valueOf(currentId));
        }
        updateBar();
        injectButtons();   // repaint the same mod's button in lists further back
    }

    private void updateBar() {
        if (toggle == null) return;
        boolean onItem = currentId > 0;
        boolean queued;
        int size;
        synchronized (QUEUE) {
            queued = QUEUE.containsKey(currentId);
            size = QUEUE.size();
        }
        title.setText(onItem && currentTitle != null ? currentTitle : getString(R.string.pd_ws_title));
        toggle.setVisibility(onItem ? View.VISIBLE : View.GONE);
        // Nothing picked and no mod open: only the hint, with the room of the button that couldn't do anything yet.
        boolean start = size == 0 && !onItem;
        hint.setVisibility(start ? View.VISIBLE : View.GONE);
        download.setVisibility(start ? View.GONE : View.VISIBLE);
        toggle.setText(queued ? R.string.pd_ws_on_list : R.string.pd_ws_add);
        toggle.setTextColor(queued ? PdUi.AMBER_TEXT : PdUi.TEXT);
        download.setText(size > 0 ? getResources().getQuantityString(R.plurals.pd_ws_download_n, size, size)
                : getString(R.string.pd_ws_download));
        download.setEnabled(size > 0);
        download.setAlpha(size > 0 ? 1f : 0.45f);
    }

    private void showMore(View anchor) {
        int size;
        synchronized (QUEUE) { size = QUEUE.size(); }
        Sheet s = new Sheet(this, null)
                .item(getString(R.string.pd_ws_text_larger), () -> zoom(+10))
                .item(getString(R.string.pd_ws_text_smaller), () -> zoom(-10))
                .item(getString(R.string.pd_ws_front_page), () -> web.loadUrl(START_URL));
        if (size > 0) s.danger(getString(R.string.pd_ws_clear), () -> {
            synchronized (QUEUE) { QUEUE.clear(); }
            updateBar();
            injectButtons();
        });
        s.show();
    }

    private void zoom(int delta) {
        if (web == null) return;
        int z = Math.max(50, Math.min(150, web.getSettings().getTextZoom() + delta));
        web.getSettings().setTextZoom(z);
        prefs().edit().putInt(KEY_TEXT_ZOOM, z).apply();
    }

    private void confirmDownload() {
        List<String> titles;
        synchronized (QUEUE) { titles = new ArrayList<>(QUEUE.values()); }
        if (titles.isEmpty() || WorkshopDownload.get().isRunning()) return;
        String name = getIntent().getStringExtra(EXTRA_INSTANCE);
        GameInstance gi = name == null ? null : com.rimdroid.game.GameInstanceManager.requireSingleton().getByName(name);
        if (gi == null) return;
        if (InstanceShortcuts.isGameRunning(this)) {
            new Sheet(this, getString(R.string.pd_ws_game_running)).icon(R.drawable.ic_pd_s_alert, Sheet.TINT_AMBER).message(getString(R.string.pd_ws_game_running_meta))
                    .ok(getString(android.R.string.ok), null).show();
            return;
        }
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < titles.size() && i < 12; i++) list.append(i > 0 ? "\n" : "").append(titles.get(i));
        if (titles.size() > 12) list.append('\n').append(getString(R.string.pd_ws_and_more, titles.size() - 12));
        new Sheet(this, getResources().getQuantityString(R.plurals.pd_ws_confirm, titles.size(), titles.size()))
                .icon(R.drawable.ic_pd_s_download, Sheet.TINT_AMBER)
                .message(list)
                .confirm(getString(R.string.pd_ws_download), false, () -> startDownload(gi))
                .show();
    }

    private void startDownload(GameInstance gi) {
        PdUi.askNotificationsOnce(this);
        Map<Long, String> wanted;
        synchronized (QUEUE) { wanted = new LinkedHashMap<>(QUEUE); }
        if (!WorkshopDownload.get().start(this, gi, wanted)) return;
        synchronized (QUEUE) { QUEUE.clear(); }
        updateBar();
        injectButtons();
    }

    @Override
    public void onDownloadChanged() {
        WorkshopDownload d = WorkshopDownload.get();
        boolean run = d.isRunning();
        pickBar.setVisibility(run ? View.GONE : View.VISIBLE);
        runBar.setVisibility(run ? View.VISIBLE : View.GONE);
        if (run) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            int i = Math.max(1, d.index()), n = Math.max(i, d.total());
            boolean installing = d.installing();
            runTitle.setText(installing ? getString(R.string.pd_ws_installing)
                    : getString(R.string.pd_ws_downloading, i, n));
            runMeta.setText(d.current() != null ? d.current() : "");
            runProgress.setIndeterminate(installing);
            if (!installing) runProgress.setProgress(d.percent());
            return;
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WorkshopDownload.Result r = d.takeResult();
        if (r != null) showResult(r);
    }

    private void showResult(WorkshopDownload.Result r) {
        List<String> got = new ArrayList<>(r.added);
        got.addAll(r.updated);
        boolean allCurrent = got.isEmpty() && r.failed.isEmpty() && !r.cancelled && !r.current.isEmpty();
        String head;
        Haptics.play(this, !got.isEmpty() || allCurrent ? Haptics.SUCCESS : r.cancelled ? Haptics.SOFT
                : !r.failed.isEmpty() ? Haptics.ERROR : Haptics.WARNING);
        if (!got.isEmpty()) head = getResources().getQuantityString(R.plurals.pd_ws_added, got.size(), got.size());
        else if (r.cancelled) head = getString(R.string.pd_ws_stopped);
        else if (allCurrent) head = getString(R.string.pd_wb_current_all);
        else head = getString(R.string.pd_ws_none);
        StringBuilder msg = new StringBuilder();
        if (!got.isEmpty()) {
            msg.append(String.join(", ", got)).append('\n');
            msg.append(getString(r.notSwitchedOn ? R.string.pd_ws_added_off : R.string.pd_ws_added_on));
        }
        if (!r.current.isEmpty() && !allCurrent) {
            if (msg.length() > 0) msg.append("\n\n");
            msg.append(getString(R.string.pd_wb_current_n, r.current.size()));
        }
        if (!r.otherVersion.isEmpty())
            msg.append("\n\n").append(getString(R.string.pd_mv_added, r.game, String.join(", ", r.otherVersion)));
        if (!r.failed.isEmpty()) {
            if (msg.length() > 0) msg.append("\n\n");
            msg.append(getString(R.string.pd_ws_failed, String.join(", ", r.failed)));
        }
        Sheet s = new Sheet(this, head);
        if (!got.isEmpty() || allCurrent) s.icon(R.drawable.ic_pd_s_check, Sheet.TINT_OK);
        else if (!r.cancelled) s.icon(R.drawable.ic_pd_s_alert, Sheet.TINT_WARN);
        if (msg.length() > 0) s.message(msg);
        if (!got.isEmpty()) {
            s.cancelLabel(getString(R.string.pd_ws_keep_browsing));
            s.confirm(getString(R.string.pd_ws_go_mods), false, () -> {
                PremiumActivity.openPageOnReturn(PremiumActivity.PAGE_MODS);
                finish();
            });
        } else {
            s.ok(getString(android.R.string.ok), null);
        }
        s.show();
    }
}
