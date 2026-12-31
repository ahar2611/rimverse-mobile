package com.rimdroid.premium;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.rimdroid.GogAuth;
import com.rimdroid.GogInstall;
import com.rimdroid.LauncherActivity;
import com.rimdroid.Haptics;
import com.rimdroid.R;

import java.util.EnumMap;
import java.util.Map;

/**
 * First run: sign in to Steam once, then RimWorld and every owned expansion arrive by themselves.
 *
 *  - Welcome: "Continue with Steam" (password, approved in the Steam app) and, in landscape, a QR
 *    code to scan from the Steam app on another device; "Continue with GOG" (GOG's own page); or a
 *    game copy, picked as a file.
 *  - Setup: one percent, the time left and the expansions coming with the game. The download keeps
 *    going in the background; when the game is installed, Home takes over.
 *
 * A stored session skips the welcome entirely and goes straight to setup.
 */
public class WelcomeActivity extends AppCompatActivity implements PremiumSetup.View {
    /** The launcher's Tap on every pressable view (see TouchHaptics). */
    private TouchHaptics touchHaptics;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (touchHaptics == null) touchHaptics = new TouchHaptics(getWindow().getDecorView());
        touchHaptics.onTouch(e);
        return super.dispatchTouchEvent(e);
    }


    /** SCAN = the QR code by itself, also upright (on its side Welcome shows one as well). */
    private enum Mode { WELCOME, FORM, SCAN, SETUP }

    /** Developer preview (long-press More on Home): the first-run flow with a game already
     *  installed. A sign-in then installs a second copy; Home keeps playing the current one. */
    public static final String EXTRA_PREVIEW = "preview";
    private boolean preview;
    /** Settings, "Steam account", with a game already here: sign in only, then straight back. */
    public static final String EXTRA_SIGN_IN = "sign_in";
    private boolean signInOnly;
    /** Home's "Add a game copy": the same Steam setup, installed beside the game already here
     *  (Home keeps playing the current one). Starts only when the player taps Get the game. */
    public static final String EXTRA_ADD_COPY = "add_copy";
    private boolean addCopy;

    private final Handler ui = new Handler(Looper.getMainLooper());

    /** "Use a game copy": Android's file picker, then our own progress on this screen. */
    private final androidx.activity.result.ActivityResultLauncher<String[]> gameFile =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                PremiumSetup s = PremiumSetup.get();
                s.reset();
                PdUi.askNotificationsOnce(this);
                s.startFromFile(this, uri);
                show(Mode.SETUP);
            });

    /** What a game copy is, before Android's file picker (a bare picker said nothing; Dec 18 check). */
    private void explainGameFile() {
        new Sheet(this, getString(R.string.pd_menu_import))
                .icon(R.drawable.ic_pd_s_download, Sheet.TINT_AMBER)
                .message(getString(R.string.pd_w_copy_meta))
                .confirm(getString(R.string.pd_w_copy_pick), false, this::pickGameFile)
                .show();
    }

    private void pickGameFile() {
        try {
            gameFile.launch(com.rimdroid.C.mime.GAME_PICK);
        } catch (android.content.ActivityNotFoundException e) {
            openClassicScreen("new_instance");   // no file picker on this phone
        }
    }
    private Mode mode = Mode.WELCOME;
    private SteamQrSignIn qr;
    private String formError;
    private boolean landscape;
    private boolean typing;

    /** GOG's sign-in page came back signed in: everything else happens by itself. */
    private final androidx.activity.result.ActivityResultLauncher<Intent> gogPage =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
                    r -> { if (r.getResultCode() == RESULT_OK) getGogGame(); });

    private View gog, qrCard, info, form, safe, scan, waitPanel, primary, primaryIcon, percentRow, dlc;
    private TextView label, title, meta, primaryText, scanText, secondary, eta, percent, waitTitle, waitMeta, formErrorView, build;
    private EditText user, pass, code;
    private ImageView qrImage;
    private PlanetMotion planet;
    private ProgressBar qrWait, progress, waitSpin;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_welcome);
        // The same world as Home, alive the same way (its planet turns), before the glass collects its layers.
        ImageView hero = findViewById(R.id.pd_hero);
        hero.setImageResource(HomeBackground.art(this));
        planet = PlanetMotion.attach(findViewById(R.id.pd_root), hero);
        GlassLook.inflated(this);
        PdUi.shadeShortPortrait(this);
        PdUi.narrowOnTablet(this, R.id.pd_brand, R.id.w_info, R.id.w_panel);
        int brandIcon = AppIcon.mipmap(this, AppIcon.current(this));
        android.widget.ImageView brand = findViewById(R.id.pd_brand_icon);
        if (brand != null && brandIcon != 0) brand.setImageResource(brandIcon);
        landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        preview = getIntent().getBooleanExtra(EXTRA_PREVIEW, false);
        signInOnly = getIntent().getBooleanExtra(EXTRA_SIGN_IN, false);
        addCopy = getIntent().getBooleanExtra(EXTRA_ADD_COPY, false);
        if (signInOnly) mode = Mode.FORM;
        // Turning the phone rebuilds the screen: the sign-in panel stays open (it went back to Welcome).
        if (savedInstanceState != null) mode = Mode.valueOf(savedInstanceState.getString(STATE_MODE, mode.name()));
        memoryTold = savedInstanceState != null && savedInstanceState.getBoolean(STATE_MEMORY_TOLD);
        immersive();

        qrCard = findViewById(R.id.w_qr_card);
        qrImage = findViewById(R.id.w_qr);
        qrWait = findViewById(R.id.w_qr_wait);
        info = findViewById(R.id.w_info);
        label = findViewById(R.id.w_label);
        title = findViewById(R.id.w_title);
        meta = findViewById(R.id.w_meta);
        percentRow = findViewById(R.id.w_percent_row);
        percent = findViewById(R.id.w_percent);
        eta = findViewById(R.id.w_eta);
        progress = findViewById(R.id.w_progress);
        dlc = findViewById(R.id.w_dlc);
        build = findViewById(R.id.w_build);
        // Which build goes in and what Steam has: read fresh for the setup line.
        com.rimdroid.GameBuilds.refreshIfDue(this, true, () -> { if (!isFinishing()) show(mode); });
        form = findViewById(R.id.w_form);
        safe = findViewById(R.id.w_safe);
        scan = findViewById(R.id.w_scan);
        scanText = findViewById(R.id.w_scan_text);
        user = findViewById(R.id.w_user);
        pass = findViewById(R.id.w_pass);
        formErrorView = findViewById(R.id.w_form_error);
        waitPanel = findViewById(R.id.w_wait);
        waitSpin = findViewById(R.id.w_wait_spin);
        waitTitle = findViewById(R.id.w_wait_title);
        waitMeta = findViewById(R.id.w_wait_meta);
        code = findViewById(R.id.w_code);
        primary = findViewById(R.id.w_primary);
        TouchHaptics.kind(primary, com.rimdroid.Haptics.MEDIUM);
        primaryIcon = findViewById(R.id.w_primary_icon);
        primaryText = findViewById(R.id.w_primary_text);
        secondary = findViewById(R.id.w_secondary);
        gog = findViewById(R.id.w_gog);
        PdUi.fitOneLine((TextView) gog);
        PdUi.fitOneLine(secondary);
        fitHint(user, R.string.pd_w_account);
        fitHint(pass, R.string.pd_w_password);
        if (!landscape) {
            gog.setPadding(PdUi.dp(this, 14), 0, PdUi.dp(this, 14), 0);
            secondary.setPadding(PdUi.dp(this, 14), 0, PdUi.dp(this, 14), 0);
        } else {
            secondary.setMaxLines(2);   // beside "GOG" it has less than half the width
            secondary.setPadding(PdUi.dp(this, 10), 0, PdUi.dp(this, 10), 0);
            narrowTexts();
        }
        // "Waiting for a connection" on two lines beside the number: lined up by their first lines, the number
        // would be pushed out of the row at the top.
        eta.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            LinearLayout row = (LinearLayout) percentRow;
            boolean one = eta.getLineCount() <= 1;
            if (row.isBaselineAligned() != one) row.post(() -> { row.setBaselineAligned(one); row.requestLayout(); });
        });

        View content = findViewById(R.id.pd_content);
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, ime.bottom));
            // With the keyboard up only the form matters: the rest would collide with it.
            typing = ime.bottom > 0;
            makeRoom();
            return insets;
        });

        if (landscape) {
            content.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (b - t != ob - ot) v.post(this::makeRoom); });
            findViewById(R.id.w_go).setOnClickListener(v -> onPrimary());
        }
        primary.setOnClickListener(v -> onPrimary());
        secondary.setOnClickListener(this::onSecondary);
        gog.setOnClickListener(v -> withMemory(this::continueWithGog));
        scan.setOnClickListener(v -> { hideKeyboard(); show(Mode.SCAN); });
        safe.setOnClickListener(v -> { hideKeyboard(); SafeSheet.show(this); });
        pass.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_GO) { onPrimary(); return true; }
            return false;
        });
        code.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_DONE) { onPrimary(); return true; }
            return false;
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (mode == Mode.FORM || mode == Mode.SCAN) { back(); return; }
                PremiumSetup s = PremiumSetup.get();
                if (s.phase() == PremiumSetup.Phase.APPROVE || s.phase() == PremiumSetup.Phase.CODE
                        || s.phase() == PremiumSetup.Phase.SIGNING_IN) {
                    s.cancel();
                    return;
                }
                if (s.isRunning()) { moveTaskToBack(true); return; }
                if (backToStart(s)) { s.reset(); show(Mode.WELCOME); return; }
                finish();   // a download that waits for Wi-Fi still starts by itself
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (planet != null) planet.refresh(true, true);
        immersive();
        PremiumSetup s = PremiumSetup.get();
        if (s.phase() == PremiumSetup.Phase.DONE && !s.gameAfter()) { goHome(); return; }
        if (!s.isRunning() && s.phase() != PremiumSetup.Phase.FAILED && s.phase() != PremiumSetup.Phase.DONE) {
            if (!preview && !signInOnly && !addCopy && HomeModel.hasGame()) { goHome(); return; }   // a game arrived another way
            // Signed in already: straight to setup (not in the preview, which is for looking around,
            // nor for a second copy, which waits for the tap).
            // Told once that it's mobile data: not again by itself, only with the button (or on Wi-Fi, where it just goes).
            if (!memoryAsks() && !waitsForWifi() && !(dataTold && DataGuard.holds(this, -1))) startSignedIn();
        }
        s.attach(this);
        if (!s.isRunning() && s.phase() != PremiumSetup.Phase.FAILED && s.phase() != PremiumSetup.Phase.DONE) {
            show(mode == Mode.FORM || mode == Mode.SCAN ? mode : Mode.WELCOME);
            // Signed in already: the setup would have started by itself, so the question comes by itself too.
            if ((signedIn() != null || gogGoesOn()) && !waitsForWifi() && memoryAsks() && !memoryTold) withMemory(this::startSignedIn);
        }
    }

    private SteamAccount signedIn() { return preview || signInOnly || addCopy ? null : SteamAccount.load(this); }

    /** Signed in to GOG and the game isn't here yet: it carries on by itself, like a Steam one. */
    private boolean gogGoesOn() {
        if (preview || signInOnly || addCopy || !GogAuth.isSignedIn()) return false;
        // Signed in to both: the one that was begun.
        return !SteamAccount.isSignedIn(this)
                || GogInstall.unfinished(new java.io.File(com.rimdroid.AppStorage.requireSingleton().getHomePath()));
    }

    private void continueWithGog() {
        if (GogAuth.isSignedIn()) getGogGame();
        else gogPage.launch(new Intent(this, GogActivity.class));
    }

    private void getGogGame() {
        PdUi.askNotificationsOnce(this);
        android.content.Context app = getApplicationContext();
        PremiumSetup s = PremiumSetup.get();
        s.reset();
        overData(() -> s.startWithGog(app));
    }

    private void startSignedIn() {
        if (gogGoesOn()) { getGogGame(); return; }
        SteamAccount account = signedIn();
        if (account != null) { PdUi.askNotificationsOnce(this); getGame(PremiumSetup.get(), account); }
    }

    // ---- too little memory (L18) ----

    /** The sheet was shown on this screen and closed: it comes back with the next way in, not by itself. */
    private boolean memoryTold;
    private boolean memorySheet;

    private boolean memoryAsks() { return !signInOnly && LowMemory.asks(this); }

    /** Every way to a game goes through here: on a phone with too little memory it says so first. */
    private void withMemory(Runnable go) {
        if (!memoryAsks()) { go.run(); return; }
        if (memorySheet) return;
        memorySheet = true;
        new Sheet(this, getString(R.string.pd_lm_title, DeviceResults.ramGb(this)))
                .icon(R.drawable.ic_pd_s_alert, Sheet.TINT_AMBER)
                .message(getString(R.string.pd_lm_msg, LowMemory.ENOUGH_GB))
                .cancelLabel(getString(R.string.pd_crash_not_now))
                .onClose(() -> { memorySheet = false; memoryTold = true; })
                .confirm(getString(R.string.pd_lm_try), false, () -> {
                    LowMemory.tryAnyway();
                    show(mode);   // the QR code comes in now
                    go.run();
                })
                .show();
    }

    private static final String STATE_MODE = "rv_w_mode";
    private static final String STATE_MEMORY_TOLD = "rv_w_memory_told";

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_MODE, mode.name());
        out.putBoolean(STATE_MEMORY_TOLD, memoryTold && !memorySheet);
    }

    @Override
    protected void onPause() {
        super.onPause();
        PremiumSetup.get().detach(this);
        stopQr();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) return;
        immersive();
        if (wantsQr()) startQr();   // a code that ran out behind a dialog or the notifications
    }

    /** The main button's words on one line in every language: smaller rather than the icon pushed to its edge. */
    private void fitPrimary(boolean icon) { fit(primaryText, 18, icon ? 30 + 32 : 30); }

    /** @param sp the size in the layout; @param rest what isn't words in a button as wide as the panel, in dp */
    private void fit(TextView t, float sp, int rest) {
        t.setTextSize(sp);
        float room = (landscape ? PdUi.dp(this, 268) : getResources().getDisplayMetrics().widthPixels
                - 2 * getResources().getDimension(R.dimen.pd_edge)) - PdUi.dp(this, rest);
        float need = t.getPaint().measureText(t.getText().toString());
        if (need > room && room > 0) t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                Math.max(PdUi.dp(this, 12), (float) Math.floor(t.getTextSize() * room / need)));
    }

    /** The button to the QR code: upright on one line like the others, on its side beside "Back" on two. */
    private void fitScan() {
        if (!landscape) { fit(scanText, 15, 2 * 14 + 30 + 4); return; }
        scanText.setMaxLines(2);
        scanText.setTextSize(13);
        int width = PdUi.dp(this, 268 * 0.6f - 2 * 10 - 28);
        PdUi.keepWords(scanText, width);
        // With a large system font its last words, the ones that say "QR code", would stand on a third line.
        for (float px = scanText.getTextSize(); px > PdUi.dp(this, 10); px -= PdUi.dp(this, 0.5f)) {
            scanText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px);
            scanText.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED);
            if (scanText.getLineCount() <= 2) break;
        }
    }

    /** What belongs into the field stays readable when it is narrow or the system font large: smaller, not cut off. */
    private static void fitHint(EditText field, int hint) {
        field.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l == or - ol) return;
            String all = field.getResources().getString(hint);
            float room = r - l - field.getPaddingLeft() - field.getPaddingRight(), need = field.getPaint().measureText(all);
            android.text.SpannableString s = new android.text.SpannableString(all);
            if (need > room && room > 0)
                s.setSpan(new android.text.style.RelativeSizeSpan(Math.max(0.6f, room / need * 0.98f)), 0, s.length(), 0);
            field.post(() -> field.setHint(s));
        });
    }

    /** Beside the code there is room for about 100dp of text: a large system font grows it only a little there. */
    private void narrowTexts() {
        android.view.ViewGroup texts = findViewById(R.id.w_qr_texts);
        if (texts == null) return;
        float scale = getResources().getConfiguration().fontScale;
        for (int i = 0; i < texts.getChildCount(); i++) {
            TextView t = (TextView) texts.getChildAt(i);
            if (scale > 1.15f) t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, t.getTextSize() * 1.15f / scale);
            PdUi.keepWords(t, PdUi.dp(this, 101));
        }
    }

    private void immersive() {
        // Android's one-time "Viewing full screen" hint would cover the logo: until it has been seen,
        // the bars stay on the Welcome and the sign-in, and go on the download screen (FullScreen).
        PremiumSetup.Phase phase = PremiumSetup.get().phase();
        boolean waiting = mode == Mode.SETUP && (phase == PremiumSetup.Phase.DOWNLOADING
                || phase == PremiumSetup.Phase.INSTALLING);
        if (waiting || FullScreen.seen(this)) FullScreen.hide(this);
        else FullScreen.keepBars(this);
    }

    // ---- actions ----

    private void onPrimary() {
        PremiumSetup s = PremiumSetup.get();
        if (s.phase() == PremiumSetup.Phase.CODE) {
            String c = code.getText().toString().trim();
            if (c.isEmpty()) return;
            hideKeyboard();
            s.submitCode(c);
            return;
        }
        if (s.phase() == PremiumSetup.Phase.FAILED) {
            boolean file = s.fromFile(), fromGog = s.fromGog(), otherAccount = s.noGame() && !fromGog;
            s.reset();
            if (file) { pickGameFile(); return; }   // a file that didn't work: pick it (or another) again
            if (fromGog) { show(Mode.WELCOME); continueWithGog(); return; }
            if (TestApp.noSteam(this)) { show(Mode.WELCOME); return; }
            if (signInOnly) { show(Mode.FORM); return; }
            if (otherAccount) SteamAccount.signOut(this);   // "Use another account": nothing can come of this one
            SteamAccount account = SteamAccount.load(this);
            if (account != null) { PdUi.askNotificationsOnce(this); getGame(s, account); }
            else show(Mode.FORM);
            return;
        }
        if (TestApp.noSteam(this)) return;
        Runnable waits = mode == Mode.WELCOME && waitsForWifi() ? DataGuard.take(DataGuard.SETUP) : null;
        if (waits != null) { waits.run(); return; }   // "Use mobile data"
        if (mode == Mode.WELCOME) {
            boolean told = memoryAsks() || dataTold;
            withMemory(() -> {
                SteamAccount account = addCopy ? SteamAccount.load(this) : told ? signedIn() : null;
                if (account != null) { PdUi.askNotificationsOnce(this); getGame(s, account); }
                else show(Mode.FORM);
            });
            return;
        }
        if (mode == Mode.FORM) {
            String u = user.getText().toString().trim();
            String p = pass.getText().toString();
            if (u.isEmpty()) { user.requestFocus(); return; }
            if (p.isEmpty()) { pass.requestFocus(); return; }
            hideKeyboard();
            formError = null;
            pass.setText("");
            if (signInOnly) { s.startSignInOnly(this, u, p); return; }
            PdUi.askNotificationsOnce(this);
            if (DataGuard.holds(this, -1)) s.startSignInFirst(this, u, p); else s.startWithPassword(this, u, p);
        }
    }

    /** A failure of a way that has no form of its own to go back to: back is the start, with every way in. */
    private static boolean backToStart(PremiumSetup s) {
        return s.phase() == PremiumSetup.Phase.FAILED && (s.fromFile() || s.fromGog());
    }

    /** Out of the QR code to the form, out of the form to the start (Settings, where the sign-in alone was opened). */
    private void back() {
        hideKeyboard();
        if (mode == Mode.SCAN) show(Mode.FORM);
        else if (signInOnly) finish();
        else show(Mode.WELCOME);
    }

    private void onSecondary(View anchor) {
        PremiumSetup s = PremiumSetup.get();
        if (s.phase() == PremiumSetup.Phase.DOWNLOADING || s.phase() == PremiumSetup.Phase.INSTALLING) {
            moveTaskToBack(true);   // the download carries on, with its notification
            return;
        }
        if (s.phase() == PremiumSetup.Phase.APPROVE || s.phase() == PremiumSetup.Phase.CODE
                || s.phase() == PremiumSetup.Phase.SIGNING_IN) {
            s.cancel();
            return;
        }
        if ((mode == Mode.FORM || mode == Mode.SCAN) && s.phase() != PremiumSetup.Phase.FAILED) { back(); return; }
        if (waitsForWifi()) { stopWaiting(); return; }
        if (backToStart(s)) { s.reset(); show(Mode.WELCOME); return; }
        if (mode == Mode.WELCOME && !SettingsPage.devMode()) { withMemory(this::explainGameFile); return; }
        Sheet other = new Sheet(this, getString(R.string.pd_w_other))
                .item(R.drawable.ic_pd_s_link, getString(R.string.pd_w_gog), () -> withMemory(() -> { PremiumSetup.get().reset(); continueWithGog(); }))
                .item(R.drawable.ic_pd_s_download, getString(R.string.pd_menu_import), () -> withMemory(this::explainGameFile));
        // The classic launcher is a developer tool (as on Home).
        if (SettingsPage.devMode()) other.item(R.drawable.ic_pd_s_doc, getString(R.string.pd_menu_classic), () -> openClassicScreen(null));
        other.show();
    }

    private void openClassicScreen(String screen) {
        Intent i = new Intent(this, LauncherActivity.class);
        if (screen != null) i.putExtra(LauncherActivity.EXTRA_OPEN, screen);
        startActivity(i);
    }

    private void goHome() {
        PremiumSetup.get().reset();
        if (signInOnly) { finish(); return; }   // back to Settings, which now shows the account
        startActivity(new Intent(this, PremiumActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    // ---- state ----

    @Override
    public void onSetupChanged(PremiumSetup s) {
        switch (s.phase()) {
            case IDLE:
                if (mode == Mode.SETUP) show(signInOnly ? Mode.FORM : Mode.WELCOME);
                return;
            case DONE:
                if (s.gameAfter()) {
                    s.reset();
                    show(Mode.WELCOME);
                    SteamAccount account = SteamAccount.load(this);
                    if (account != null) getGame(s, account);
                    return;
                }
                Haptics.play(this, Haptics.SUCCESS);   // RimWorld is ready
                goHome();
                return;
            case FAILED: {
                String e = s.error() == null ? "" : s.error();
                if (SetupReport.cancelled(e)) { s.reset(); show(Mode.FORM); return; }
                Haptics.play(this, Haptics.ERROR);
                if (s.fromGog()) { show(Mode.SETUP); return; }   // it has no form here: said on the page itself
                if (s.sessionRejected()) { s.reset(); formError = getString(R.string.pd_w_expired); show(Mode.FORM); return; }
                int reason = e.startsWith(com.rimdroid.SteamDownloadSpike.FAILED) ? 0 : signInError(e);   // signed in, but the game didn't come
                if (reason != 0) {
                    s.reset();
                    formError = getString(reason);
                    show(Mode.FORM);
                    return;
                }
                show(Mode.SETUP);
                return;
            }
            default:
                show(Mode.SETUP);
                if (!askPosted) {
                    askPosted = true;
                    ui.postDelayed(this::askSaveSync, 1500);
                }
        }
    }

    private boolean askPosted;

    /** Signed in and the game is on its way: there is nothing to do but wait, so the question about saves comes now. */
    private void askSaveSync() {
        askPosted = false;
        PremiumSetup.Phase p = PremiumSetup.get().phase();
        // Without the focus something else is open (the question about mobile data, Android's about notifications):
        // the download's next step tries again, and Home asks if it never fits here.
        if (preview || isFinishing() || !hasWindowFocus()
                || p != PremiumSetup.Phase.DOWNLOADING && p != PremiumSetup.Phase.INSTALLING) return;
        SaveSyncAsk.Cloud cloud = SaveSyncAsk.next(this);
        if (cloud != null) SaveSyncAsk.show(this, cloud, null);
    }

    /** What to tell the player on the sign-in form for a failed sign-in; 0 = not a sign-in problem. */
    private static int signInError(String e) {
        if (e.contains("InvalidPassword") || e.contains("InvalidLoginAuthCode") || e.contains("AccountNotFound")
                || e.contains("InvalidName") || e.contains("InvalidSignature") && e.contains("auth error")) {
            return R.string.pd_w_wrong_password;
        }
        if (e.contains("RateLimitExceeded") || e.contains("AccountLoginDeniedThrottle")
                || e.contains("LimitExceeded")) return R.string.pd_w_too_many;
        if (e.contains("auth error") && (e.contains("AccessDenied") || e.contains("Denied")
                || e.contains("FileNotFound"))) return R.string.pd_w_declined;
        if (e.contains("auth error") && (e.contains("Expired") || e.contains("Timeout"))) return R.string.pd_w_timed_out;
        if (e.contains("Could not connect") || e.contains("connection lost") || e.contains("ConnectFailed")
                || e.contains("NoConnection")) return R.string.pd_w_no_connection;
        return 0;
    }

    private void show(Mode m) {
        mode = m;
        immersive();
        PremiumSetup s = PremiumSetup.get();
        PremiumSetup.Phase phase = m == Mode.SETUP ? s.phase() : PremiumSetup.Phase.IDLE;
        boolean signingIn = phase == PremiumSetup.Phase.SIGNING_IN || phase == PremiumSetup.Phase.APPROVE
                || phase == PremiumSetup.Phase.CODE;
        boolean working = phase == PremiumSetup.Phase.DOWNLOADING || phase == PremiumSetup.Phase.INSTALLING;
        boolean failed = phase == PremiumSetup.Phase.FAILED;
        boolean waits = m == Mode.WELCOME && waitsForWifi();

        // Left / top: the headline, or the progress.
        label.setVisibility(working ? View.VISIBLE : View.GONE);
        label.setText(phase == PremiumSetup.Phase.INSTALLING ? R.string.pd_s_installing : R.string.pd_s_label);
        percentRow.setVisibility(working ? View.VISIBLE : View.GONE);
        progress.setVisibility(working ? View.VISIBLE : View.GONE);
        title.setVisibility(working ? View.GONE : View.VISIBLE);
        meta.setVisibility(working ? View.GONE : View.VISIBLE);
        if (failed) {
            title.setText(R.string.pd_s_failed_title);
            // A picked file fails for its own reasons (not a RimWorld archive, no room): say which.
            String why = s.fromFile() ? s.error() : null;
            String err = s.error();
            if (err != null && err.startsWith(PremiumSetup.NO_ROOM)) {
                title.setText(R.string.pd_s_no_room_title);
                String[] room = err.substring(PremiumSetup.NO_ROOM.length()).trim().split("/");
                String free = size(room[0]);
                // With GOG the sizes are known: said as they are, with the expansions. A picked file needs room
                // for itself and the unpacked game, not the Steam download's 1.3 GB.
                meta.setText(room.length > 1 ? getString(R.string.pd_s_dl_no_room, "RimWorld (" + size(room[1]) + ")", free)
                        : getString(s.fromFile() ? R.string.pd_s_no_room_file : R.string.pd_s_no_room, free));
            } else if (err != null && err.startsWith(PremiumSetup.OLD_GAME)) {
                title.setText(getString(R.string.pd_old_game_title, err.substring(PremiumSetup.OLD_GAME.length())));
                meta.setText(R.string.pd_old_game_meta);
            } else if (why != null && !why.isEmpty()) {
                meta.setText(fileText(why));
            } else if (s.noGame()) {
                title.setText(R.string.pd_gog_none_title);
                meta.setText(s.fromGog() ? R.string.pd_gog_none_meta : R.string.pd_w_steam_none);
            } else if (s.fromGog() && s.sessionRejected()) meta.setText(R.string.pd_gog_expired);
            else if (s.fromGog() || s.percent() > 0) meta.setText(R.string.pd_gog_stopped);
            else meta.setText(R.string.pd_s_failed_meta);
        } else {
            title.setText(R.string.pd_w_title);
            meta.setText(waits ? R.string.pd_dg_waiting : R.string.pd_w_meta);
            fillScanHow();
        }
        if (working) {
            int p = phase == PremiumSetup.Phase.INSTALLING ? 100 : s.percent();
            percent.setText(String.valueOf(p));
            progress.setProgress(p);
            eta.setText(etaText(s));
        }
        // "RimWorld 1.7.5028, tested with Rimverse · Steam has 1.7.5028": while downloading, not once
        // Steam's current build had to be taken instead (the download then names no version).
        boolean named = working && !s.fromGog() && phase != PremiumSetup.Phase.INSTALLING
                && (s.buildVersion() != null || s.percent() == 0);
        if (build != null) {
            build.setVisibility(named ? View.VISIBLE : View.GONE);
            if (named) build.setText(GameBuildText.setup(this, com.rimdroid.GameBuilds.cached(this), s.buildVersion()));
        }
        java.util.List<String> names = s.expansions();
        dlc.setVisibility(working && !names.isEmpty() ? View.VISIBLE : View.GONE);
        if (working) {
            PremiumActivity.fillExpansions(findViewById(R.id.w_dlc_row), names);
            // Five icons next to "With your expansions" in a long language: the words take two lines, not the last icon's place.
            int room = info.getWidth() - names.size() * PdUi.dp(this, 34) - PdUi.dp(this, 12);
            ((TextView) findViewById(R.id.w_dlc_label)).setMaxWidth(room > 0 ? room : Integer.MAX_VALUE);
        }

        if (!signInOnly && !preview && m != Mode.SETUP)
            SetupReport.enter(this, SetupReport.STEAM, m == Mode.WELCOME ? "welcome" : "signin");

        // Right / bottom: the controls of this step.
        form.setVisibility(m == Mode.FORM ? View.VISIBLE : View.GONE);
        if (m == Mode.FORM) fitScan();
        formErrorView.setVisibility(m == Mode.FORM && formError != null ? View.VISIBLE : View.GONE);
        if (formError != null) formErrorView.setText(formError);
        waitPanel.setVisibility(signingIn ? View.VISIBLE : View.GONE);
        if (signingIn) {
            boolean asking = phase == PremiumSetup.Phase.CODE;
            waitSpin.setVisibility(asking ? View.GONE : View.VISIBLE);
            boolean sent = phase == PremiumSetup.Phase.APPROVE;
            waitTitle.setText(asking ? R.string.pd_w_code_title
                    : sent ? R.string.pd_w_approve_title : R.string.pd_w_connecting);
            if (asking) {
                waitMeta.setText(s.codeWasWrong() ? getString(R.string.pd_w_code_wrong)
                        : s.codeEmail() != null ? getString(R.string.pd_w_code_email, s.codeEmail())
                        : getString(R.string.pd_w_code_app));
            } else {
                waitMeta.setText(sent ? R.string.pd_w_approve_meta
                        : s.slow() ? R.string.pd_w_slow_meta : R.string.pd_w_connecting_meta);
            }
            if (asking && code.getVisibility() != View.VISIBLE) { code.setText(""); code.requestFocus(); }
            code.setVisibility(asking ? View.VISIBLE : View.GONE);
        }

        boolean showPrimary = m == Mode.WELCOME || m == Mode.FORM || failed || phase == PremiumSetup.Phase.CODE;
        primary.setVisibility(showPrimary ? View.VISIBLE : View.GONE);
        primaryIcon.setVisibility(m == Mode.WELCOME && !waits ? View.VISIBLE : View.GONE);
        primaryText.setText(waits ? R.string.pd_dg_use_mobile : m == Mode.WELCOME ? R.string.pd_w_continue
                : m == Mode.FORM ? R.string.pd_w_sign_in
                : failed ? R.string.pd_s_retry : R.string.pd_w_confirm);
        gog.setVisibility(m == Mode.WELCOME && !waits && !TestApp.ON ? View.VISIBLE : View.GONE);
        if (!landscape) {   // upright the buttons stand under the words: a third one moves the words up
            ViewGroup.MarginLayoutParams at = (ViewGroup.MarginLayoutParams) info.getLayoutParams();
            int under = PdUi.dp(this, gog.getVisibility() == View.VISIBLE ? 200 + 62 : 200);
            if (at.bottomMargin != under) { at.bottomMargin = under; info.setLayoutParams(at); }
        }
        secondary.setText(working ? R.string.pd_s_background
                : signingIn || waits || m == Mode.FORM || m == Mode.SCAN ? R.string.pd_w_back
                : m == Mode.WELCOME && !SettingsPage.devMode() ? R.string.pd_menu_import : R.string.pd_w_other);
        if (failed) {
            // A picked file didn't work: pick one again, or back to the start with every way in.
            boolean room = s.error() != null && s.error().startsWith(PremiumSetup.NO_ROOM);
            if (s.fromFile() && !room) primaryText.setText(R.string.pd_w_copy_pick);
            if (s.noGame()) primaryText.setText(R.string.pd_gog_other_account);
            else if (s.fromGog() && s.sessionRejected()) primaryText.setText(R.string.pd_w_sign_in);
            secondary.setText(backToStart(s) ? R.string.pd_w_back : R.string.pd_w_other);
        }
        fitPrimary(m == Mode.WELCOME && !waits);

        makeRoom();
        if (wantsQr()) startQr(); else stopQr();
        if (m == Mode.FORM && TextUtils.isEmpty(user.getText())) {
            String last = SteamAccount.accountName(this);
            if (last != null) user.setText(last);
        }
    }

    /** Why the picked file didn't install and what to pick instead, in the player's language where the reason is a known one. */
    private String fileText(String why) {
        switch (GameFileError.kind(why)) {
            case WINDOWS: return getString(R.string.pd_s_file_other_system, "Windows");
            case MAC: return getString(R.string.pd_s_file_other_system, "Mac");
            case EXPANSION: return getString(R.string.pd_s_file_expansion);
            case MOD: return getString(R.string.pd_s_file_mod);
            case PACKED: return getString(R.string.pd_s_file_packed);
            case INSIDE: return getString(R.string.pd_s_file_inside);
            case PAGE: return getString(R.string.pd_s_file_page);
            case PASSWORD: return getString(R.string.pd_s_file_password);
            case PARTS: return getString(R.string.pd_s_failed_file, getString(R.string.pd_s_file_parts));
            case DAMAGED: return getString(R.string.pd_s_failed_file, getString(R.string.pd_s_file_damaged));
            default:
                boolean known = why.startsWith(PremiumSetup.WRONG_FILE) || GameFileError.of(why) == GameFileError.NO_GAME;
                return getString(R.string.pd_s_failed_file, known ? getString(R.string.pd_s_file_no_game) : GameFileError.open(why));
        }
    }

    /** Scanning the code starts the download by itself: a phone with too little memory is asked first. */
    private boolean wantsQr() { return (mode == Mode.SCAN || mode == Mode.WELCOME && landscape) && scans() && !waitsForWifi() && !dataSheet
            && !(dataTold && SteamAccount.isSignedIn(this)); }

    private boolean scans() { return !memoryAsks() && !TestApp.ON; }

    /** With the keyboard up only the form matters. Upright a form or card shares the lower half with the
     *  headline, which gives way to it; on its side the two stand beside each other. */
    private void makeRoom() {
        boolean on = mode == Mode.FORM;
        qrCard.setVisibility(wantsQr() && !typing ? View.VISIBLE : View.GONE);
        scan.setVisibility(on && scans() && !typing ? View.VISIBLE : View.GONE);
        // Large text over the keyboard: the fields need the room.
        safe.setVisibility(on && !(typing && PdUi.bigText(this)) ? View.VISIBLE : View.GONE);
        boolean card = on || mode == Mode.SCAN || waitPanel.getVisibility() == View.VISIBLE;
        info.setVisibility(typing || (!landscape && card) ? View.INVISIBLE : View.VISIBLE);
        if (landscape) fitTurned();
        // Upright, with large text over the keyboard, the form reaches up to the logo.
        else findViewById(R.id.pd_brand).setVisibility(typing && PdUi.bigText(this) ? View.INVISIBLE : View.VISIBLE);
    }

    // ---- on its side: little height, and almost none over the keyboard ----

    private boolean overKeyboard;
    private int panelWidth;
    private float titleSize;

    private void fitTurned() {
        View content = findViewById(R.id.pd_content), panel = findViewById(R.id.w_panel), head = findViewById(R.id.w_form_head);
        int room = content.getHeight() - content.getPaddingTop() - content.getPaddingBottom();
        if (room <= 0) return;   // not laid out yet: the content's layout listener comes back here
        boolean entry = mode == Mode.FORM || waitPanel.getVisibility() == View.VISIBLE && code.getVisibility() == View.VISIBLE;
        overKeyboard(typing && entry);
        if (overKeyboard) {   // also when a step of the sign-in has just filled the page again
            primary.setVisibility(View.GONE);
            formErrorView.setVisibility(View.GONE);
            return;
        }

        // The form, the waiting step or the code to scan, and the buttons: a little closer together on a small phone,
        // then without a title.
        View waitHead = findViewById(R.id.w_wait_head);
        boolean scans = qrCard.getVisibility() == View.VISIBLE;
        ViewGroup.MarginLayoutParams cardAt = (ViewGroup.MarginLayoutParams) qrCard.getLayoutParams();
        ViewGroup.MarginLayoutParams at = (ViewGroup.MarginLayoutParams) panel.getLayoutParams();
        for (int step = 0; step <= 3; step++) {
            at.bottomMargin = PdUi.dp(this, step == 0 ? 24 : 10);
            height(user, step == 0 ? 52 : 48);
            height(pass, step == 0 ? 52 : 48);
            head.setVisibility(step < 2 ? View.VISIBLE : View.GONE);
            waitHead.setVisibility(step < 2 ? View.VISIBLE : View.GONE);
            height(primary, step < 3 ? 64 : 52);
            panel.measure(View.MeasureSpec.makeMeasureSpec(at.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
            int need = panel.getMeasuredHeight() + at.bottomMargin;
            if (scans) {
                cardAt.topMargin = PdUi.dp(this, step == 0 ? 22 : 10);
                qrCard.measure(View.MeasureSpec.makeMeasureSpec(cardAt.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
                need += cardAt.topMargin + qrCard.getMeasuredHeight() + PdUi.dp(this, 10);
            }
            if (need <= room) break;
        }
        panel.setLayoutParams(at);
        if (scans) qrCard.setLayoutParams(cardAt);

        // The words beside it end under the logo: first a little lower, then without the line that matters less here,
        // and beside a field to fill in with a smaller headline, or without either.
        ViewGroup.MarginLayoutParams left = (ViewGroup.MarginLayoutParams) info.getLayoutParams();
        left.bottomMargin = PdUi.dp(this, 40);
        if (percentRow.getVisibility() != View.VISIBLE) {
            boolean failed = mode == Mode.SETUP && PremiumSetup.get().phase() == PremiumSetup.Phase.FAILED;
            View less = mode == Mode.SCAN || failed ? title : meta;   // how to scan, and why it failed, stay
            if (titleSize == 0) titleSize = title.getTextSize();
            for (int step = 0; step <= (entry ? 4 : 2); step++) {
                left.bottomMargin = PdUi.dp(this, step == 0 ? 40 : 24);
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, step < 3 ? titleSize : titleSize * 0.8f);
                title.setVisibility(step < (title == less ? 2 : 4) ? View.VISIBLE : View.GONE);
                meta.setVisibility(step < (meta == less ? 2 : 3) ? View.VISIBLE : View.GONE);
                info.measure(View.MeasureSpec.makeMeasureSpec(left.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
                if (info.getMeasuredHeight() + left.bottomMargin + PdUi.dp(this, 22 + 30 + 4) <= room) break;
            }
        }
        info.setLayoutParams(left);
    }

    private void height(View v, int dp) {
        ViewGroup.LayoutParams p = v.getLayoutParams();
        p.height = PdUi.dp(this, dp);
        v.setLayoutParams(p);   // or the next measure answers with what it remembers
    }

    /** Between the status bar and the keyboard there is room for one row: the fields side by side, or the code beside its words. */
    private void overKeyboard(boolean on) {
        if (on == overKeyboard) return;
        overKeyboard = on;
        findViewById(R.id.pd_brand).setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        View panel = findViewById(R.id.w_panel);
        ViewGroup.MarginLayoutParams at = (ViewGroup.MarginLayoutParams) panel.getLayoutParams();
        if (on) panelWidth = at.width;
        at.width = on ? ViewGroup.LayoutParams.MATCH_PARENT : panelWidth;
        at.setMarginStart(on ? getResources().getDimensionPixelSize(R.dimen.pd_edge) : 0);
        at.bottomMargin = PdUi.dp(this, on ? 0 : 24);   // the boxes keep 10 dp below them
        panel.setLayoutParams(at);

        int pad = PdUi.dp(this, on ? 10 : 14);
        form.setPadding(pad, pad, pad, pad);
        ((LinearLayout) form).setOrientation(on ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        findViewById(R.id.w_form_head).setVisibility(on ? View.GONE : View.VISIBLE);
        findViewById(R.id.w_go).setVisibility(on ? View.VISIBLE : View.GONE);
        beside(user, on, 1, 0, 0);
        beside(pass, on, 1, 8, 8);

        ((LinearLayout) waitPanel).setOrientation(on ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        ((LinearLayout) waitPanel).setGravity(on ? Gravity.CENTER_VERTICAL : Gravity.TOP);
        waitPanel.setPadding(PdUi.dp(this, 16), PdUi.dp(this, on ? 10 : 16), PdUi.dp(this, on ? 10 : 16), PdUi.dp(this, on ? 10 : 16));
        findViewById(R.id.w_wait_head).setVisibility(on ? View.GONE : View.VISIBLE);
        beside(waitMeta, on, 1.4f, 0, 8);
        beside(code, on, 1, 14, 12);

        // The keyboard's own key signs in too.
        findViewById(R.id.w_buttons).setVisibility(on ? View.GONE : View.VISIBLE);
        if (!on) show(mode);
    }

    private void beside(View v, boolean on, float weight, int start, int top) {
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) v.getLayoutParams();
        p.width = on ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
        p.weight = on ? weight : 0;
        p.setMarginStart(on ? PdUi.dp(this, start) : 0);
        p.topMargin = on ? 0 : PdUi.dp(this, top);
        v.setLayoutParams(p);
    }

    private String size(String bytes) {
        long n;
        try { n = Long.parseLong(bytes); } catch (NumberFormatException e) { n = 0; }
        return android.text.format.Formatter.formatShortFileSize(this, n);
    }

    private String etaText(PremiumSetup s) {
        if (s.waiting()) return getString(CloudSync.waitText(this, s.fromGog()));
        long ms = s.etaMillis();
        if (s.phase() == PremiumSetup.Phase.INSTALLING || ms < 0) return getString(R.string.pd_s_eta_starting);
        long min = Math.round(ms / 60000.0);
        return min <= 1 ? getString(R.string.pd_s_eta_minute) : getString(R.string.pd_s_eta_minutes, (int) min);
    }

    // ---- QR sign-in ----

    private void startQr() {
        if (qr != null || TestApp.ON) return;
        qrImage.setImageDrawable(null);
        qrWait.setVisibility(View.VISIBLE);
        int size = PdUi.dp(this, landscape ? 108 : 172);   // the white square less its edge
        SteamQrSignIn[] me = new SteamQrSignIn[1];   // what comes late from one that was stopped changes nothing
        qr = me[0] = new SteamQrSignIn(new SteamQrSignIn.Listener() {
            private volatile boolean shown;

            @Override
            public void onCode(String url) {
                Bitmap b = qrBitmap(url, size);
                shown = true;
                ui.post(() -> {
                    if (b == null || qr != me[0]) return;
                    qrImage.setImageBitmap(b);
                    qrWait.setVisibility(View.GONE);
                    noCode = false;
                    fillScanHow();
                });
            }

            @Override
            public void onSignedIn(String accountName, String refreshToken) {
                SteamAccount.save(getApplicationContext(), accountName, refreshToken);
                SaveSyncAsk.signedIn(SaveSyncAsk.Cloud.STEAM);
                ui.post(() -> {
                    Haptics.play(WelcomeActivity.this, Haptics.SUCCESS);
                    qr = null;
                    if (signInOnly) { goHome(); return; }
                    SteamAccount account = SteamAccount.load(WelcomeActivity.this);
                    if (account == null) return;
                    PdUi.askNotificationsOnce(WelcomeActivity.this);
                    getGame(PremiumSetup.get(), account);
                });
            }

            @Override
            public void onFailed(Throwable error) {
                ui.post(() -> {
                    if (qr != me[0] || shown) return;   // one that only ran out is followed by the next
                    noCode = true;
                    fillScanHow();
                });
                // A new code after a short pause: the card simply refreshes.
                ui.postDelayed(() -> {
                    if (qr != me[0]) return;
                    qr = null;
                    if (wantsQr() && !isFinishing() && hasWindowFocus()) startQr();
                }, 4000);
            }
        });
        qr.start();
    }

    /** Steam can't be reached: no code came, and the next try goes on by itself. */
    private boolean noCode;

    private void fillScanHow() {
        if (mode != Mode.SCAN) return;
        TextView how = landscape ? meta : findViewById(R.id.w_scan_how);
        how.setText(noCode ? R.string.pd_w_no_connection : R.string.pd_w_scan_how);
    }

    private void stopQr() {
        SteamQrSignIn q = qr;
        qr = null;
        if (q != null) q.cancel();
    }

    private static Bitmap qrBitmap(String text, int size) {
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.MARGIN, 0);
            BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints);
            int w = m.getWidth(), h = m.getHeight();
            int[] px = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) px[y * w + x] = m.get(x, y) ? 0xFF111111 : 0xFFFFFFFF;
            }
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        } catch (Exception e) {
            return null;
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        View f = getCurrentFocus();
        if (imm != null && f != null) imm.hideSoftInputFromWindow(f.getWindowToken(), 0);
    }

    /** The game is gigabytes: over mobile data it asks first (L11), and can wait for Wi-Fi. */
    private void getGame(PremiumSetup s, SteamAccount account) {
        android.content.Context app = getApplicationContext();
        overData(() -> s.startWithSession(isFinishing() ? app : this, account));
    }

    /**
     * The game's download, unless the player would rather wait for Wi-Fi. Android's own question about
     * notifications can come over ours: coming back from it doesn't ask a second time.
     */
    private void overData(Runnable go) {
        if (dataSheet) return;
        dataSheet = DataGuard.check(this, DataGuard.SETUP, -1, go, () -> { dataSheet = false; dataTold = true; afterData(); });
        if (!dataSheet) afterData();
    }

    private boolean dataSheet;
    /** The question was closed without an answer: the main button asks it again, not for the password. */
    private boolean dataTold;

    /** Signed in, but no download yet: no code and no form any more. The page says that it waits. */
    private void afterData() {
        if (isFinishing() || isDestroyed() || PremiumSetup.get().isRunning()) return;
        show(Mode.WELCOME);
    }

    /** Back to the start with every way in. */
    private void stopWaiting() {
        DataGuard.take(DataGuard.SETUP);
        dataTold = true;
        show(Mode.WELCOME);
    }

    private boolean waitsForWifi() { return !preview && !signInOnly && DataGuard.waits(DataGuard.SETUP); }

}
