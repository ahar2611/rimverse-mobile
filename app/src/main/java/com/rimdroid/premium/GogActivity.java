package com.rimdroid.premium;

import android.content.Intent;
import android.content.res.Configuration;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.rimdroid.GogApi;
import com.rimdroid.GogAuth;
import com.rimdroid.GogGame;
import com.rimdroid.Haptics;
import com.rimdroid.R;

/**
 * "Continue with GOG": GOG's own sign-in page inside a glass card, and nothing after it. Signed in, this screen
 * closes with RESULT_OK and whoever opened it goes on: the Welcome screen brings the game ({@link PremiumSetup}),
 * the Store looks which expansions the account has. Accounts that are linked to Google and others sign in on the
 * same page in the phone's browser ({@link GogBrowser}).
 */
public class GogActivity extends AppCompatActivity {
    private static final String TAG = "RimDroid/Gog";

    private final Handler main = new Handler(Looper.getMainLooper());
    private LinearLayout page, bar, line;
    private View note, card, other;
    private TextView status;
    private ProgressBar spin;
    private WebView web;
    /** A code is being exchanged: nothing else may start. */
    private boolean busy;
    /** What went wrong, until the next try; else the line about the password stands there. */
    private String problem;

    /** Look whether the account has RimWorld: one without it is signed out again, and the result says so. */
    static final String EXTRA_LOOK = "look";
    static final int NO_GAME = RESULT_FIRST_USER;

    @Override
    protected void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        if (GogAuth.isSignedIn()) { done(); return; }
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
        page = new LinearLayout(this);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        GlassLook.scene(root, art, dim);

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(10), 0, dp(10));
        bar.addView(PdUi.iconButton(this, R.drawable.ic_pd_back, getString(R.string.pd_back), v -> finish()));
        TextView title = PdUi.text(this, getString(R.string.pd_menu_gog), 20, 700, PdUi.TEXT);
        ViewCompat.setAccessibilityHeading(title, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.setMarginStart(dp(12));
        bar.addView(title, tlp);

        boolean tabs = GogBrowser.find(this) != null;
        note = PdUi.text(this, getString(tabs ? R.string.pd_gog_note_auto : R.string.pd_gog_note), 13, 400, PdUi.MUTED);
        note.setPadding(dp(6), 0, dp(6), dp(10));

        // GOG's own page, on a rounded card: the password is typed there, never here.
        Glass glass = new Glass(this, PdUi.CARD_RADIUS);
        web = new WebView(this);
        glass.addView(web, new LinearLayout.LayoutParams(-1, -1));
        card = glass;

        line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(6), dp(10), dp(6), dp(10));
        spin = new ProgressBar(this);
        spin.setIndeterminate(true);
        LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(dp(20), dp(20));
        splp.setMarginEnd(dp(10));
        line.addView(spin, splp);
        status = PdUi.text(this, "", 13, 500, PdUi.MUTED);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        line.addView(status, new LinearLayout.LayoutParams(0, -2, 1f));

        other = PdUi.fitOneLine(PdUi.ghostButton(this, getString(R.string.pd_gog_other), v -> explainBrowser()));
        other.setVisibility(tabs ? View.VISIBLE : View.GONE);

        arrange();
        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            page.setPadding(safe.left + dp(16), safe.top, safe.right + dp(16), Math.max(safe.bottom, ime.bottom));
            // Typing: the page needs the room more than the words under it.
            boolean typing = ime.bottom > 0, port = PdUi.portrait(this);
            line.setVisibility(port && typing ? View.GONE : View.VISIBLE);
            note.setVisibility(port && typing ? View.GONE : View.VISIBLE);
            other.setVisibility(tabs && !typing ? View.VISIBLE : View.GONE);
            return insets;
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (web != null && web.getVisibility() == View.VISIBLE && web.canGoBack()) web.goBack();
                else finish();
            }
        });
        SetupReport.enter(this, SetupReport.GOG, "gog_signin");
        setUpWeb();
        String code = back(getIntent());   // Android had closed the app while the browser was open
        if (code != null) take(code);
        else loadPage();
    }

    /** The phone was turned: GOG's page stays as it is (half a sign-in, a code just typed), only its place changes. */
    @Override
    public void onConfigurationChanged(@NonNull Configuration now) {
        super.onConfigurationChanged(now);
        if (web != null) arrange();
    }

    private void arrange() {
        for (View v : new View[]{bar, note, card, line, other})
            if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        page.removeAllViews();
        page.setOrientation(PdUi.portrait(this) ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, dp(48));
        olp.bottomMargin = dp(14);

        if (PdUi.portrait(this)) {
            page.addView(bar, new LinearLayout.LayoutParams(-1, -2));
            page.addView(note, new LinearLayout.LayoutParams(-1, -2));
            page.addView(card, new LinearLayout.LayoutParams(-1, 0, 1f));
            page.addView(line, new LinearLayout.LayoutParams(-1, -2));
            page.addView(other, olp);
        } else {
            // On its side the page gets the whole height: the words stand next to it.
            LinearLayout side = new LinearLayout(this);
            side.setOrientation(LinearLayout.VERTICAL);
            side.addView(bar, new LinearLayout.LayoutParams(-1, -2));
            android.widget.ScrollView words = PdUi.fadeV(new android.widget.ScrollView(this));
            words.setVerticalScrollBarEnabled(false);
            LinearLayout in = new LinearLayout(this);
            in.setOrientation(LinearLayout.VERTICAL);
            in.addView(note, new LinearLayout.LayoutParams(-1, -2));
            in.addView(line, new LinearLayout.LayoutParams(-1, -2));
            words.addView(in);
            side.addView(words, new LinearLayout.LayoutParams(-1, 0, 1f));
            side.addView(other, olp);
            page.addView(side, new LinearLayout.LayoutParams(0, -1, 1f));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -1, 1.35f);
            clp.setMargins(dp(18), dp(14), 0, dp(14));
            page.addView(card, clp);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (busy || web == null) return;
        String code = back(intent);
        if (code != null) { take(code); return; }
        // Signed in at Google and the like, but that window didn't close: GOG knows them now, and the tab
        // opens at its end.
        if (GogAuth.linkedDone(intent.getData())) { openBrowser(); return; }
        // Tapped before the sign-in was through: the tab is closed now, and opens again where it was.
        new Sheet(this, getString(R.string.pd_gog_early_title)).icon(R.drawable.ic_pd_s_alert, Sheet.TINT_AMBER)
                .message(getString(R.string.pd_gog_early))
                .confirm(getString(R.string.pd_gog_open_browser), false, this::openBrowser)
                .show();
    }

    /** The code in the address the browser's tab was on, or null. */
    private static String back(Intent i) {
        Uri at = i == null ? null : i.getData();
        return at == null ? null : GogAuth.codeFrom(at.toString());
    }

    private void setUpWeb() {
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri to = request.getUrl();
                String code = GogAuth.codeFrom(to.toString());
                if (code != null) { take(code); return true; }
                // "Google", "Discord"... on GOG's page: those can't finish in here.
                if (request.isForMainFrame() && GogAuth.linked(to) && GogBrowser.find(GogActivity.this) != null) {
                    // The page waits two minutes for that sign-in with everything on it switched off: a new one.
                    loadPage();
                    explainBrowser();
                    return true;
                }
                return false;
            }
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                String code = GogAuth.codeFrom(url);   // the redirect can arrive as a plain navigation
                if (code != null) take(code);
            }
            @Override public void onPageFinished(WebView view, String url) {
                GogAuth.fitSignIn(view, url);
                // GOG's page takes a few seconds: the card stays hidden until it has drawn, not a black box.
                if (!busy && web.getVisibility() != View.VISIBLE && problem != PROBLEM_OFFLINE) {
                    web.setVisibility(View.VISIBLE);
                    say(problem != null ? problem : getString(R.string.pd_gog_private), false);
                }
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                if (request.isForMainFrame() && !busy) {
                    web.setVisibility(View.INVISIBLE);
                    SetupReport.failed(GogActivity.this, "network");
                    problem = PROBLEM_OFFLINE;
                    say(getString(R.string.pd_gog_offline), false);
                }
            }
        });
    }

    /** The page itself didn't come: said by its own line, and Android's error page stays hidden. */
    @SuppressWarnings("StringOperationCanBeSimplified")
    private static final String PROBLEM_OFFLINE = new String("offline");

    private void loadPage() {
        web.setVisibility(View.INVISIBLE);
        say(getString(R.string.pd_gog_opening), true);
        web.loadUrl(GogAuth.authUrl());
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Back from Android's network settings, for example.
        onlineAgain();
    }

    private void onlineAgain() {
        if (web != null && !busy && problem == PROBLEM_OFFLINE) { problem = null; loadPage(); }
    }

    private final ConnectivityManager.NetworkCallback network = new ConnectivityManager.NetworkCallback() {
        // Not Android's "it works" check: that asks a Google server, which some countries block.
        @Override public void onAvailable(@NonNull Network n) { main.postDelayed(GogActivity.this::onlineAgain, 1000); }
    };
    private boolean watching;

    /** The connection can come back while this page is open: Wi-Fi in reach again, or switched on from the top of the screen. */
    @Override
    protected void onStart() {
        super.onStart();
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        try {
            if (cm != null) { cm.registerDefaultNetworkCallback(network); watching = true; }
        } catch (RuntimeException e) {
            Log.w(TAG, "can't watch the network", e);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!watching) return;
        watching = false;
        try { getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network); } catch (RuntimeException ignored) { }
    }

    /** GOG's code, from the page here or from the browser: one use, so only one at a time. */
    private void take(String code) {
        if (busy) return;
        busy = true;
        problem = null;
        web.stopLoading();
        web.setVisibility(View.INVISIBLE);
        // Android 13 kept the keyboard of GOG's page up over the next screen, whose words then gave way to it.
        InputMethodManager keys = getSystemService(InputMethodManager.class);
        if (keys != null) keys.hideSoftInputFromWindow(web.getWindowToken(), 0);
        web.clearFocus();
        other.setEnabled(false);
        say(getString(R.string.gog_login_finishing), true);
        boolean look = getIntent().getBooleanExtra(EXTRA_LOOK, false);
        new Thread(() -> {
            Exception failed = null;
            boolean none = false;
            try {
                CookieManager.getInstance().flush();
                GogAuth.signInWithCode(code);
                none = look && !hasGame();
                if (none) GogAuth.signOut();   // nothing can come of this account, as in PremiumSetup
            } catch (Exception e) {
                Log.e(TAG, "sign-in failed", e);
                failed = e;
            }
            Exception e = failed;
            boolean noGame = none;
            main.post(() -> {
                if (isDestroyed()) return;
                busy = false;
                if (noGame) {
                    setResult(NO_GAME);
                    finish();
                    return;
                }
                if (e == null) {
                    SaveSyncAsk.signedIn(SaveSyncAsk.Cloud.GOG);
                    Haptics.play(status, Haptics.SUCCESS);
                    done();
                    return;
                }
                boolean no = GogAuth.refused(e);
                SetupReport.failed(this, no ? "signin_refused" : "network");
                other.setEnabled(true);
                problem = getString(no ? R.string.pd_gog_refused : R.string.pd_gog_offline);
                loadPage();   // the code is spent: GOG's page again, with what went wrong under it
            });
        }, "rd-gog-token").start();
    }

    /** Also when GOG doesn't say now: whatever is done with the sign-in finds out itself. */
    private static boolean hasGame() {
        try {
            return GogApi.ownedProducts().contains(GogGame.RIMWORLD);
        } catch (Exception e) {
            Log.w(TAG, "the account's games aren't readable now", e);
            return true;
        }
    }

    private void done() {
        setResult(RESULT_OK);
        finish();
    }

    // ---- linked accounts ----

    private void explainBrowser() {
        new Sheet(this, getString(R.string.pd_gog_other)).icon(R.drawable.ic_pd_s_globe, Sheet.TINT_AMBER)
                .message(getString(R.string.pd_gog_browser))
                .confirm(getString(R.string.pd_gog_open_browser), false, this::openBrowser)
                .show();
    }

    private void openBrowser() {
        if (GogBrowser.open(this)) return;
        problem = getString(R.string.pd_s_no_browser);
        say(problem, false);
    }

    // ---- helpers ----

    private void say(String text, boolean working) {
        status.setText(text);
        spin.setVisibility(working ? View.VISIBLE : View.GONE);
    }

    private int dp(int v) { return PdUi.dp(this, v); }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.stopLoading();
            web.setWebViewClient(new WebViewClient());
            if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
