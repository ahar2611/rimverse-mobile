package com.rimdroid.premium;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.rimdroid.AppStorage;
import com.rimdroid.GogAuth;
import com.rimdroid.GogDownloadQueue;
import com.rimdroid.GogDownloader;
import com.rimdroid.GogLibrary;
import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.StorageAccess;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * "Sign in with GOG" in the Rimverse look: GOG's own sign-in page inside a glass card, then the
 * account's RimWorld and its expansions as rows with one button each (Get, the download's percent,
 * Install). Installing hands the game and every expansion already downloaded to {@link PremiumSetup},
 * whose progress shows on the setup screen like a Steam install. The logic underneath (GogAuth,
 * GogLibrary, GogDownloadQueue) is the classic screen's; only the screen is ours.
 */
public class GogActivity extends AppCompatActivity implements GogDownloadQueue.Listener {

    private static final String TAG = "RimDroid/Gog";
    /** GOG answers one request per owned game: an account with hundreds stops here. */
    private static final int SCAN_LIMIT = 400;

    /** The last library read, kept while the app lives so coming back doesn't read it again. */
    private static volatile List<GogLibrary.Product> lastScan;

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout body;
    private TextView status;
    private ProgressBar spin;
    private WebView web;
    private LinearLayout list;
    private boolean codeTaken, establishing;
    private final List<Row> rows = new ArrayList<>();

    private static final class Row {
        final GogLibrary.Product game;
        final GogLibrary.File file;
        final boolean dlc;
        final String details;
        TextView sub, button;
        Row(GogLibrary.Product game, GogLibrary.File file, boolean dlc, String details) {
            this.game = game; this.file = file; this.dlc = dlc; this.details = details;
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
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
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        GlassLook.scene(root, art, dim);

        // Top bar: back, the title, and Sign out once signed in.
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(10), dp(16), dp(10));
        bar.addView(PdUi.iconButton(this, R.drawable.ic_pd_back, getString(R.string.pd_back), v -> finish()));
        TextView title = PdUi.text(this, getString(R.string.pd_gog_title), 20, 700, PdUi.TEXT);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.setMarginStart(dp(12));
        bar.addView(title, tlp);
        page.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        body = new FrameLayout(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, 0, 1f);
        page.addView(body, blp);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(dp(22), dp(10), dp(22), dp(14));
        spin = new ProgressBar(this);
        spin.setIndeterminate(true);
        spin.setVisibility(View.GONE);
        foot.addView(spin, new LinearLayout.LayoutParams(dp(20), dp(20)));
        status = PdUi.text(this, "", 13, 500, PdUi.MUTED);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, -2, 1f);
        slp.setMarginStart(dp(10));
        foot.addView(status, slp);
        page.addView(foot, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            page.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, ime.bottom));
            return insets;
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (web != null && web.getVisibility() == View.VISIBLE && web.canGoBack()) web.goBack();
                else finish();
            }
        });

        GogDownloadQueue.get().setListener(this);
        if (GogAuth.isSignedIn()) showLibrary();
        else showSignIn();
    }

    // ---- sign in ----

    private void showSignIn() {
        SetupReport.enter(this, SetupReport.GOG, "gog_signin");
        body.removeAllViews();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), 0, dp(16), 0);
        TextView note = PdUi.text(this, getString(R.string.pd_gog_note), 13, 400, PdUi.MUTED);
        note.setPadding(dp(6), 0, dp(6), dp(10));
        col.addView(note);
        // GOG's own page, on a rounded card: the password is typed there, never here.
        Glass card = new Glass(this, PdUi.CARD_RADIUS);
        web = new WebView(this);
        card.addView(web, new LinearLayout.LayoutParams(-1, -1));
        col.addView(card, new LinearLayout.LayoutParams(-1, 0, 1f));
        body.addView(col, new FrameLayout.LayoutParams(-1, -1));

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handle(request.getUrl().toString());
            }
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                handle(url);   // the redirect can arrive as a plain navigation
            }
            @Override public void onPageFinished(WebView view, String url) {
                GogAuth.fitSignIn(view, url);
                if (establishing && url != null && url.contains("gog.com")) finishSignIn();
                // GOG's page takes a few seconds: the card stays hidden until it has drawn, not a black box.
                else if (!codeTaken && !establishing && web.getVisibility() != View.VISIBLE) {
                    web.setVisibility(View.VISIBLE);
                    say(getString(R.string.pd_gog_private), false);
                }
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                if (request.isForMainFrame() && !codeTaken) {
                    web.setVisibility(View.INVISIBLE);
                    SetupReport.failed(GogActivity.this, "network");
                    say(getString(R.string.pd_gog_offline), false);
                }
            }
        });
        codeTaken = false;
        web.setVisibility(View.INVISIBLE);
        say(getString(R.string.pd_gog_opening), true);
        web.loadUrl(GogAuth.authUrl());
    }

    /** True when the URL was GOG's sign-in callback and it was taken. */
    private boolean handle(String url) {
        String code = GogAuth.codeFrom(url);
        if (code == null || codeTaken) return false;
        codeTaken = true;
        web.setVisibility(View.INVISIBLE);
        say(getString(R.string.gog_login_finishing), true);
        new Thread(() -> {
            String err = null;
            try {
                CookieManager.getInstance().flush();
                GogAuth.signInWithCode(code);
            } catch (Exception e) {
                Log.e(TAG, "sign-in failed", e);
                err = e.getMessage();
            }
            String failed = err;
            onUi(() -> {
                if (failed == null) establishSession();
                else {
                    String why = SetupReport.error(failed, false, false);
                    SetupReport.failed(this, "other".equals(why) ? "signin_refused" : why);
                    web.setVisibility(View.VISIBLE);
                    say(getString(R.string.gog_login_failed, failed), false);
                }
            });
        }, "rd-gog-token").start();
        return true;
    }

    /** The library lives on www.gog.com behind a cookie the login hosts never set: load one page there. */
    private void establishSession() {
        establishing = true;
        web.loadUrl("https://www.gog.com/account");
        main.postDelayed(() -> { if (establishing) finishSignIn(); }, 15000);
    }

    private void finishSignIn() {
        if (!establishing || isFinishing()) return;
        establishing = false;
        CookieManager.getInstance().flush();
        Haptics.play(body, Haptics.SUCCESS);
        dropWeb();
        showLibrary();
    }

    // ---- library ----

    private void showLibrary() {
        SetupReport.enter(this, SetupReport.GOG, "gog_library");
        body.removeAllViews();
        ScrollView sv = PdUi.fadeV(new ScrollView(this));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(4), dp(16), dp(16));
        sv.addView(col);
        body.addView(sv, new FrameLayout.LayoutParams(-1, -1));

        list = PdUi.group(this);
        col.addView(list, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setPadding(0, dp(14), 0, 0);
        TextView again = PdUi.ghostButton(this, getString(R.string.pd_gog_check), v -> readLibrary());
        acts.addView(again, new LinearLayout.LayoutParams(0, dp(44), 1f));
        TextView out = PdUi.ghostButton(this, getString(R.string.gog_sign_out), v -> {
            GogAuth.signOut();
            lastScan = null;
            rows.clear();
            showSignIn();
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        olp.setMarginStart(dp(10));
        acts.addView(out, olp);
        col.addView(acts, new LinearLayout.LayoutParams(-1, -2));

        List<GogLibrary.Product> known = lastScan;
        if (known != null) { render(known); say("", false); }
        else readLibrary();
    }

    /** One request per owned game (GOG gives bare ids), so it says how far it got. */
    private void readLibrary() {
        say(getString(R.string.gog_checking), true);
        new Thread(() -> {
            List<GogLibrary.Product> found = new ArrayList<>();
            Throwable error = null;
            try {
                List<Long> owned = GogLibrary.ownedIds();
                int of = Math.min(owned.size(), SCAN_LIMIT), at = 0;
                for (Long id : owned) {
                    if (at >= SCAN_LIMIT) break;
                    int n = ++at;
                    onUi(() -> say(getString(R.string.gog_scanning, n, of), true));
                    GogLibrary.Product p = GogLibrary.details(id);
                    // Its expansions come nested inside the game's own record.
                    if (p != null && isRimWorld(p.title) && !p.linuxInstallers().isEmpty()) found.add(p);
                }
            } catch (Throwable t) {
                Log.e(TAG, "library read failed", t);
                error = t;
            }
            Throwable err = error;
            onUi(() -> {
                if (err != null) SetupReport.failed(this, SetupReport.error(err.toString(), false, false));
                else if (found.isEmpty()) SetupReport.failed(this, "no_game");
                if (err != null) { say(getString(R.string.gog_probe_failed, String.valueOf(err.getMessage())), false); return; }
                if (found.isEmpty()) { say(getString(R.string.pd_gog_none), false); render(found); return; }
                lastScan = found;
                say("", false);
                render(found);
            });
        }, "rd-gog-library").start();
    }

    private void render(List<GogLibrary.Product> games) {
        if (list == null) return;
        list.removeAllViews();
        rows.clear();
        for (GogLibrary.Product g : games) {
            for (GogLibrary.File f : oneLanguage(g.linuxInstallers())) addRow(g, g.title, f, false);
            for (GogLibrary.Product d : g.dlcs)
                for (GogLibrary.File f : oneLanguage(d.linuxInstallers())) addRow(g, d.title, f, true);
        }
        refresh();
    }

    private void addRow(GogLibrary.Product game, String title, GogLibrary.File f, boolean dlc) {
        String size = f.size == null ? "" : f.size.trim();
        String details = dlc ? getString(R.string.pd_gog_expansion, size) : getString(R.string.pd_gog_game, size);
        Row r = new Row(game, f, dlc, details);
        TextView b = PdUi.ghostButton(this, getString(R.string.pd_gog_get), v -> onButton(r));
        b.setTextSize(13);
        b.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(38)));
        r.button = b;
        LinearLayout row = PdUi.row(this, title == null || title.isEmpty() ? f.name : title, details, b);
        View sub = row.findViewWithTag("subtitle");
        r.sub = sub instanceof TextView ? (TextView) sub : null;
        rows.add(r);
        PdUi.addRow(list, row);
    }

    @Override public void onQueueChanged() { onUi(this::refresh); }

    /** Each row's button and line follow its file: Get, Waiting, the percent, or Install. */
    private void refresh() {
        File dest = AppStorage.requireSingleton().getDownloadsDir();
        GogDownloadQueue q = GogDownloadQueue.get();
        for (Row r : rows) {
            GogDownloadQueue.Entry e = q.entryFor(r.file, dest);
            GogDownloadQueue.Phase phase = e == null ? null : e.phase;
            if (r.sub != null) r.sub.setText(r.details);
            r.button.setEnabled(true);
            if (phase == GogDownloadQueue.Phase.QUEUED) {
                r.button.setText(R.string.pd_gog_waiting);
                r.button.setEnabled(false);
            } else if (phase == GogDownloadQueue.Phase.RUNNING) {
                r.button.setText(e.percent < 0 ? getString(R.string.gog_downloading) : getString(R.string.gog_percent, e.percent));
                r.button.setEnabled(false);
            } else if (GogDownloader.completed(r.file, dest) != null) {
                // The game installs with every expansion already here; an expansion alone goes
                // into a game that's already installed (the classic add-content screen).
                r.button.setText(r.dlc ? R.string.pd_gog_add : R.string.pd_gog_install);
            } else {
                if (phase == GogDownloadQueue.Phase.FAILED && !r.dlc)
                    SetupReport.failed(this, SetupReport.error(String.valueOf(e.failure), false, false));
                if (phase == GogDownloadQueue.Phase.FAILED && r.sub != null) r.sub.setText(failure(e.failure));
                r.button.setText(R.string.pd_gog_get);
            }
        }
    }

    private void onButton(Row r) {
        File dest = AppStorage.requireSingleton().getDownloadsDir();
        File done = GogDownloader.completed(r.file, dest);
        if (done != null) {
            if (r.dlc) {
                // An expansion alone goes into the game copy Home plays, in the launcher's look.
                ZipInstall.run(this, HomeModel.homeInstance(),
                        java.util.Collections.singletonList(android.net.Uri.fromFile(done)), true, this::refresh);
                return;
            }
            List<String> extras = new ArrayList<>();
            for (Row o : rows) {
                if (!o.dlc || o.game != r.game) continue;
                File d = GogDownloader.completed(o.file, dest);
                if (d != null) extras.add(d.getAbsolutePath());
            }
            PremiumSetup s = PremiumSetup.get();
            s.reset();
            s.startFromPath(this, done, extras);
            // The progress shows on the setup screen, as for Steam; Home keeps the game it had.
            startActivity(new Intent(this, WelcomeActivity.class).putExtra(WelcomeActivity.EXTRA_ADD_COPY, true));
            finish();
            return;
        }
        // The files go to the public Download folder (they can be kept and reused), which needs
        // All-files access.
        if (!StorageAccess.hasAllFilesAccess()) {
            say(getString(R.string.pd_gog_needs_files), false);
            StorageAccess.requestAllFilesAccess(this);
            return;
        }
        PdUi.askNotificationsOnce(this);
        if (!r.dlc) SetupReport.enter(this, SetupReport.GOG, "download");
        GogDownloadQueue.get().enqueue(this, r.file, dest);
        refresh();
    }

    private void openClassic(String screen) {
        Intent i = new Intent(this, com.rimdroid.LauncherActivity.class);
        i.putExtra(com.rimdroid.LauncherActivity.EXTRA_OPEN, screen);
        startActivity(i);
    }

    private String failure(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof java.net.SocketException || c instanceof java.net.SocketTimeoutException
                    || c instanceof java.net.UnknownHostException)
                return getString(R.string.pd_gog_dropped);
        }
        return getString(R.string.gog_download_failed, t == null ? "?" : String.valueOf(t.getMessage()));
    }

    // ---- helpers ----

    private void say(String text, boolean busy) {
        status.setText(text);
        status.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        spin.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private static boolean isRimWorld(String title) {
        return title != null && title.toLowerCase(Locale.US).replace(" ", "").contains("rimworld");
    }

    /** GOG lists each installer once per language: keep English (or the first language). */
    private static List<GogLibrary.File> oneLanguage(List<GogLibrary.File> all) {
        String want = null;
        for (GogLibrary.File f : all) if ("English".equalsIgnoreCase(f.language)) { want = f.language; break; }
        if (want == null && !all.isEmpty()) want = all.get(0).language;
        List<GogLibrary.File> out = new ArrayList<>();
        for (GogLibrary.File f : all) if (want == null || want.equals(f.language)) out.add(f);
        return out;
    }

    private void onUi(Runnable r) { main.post(() -> { if (!isFinishing() && !isDestroyed()) r.run(); }); }

    private int dp(int v) { return PdUi.dp(this, v); }

    private void dropWeb() {
        if (web == null) return;
        web.stopLoading();
        web.setWebViewClient(new WebViewClient());
        web.destroy();
        web = null;
    }

    @Override
    protected void onDestroy() {
        GogDownloadQueue.get().clearListener(this);
        dropWeb();
        super.onDestroy();
    }
}
