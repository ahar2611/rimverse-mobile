package com.rimdroid.premium;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.rimdroid.Haptics;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.LauncherActivity;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;
import com.rimdroid.game.DotnetEngine;
import com.rimdroid.game.GameInstance;
import com.rimdroid.game.SafeStart;
import com.rimdroid.mods.CommunityRules;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.StrayMods;
import com.rimdroid.mods.UnmetNeeds;

import java.io.File;
import java.util.List;

/**
 * The premium launcher's Home: the colony to continue, over the picked world's planet, and one Play button
 * where the thumb rests. Landscape and portrait have their own layouts with the same ids.
 *
 * Colonies, Mods and Settings are pages of this screen: the rail stays, the art dims and the page
 * takes the space. Store and the tools behind Developer mode still open the classic launcher
 * (LauncherActivity, EXTRA_OPEN); long-pressing the brand opens the classic launcher itself.
 */
public class PremiumActivity extends AppCompatActivity {
    /** The launcher's Tap on every pressable view (see TouchHaptics). */
    private TouchHaptics touchHaptics;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (touchHaptics == null) touchHaptics = new TouchHaptics(getWindow().getDecorView());
        touchHaptics.onTouch(e);
        return super.dispatchTouchEvent(e);
    }


    static final String PAGE_HOME = "home", PAGE_COLONIES = "colonies", PAGE_MODS = "mods",
            PAGE_SETTINGS = "settings", PAGE_STORE = "store", PAGE_STORAGE = "storage";
    /** A page to show when Home comes back to the front (the Workshop's "Go to Mods"). */
    private static String pageOnReturn;

    static void openPageOnReturn(String target) { pageOnReturn = target; }

    /** The Thrumbo's "Update" news or the notification: Home opens the update sheet when it comes back. */
    private static boolean updateOnReturn, installOnReturn;

    static void openUpdateOnReturn() { openUpdateOnReturn(false); }

    static void openUpdateOnReturn(boolean install) { updateOnReturn = true; installOnReturn = install; }
    private static final String STATE_PAGE = "pd_page";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HomeModel model;
    private WhatsNewCard whatsNew;
    private UpdatePill updates;
    private ThrumboIcon thrumbo;
    private PlanetMotion planet;
    /** The world's art, frosted, over the sharp art: pages sit on it, Home sinks into it (Motion). */
    private ImageView frost;
    private android.animation.AnimatorSet artMove;
    private Bitmap heroBitmap;
    private boolean launching;
    // Zooming into the planet on the way to the Thrumbo (and back out when Home returns).
    private android.animation.ValueAnimator zoom;
    private boolean zoomed;
    private float[] petFrom;
    private String page = PAGE_HOME;
    private boolean continueOnLoad;
    private ColoniesPage colonies;
    private ModsPage mods;
    /** The save on its way out while Android's picker is open. Kept over a rebuilt screen: turning the phone there is enough. */
    private File pendingExport;
    private static final String STATE_EXPORT = "pending_export";

    private final androidx.activity.result.ActivityResultLauncher<String[]> importPicker =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                    this::onImportPicked);
    // "Add from a file": mods (Mods page) or an expansion (Store), picked with Android's file picker.
    private boolean zipIntoData;
    private final androidx.activity.result.ActivityResultLauncher<String[]> zipPicker =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments(),
                    uris -> ZipInstall.run(this, instance() != null ? instance() : HomeModel.homeInstance(), uris, zipIntoData,
                            this::afterZipInstall));
    private final androidx.activity.result.ActivityResultLauncher<String> exportPicker =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream"),
                    this::onExportPicked);

    @SuppressWarnings("deprecation")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // The icon can put a second Home over a running game, if the app wasn't opened by the icon before
        // (after an update, from the widget): the game underneath stays in front.
        if (savedInstanceState == null && !isTaskRoot() && InstanceShortcuts.isGameRunning(this)) { finish(); return; }
        HomeBackground.applyAccent(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_premium);
        planet = PlanetMotion.attach(findViewById(R.id.pd_root), findViewById(R.id.pd_hero));
        frost = attachFrost();
        GlassLook.inflated(this);
        if (savedInstanceState != null) {
            zipIntoData = savedInstanceState.getBoolean("zip_into_data");
            String export = savedInstanceState.getString(STATE_EXPORT);
            if (export != null) pendingExport = new File(export);
        }
        PdUi.shadeShortPortrait(this);
        PdUi.narrowOnTablet(this, R.id.pd_brand, R.id.pd_info, R.id.pd_actions, R.id.pd_nav);
        immersive();
        // Opening the app: Android's start screen (the icon) hands over to Home smoothly; the icon
        // glides into the brand mark's place while the start screen fades.
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            splashUp = true;
            getSplashScreen().setOnExitAnimationListener(this::splashToHome);
            // No start screen this time (opened from inside the app): don't wait for one.
            ui.postDelayed(this::splashGone, 4000);
        }
        // The classic launcher's "What's new" popup describes classic screens; it must never come
        // up on top of a classic screen opened from here (Developer mode, Store).
        LauncherPreferences.requireSingleton().setReleaseNotesShownFor(com.rimdroid.BuildConfig.VERSION_NAME);
        CloudSync.settleDefault(this);

        View content = findViewById(R.id.pd_content);
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            // Edge to edge, but nothing tappable under the camera cutout or the gesture bar.
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });

        loadArt();
        // The glow alone fills the whole screen: cut at the art's height it would end in a hard edge.
        // The scrim over it stretches too, or its fade would stop in a line at the art's height.
        fillHeight(findViewById(R.id.pd_hero));
        fillHeight(frost);
        fillHeight(findViewById(R.id.pd_scrim));
        // The colony's name isn't read yet: nothing there until it is (showPage), not the first start's words.
        findViewById(R.id.pd_info).setVisibility(View.INVISIBLE);
        if (fromGame) { black(); blackout.setAlpha(1f); }   // built anew on the way back: still behind the black
        whatsNew = new WhatsNewCard(this);
        if (savedInstanceState == null) whatsNew.checkInBackground();
        updates = new UpdatePill(this);
        updates.checkIfDue();   // at most every 6 hours
        thrumbo = ThrumboIcon.attach(this);

        bindPage(R.id.pd_nav_home, PAGE_HOME);
        bindPage(R.id.pd_nav_colonies, PAGE_COLONIES);
        bindPage(R.id.pd_nav_mods, PAGE_MODS);
        bindPage(R.id.pd_nav_store, PAGE_STORE);
        bindPage(R.id.pd_nav_settings, PAGE_SETTINGS);
        evenNavLabels();

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                // Back from a page returns Home; Back on Home leaves the app as usual.
                if (mods != null && PAGE_MODS.equals(page) && mods.back()) return;   // ticking mods: Back stops ticking
                if (PAGE_STORAGE.equals(page)) { showPage(PAGE_SETTINGS); return; }
                if (!PAGE_HOME.equals(page)) { showPage(PAGE_HOME); return; }
                if (whatsNew != null && whatsNew.dismissIfShowing()) return;   // Back closes What's new first
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });
        String restored = savedInstanceState != null ? savedInstanceState.getString(STATE_PAGE) : null;
        page = restored != null ? restored : PAGE_HOME;
        // App icon shortcuts (B5): a page, or Continue once Home knows the newest save.
        Intent start = getIntent();
        if (savedInstanceState == null && start != null) {
            if (AppShortcuts.ACTION_OPEN_PAGE.equals(start.getAction()) && start.getStringExtra(AppShortcuts.EXTRA_PAGE) != null)
                page = start.getStringExtra(AppShortcuts.EXTRA_PAGE);
            else if (AppShortcuts.ACTION_CONTINUE.equals(start.getAction()))
                continueOnLoad = true;
            setIntent(new Intent(this, PremiumActivity.class));
        }
        selectNav(false);

        findViewById(R.id.pd_play).setOnClickListener(v -> play());
        TouchHaptics.kind(findViewById(R.id.pd_play), Haptics.MEDIUM);   // the big button lands with weight
        findViewById(R.id.pd_more).setOnClickListener(this::showMore);
        // Shortcuts for testing, in Developer mode only: the first-run screens, and the classic launcher.
        findViewById(R.id.pd_more).setOnLongClickListener(v -> {
            if (!SettingsPage.devMode()) return false;
            Haptics.play(v, Haptics.LONG_PRESS);
            openWelcomePreview();
            return true;
        });
        findViewById(R.id.pd_brand).setOnLongClickListener(v -> {
            if (!SettingsPage.devMode()) return false;
            Haptics.play(v, Haptics.LONG_PRESS);
            openClassic(null);
            return true;
        });

        // Built anew because the screen turned: Home shows what it knew at once, and the read in onResume only
        // brings it up to date. Not on the way back from the game: that colony may be older than the save.
        Object known = getLastCustomNonConfigurationInstance();
        if (known instanceof Known && !fromGame && PAGE_HOME.equals(page)) {
            bind(((Known) known).model, ((Known) known).hero);
            showPage(page);
            if (thrumbo != null) thrumbo.still();
        }
    }

    /** What Home knows, handed to the screen that takes its place when the phone turns. */
    private static final class Known {
        final HomeModel model;
        final Bitmap hero;

        Known(HomeModel model, Bitmap hero) {
            this.model = model;
            this.hero = hero;
        }
    }

    @SuppressWarnings("deprecation")   // the plain way for one object; a ViewModel would do the same
    @Override
    public Object onRetainCustomNonConfigurationInstance() {
        return model == null || model.instance == null ? null : new Known(model, heroBitmap);
    }

    /** A shared mod list opened while the launcher is up (L13): its Mods page shows it on resume. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && AppShortcuts.ACTION_OPEN_PAGE.equals(intent.getAction())
                && intent.getStringExtra(AppShortcuts.EXTRA_PAGE) != null)
            pageOnReturn = intent.getStringExtra(AppShortcuts.EXTRA_PAGE);
    }

    // ---- the game has the screen: Home's big pictures go ----

    /** How long after Home left the screen its pictures go: a quick look elsewhere keeps them. */
    private static final long LET_GO_MS = 5000;
    /** The world's art and planet are gone from memory; they come back behind the black on return. */
    private boolean artGone;
    private boolean started;
    private final Runnable letGo = this::letGo;

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        ui.removeCallbacks(letGo);
        if (artGone) artBack();
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;
        if (morph != null) morph.rest();
        ui.removeCallbacks(lift);
        ui.removeCallbacks(liftAnyway);
        ui.postDelayed(letGo, LET_GO_MS);
    }

    /**
     * With the game open the launcher only waits behind it, so it gives back what it can load again: the
     * world's art, the turning planet's pictures and the picture caches. The phone needs that memory for
     * the game. Not when another app is in front: coming back from there stays instant.
     */
    private void letGo() {
        if (started || artGone || isFinishing() || isDestroyed()) return;
        if (!com.rimdroid.InstanceShortcuts.isGameRunning(this)) return;
        artGone = true;
        black();
        blackout.setAlpha(1f);
        ((ImageView) findViewById(R.id.pd_hero)).setImageDrawable(null);
        if (frost != null) frost.setImageDrawable(null);
        if (planet != null) planet.letGo();
        heroBitmap = null;   // read again on every return
        WorkshopImages.clear();
        SaveFiles.clearArt();
        com.rimdroid.input.IconPacks.clearPictures();
        // The pictures' memory is only freed once their small Java halves are collected.
        new Thread(() -> Runtime.getRuntime().gc(), "rd-let-go").start();
    }

    /** Back in front: the pictures load off the screen's thread, then the black lifts off a complete Home. */
    private void artBack() {
        new Thread(() -> {
            android.graphics.drawable.Drawable art = null, soft = null;
            try {
                art = getDrawable(HomeBackground.art(this));
                soft = getDrawable(HomeBackground.frosted(this));
            } catch (Throwable ignored) { }   // loadArt tries again below
            Object[] keep = {art, soft};      // held until the views have them, so nothing is read twice
            PlanetMotion.Pictures pics = planet != null ? planet.read() : null;
            ui.post(() -> {
                if (!artGone || isFinishing() || isDestroyed()) return;
                artGone = false;
                loadArt();
                if (planet != null) planet.back(pics);
                if (keep[0] == null) android.util.Log.w("RimDroid/Home", "the art was not read ahead");
                liftBlack();
            });
        }, "rd-art-back").start();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(letGo);
        if (updates != null) updates.onDestroy();
        if (isChangingConfigurations()) ModFixSheet.turned(this);
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_PAGE, page);
        out.putBoolean("zip_into_data", zipIntoData);
        if (pendingExport != null) out.putString(STATE_EXPORT, pendingExport.getPath());
    }

    /**
     * The launcher screen on show now. After a game crash Android can build this screen twice in a
     * row (check-1219b): the copy that runs the after-game check may already be gone, so what it
     * finds is shown on whichever copy is live.
     */
    private static java.lang.ref.WeakReference<PremiumActivity> live = new java.lang.ref.WeakReference<>(null);

    private static PremiumActivity liveScreen() {
        PremiumActivity a = live.get();
        return a == null || a.isFinishing() || a.isDestroyed() ? null : a;
    }

    /** When this screen came to the front, and how long until it is taken to stay. */
    private long resumedAt;
    private static final long SETTLE_MS = 700;

    /**
     * Runs {@code show} on the live screen, waiting up to 5 s for one (a crashed game's relaunch) that has
     * been up for a moment: coming back from the game the screen turns, and each turn builds it anew.
     */
    private static void onLiveScreen(java.util.function.Consumer<PremiumActivity> show) {
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable[] tryIt = new Runnable[1];
        int[] left = { 34 };
        tryIt[0] = () -> {
            PremiumActivity a = liveScreen();
            if (a != null && a.getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                    && android.os.SystemClock.uptimeMillis() - a.resumedAt >= SETTLE_MS) show.accept(a);
            else if (--left[0] > 0) main.postDelayed(tryIt[0], 150);
        };
        main.post(tryIt[0]);
    }

    /** The Mods page is up and a shared mod list waits: taken only by the screen that stays, or a turn loses it. */
    static void openWaitingList() {
        onLiveScreen(a -> {
            boolean ready = PAGE_MODS.equals(a.page) && a.mods != null && a.instance() != null;
            String link = ready ? ModListLink.takeIncoming(a) : null;
            if (link != null) a.mods.openList(link);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        live = new java.lang.ref.WeakReference<>(this);
        resumedAt = android.os.SystemClock.uptimeMillis();
        int icon = AppIcon.mipmap(this, AppIcon.current(this));
        android.widget.ImageView brand = findViewById(R.id.pd_brand_icon);
        if (brand != null && icon != 0) brand.setImageResource(icon);
        launching = false;
        if (morph != null) { morph.undo(); morph = null; }
        if (zoomed) zoomOut();
        liftBlack();
        if (fromGame) {
            ui.postDelayed(lift, TURN_MS + 20);
            ui.postDelayed(liftAnyway, 2500);   // never left in the dark
        }
        if (updates != null) updates.onResume();
        immersive();
        // A mod that fights the touch UI was switched off at the last start: say so once, when Home
        // is really in view (not under Android's start screen, and not in the moment between Play
        // and the game, when the switch-off has only just been written). Until then it waits.
        Runnable show = () -> {
            ui.postDelayed(this::sayModsSwitchedOff, 600);
            ui.postDelayed(this::betaWelcome, 900);
            ui.postDelayed(this::askSaveSync, 1000);
            ui.postDelayed(this::offerNewCopy, 1100);
            ui.postDelayed(() -> askPlayedMods(false), 1200);
            ui.postDelayed(this::offerLanguagePack, 1300);
            ui.postDelayed(this::reportNews, 1500);
        };
        if (splashUp) afterSplash = show; else show.run();
        ModNotes.refreshInBackground(this);
        SetupReport.flush(this);
        WordOutbox.flush(this);
        LooksWrong.flush(this);
        PhoneClasses.refreshInBackground(this);   // X8: the phone class list from rimverse.app
        HarmonyUpdate.checkInBackground(this, BundledMobileUiMod.bundledHarmonyVersion(this));
        MobileUiUpdate.checkInBackground(this);   // Mobile UI mod updates between launcher releases
        ModUpdater.autoInBackground(this);   // Settings > Downloads > Update mods automatically (off by default)
        new Thread(() -> {
            // Saves that came back with a new phone's backup move in once there is a game for them.
            int restored = RestoredSaves.waiting(this) ? RestoredSaves.adopt(this, HomeModel.homeInstance()) : 0;
            // Before Continue picks one: a save put back only after Play would be passed over, and then overwritten.
            GameInstance home = HomeModel.homeInstance();
            if (home != null && !InstanceShortcuts.isGameRunning(getApplicationContext())) WholeSave.putBack(SaveFiles.savesDir(home));
            HomeModel m = HomeModel.load();
            // A language picked in the game is the launcher's too; Android reopens the screens in it.
            com.rimdroid.game.GameLanguage.syncFromGame(getApplicationContext(), m.instance);
            Bitmap hero = m.snapshot != null ? decodeHero(m.snapshot) : null;
            // Back from the game (or anywhere): the home screen widget shows the same colony.
            ColonyWidget.updateAll(getApplicationContext(), m);
            LanguagePack.updateInBackground(getApplicationContext(), m.instance);
            ui.post(() -> {
                if (isFinishing()) return;
                bind(m, hero);
                // A shared list that came while a game ran, also when Android closed the launcher behind it.
                if (pageOnReturn == null && m.instance != null && ModListLink.waits(this)) pageOnReturn = PAGE_MODS;
                boolean samePage = pageOnReturn == null || pageOnReturn.equals(page);
                if (pageOnReturn != null) { page = pageOnReturn; pageOnReturn = null; }
                // Pages show what may have changed while away (a new save, a downloaded mod), at the
                // place the player left them (back from Report a problem Settings jumped to the top).
                if (samePage) showPageKeepingScroll();
                else showPage(page);
                liftBlack();
                pushAfterGame();
                firstSync();
                updateAfterGame();
                if (updateOnReturn) {
                    updateOnReturn = false;
                    if (updates != null) updates.fromNote(installOnReturn);
                }
                AppShortcuts.publish(getApplicationContext(), m);
                if (continueOnLoad) {
                    continueOnLoad = false;
                    if (m.saveName != null) { play(m.saveName, false); return; }
                }
                afterGameCheck();
                if (restored > 0) say(getResources().getQuantityString(R.plurals.pd_restored_saves, restored, restored),
                        Haptics.SUCCESS);
                new Thread(() -> ReportSender.flushQueue(getApplicationContext()), "rd-report-queue").start();
            });
        }, "rd-home").start();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    private void immersive() {
        // Android's one-time "Viewing full screen" hint comes the first time the bars hide. On a first
        // open Home only hands over to Welcome (no game yet), and hiding here spent the hint over the
        // Welcome logo (check-1218F2). So until Home knows it has a game, the bars stay unless the
        // hint was already seen.
        if (FullScreen.seen(this) || (model != null && model.instance != null)) FullScreen.hide(this);
        else FullScreen.keepBars(this);
    }

    private void bindPage(int id, String target) {
        View v = findViewById(id);
        if (v != null) v.setOnClickListener(x -> showPage(target));
    }

    private void selectNav(boolean animate) {
        int[] ids = {R.id.pd_nav_home, R.id.pd_nav_colonies, R.id.pd_nav_mods, R.id.pd_nav_store, R.id.pd_nav_settings};
        String[] pages = {PAGE_HOME, PAGE_COLONIES, PAGE_MODS, PAGE_STORE, PAGE_SETTINGS};
        // Storage is a page of Settings: Settings stays lit on the rail.
        String lit = PAGE_STORAGE.equals(page) ? PAGE_SETTINGS : page;
        View item = null;
        for (int i = 0; i < ids.length; i++) if (pages[i].equals(lit)) item = findViewById(ids[i]);
        View rail = findViewById(R.id.pd_nav);
        if (rail instanceof NavRail) ((NavRail) rail).select(item, animate);
    }

    /** The frosted art layer, just above the sharp art and its turning planet (under the scrim). */
    private ImageView attachFrost() {
        android.widget.FrameLayout root = findViewById(R.id.pd_root);
        View over = planet != null ? planet : findViewById(R.id.pd_hero);
        ImageView f = new ImageView(this);
        f.setScaleType(ImageView.ScaleType.CENTER_CROP);
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        f.setVisibility(View.GONE);
        root.addView(f, root.indexOfChild(over) + 1, new android.widget.FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    /** The world's art and its frosted version (the frosted one shows on pages). */
    private void loadArt() {
        if (artGone) return;   // on its way (artBack)
        ((ImageView) findViewById(R.id.pd_hero)).setImageResource(HomeBackground.art(this));
        if (frost != null) frost.setImageResource(HomeBackground.frosted(this));
    }

    /**
     * Home's art behind a page: it sinks into the frosted layer (the art grows to 1.08 on Smooth while
     * the frosted layer fades in over 170 ms, settling from 1.1 to 1.04), and comes back the same way.
     * Easing off it's only the 170 ms fade; with motion off it switches at once.
     */
    private void artFor(boolean home, boolean animate) {
        View hero = findViewById(R.id.pd_hero), dim = findViewById(R.id.pd_dim);
        if (artMove != null) artMove.cancel();
        artMove = null;
        boolean zoom = Motion.extras(this);
        float heroScale = home || !zoom ? 1f : 1.08f, frostScale = zoom ? 1.04f : 1f;
        if (!animate || !Motion.on(this)) {
            hero.setScaleX(heroScale); hero.setScaleY(heroScale);
            if (planet != null) { planet.setScaleX(heroScale); planet.setScaleY(heroScale); }
            frost.setScaleX(frostScale); frost.setScaleY(frostScale);
            frost.setAlpha(1f);
            dim.setAlpha(1f);
            frost.setVisibility(home ? View.GONE : View.VISIBLE);
            dim.setVisibility(home ? View.GONE : View.VISIBLE);
            if (planet != null) planet.refresh(home, true);
            return;
        }
        if (!home && frost.getVisibility() != View.VISIBLE) {
            frost.setAlpha(0f);
            dim.setAlpha(0f);
            if (zoom) { frost.setScaleX(1.1f); frost.setScaleY(1.1f); }
        }
        frost.setVisibility(View.VISIBLE);
        dim.setVisibility(View.VISIBLE);
        // Home again: the planet turns under the fading frost.
        if (home && planet != null) planet.refresh(true, true);
        android.animation.ObjectAnimator fa = android.animation.ObjectAnimator.ofFloat(frost, View.ALPHA, home ? 0f : 1f);
        android.animation.ObjectAnimator da = android.animation.ObjectAnimator.ofFloat(dim, View.ALPHA, home ? 0f : 1f);
        for (android.animation.ObjectAnimator a : new android.animation.ObjectAnimator[]{fa, da}) {
            a.setDuration(Motion.ms(this, 170));
            a.setInterpolator(Motion.LINEAR);
        }
        android.animation.AnimatorSet set = new android.animation.AnimatorSet();
        java.util.List<android.animation.Animator> parts = new java.util.ArrayList<>(java.util.Arrays.asList(fa, da));
        if (zoom) {
            float fs = home ? 1.1f : 1.04f;
            parts.add(springScale(hero, heroScale));
            // The turning planet is drawn over the art's own: it grows with it.
            if (planet != null) parts.add(springScale(planet, heroScale));
            parts.add(springScale(frost, fs));
        }
        set.playTogether(parts);
        Motion.after(set, () -> {
            if (home) {
                frost.setVisibility(View.GONE);
                dim.setVisibility(View.GONE);
            } else if (planet != null) {
                planet.refresh(false, true);   // fully under the frost now: it can rest
            }
        });
        artMove = set;
        set.start();
    }

    private static android.animation.Animator springScale(View v, float to) {
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofPropertyValuesHolder(v,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, to),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, to));
        a.setDuration(Motion.SMOOTH.ms);
        a.setInterpolator(Motion.SMOOTH);
        return a;
    }

    /** A page on its way out: fades in 90 ms while shrinking to 0.96 on Snappy, then it's gone. */
    private void leave(android.widget.FrameLayout holder, View old, boolean animate) {
        old.setTag(R.id.pd_page_leaving, Boolean.TRUE);
        Runnable gone = () -> {
            holder.removeView(old);
            if (holder.getChildCount() == 0 && PAGE_HOME.equals(page)) holder.setVisibility(View.GONE);
        };
        if (!animate || !Motion.on(this)) {
            Motion.stop(old);
            gone.run();
            return;
        }
        Motion.spring(old, Motion.SNAPPY).scaleX(0.96f).scaleY(0.96f).start();
        android.animation.Animator f = Motion.fadeAlong(old, 0f, 0);
        if (f != null) Motion.after(f, gone); else gone.run();
    }

    /** A new page floats up 30 dp on Smooth and fades in; its first rows follow 25 ms apart. */
    private void arrive(View content, boolean animate) {
        if (!animate || !Motion.on(this)) return;
        content.setAlpha(0f);
        content.setTranslationY(PdUi.dp(this, 30));
        Motion.spring(content, Motion.SMOOTH).translationY(0f).start();
        Motion.fadeAlong(content, 1f, 0);
        java.util.List<android.widget.ScrollView> lists = new java.util.ArrayList<>();
        findScrolls(content, lists);
        for (android.widget.ScrollView sv : lists) {
            if (sv.getChildAt(0) instanceof android.view.ViewGroup) Motion.rise((android.view.ViewGroup) sv.getChildAt(0));
        }
    }

    private static void findScrolls(View v, java.util.List<android.widget.ScrollView> out) {
        if (v instanceof android.widget.ScrollView) { out.add((android.widget.ScrollView) v); return; }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount() && out.size() < 2; i++) findScrolls(g.getChildAt(i), out);
        }
    }

    /** The Thrumbo icon again, after a Discord announcement came in (its news mark may now pulse). */
    void refreshThrumbo() {
        if (thrumbo != null && !isFinishing()) thrumbo.refresh(PAGE_HOME.equals(page), model);
    }

    /** The page showing now (PAGE_HOME, PAGE_STORE, ...). */
    boolean onPage(String p) { return p.equals(page) && !isFinishing(); }

    /** Swaps the space beside the rail between Home and a page; the rail and the art stay. */
    void showPage(String target) {
        if (model == null || model.instance == null) target = PAGE_HOME;
        // Only a move to another page animates; the same page built again (after a change) just shows.
        boolean moving = !target.equals(page) && hasWindowFocus();
        boolean wasHome = PAGE_HOME.equals(page);
        page = target;
        LauncherCrash.page = target;
        selectNav(moving);
        boolean home = PAGE_HOME.equals(target);
        int homeVis = home ? View.VISIBLE : View.GONE;
        for (int id : new int[]{R.id.pd_brand, R.id.pd_info, R.id.pd_actions}) {
            View v = findViewById(id);
            if (v != null) v.setVisibility(homeVis);
        }
        // "…" beside Play: Continue the last colony and Add a game for everyone, the classic launcher in Developer mode.
        View more = findViewById(R.id.pd_more);
        if (more != null) more.setVisibility(View.VISIBLE);
        if (updates != null) updates.refresh(home);
        if (thrumbo != null) thrumbo.refresh(home, model);
        if (whatsNew != null) whatsNew.refresh(home);
        // Pages sit on frosted glass: the same art, blurred, under a lighter dim. Home's art sinks into it.
        loadArt();
        findViewById(R.id.pd_dim).setBackgroundColor(0x590D0C0B);
        // Page to page the frost stays; a sink still running carries on.
        if (home != wasHome || artMove == null || !artMove.isRunning()) artFor(home, moving && home != wasHome);
        android.widget.FrameLayout holder = findViewById(R.id.pd_page);
        for (int i = holder.getChildCount() - 1; i >= 0; i--) {
            View old = holder.getChildAt(i);
            if (old.getTag(R.id.pd_page_leaving) == null) leave(holder, old, moving);
        }
        // A tablet held upright: pages keep a phone-like column (names stay near their switches).
        int wide = getResources().getConfiguration().screenWidthDp;
        int side = PdUi.portrait(this) && wide > 720 ? PdUi.dp(this, (wide - 40 - 680) / 2f) : 0;
        holder.setPadding(side, 0, side, 0);
        colonies = null;
        mods = null;
        if (home) {
            if (holder.getChildCount() == 0) holder.setVisibility(View.GONE);
            return;
        }
        View content;
        try {
            LauncherCrash.pretend(this, target);
            switch (target) {
                case PAGE_COLONIES: colonies = new ColoniesPage(this); content = colonies.build(); break;
                case PAGE_MODS: mods = new ModsPage(this); content = mods.build(); break;
                case PAGE_STORE: content = new StorePage(this).build(); break;
                case PAGE_STORAGE: content = new StoragePage(this).build(); break;
                default: content = new SettingsPage(this).build(); break;
            }
        } catch (RuntimeException | Error e) {   // one page's fault never closes the app
            content = brokenPage(e);
        }
        holder.addView(content, new android.widget.FrameLayout.LayoutParams(-1, -1));
        holder.setVisibility(View.VISIBLE);
        arrive(content, moving);
    }

    private static String pageOffered;

    /** What stands in for a page that failed, with the offer to send why. */
    private View brokenPage(Throwable why) {
        colonies = null;
        mods = null;
        android.util.Log.e("RimDroid/LauncherCrash", "the page " + page + " failed", why);
        LauncherCrash crash = LauncherCrash.of(why);
        // Offered once: "Try again" and coming back to the app build the page again.
        if (!crash.summary.equals(pageOffered)) {
            pageOffered = crash.summary;
            ui.post(() -> { if (!isFinishing()) showLauncherCrash(crash, instance()); });
        }
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER);
        TextView t = PdUi.text(this, getString(R.string.pd_page_broke), 16, 700, PdUi.TEXT);
        t.setGravity(android.view.Gravity.CENTER);
        box.addView(t);
        TextView again = PdUi.ghostButton(this, getString(R.string.pd_s_retry), v -> showPage(page));
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(-2, dp(44));
        lp.topMargin = dp(16);
        box.addView(again, lp);
        return box;
    }

    /** The Mods page failed after it was built (its list is read and shown a moment later): the same stand-in. */
    void pageFailed(ModsPage failed, Throwable why) {
        if (isFinishing() || mods != failed) return;   // the player is on another page by now
        android.widget.FrameLayout holder = findViewById(R.id.pd_page);
        holder.removeAllViews();
        holder.addView(brokenPage(why), new android.widget.FrameLayout.LayoutParams(-1, -1));
    }

    // ---- what the pages use ----

    /** The open page again, fresh, scrolled where it was. */
    void showPageKeepingScroll() {
        android.widget.ScrollView sv = PAGE_HOME.equals(page) ? null : findScroll(findViewById(R.id.pd_page));
        int y = sv != null ? sv.getScrollY() : 0;
        showPage(page);
        if (y <= 0) return;
        android.widget.ScrollView again = findScroll(findViewById(R.id.pd_page));
        if (again != null) again.post(() -> again.scrollTo(0, y));
    }

    /** Settings picked another Home background: the page behind shows it at once. */
    void backgroundChanged() {
        // The picked world brings its accent: rebuild the open page so its switches show it at once.
        HomeBackground.applyAccent(this);
        if (!PAGE_HOME.equals(page)) {
            showPageKeepingScroll();
        }
        HomeModel shown = model;
        Context app = getApplicationContext();
        if (shown != null) new Thread(() -> ColonyWidget.updateAll(app, shown), "rd-widget-bg").start();
        if (planet != null) planet.themeChanged();
        loadArt();
    }

    private static android.widget.ScrollView findScroll(View v) {
        if (v instanceof android.widget.ScrollView) return (android.widget.ScrollView) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                android.widget.ScrollView s = findScroll(g.getChildAt(i));
                if (s != null) return s;
            }
        }
        return null;
    }

    GameInstance instance() {
        return model == null ? null : model.instance;
    }

    /**
     * The way to the Thrumbo: Home's buttons fade, leaving the world's planet where it is; then
     * {@code open} runs and the Thrumbo's page glides that planet to its place under the Thrumbo.
     * With motion off it opens at once.
     */
    void zoomToPlanet(Runnable open) {
        if (zoomed) return;   // already on its way
        ImageView hero = findViewById(R.id.pd_hero);
        float[] p = PlanetMotion.planetAt(hero);
        if (!Motion.on(this) || !PAGE_HOME.equals(page) || p == null || p[2] <= 0) {
            petFrom = null;
            open.run();
            return;
        }
        petFrom = p;
        zoomed = true;
        View[] fade = {findViewById(R.id.pd_content), findViewById(R.id.pd_scrim)};
        if (zoom != null) zoom.cancel();
        zoom = android.animation.ValueAnimator.ofFloat(1f, 0f).setDuration(Motion.ms(this, 180));
        zoom.addUpdateListener(v -> { for (View f : fade) f.setAlpha((float) v.getAnimatedValue()); });
        zoom.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator x) { cancelled = true; }
            @Override public void onAnimationEnd(android.animation.Animator x) { if (!cancelled) open.run(); }
        });
        zoom.start();
    }

    /** Where Home's planet was when the Thrumbo's page opened ({x, y, radius} on screen), or null. */
    float[] petFrom() { return zoomed ? petFrom : null; }

    /** Home again after the Thrumbo (its page glided the planet back here): the buttons return. */
    private void zoomOut() {
        zoomed = false;
        View[] fade = {findViewById(R.id.pd_content), findViewById(R.id.pd_scrim)};
        if (zoom != null) zoom.cancel();
        if (!Motion.on(this)) {
            for (View f : fade) f.setAlpha(1f);
            return;
        }
        float a0 = fade[0].getAlpha();
        zoom = android.animation.ValueAnimator.ofFloat(a0, 1f).setDuration(Motion.ms(this, 280));
        zoom.setStartDelay(60);
        zoom.addUpdateListener(v -> { for (View f : fade) f.setAlpha((float) v.getAnimatedValue()); });
        zoom.start();
    }

    /** The newest colony's picture, for its card on Colonies (never shown on Home); null without one. */
    Bitmap heroArt() {
        return heroBitmap;
    }

    /** Home's colony and art again, after the saves changed (restore, delete, import). */
    void refreshHome() {
        new Thread(() -> {
            HomeModel m = HomeModel.load();
            Bitmap hero = m.snapshot != null ? decodeHero(m.snapshot) : null;
            ui.post(() -> { if (!isFinishing()) bind(m, hero); });
        }, "rd-home").start();
    }

    /** Something else than the Mods page changed the list. */
    void modsChanged() { if (PAGE_MODS.equals(page) && mods != null) mods.refresh(); }

    /** The Workshop in the launcher's own frame; {@code url} (may be null) opens one mod's page. */
    void openWorkshop(String url) {
        GameInstance gi = instance();
        if (gi == null) return;
        WorkshopBrowser.open(this, gi, url);
    }

    /** "Share instead" on the report form: the old share sheet. */
    private final androidx.activity.result.ActivityResultLauncher<Intent> reportForm =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
                    r -> { if (r.getResultCode() == RESULT_FIRST_USER) reportProblem(); });

    /** What the player was about to do when the sign-in turned out to be missing. */
    private Runnable afterGog;

    /** GOG's sign-in page from here (Store, Settings): the page it was opened from shows what is new after it. */
    private final androidx.activity.result.ActivityResultLauncher<Intent> gogPage =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), r -> {
                Runnable then = afterGog;
                afterGog = null;
                if (r.getResultCode() == GogActivity.NO_GAME) {
                    new Sheet(this, getString(R.string.pd_gog_none_title)).icon(R.drawable.ic_pd_s_alert, Sheet.TINT_AMBER)
                            .message(getString(R.string.pd_gog_none_meta))
                            .cancelLabel(getString(R.string.pd_crash_not_now))
                            .confirm(getString(R.string.pd_gog_other_account), false, () -> openGogSignIn(then))
                            .show();
                }
                if (r.getResultCode() != RESULT_OK) return;
                say(getString(R.string.gog_login_ok), Haptics.SUCCESS);
                showPage(page);
                if (then != null) new Thread(() -> {
                    com.rimdroid.GogApi.readNewest(this);   // signing out forgot it, and it says what there is to do
                    runOnUiThread(() -> { if (!isDestroyed()) then.run(); });
                }, "rd-gog-newest").start();
            });

    /** Sign in only (the game is already here): for saves in step with Steam Cloud, and hours in Steam. */
    void openSteamSignIn() { startActivity(new Intent(this, WelcomeActivity.class).putExtra(WelcomeActivity.EXTRA_SIGN_IN, true)); }

    void openGogSignIn() { openGogSignIn(null); }

    /** {@code then} goes on once they are signed in. */
    void openGogSignIn(Runnable then) {
        afterGog = then;
        gogPage.launch(new Intent(this, GogActivity.class).putExtra(GogActivity.EXTRA_LOOK, true));
    }

    /** Settings > Report a problem: the short form that posts to the Rimverse Discord (D1). */
    void openReportForm(String area) { openReportForm(area, null); }

    void openReportForm(String area, String what) {
        GameInstance gi = instance();
        Intent i = new Intent(this, ReportActivity.class);
        if (gi != null) i.putExtra(ReportActivity.EXTRA_INSTANCE, gi.getName());
        if (area != null) i.putExtra(ReportActivity.EXTRA_AREA, area);
        if (what != null) i.putExtra(ReportActivity.EXTRA_WHAT, what);
        View from = Motion.tappedView(this);   // the form grows out of the row tapped
        reportForm.launch(i, from == null ? null : androidx.core.app.ActivityOptionsCompat.makeScaleUpAnimation(
                from, 0, 0, from.getWidth(), from.getHeight()));
    }

    /** The logs of this game copy, handed to any app the player picks ("Share instead", crash sheet). */
    void reportProblem() {
        GameInstance gi = instance();
        if (gi == null) return;
        android.content.Context app = getApplicationContext();
        say(getString(R.string.pd_report_preparing));
        new Thread(() -> {
            android.net.Uri uri = null;
            try {
                File dir = new File(app.getCacheDir(), "reports");
                if (dir.isDirectory() || dir.mkdirs()) {
                    String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", java.util.Locale.US)
                            .format(new java.util.Date());
                    File zip = new File(dir, "rimverse_report_" + stamp + ".zip");
                    try (java.io.OutputStream out = new java.io.FileOutputStream(zip)) {
                        com.rimdroid.LogExporter.export(app, gi, out);
                    }
                    if (zip.length() > 0) uri = androidx.core.content.FileProvider.getUriForFile(app,
                            com.rimdroid.BuildConfig.APPLICATION_ID + ".fileprovider", zip);
                }
            } catch (Throwable t) {
                android.util.Log.w("RimDroid/Report", "report failed", t);
            }
            android.net.Uri report = uri;
            ui.post(() -> {
                if (isFinishing()) return;
                if (report == null) { say(getString(R.string.pd_report_failed), Haptics.ERROR); return; }
                String body = "Device: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                        + "\nAndroid: " + android.os.Build.VERSION.RELEASE
                        + "\nApp: " + com.rimdroid.BuildConfig.VERSION_NAME
                        + "\n\nWhat happened:\n";
                Intent send = new Intent(Intent.ACTION_SEND)
                        .setType("application/zip")
                        .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.pd_report_subject))
                        .putExtra(Intent.EXTRA_TEXT, body)
                        .putExtra(Intent.EXTRA_STREAM, report)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    startActivity(Intent.createChooser(send, getString(R.string.pd_report_title)));
                } catch (android.content.ActivityNotFoundException e) {
                    say(getString(R.string.pd_report_failed));
                }
            });
        }, "rd-report").start();
    }

    /** The game update's sheet (Settings' RimWorld row), when one is offered or under way. */
    void openGameUpdate() { if (updates != null) updates.openGame(); }

    /** Developer mode: the tested build back over this game, keeping saves and mods. */
    /** Room a reinstall needs: the download (about 1 GB) and some to spare while it is put in place. */
    static final long REPAIR_ROOM = 1_300_000_000L;

    void repairGame() {
        if (InstanceShortcuts.isGameRunning(this)) { say(getString(R.string.pd_gu_close_game), Haptics.WARNING); return; }
        GameInstance gi = homeInstance();
        if (GameUpdate.needsGog(this, gi)) { openGogSignIn(this::repairGame); return; }
        if (!SteamAccount.isSignedIn(this) && !GameUpdate.fromGog(this, gi)) {
            say(getString(R.string.pd_gu_signed_out), Haptics.WARNING);
            return;
        }
        // About 1 GB comes down before anything is replaced: say so now, not halfway through.
        long free = gi == null ? -1 : new File(gi.getGamePath()).getUsableSpace();
        if (free >= 0 && free < REPAIR_ROOM) {
            say(getString(R.string.pd_gu_no_room, android.text.format.Formatter.formatShortFileSize(this, free)), Haptics.WARNING);
            return;
        }
        GameUpdate.get().reset();
        DataGuard.check(this, 1_000_000_000L, () -> {
            if (GameUpdate.get().start(this, gi, true)) {
                if (updates != null) updates.refresh(PAGE_HOME.equals(page));
                say(getString(R.string.pd_gu_notif));
            } else {
                // No build list yet (offline since install) or the sign-in can't be read: never silent.
                say(getString(GameUpdate.fromGog(this, gi) ? R.string.pd_gog_offline : R.string.pd_gu_cant_start), Haptics.ERROR);
            }
        });
    }

    void openWelcomePreview() {
        startActivity(new Intent(this, WelcomeActivity.class).putExtra(WelcomeActivity.EXTRA_PREVIEW, true),
                Motion.zoomFromTap(this));
    }

    /** Add mods ({@code dlc} false) or an expansion from zip files the player picks. */
    void pickZips(boolean dlc) {
        zipIntoData = dlc;
        try {
            zipPicker.launch(com.rimdroid.C.mime.GAME_ARCHIVE);
        } catch (android.content.ActivityNotFoundException e) {
            say(getString(R.string.pd_c_failed));
        }
    }

    private void afterZipInstall() {
        if (PAGE_MODS.equals(page) && mods != null) mods.refresh();
        else if (PAGE_STORE.equals(page)) showPageKeepingScroll();
    }

    void pickSaveToImport() {
        try {
            importPicker.launch(new String[]{"*/*"});
        } catch (android.content.ActivityNotFoundException e) {
            say(getString(R.string.pd_c_failed));
        }
    }

    private void onImportPicked(android.net.Uri uri) {
        GameInstance gi = instance();
        if (uri == null || gi == null) return;
        String name = displayName(uri);
        if (name != null && !name.toLowerCase(java.util.Locale.ROOT).endsWith(".rws")) {
            say(getString(R.string.pd_c_not_a_save), Haptics.ERROR);
            return;
        }
        if (AtWork.closing(this)) return;
        AtWork.files("rd-import", () -> {
            File dest = null;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                if (in != null) dest = SaveFiles.importFrom(gi, in, name);
            } catch (Exception e) { android.util.Log.w("RimDroid", "importing a save: " + e.getClass().getSimpleName()); }
            File done = dest;
            ui.post(() -> {
                say(getString(done != null ? R.string.pd_c_imported : R.string.pd_c_failed),
                        done != null ? Haptics.SUCCESS : Haptics.ERROR);
                if (colonies != null) colonies.refresh();
                refreshHome();
            });
        });
    }

    void exportSave(File save) {
        pendingExport = save;
        try {
            exportPicker.launch(save.getName());
        } catch (android.content.ActivityNotFoundException e) {
            pendingExport = null;
            say(getString(R.string.pd_c_failed));
        }
    }

    private void onExportPicked(android.net.Uri uri) {
        File src = pendingExport;
        pendingExport = null;
        if (uri == null || src == null) return;
        new Thread(() -> {
            boolean ok = false;
            try (java.io.InputStream in = new java.io.FileInputStream(src);
                 java.io.OutputStream out = com.rimdroid.UriFiles.openReplace(getContentResolver(), uri)) {
                if (out != null) { SaveFiles.pipe(in, out); ok = true; }
            } catch (Exception e) { android.util.Log.w("RimDroid", "exporting a save: " + e.getClass().getSimpleName()); }
            boolean done = ok;
            ui.post(() -> say(getString(done ? R.string.pd_c_exported : R.string.pd_c_failed),
                    done ? Haptics.SUCCESS : Haptics.ERROR));
        }, "rd-export").start();
    }

    private String displayName(android.net.Uri uri) {
        try (android.database.Cursor cur = getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Exception ignored) { }
        return null;
    }

    /** The game copy Home is showing, or null before it is read (or without a game). */
    com.rimdroid.game.GameInstance homeInstance() { return model != null ? model.instance : null; }

    private void bind(HomeModel m, Bitmap hero) {
        model = m;
        // The colony picture only feeds the newest save's card on Colonies; Home always shows the world's
        // planet (Lanney's rule: no colony pictures on Home or the loading screen).
        heroBitmap = hero;
        if (m.instance == null) {
            // Nothing to play yet: the welcome screen signs in and gets the game, by itself.
            startActivity(new Intent(this, WelcomeActivity.class));
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            finish();
            return;
        }
        immersive();
        // Trial art (fan wallpaper): needs permission or our own before release. A page open
        // behind a refresh (e.g. after a delete) keeps its frosted version.
        loadArt();
        if (planet != null) planet.refresh(PAGE_HOME.equals(page) || artMove != null && artMove.isRunning(), true);
        // A game update is offered per game copy: the pill can only tell once the copy is known.
        if (updates != null) updates.refresh(PAGE_HOME.equals(page));

        TextView label = findViewById(R.id.pd_label);
        TextView title = findViewById(R.id.pd_title);
        TextView meta = findViewById(R.id.pd_meta);
        TextView playText = findViewById(R.id.pd_play_text);

        if (m.instance == null) {
            label.setText(R.string.pd_welcome_label);
            title.setText(R.string.pd_welcome_title);
            meta.setText(R.string.pd_welcome_meta);
            playText.setText(R.string.pd_get_rimworld);
        } else if (m.colonyName == null) {
            label.setText(R.string.pd_ready);
            title.setText(R.string.pd_new_colony_title);
            meta.setText("");
            playText.setText(R.string.pd_play);
        } else {
            label.setText(R.string.pd_last_played);
            title.setText(HomeModel.displayName(this, m.colonyName));
            StringBuilder sb = new StringBuilder();
            String day = m.dayText(this);
            if (day != null) sb.append(day);
            if (m.colonists != null) sep(sb).append(HomeModel.colonistsText(this, m.colonists));
            if (m.biome != null) sep(sb).append(m.biome);
            if (sb.length() == 0) sb.append(HomeModel.ago(m.savedAt, System.currentTimeMillis()));
            meta.setText(sb);
            playText.setText(R.string.pd_play);
        }
        meta.setVisibility(meta.length() == 0 ? View.GONE : View.VISIBLE);
        fitTitle(title);
        bindExpansions(m);
    }

    /**
     * Each tab label shrinks on its own to fit, so at a big system font "Colonies" ended up smaller
     * than "Mods". Once laid out, every label takes the smallest size any of them needed.
     */
    private void evenNavLabels() {
        int[] ids = {R.id.pd_nav_home, R.id.pd_nav_colonies, R.id.pd_nav_mods, R.id.pd_nav_store, R.id.pd_nav_settings};
        View first = findViewById(ids[0]);
        if (first == null) return;
        first.post(() -> {
            java.util.List<TextView> labels = new java.util.ArrayList<>();
            float min = Float.MAX_VALUE;
            for (int id : ids) {
                View v = findViewById(id);
                if (!(v instanceof android.view.ViewGroup)) continue;
                android.view.ViewGroup g = (android.view.ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) {
                    if (g.getChildAt(i) instanceof TextView) {
                        TextView t = (TextView) g.getChildAt(i);
                        labels.add(t);
                        min = Math.min(min, t.getTextSize());
                    }
                }
            }
            if (labels.isEmpty()) return;
            for (TextView t : labels) {
                androidx.core.widget.TextViewCompat.setAutoSizeTextTypeWithDefaults(t, androidx.core.widget.TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE);
                t.setTextSize(TypedValue.COMPLEX_UNIT_PX, min);
            }
        });
    }

    /** Big, but never broken inside a word: steps the size down until the longest word fits. */
    private void fitTitle(TextView title) {
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 48);
        title.post(() -> {
            int avail = title.getWidth() - title.getPaddingLeft() - title.getPaddingRight();
            if (avail <= 0) return;
            android.text.TextPaint p = new android.text.TextPaint(title.getPaint());
            float density = getResources().getDisplayMetrics().scaledDensity;
            String[] words = title.getText().toString().split("\\s+");
            float sp = 48;
            for (; sp > 26; sp -= 2) {
                p.setTextSize(sp * density);
                boolean fits = true;
                for (String w : words) if (p.measureText(w) > avail) { fits = false; break; }
                if (fits) break;
            }
            if (sp != 48) title.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            clearPlanet(title, sp);
        });
    }

    /**
     * With very large system fonts the colony block grows up into the world's planet and its ring.
     * Steps the title down (then to one line) until the block's top clears the planet again; the
     * small label and meta lines keep the size the person asked for.
     */
    private void clearPlanet(TextView title, float sp) {
        title.setMaxLines(2);
        View info = findViewById(R.id.pd_info);
        ImageView hero = findViewById(R.id.pd_hero);
        if (info == null || hero == null || info.getWidth() == 0 || !PAGE_HOME.equals(page)) return;
        float[] planet = PlanetMotion.planetAt(hero);
        if (planet == null) return;
        // The ring leans across the planet: a little room below the planet's own edge keeps it clear.
        float clear = planet[1] + planet[2] * 1.12f;
        // Side by side (landscape), the ring reaches out about 1.7 radii: no overlap, nothing to do.
        if (planet[0] + planet[2] * 1.7f < info.getLeft() || planet[0] - planet[2] * 1.7f > info.getRight()) return;
        int bottom = info.getBottom();
        int widthSpec = View.MeasureSpec.makeMeasureSpec(info.getWidth(), View.MeasureSpec.EXACTLY);
        int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        for (int lines = 2; lines >= 1; lines--) {
            title.setMaxLines(lines);
            for (float size = sp; size >= 26; size -= 2) {
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
                info.measure(widthSpec, heightSpec);
                if (bottom - info.getMeasuredHeight() < clear) continue;
                if (lines == 1) oneLine(title, size);
                return;
            }
        }
        oneLine(title, 26);
    }

    /** On its one line the title gets smaller before it loses its end. */
    private static void oneLine(TextView title, float sp) {
        int avail = title.getWidth() - title.getPaddingLeft() - title.getPaddingRight();
        String text = title.getText().toString();
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        while (sp > 16 && title.getPaint().measureText(text) > avail) {
            sp -= 2;
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        }
    }

    private static StringBuilder sep(StringBuilder sb) {
        if (sb.length() > 0) sb.append("  ·  ");
        return sb;
    }

    private void bindExpansions(HomeModel m) {
        fillExpansions(findViewById(R.id.pd_dlc_row), m.expansions);
    }

    /** One small glyph per expansion, in its own colour (shared with the setup screen). */
    private static void fillHeight(android.view.View v) {
        if (v == null) return;
        android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp.height != android.view.ViewGroup.LayoutParams.MATCH_PARENT) {
            lp.height = android.view.ViewGroup.LayoutParams.MATCH_PARENT;
            v.setLayoutParams(lp);
        }
    }

    static void fillExpansions(LinearLayout row, java.util.List<String> names) {
        android.content.Context ctx = row.getContext();
        float density = ctx.getResources().getDisplayMetrics().density;
        row.removeAllViews();
        int size = Math.round(30 * density);
        for (String name : names) {
            android.widget.ImageView t = new android.widget.ImageView(ctx);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.setMarginEnd(Math.round(4 * density));
            t.setLayoutParams(lp);
            int pad = Math.round(7 * density);
            t.setPadding(pad, pad, pad, pad);
            t.setContentDescription(name);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(0x14FFFFFF);
            bg.setStroke(Math.round(density), 0x1AFFFFFF);
            t.setBackground(bg);
            // Our own drawings of the expansions' marks (Keyline style), each in its colour.
            int icon, tint;
            switch (name) {
                case "Royalty": icon = R.drawable.ic_dlc_royalty; tint = 0xFFE8C95A; break;
                case "Ideology": icon = R.drawable.ic_dlc_ideology; tint = 0xFFE8675F; break;
                case "Biotech": icon = R.drawable.ic_dlc_biotech; tint = 0xFF5FB3B8; break;
                case "Anomaly": icon = R.drawable.ic_dlc_anomaly; tint = 0xFFA9BA7C; break;
                default: icon = R.drawable.ic_dlc_odyssey; tint = 0xFF9B7FD1; break;
            }
            t.setImageResource(icon);
            t.setImageTintList(android.content.res.ColorStateList.valueOf(tint));
            row.addView(t);
        }
    }

    private void showMore(View anchor) {
        Sheet sheet = new Sheet(this, null);
        // Play opens the game's own menu (Continue, new colony, load); straight into the last colony
        // is here, first, like the widget and the long-press shortcut.
        if (model != null && model.instance != null && model.saveName != null && model.colonyName != null)
            sheet.item(R.drawable.ic_pd_play, HomeModel.UNNAMED.equals(model.colonyName)
                    ? getString(R.string.pd_menu_continue_last) : getString(R.string.pd_menu_continue, model.colonyName), this::playLatest);
        // The classic launcher is a developer tool now; everyone else gets the rebuilt screens.
        if (SettingsPage.devMode()) sheet.item(R.drawable.ic_pd_s_doc, getString(R.string.pd_menu_classic), () -> openClassic(null));
        if (model != null && model.copies.size() > 1)
            sheet.item(R.drawable.ic_pd_s_archive, getString(R.string.pd_copies_title), this::showCopies);
        // Another copy of the game comes the same way as the first: our own Steam setup screen.
        sheet.item(R.drawable.ic_pd_s_download, getString(R.string.pd_menu_add_game), () ->
                startActivity(new Intent(this, WelcomeActivity.class).putExtra(WelcomeActivity.EXTRA_ADD_COPY, true)));
        sheet.show();
    }

    /** The game copies on this phone: a tap makes one the copy Home plays. */
    private void showCopies() {
        if (model == null || model.instance == null) return;
        Sheet sheet = new Sheet(this, getString(R.string.pd_copies_title)).message(getString(R.string.pd_copies_meta));
        for (GameInstance gi : model.copies) {
            boolean now = gi.getName().equals(model.instance.getName());
            sheet.option(GameCopies.label(gi), now, () -> { if (!now) switchCopy(gi); });
        }
        sheet.show();
    }

    private void switchCopy(GameInstance gi) {
        LauncherPreferences.requireSingleton().setLastInstanceName(gi.getName());
        Context app = getApplicationContext();
        new Thread(() -> {
            HomeModel m = HomeModel.load();
            Bitmap hero = m.snapshot != null ? decodeHero(m.snapshot) : null;
            ColonyWidget.updateAll(app, m);
            ui.post(() -> {
                AppShortcuts.publish(app, m);
                if (isFinishing()) return;
                bind(m, hero);
                say(getString(R.string.pd_copies_now, GameCopies.label(gi)), Haptics.SUCCESS);
            });
        }, "rd-home").start();
    }

    /** A second game copy was added: Home kept the one it had, so it says so once and offers the new one. */
    private void offerNewCopy() {
        String name = GameCopies.waiting();
        if (name == null || model == null || model.instance == null || isFinishing() || launching || !PAGE_HOME.equals(page)
                || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                || InstanceShortcuts.isGameRunning(this) || sheetUp()) return;   // next time
        GameInstance added = null;
        for (GameInstance gi : model.copies) if (gi.getName().equals(name)) added = gi;
        if (added == null || added.getName().equals(model.instance.getName())) { GameCopies.offered(); return; }
        GameInstance copy = added;
        new Sheet(this, getString(R.string.pd_copy_new_title)).icon(R.drawable.ic_pd_s_archive, Sheet.TINT_OK)
                .message(getString(R.string.pd_copy_new_meta, GameCopies.label(copy)))
                .cancelLabel(getString(R.string.pd_crash_not_now))
                .confirm(getString(R.string.pd_copy_new_yes), false, () -> switchCopy(copy))
                .onClose(GameCopies::offered)
                .show();
    }

    /** The launcher is in a language RimWorld doesn't ship: its translation is offered, once. */
    private void offerLanguagePack() {
        if (TestApp.ON || !LanguagePack.possible(this) || LanguagePack.askedBefore(this) || !quiet()) return;
        LanguagePack.look(model.instance, s -> {
            if (s == LanguagePack.State.MISSING && quiet()) LanguagePack.ask(this, model.instance, this::afterZipInstall);
        });
    }

    /** Nothing else is going on: a question can come up by itself. */
    private boolean quiet() {
        return !isFinishing() && !launching && model != null && model.instance != null
                && getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                && !InstanceShortcuts.isGameRunning(this) && !sheetUp();
    }

    private Glass note;
    private ImageView noteIcon;
    private TextView noteText;
    private final Runnable hideNote = () -> {
        if (note == null) return;
        boolean port = PdUi.portrait(this);
        Motion.spring(note, Motion.QUICK).translationY(port ? dp(8) : -dp(8)).start();
        Motion.fadeAlong(note, 0f, 0);
    };

    /** A short notice in the app's own style (not a system toast), marked as information. */
    void say(CharSequence text) { say(text, -1); }

    /**
     * A short notice: a glass pill with a small icon that says how it went, and the haptic to
     * match (Haptics.SUCCESS: a tick, ERROR: a warning sign, WARNING: amber, anything else: info).
     */
    void say(CharSequence text, int haptic) {
        if (haptic >= 0) Haptics.play(this, haptic);
        boolean port = PdUi.portrait(this);
        if (note == null) {
            note = new Glass(this, 24);
            note.setOrientation(LinearLayout.HORIZONTAL);
            note.setGravity(Gravity.CENTER_VERTICAL);
            note.setMinimumHeight(dp(48));
            note.setPadding(dp(8), dp(8), dp(16), dp(8));
            note.setElevation(dp(12));
            noteIcon = new ImageView(this);
            noteIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            noteIcon.setPadding(PdUi.dp(this, 7.5f), PdUi.dp(this, 7.5f), PdUi.dp(this, 7.5f), PdUi.dp(this, 7.5f));
            noteIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            note.addView(noteIcon, new LinearLayout.LayoutParams(dp(32), dp(32)));
            noteText = PdUi.text(this, "", 14, 600, PdUi.TEXT);
            noteText.setMaxWidth(getResources().getDisplayMetrics().widthPixels - dp(120));
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
            tl.setMarginStart(dp(10));
            note.addView(noteText, tl);
            note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            // Portrait: low on the screen, where Android's own notes go, so it never sits on a page
            // title. Landscape: top centre, clear of the title on the left. It takes no
            // touches, so anything under it still works.
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(-2, -2,
                    (port ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL);
            // Portrait: above the action row (bottom bar 104 + buttons 64 + a gap), never over a button.
            if (port) lp.bottomMargin = dp(184); else lp.topMargin = dp(18);
            ((android.widget.FrameLayout) findViewById(R.id.pd_content)).addView(note, lp);
        }
        int tint = haptic == Haptics.SUCCESS ? PdUi.OK : haptic == Haptics.ERROR ? PdUi.WARN
                : haptic == Haptics.WARNING ? PdUi.AMBER : PdUi.INFO;
        int icon = haptic == Haptics.SUCCESS ? R.drawable.ic_pd_s_check
                : haptic == Haptics.ERROR || haptic == Haptics.WARNING ? R.drawable.ic_pd_s_alert : R.drawable.ic_pd_s_info;
        android.graphics.drawable.GradientDrawable chip = new android.graphics.drawable.GradientDrawable();
        chip.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        chip.setColor((0x29 << 24) | (tint & 0x00FFFFFF));
        noteIcon.setBackground(chip);
        noteIcon.setImageResource(icon);
        noteIcon.setColorFilter(tint);
        noteText.setText(text);
        Motion.stop(note);
        note.setAlpha(0f);
        note.setTranslationY(port ? dp(10) : -dp(10));
        note.invalidate();
        // A notice drops in on Smooth, fading in; it leaves on Quick (Motion).
        Motion.spring(note, Motion.SMOOTH).translationY(0).start();
        Motion.fadeAlong(note, 1f, 0);
        ui.removeCallbacks(hideNote);
        ui.postDelayed(hideNote, 2600);
    }

    void play() { play(null, false); }

    /** Play: straight into the colony Home shows as Continue, or the game's menu when there is none. */
    void playLatest() { play(model != null ? model.saveName : null, false); }

    /**
     * Starts the game. {@code loadSave}: a save the Mobile UI mod opens at once (null = main menu);
     * {@code noExtraMods}: one run with only the game, its expansions, Harmony and Mobile UI.
     */
    void play(String loadSave, boolean noExtraMods) {
        play(loadSave, noExtraMods ? CrashWatch.Run.CORE_ONLY : CrashWatch.Run.OWN);
    }

    void play(String loadSave, CrashWatch.Run run) { play(loadSave, run, null); }

    /**
     * {@code without}: the player has just sorted out this save's mods here and plays without these (none: all are
     * there), so the game doesn't ask about them again. Null: nothing was sorted out.
     */
    void play(String loadSave, CrashWatch.Run run, java.util.Set<String> without) {
        boolean search = run == CrashWatch.Run.SEARCH;
        if (launching) return;
        if (InstanceShortcuts.bringRunningGameToFront(this)) { fromGame = true; return; }
        GameInstance gi = model == null ? null : model.instance;
        if (gi == null) { startActivity(new Intent(this, WelcomeActivity.class)); return; }
        File gameDir = new File(gi.getGamePath());
        String version = com.rimdroid.GameBuilds.installedVersion(gameDir);
        if (!DotnetEngine.isWaylith(gi) && com.rimdroid.Versions.tooOld(version)) {
            // A 1.6 (or older) copy went to the classic launcher and crashed after the menu (beta.4 report,
            // Dec 21). Rimverse runs RimWorld 1.7 only (Lanney, Dec 20): say so instead.
            new Sheet(this, getString(R.string.pd_old_game_title, version)).icon(R.drawable.ic_pd_s_alert, Sheet.TINT_AMBER)
                    .message(getString(R.string.pd_old_game_meta))
                    .confirm(getString(R.string.pd_old_game_get), false, () ->
                            startActivity(new Intent(this, WelcomeActivity.class).putExtra(WelcomeActivity.EXTRA_ADD_COPY, true)))
                    .show();
            return;
        }
        boolean direct = DotnetEngine.isWaylith(gi) && DotnetEngine.isAvailable(this)
                && gi.missingCoreFiles().isEmpty();
        if (!direct) {
            // Older engines keep their checks and prompts in the classic launcher for now.
            Intent i = new Intent(this, LauncherActivity.class)
                    .setAction(LauncherActivity.ACTION_LAUNCH_INSTANCE)
                    .putExtra(LauncherActivity.EXTRA_LAUNCH_INSTANCE, gi.getName());
            startActivity(i);
            return;
        }
        int not = AtWork.noGameNow();   // a new version of RimWorld or of this app goes in right now
        if (not != 0) { say(getString(not), Haptics.WARNING); return; }
        launching = true;
        int turn = CloudSync.gameStarts();   // the sync after the last game ends now, if it still runs
        boolean cloud = CloudSync.enabled(this) && !search;   // a test game has no saves
        // Play turns into the start's progress pill; the game's cover carries on from it.
        morph = PlayMorph.start(this, cloud);
        long tapped = android.os.SystemClock.uptimeMillis();
        android.content.Context app = getApplicationContext();
        // The player sorted out this save's mods: true for the version the cloud brings too? Known once it is in.
        boolean modsLater = cloud && without != null && run == CrashWatch.Run.OWN;
        java.util.concurrent.CountDownLatch listWritten = new java.util.concurrent.CountDownLatch(1);
        Thread pull = null;
        if (cloud) {
            // The newest saves from the PC come down while the game starts: the Mobile UI mod waits
            // for them (SavesGate) before it first reads the saves folder, under the start cover.
            // If a cloud stops answering for 15 s (or after 85 s in all), play what is here: the mod waits up to
            // 90 s. A save put in place after that would lie under a colony that is already being played from
            // the old one, and the next save would go over it. The sync after the game brings the rest.
            int gate = SavesGate.open(app);
            if (!InstanceShortcuts.isGameRunning(app)) WholeSave.putBack(SaveFiles.savesDir(gi));
            LauncherPreferences.requireSingleton().getSharedPrefs().edit()
                    .putString(KEY_PUSH_PENDING, gi.getName()).remove(KEY_PUSH_TRIES).apply();
            pull = new Thread(() -> {
                try {
                    CloudSync.Result r = CloudSync.pull(app, gi, turn, 15_000, 85_000);
                    if (r.rejected || r.gogRejected) ui.post(() -> say(getString(r.rejected ? R.string.pd_cloud_rejected : R.string.pd_cloud_gog_rejected), Haptics.WARNING));
                    if (modsLater && listWritten.await(20, java.util.concurrent.TimeUnit.SECONDS)
                            && SaveMods.settled(gameDir, SaveFiles.named(gi, loadSave), without)) SavesGate.modsSettled(app, gate);
                } catch (InterruptedException e) {
                    android.util.Log.w("RimDroid", "waiting for the mod list: " + e);
                } finally {
                    SavesGate.close(app, gate);
                }
            }, "rd-cloud-pull");
            pull.start();
        }
        Thread cloudSaves = pull;
        new Thread(() -> {
            SafeStart.settle(app, gameDir);
            CrashWatch.restoreMods(gi);   // a run without extra mods lasts one run only
            CrashWatch.lightOver(app, gi);
            // A test game that a mod breaks says nothing about a new Mobile UI.
            if (!search) MobileUiUpdate.beforeStart(app, ReportSender.playerLog(gi));
            StrayMods.bringHome(gameDir, () -> CommunityRules.load(app));   // before the next line: a Harmony may be among them
            BundledMobileUiMod.sync(app, gameDir);
            if (search) FindMod.starting(gi);
            else if (run != CrashWatch.Run.OWN) CrashWatch.modsOffForOneRun(gi);
            CrashWatch.starting(gi, run);
            listWritten.countDown();
            LauncherPreferences.requireSingleton().setLastInstanceName(gi.getName());
            // On its own: reading a long mod list must not hold the start up.
            if (!search) new Thread(() -> PlayedMods.starting(gi), "rd-played-mods").start();
            // Beside the start too: the game first saves minutes from now. After the cloud's saves are in.
            // A test game never opens a save, and its mods are not the player's own list.
            if (!search) new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                try { if (cloudSaves != null) cloudSaves.join(); } catch (InterruptedException e) { return; }
                SaveBeforeMods.starting(app, gi);
                ModHistory.look(gi);
            }, "rd-save-before-mods").start();
            Intent game = DotnetEngine.launchIntent(this, gi);
            if (loadSave != null) game.putExtra(com.rimdroid.ClrActivity.EXTRA_LOAD_SAVE, loadSave);
            HomeModel shown = search ? null : model;
            // A colony picked on Colonies is named itself, not the newest one Home shows.
            boolean other = shown != null && loadSave != null && !loadSave.equals(shown.saveName);
            SaveFiles.Save picked = other || without != null ? SaveFiles.named(gi, loadSave) : null;
            // Looked at last, after everything above that writes the mod list: any other mod missing, and the game asks.
            // With cloud saves the thread that brings them looks: a newer version of this save, with other mods, can come in.
            if (modsLater) game.putExtra(com.rimdroid.ClrActivity.EXTRA_LOAD_MODS_LATER, true);
            else if (without != null && run == CrashWatch.Run.OWN && SaveMods.settled(gameDir, picked, without))
                game.putExtra(com.rimdroid.ClrActivity.EXTRA_LOAD_MODS_OK, true);
            if (cloud) game.putExtra(com.rimdroid.ClrActivity.EXTRA_SAVES_GATE, true);
            if (run == CrashWatch.Run.LIGHT) game.putExtra(com.rimdroid.ClrActivity.EXTRA_LIGHT, true);
            if (search) game.putExtra(com.rimdroid.ClrActivity.EXTRA_SEARCH, true);
            game.putExtra(StartCover.EXTRA_PROGRESS, PlayMorph.HANDOFF);
            SeamlessStart.prepare(app, game, shown, other ? picked : null);
            if (search) FindMod.cover(this, game);
            boolean seamless = game.getBooleanExtra(com.rimdroid.ClrActivity.EXTRA_SEAMLESS, false);
            // The pill takes its place (260 ms), then the game takes over.
            long wait = Math.max(0, 300 - (android.os.SystemClock.uptimeMillis() - tapped));
            ui.postDelayed(() -> {
                if (isFinishing()) return;
                // Home dips smoothly to black, then the game opens on black: the turn to landscape
                // happens unseen, and the game's cover comes up out of the black (StartCover).
                dipToBlack(() -> {
                    if (isFinishing()) return;
                    // Asked again: away and back since the tap, or a long wait, may have let an update in.
                    int late = AtWork.noGameNow();
                    if (late != 0) {
                        launching = false;
                        if (morph != null) { morph.undo(); morph = null; }
                        liftBlack();
                        say(getString(late), Haptics.WARNING);
                        return;
                    }
                    CrashWatch.started(app, gi);
                    fromGame = true;
                    startActivity(game);
                    overridePendingTransition(0, 0);
                });
            }, wait);
        }, "rd-play").start();
    }

    private View blackout;

    /** Fades the whole screen to black over 180 ms, then runs {@code then}. */
    private void dipToBlack(Runnable then) {
        black();
        blackout.setAlpha(0f);
        blackout.animate().alpha(1f).setDuration(Motion.ms(this, 180))
                .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                .withEndAction(then).start();
    }

    /** The black over the whole screen, in place; the caller sets how much of it shows. */
    private void black() {
        android.widget.FrameLayout top = (android.widget.FrameLayout) getWindow().getDecorView();
        if (blackout == null) {
            blackout = new View(this);
            blackout.setBackgroundColor(0xFF000000);
            blackout.setClickable(true);   // nothing on Home can be tapped mid-fade
            top.addView(blackout, new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        blackout.animate().cancel();
        blackout.setVisibility(View.VISIBLE);
    }

    /**
     * The game was opened from here and Home hasn't shown again since. The game is wide: on the way back a
     * phone held upright first builds Home wide, then turns and builds it again, so both stay behind the black.
     */
    private static boolean fromGame;
    /** How long a wide Home waits for that turn before it shows. */
    private static final long TURN_MS = 400;
    private final Runnable lift = this::liftBlack;
    private final Runnable liftAnyway = () -> {
        if (launching) return;
        fromGame = false;
        liftBlack();
    };

    /** Back from the game: the black lifts off Home, once its art and colony are there and the screen has turned. */
    private void liftBlack() {
        if (artGone || launching) return;   // artBack lifts it; and never while the next game opens on it
        if (fromGame && (model == null
                || !PdUi.portrait(this) && android.os.SystemClock.uptimeMillis() - resumedAt < TURN_MS)) return;
        fromGame = false;
        View b = blackout;
        if (b == null || b.getVisibility() != View.VISIBLE) return;
        b.animate().cancel();
        b.animate().alpha(0f).setStartDelay(40).setDuration(Motion.ms(this, 180))
                .withEndAction(() -> b.setVisibility(View.GONE)).start();
    }

    @android.annotation.TargetApi(31)
    private void splashToHome(android.window.SplashScreenView sv) {
        View iconView = sv.getIconView();
        View brand = findViewById(R.id.pd_brand_icon);
        android.view.animation.Interpolator ease = new android.view.animation.DecelerateInterpolator(1.4f);
        if (iconView != null && brand != null && brand.isShown() && brand.getWidth() > 0 && iconView.getWidth() > 0) {
            int[] from = new int[2], to = new int[2];
            iconView.getLocationOnScreen(from);
            brand.getLocationOnScreen(to);
            // The start screen's icon sits inside a larger box (Android draws it with padding): its
            // visible part is about two thirds of the view.
            float visible = iconView.getWidth() * 0.66f;
            float scale = brand.getWidth() / Math.max(1f, visible);
            float dx = (to[0] + brand.getWidth() / 2f) - (from[0] + iconView.getWidth() / 2f);
            float dy = (to[1] + brand.getHeight() / 2f) - (from[1] + iconView.getHeight() / 2f);
            iconView.animate().translationX(dx).translationY(dy).scaleX(scale).scaleY(scale)
                    .setDuration(Motion.ms(this, 340)).setInterpolator(ease).start();
        }
        // The icon lands on the brand mark while still clearly visible, then fades on top of it: no
        // half-faded copy trailing beside the mark (seen frame by frame on Dec 12).
        sv.animate().alpha(0f).setStartDelay(140).setDuration(Motion.ms(this, 320))
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.2f))
                .withEndAction(() -> { sv.remove(); splashGone(); }).start();
    }

    private void sayModsSwitchedOff() { sayModsSwitchedOff(5); }

    private void sayModsSwitchedOff(int tries) {
        if (isFinishing() || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return;
        // Back from the game: its process can take a moment to go away.
        if (InstanceShortcuts.isGameRunning(this)) {
            if (tries > 0) ui.postDelayed(() -> sayModsSwitchedOff(tries - 1), 1000);
            return;
        }
        android.content.SharedPreferences notes = getSharedPreferences("rd_mod_notes", MODE_PRIVATE);
        String off = notes.getString(ModNotes.PREF_SWITCHED_OFF, null);
        if (off == null) return;
        notes.edit().remove(ModNotes.PREF_SWITCHED_OFF).apply();
        say(getString(R.string.pd_mn_switched_off, off), Haptics.WARNING);
    }

    /** True while Android's start screen still covers Home; a notice for then waits in afterSplash. */
    private boolean splashUp;
    private Runnable afterSplash;

    private void splashGone() {
        splashUp = false;
        Runnable r = afterSplash;
        afterSplash = null;
        if (r != null) r.run();
    }

    /** Play's progress pill while the game starts; put back once the player is home again. */
    private PlayMorph morph;

    /** After a game: put a run without extra mods back, and offer a way back in after a crash. */
    private void afterGameCheck() {
        if (InstanceShortcuts.isGameRunning(this)) return;
        GameInstance gi = model == null ? null : model.instance;
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            if (gi != null) {
                CrashWatch.restoreMods(gi);
                CrashWatch.lightOver(app, gi);
            }
            // How the game ended first: the session summary says whether it crashed.
            CrashWatch.Crash crash = CrashWatch.check(app, gi);
            if (gi != null && FindMod.due(gi)) {   // a test game: nothing about it is counted or asked
                onLiveScreen(a -> FindMod.openDue(a, gi));
                return;
            }
            int next = DeviceResults.afterGame(app, gi);
            if (next == DeviceResults.NOTHING && DeviceResults.whyLeft()) next = DeviceResults.ASK_WHY_LEFT;
            if (crash == null || gi == null || !crash.instance.equals(gi.getName())) {
                LauncherCrash own = LauncherCrash.waiting(app);
                if (own != null) {
                    onLiveScreen(a -> a.showLauncherCrash(own, gi));
                    return;
                }
                if (gi != null && CrashWatch.takeLightTell()) {
                    onLiveScreen(a -> a.lightWorked(gi));
                    return;
                }
                int[] slow = next == DeviceResults.ASK_SHARE ? null : DeviceResults.slowTipDue();
                if (next == DeviceResults.ASK_SHARE) onLiveScreen(PremiumActivity::askDeviceResults);
                else if (slow != null) onLiveScreen(a -> a.slowTip(slow[0], slow[1]));
                else if (next == DeviceResults.ASK_RATING) onLiveScreen(a -> a.askRating(gi));
                else if (next == DeviceResults.ASK_WHY_LEFT) onLiveScreen(a -> a.askWhyLeft(gi));
                else if (AutoPreset.offerDue(app)) onLiveScreen(PremiumActivity::suggestBalanced);
                else if (PlayedMods.sheetDue(true, DeviceResults.lastSeen())) onLiveScreen(a -> a.askPlayedMods(true));
                return;
            }
            String autosave = CrashWatch.newestAutosave(gi);
            List<UnmetNeeds.Need> needs = crash.cause == CrashWatch.Cause.LOADING ? CrashWatch.needs(gi) : java.util.Collections.emptyList();
            onLiveScreen(a -> a.showCrashSheet(crash, autosave, gi, needs));
        }, "rd-crash-check").start();
    }

    /**
     * Beta testers, once, when Home first has a game to play (right after setup's download): thanks
     * for joining, and may the app share how the game runs on this phone (D2)? Allow / No thanks
     * both end the asking; Settings > Privacy changes it later.
     */
    /**
     * "How did it run?" (Dec 19, Lanney): after a game of 5+ minutes, at most once a day, while the
     * player shares results. One tap on a face sends it; a sad face also offers the report form.
     * Three closes in a row without a face end the asking.
     */
    private void askRating(GameInstance played) {
        GameInstance gi = played != null ? played : instance();
        android.content.Context app = getApplicationContext();
        boolean[] answered = { false };
        java.util.function.Consumer<String> rate = r -> {
            answered[0] = true;
            DeviceResults.rated(true);
            com.google.gson.JsonObject extra = new com.google.gson.JsonObject();
            extra.addProperty("rating", r);
            new Thread(() -> ReportSender.quick(app, gi, ReportSender.KIND_RATING, extra), "rd-rating").start();
            if ("bad".equals(r)) {
                new Sheet(this, getString(R.string.pd_rate_bad_title)).icon(R.drawable.ic_pd_s_pulse, Sheet.TINT_INFO)
                        .message(getString(R.string.pd_rate_bad_meta))
                        .cancelLabel(getString(R.string.pd_crash_not_now))
                        .confirm(getString(R.string.pd_rate_bad_tell), false, () -> openReportForm("performance"))
                        .show();
            } else {
                say(getString(R.string.pd_rate_thanks), Haptics.SUCCESS);
            }
        };
        new Sheet(this, getString(R.string.pd_rate_title)).icon(R.drawable.ic_pd_s_pulse, Sheet.TINT_INFO)
                .message(getString(R.string.pd_rate_meta))
                .item(getString(R.string.pd_rate_good), () -> rate.accept("good"))
                .item(getString(R.string.pd_rate_ok), () -> rate.accept("ok"))
                .item(getString(R.string.pd_rate_bad), () -> rate.accept("bad"))
                .onClose(() -> { if (!answered[0]) DeviceResults.rated(false); })
                .show();
    }

    private boolean whyLeftSheet;

    /**
     * D17: "What made you stop?", once ever, after a very short first game (DeviceResults.whyLeftDue). One tap
     * sends the answer on its own (the game's result has gone by then) and offers what helps with it.
     */
    private void askWhyLeft(GameInstance played) {
        if (whyLeftSheet || !DeviceResults.whyLeft() || !PAGE_HOME.equals(page) || launching || sheetUp()
                || InstanceShortcuts.isGameRunning(this)) return;   // still due when Home comes back
        whyLeftSheet = true;
        GameInstance gi = played != null ? played : instance();
        android.content.Context app = getApplicationContext();
        java.util.function.Consumer<String> send = why -> {
            com.google.gson.JsonObject extra = new com.google.gson.JsonObject();
            extra.addProperty("stopped", why);
            new Thread(() -> ReportSender.quick(app, gi, ReportSender.KIND_RATING, extra), "rd-why-left").start();
        };
        new Sheet(this, getString(R.string.pd_stop_title)).icon(R.drawable.ic_pd_s_pulse, Sheet.TINT_INFO)
                .message(getString(R.string.pd_stop_meta))
                .item(getString(R.string.pd_stop_slow), () -> {
                    send.accept("slow");
                    if (PerfPreset.BATTERY.equals(PerfPreset.effective(this))) { say(getString(R.string.pd_rate_thanks), Haptics.SUCCESS); return; }
                    new Sheet(this, getString(R.string.pd_slow_title)).icon(R.drawable.ic_pd_s_pulse, Sheet.TINT_INFO)
                            .message(getString(R.string.pd_stop_slow_meta))
                            .cancelLabel(getString(R.string.pd_crash_not_now))
                            .confirm(getString(R.string.pd_slow_yes), false, () -> {
                                PerfPreset.set(PerfPreset.BATTERY);
                                say(getString(R.string.pd_slow_done), Haptics.SUCCESS);
                            })
                            .show();
                })
                .item(getString(R.string.pd_stop_small), () -> {
                    send.accept("small");
                    new Sheet(this, getString(R.string.pd_rate_thanks)).icon(R.drawable.ic_pd_s_info, Sheet.TINT_INFO)
                            .message(getString(R.string.pd_stop_small_meta))
                            .ok(getString(android.R.string.ok), null).show();
                })
                .item(getString(R.string.pd_stop_lost), () -> {
                    send.accept("lost");
                    new Sheet(this, getString(R.string.pd_rate_thanks)).icon(R.drawable.ic_pd_s_info, Sheet.TINT_INFO)
                            .message(getString(R.string.pd_stop_lost_meta))
                            .cancelLabel(getString(R.string.pd_crash_not_now))
                            .confirm(getString(R.string.pd_rate_bad_tell), false, () -> openReportForm("ui"))
                            .show();
                })
                .item(getString(R.string.pd_stop_look), () -> {
                    send.accept("look");
                    say(getString(R.string.pd_rate_thanks), Haptics.SUCCESS);
                })
                .onClose(() -> { whyLeftSheet = false; DeviceResults.whyLeftClosed(); })
                .show();
        DeviceResults.whyLeftShown();
    }

    /**
     * Our answer to a report sent from this phone (Dec 21, Lanney: "do all"): asked for at most every 6
     * hours, and only when a report was sent in the last 60 days. Shown once on Home, never over
     * another sheet; it stays in Settings > Your reports.
     */
    private void reportNews() {
        if (showReportNews()) return;
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            ReportBook.refresh(app, false);
            if (ReportBook.news(app) != null) onLiveScreen(PremiumActivity::showReportNews);
        }, "rd-report-news").start();
    }

    private boolean showReportNews() {
        if (isFinishing() || launching || !PAGE_HOME.equals(page) || InstanceShortcuts.isGameRunning(this)
                || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return false;
        if (sheetUp()) return false;   // next time
        ReportBook.Entry e = ReportBook.news(this);
        if (e == null) return false;
        ReportSheets.news(this, e);
        return true;
    }

    /** A sheet is open on this screen. */
    private boolean sheetUp() {
        View content = findViewById(android.R.id.content);
        Object open = content == null ? null : content.getTag(R.id.pd_sheet_blur_count);
        return open instanceof Integer && (Integer) open > 0;
    }

    private void betaWelcome() {
        if (isFinishing() || !PAGE_HOME.equals(page) || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return;
        if (model == null || model.instance == null || !model.instance.isInstalled() || InstanceShortcuts.isGameRunning(this)) return;
        if (!DeviceResults.betaWelcomeDue() || sheetUp()) return;
        android.content.Context app = getApplicationContext();
        new Sheet(this, null).tall().wide().content(BetaWelcome.view(this))
                .other(getString(R.string.pd_bw_no), () -> {
                    DeviceResults.setSwitchedOn(false);
                    say(getString(R.string.pd_bw_off_done));
                })
                .confirm(getString(R.string.pd_bw_yes), false, () -> DeviceResults.setSwitchedOn(true))
                .onClose(() -> {   // asked once it was closed: a screen that turns takes the sheet along
                    DeviceResults.betaWelcomeShown();
                    // What waited for this goes now, if sharing stayed on: a result, the steps of the setup.
                    SetupReport.flush(app);
                    new Thread(() -> DeviceResults.flush(app), "rd-device-results").start();
                    ui.postDelayed(this::askSaveSync, 700);
                })
                .show();
    }

    /** Just signed in to Steam or GOG: keep the saves the same as on the PC? Once, on whichever page is open. */
    private void askSaveSync() {
        SaveSyncAsk.Cloud cloud = quiet() ? SaveSyncAsk.next(this) : null;
        if (cloud == null) return;   // nothing to ask, or next time
        SaveSyncAsk.show(this, cloud, () -> {
            if (PAGE_SETTINGS.equals(page)) showPageKeepingScroll();   // its switch is on now
            firstSync();
        });
    }

    /** They said yes to that: the PC's colonies come now and not only with the first Play. */
    private void firstSync() {
        SaveSyncAsk.Cloud cloud = SaveSyncAsk.first();
        GameInstance gi = model == null ? null : model.instance;
        if (cloud == null || gi == null || !gi.isInstalled() || isFinishing() || launching
                || InstanceShortcuts.isGameRunning(this) || AppUpdate.installing() || !CloudSync.enabled(this)) return;   // next time
        SaveSyncAsk.firstDone();
        say(getString(cloud == SaveSyncAsk.Cloud.STEAM ? R.string.pd_cloud_pulling : R.string.pd_cloud_gog_pulling));
        android.content.Context app = getApplicationContext();
        int turn = CloudSync.turn();   // a game that starts meanwhile ends this one and brings them itself
        AtWork.saves("rd-cloud-first", () -> {
            CloudSync.Result r = CloudSync.pull(app, gi, turn, 30_000, 15 * 60_000);
            ui.post(() -> {
                if (isFinishing()) return;
                if (r.rejected) say(getString(R.string.pd_cloud_rejected), Haptics.WARNING);
                else if (r.gogRejected) say(getString(R.string.pd_cloud_gog_rejected), Haptics.WARNING);
                if (r.moved == 0 && r.removed == 0) return;
                refreshHome();   // the newest colony may be the PC's
                if (PAGE_COLONIES.equals(page)) showPage(page);
            });
        });
    }

    /**
     * D15: for people who share since before results named the Workshop mods, loading times and setup steps.
     * Keep it on adds them; closing the sheet leaves things as they were ({@link PlayedMods#sheetDue}).
     */
    private void askPlayedMods(boolean afterGame) {
        if (isFinishing() || !PAGE_HOME.equals(page) || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return;
        if (model == null || model.instance == null || !model.instance.isInstalled() || launching || InstanceShortcuts.isGameRunning(this)) return;
        long game = DeviceResults.lastSeen();
        if (sheetUp() || !PlayedMods.sheetDue(afterGame, game)) return;
        boolean[] answered = { false };
        new Sheet(this, getString(R.string.pd_dm_title)).icon(R.drawable.ic_pd_s_puzzle, Sheet.TINT_INFO)
                .message(getString(R.string.pd_dm_meta))
                .other(getString(R.string.pd_bw_no), () -> {
                    answered[0] = true;
                    DeviceResults.setSwitchedOn(false);
                    say(getString(R.string.pd_bw_off_done));
                })
                .confirm(getString(R.string.pd_bw_yes), false, () -> {
                    answered[0] = true;
                    DeviceResults.setSwitchedOn(true);
                    SetupReport.flush(this);
                })
                .onClose(() -> { if (!answered[0]) PlayedMods.sheetClosed(game); })
                .show();
    }

    /** The last game ran slow (DeviceResults.slowTipDue): one tap puts the game on Battery (30 fps, steadier). */
    private void slowTip(int avg, int low) {
        new Sheet(this, getString(R.string.pd_slow_title)).icon(R.drawable.ic_pd_s_pulse, Sheet.TINT_INFO)
                .message(low > 0 ? getString(R.string.pd_slow_meta, avg, low) : getString(R.string.pd_slow_meta_avg, avg))
                .other(getString(R.string.pd_crash_not_now), () -> DeviceResults.slowTipShown(true))
                .confirm(getString(R.string.pd_slow_yes), false, () -> {
                    DeviceResults.slowTipShown(false);
                    PerfPreset.set(PerfPreset.BATTERY);
                    say(getString(R.string.pd_slow_done), Haptics.SUCCESS);
                })
                .show();
        DeviceResults.slowTipShown(false);   // shown: not again for this game, even if the sheet is just closed
    }

    /** The last game on Battery was easy for this phone (AutoPreset.offerDue): one tap goes up to Balanced. */
    private void suggestBalanced() {
        if (!PAGE_HOME.equals(page) || !quiet() || !AutoPreset.offerDue(this)) return;   // still due next time
        boolean[] taken = { false };
        new Sheet(this, getString(R.string.pd_faster_title)).icon(R.drawable.ic_pd_s_pulse, Sheet.TINT_INFO)
                .message(getString(R.string.pd_faster_meta))
                .cancelLabel(getString(R.string.pd_crash_not_now))
                .confirm(getString(R.string.pd_faster_yes), false, () -> {
                    taken[0] = true;
                    AutoPreset.offerTaken(this);
                    say(getString(R.string.pd_faster_done), Haptics.SUCCESS);
                })
                .onClose(() -> AutoPreset.offerClosed(taken[0]))
                .show();
    }

    /**
     * After every 3 games of 5+ minutes: share how the game runs on this phone (D2)? Share (or the
     * Settings switch) ends the asking; Not now or closing the sheet asks again 3 games later.
     */
    private void askDeviceResults() {
        DeviceResults.askLater();
        android.content.Context app = getApplicationContext();
        new Sheet(this, getString(R.string.pd_dr_ask_title)).icon(R.drawable.ic_pd_s_pulse, Sheet.TINT_INFO)
                .message(getString(R.string.pd_dr_ask_meta))
                .cancelLabel(getString(R.string.pd_crash_not_now))
                .confirm(getString(R.string.pd_dr_ask_yes), false, () -> {
                    DeviceResults.setSwitchedOn(true);
                    SetupReport.flush(app);
                    new Thread(() -> DeviceResults.flush(app), "rd-device-results").start();
                })
                .show();
    }

    private boolean crashSheet;

    /** {@code needs}: after a start that could not finish loading, what the mods need and don't have. */
    private void showCrashSheet(CrashWatch.Crash crash, String autosave, GameInstance crashed, List<UnmetNeeds.Need> needs) {
        // Every rebuilt screen looks for a crash: one sheet on this one, and none after it was closed.
        if (crashSheet || CrashWatch.open() == null) return;
        crashSheet = true;
        // L16: a game the phone closed for memory says so, or players blame a mod for it.
        StringBuilder why = new StringBuilder();
        if (needs.isEmpty()) for (int line : crash.lines(autosave != null)) why.append(why.length() > 0 ? "\n" : "").append(getString(line));
        else why.append(needsText(needs));
        Sheet sh = new Sheet(this, getString(crash.title())).icon(R.drawable.ic_pd_s_alert, Sheet.TINT_WARN)
                .message(why)
                .wide()   // sideways a narrow card with large text was all message, the rows out of sight
                .cancelLabel(getString(R.string.pd_crash_not_now));
        Runnable restore = () -> play(autosave, false);
        Runnable noMods = () -> play(null, true);
        boolean usual = crash.step == FailedStarts.Step.USUAL;
        if (!needs.isEmpty()) {
            offerNeeds(sh, crashed, needs, noMods);
            offerSearch(sh, crashed);
        } else if (crash.cause == CrashWatch.Cause.LOADING) {
            sh.confirm(getString(R.string.pd_crash_no_mods), false, noMods);   // the autosave needs the same mods to load
            offerSearch(sh, crashed);
        } else if (crash.cause == CrashWatch.Cause.LOADING_CORE) {
            sh.item(R.drawable.ic_pd_s_folder, getString(R.string.pd_dev_repair), () -> showPage(PAGE_STORAGE));
        } else if (crash.step.light()) {
            sh.confirm(getString(R.string.pd_light_start), false, () -> play(null, CrashWatch.Run.LIGHT));
            if (crash.step == FailedStarts.Step.LIGHT_AGAIN) offerSearch(sh, crashed);
        } else if (crash.step.last()) {
            sh.ok(getString(R.string.pd_x_close), null);
        } else if (usual && autosave == null) {
            sh.confirm(getString(R.string.pd_crash_no_mods), false, noMods);
            // Fewer mods always help against a memory kill, so the search would blame the wrong one.
            if (crash.cause == CrashWatch.Cause.OTHER) offerSearch(sh, crashed);
        } else if (usual) {
            sh.item(R.drawable.ic_pd_s_puzzle, getString(R.string.pd_crash_no_mods), noMods);
            sh.confirm(getString(R.string.pd_crash_restore), false, restore);
            if (crash.cause == CrashWatch.Cause.OTHER) offerSearch(sh, crashed);
        }
        // Dec 19 (Lanney, "We need data"): what happened goes to us when the sheet closes, whichever
        // way, unless the player turns this switch off. One tap at most.
        com.google.android.material.materialswitch.MaterialSwitch send = PdUi.toggle(this, CrashWatch.sends());
        send.setOnCheckedChangeListener((b, on) -> CrashWatch.setSends(on));
        android.widget.LinearLayout row = PdUi.row(this, getString(R.string.pd_crash_send), getString(R.string.pd_crash_send_meta), send);
        row.setOnClickListener(v -> send.toggle());
        // The instance that crashed, as afterGameCheck found it: a relaunched screen may not have
        // loaded its own model yet, and then nothing would be sent (launcher-1219c).
        GameInstance gi = crashed != null ? crashed : instance();
        // What helps after a memory kill, as switches and links in the card itself: the sheet's own rows
        // close it, and closing it is an answer.
        java.util.List<android.view.View> help = new java.util.ArrayList<>();
        if (usual && crash.cause == CrashWatch.Cause.MEMORY_LIKELY && BackgroundLimit.limited(this)) help.add(BackgroundLimit.row(this));
        if (usual && crash.cause.memory() && gi != null) {
            com.rimdroid.InstanceSettings is = gi.settings();
            if (CrashWatch.offersPictures(is.getTexTier() == com.rimdroid.InstanceSettings.TEX_ULTRA))
                help.add(SettingsPage.smallPictures(this, is));
        }
        if (help.isEmpty()) {
            sh.content(row);
        } else {
            android.widget.LinearLayout rows = new android.widget.LinearLayout(this);
            rows.setOrientation(android.widget.LinearLayout.VERTICAL);
            // Closing the card sends what happened, so the switch for it has to be in sight without
            // scrolling: first where the screen is short.
            boolean port = PdUi.portrait(this);
            if (!port) PdUi.addRow(rows, row);
            for (android.view.View h : help) PdUi.addRow(rows, h);
            if (port) PdUi.addRow(rows, row);
            sh.content(rows);
        }
        android.content.Context app = getApplicationContext();
        sh.onClose(() -> {
            crashSheet = false;
            CrashWatch.answered();
            if (!send.isChecked() || gi == null) return;
            com.google.gson.JsonObject extra = new com.google.gson.JsonObject();
            extra.add("crash", CrashWatch.crashObject());
            new Thread(() -> crashSent(ReportSender.quick(app, gi, ReportSender.KIND_CRASH, extra)), "rd-crash-send").start();
        });
        sh.show();
    }

    /** Said once the bot has it (or it waits for the network), on whichever screen is up. */
    private static void crashSent(ReportSender.Outcome o) {
        if (o == null || o.kind == ReportSender.Outcome.Kind.REFUSED) return;
        boolean sent = o.kind == ReportSender.Outcome.Kind.SENT;
        onLiveScreen(a -> {
            if (sent) a.say(a.getString(R.string.pd_crash_sent)
                    + (o.code != null ? "\n" + a.getString(R.string.pd_rb_code, o.code) : ""), Haptics.SUCCESS);
            else a.say(a.getString(R.string.pd_perf_queued));
        });
    }

    /** The launcher itself crashed last time (not a game): the same card and switch, with nothing to restore. */
    private void showLauncherCrash(LauncherCrash crash, GameInstance gi) {
        if (crashSheet || !crash.open(this)) return;
        crashSheet = true;
        com.google.android.material.materialswitch.MaterialSwitch send = PdUi.toggle(this, LauncherCrash.sends());
        send.setOnCheckedChangeListener((b, on) -> LauncherCrash.setSends(on));
        android.widget.LinearLayout row = PdUi.row(this, getString(R.string.pd_crash_send), getString(R.string.pd_crash_send_meta_app), send);
        row.setOnClickListener(v -> send.toggle());
        android.content.Context app = getApplicationContext();
        // After one page only, the app is still there: say so.
        new Sheet(this, getString(crash.caught ? R.string.pd_page_broke : R.string.pd_crash_title))
                .icon(R.drawable.ic_pd_s_alert, Sheet.TINT_WARN)
                .message(crash.caught ? getString(R.string.pd_page_broke_meta) : null)
                .wide()
                .content(row)
                .ok(getString(R.string.pd_x_close), null)
                .onClose(() -> {
                    crashSheet = false;
                    crash.answered(app);
                    if (send.isChecked())
                        new Thread(() -> crashSent(ReportSender.launcherCrash(app, gi, crash)), "rd-crash-send").start();
                })
                .show();
    }

    /** "This add-on needs that mod, which isn't on." With several needed mods: their names. */
    private String needsText(List<UnmetNeeds.Need> needs) {
        int n = needs.size(), shown = Math.min(3, n);
        if (n == 1) return getString(R.string.pd_need_one, needs.get(0).by.name, needs.get(0).name());
        List<String> names = new java.util.ArrayList<>();
        for (UnmetNeeds.Need x : needs.subList(0, shown)) names.add(x.name());
        String line = String.join(", ", names);
        return getString(R.string.pd_need_many, n > shown ? getString(R.string.pd_mm_more, line, n - shown) : line);
    }

    /**
     * The crash card's way to a mod that another one needs: on again and into the game when all are on the phone,
     * else what is off goes on and the rest comes from the Workshop (one: its page there, which also says
     * whether it is made for this RimWorld). The game's own expansions are bought, so for those only the Store helps.
     */
    private void offerNeeds(Sheet sh, GameInstance gi, List<UnmetNeeds.Need> needs, Runnable noMods) {
        List<ModList.Mod> off = new java.util.ArrayList<>();
        java.util.Map<Long, String> get = new java.util.LinkedHashMap<>();
        String look = null;   // the first one whose add-on doesn't say where to get it
        for (UnmetNeeds.Need x : needs) {
            if (x.off != null) off.add(x.off);
            else if (x.workshopId() > 0) get.put(x.workshopId(), x.name());
            else if (look == null && !x.expansion()) look = x.name();
        }
        File dir = new File(gi.getGamePath());
        String core = getString(R.string.pd_crash_no_mods), search = look;
        if (off.size() == needs.size()) {
            sh.item(R.drawable.ic_pd_s_puzzle, core, noMods);
            sh.confirm(getString(R.string.pd_need_on), false, () -> switchOn(dir, off, () -> play(null, false)));
        } else if (!get.isEmpty() || look != null) {
            int n = get.size();
            sh.item(R.drawable.ic_pd_s_puzzle, core, noMods);
            sh.confirm(getResources().getQuantityString(n > 1 ? R.plurals.pd_mm_download : R.plurals.pd_mm_find, Math.max(1, n), Math.max(1, n)), false, () -> {
                if (!off.isEmpty()) switchOn(dir, off, null);
                if (n == 0) WorkshopBrowser.openSearch(this, gi, search);
                else if (n == 1) WorkshopBrowser.open(this, gi, "https://steamcommunity.com/sharedfiles/filedetails/?id=" + get.keySet().iterator().next());
                else DataGuard.check(this, -1, () -> {
                    WorkshopDownload.get().add(getApplicationContext(), gi, get);
                    if (!isFinishing()) WorkshopBrowser.open(this, gi, null);   // how far along, and what came of it
                });
            });
        } else {
            sh.item(R.drawable.ic_pd_store_line, getString(R.string.pd_s_title), () -> showPage(PAGE_STORE));
            sh.confirm(core, false, noMods);
        }
    }

    /** Switches these mods on in the game's list, in their places; {@code then} runs once that worked. */
    private void switchOn(File dir, List<ModList.Mod> mods, Runnable then) {
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            boolean ok = ModsPage.writeOn(app, dir, mods);
            runOnUiThread(() -> {
                if (!ok) say(getString(R.string.pd_m_failed), Haptics.ERROR);
                else if (then != null && !isFinishing()) then.run();
            });
        }, "rd-need-on").start();
    }

    /** "Find the mod" (L17) as a row of the crash card, with at least two mods to choose between. */
    private void offerSearch(Sheet sh, GameInstance crashed) {
        GameInstance gi = crashed != null ? crashed : instance();
        if (gi != null && FindMod.possible(gi)) sh.item(R.drawable.ic_pd_search, getString(R.string.pd_find_title), () -> FindMod.open(this, gi));
    }

    /** After a light start that worked (L19): the mods are back, the small pictures stay, with their switch. */
    private void lightWorked(GameInstance gi) {
        new Sheet(this, getString(R.string.pd_light_ok_title)).icon(R.drawable.ic_pd_s_pulse, Sheet.TINT_INFO)
                .message(getString(R.string.pd_light_ok_meta))
                .wide()
                .cancelLabel(getString(R.string.pd_wn_ok))
                .content(SettingsPage.smallPictures(this, gi.settings()))
                .show();
    }

    /** The instance whose saves go up to the cloud once its game has closed. */
    private static final String KEY_PUSH_PENDING = "pd_cloud_push_pending";
    private static final String KEY_PUSH_TRIES = "pd_cloud_push_tries";   // begun, and the app was closed before the end
    private static boolean pushing;

    /** After a game: send its newer saves up, quietly, once the game has really closed. */
    private void pushAfterGame() {
        android.content.SharedPreferences sp = LauncherPreferences.requireSingleton().getSharedPrefs();
        String name = sp.getString(KEY_PUSH_PENDING, null);
        if (name == null || pushing || AppUpdate.installing() || InstanceShortcuts.isGameRunning(this)) return;
        GameInstance gi = model == null ? null : model.instance;
        int tries = sp.getInt(KEY_PUSH_TRIES, 0);
        if (gi == null || !name.equals(gi.getName()) || tries >= 3) {
            sp.edit().remove(KEY_PUSH_PENDING).remove(KEY_PUSH_TRIES).apply();
            return;
        }
        // The note stays until the sync is through: closed in the middle of it, the next start of the app goes on.
        sp.edit().putInt(KEY_PUSH_TRIES, tries + 1).apply();
        pushing = true;
        int turn = CloudSync.turn();
        AtWork.saves("rd-cloud-push", () -> {
            // Runs as long as saves keep moving; gives up after 30 s without progress, or when a game starts.
            CloudSync.Result r = CloudSync.sync(getApplicationContext(), gi, turn, 30_000, 15 * 60_000);
            ui.post(() -> {
                pushing = false;
                android.content.SharedPreferences.Editor e = sp.edit().remove(KEY_PUSH_TRIES);
                // A game that began meanwhile: its saves go up after it.
                if (!r.stopped && CloudSync.turn() == turn) e.remove(KEY_PUSH_PENDING);
                e.apply();
                if (isFinishing()) return;
                if (r.rejected) say(getString(R.string.pd_cloud_rejected), Haptics.WARNING);
                else if (r.gogRejected) say(getString(R.string.pd_cloud_gog_rejected), Haptics.WARNING);
                else if (r.gog > 0) say(getString(R.string.pd_cloud_gog_pushed), Haptics.SUCCESS);
                else if (r.moved > 0) say(getResources().getQuantityString(R.plurals.pd_cloud_pushed, r.moved, r.moved), Haptics.SUCCESS);
                if (r.removed > 0) refreshHome();   // saves deleted elsewhere left: Home's colony may change
                if (PAGE_COLONIES.equals(page)) showPage(page);   // the "synced" time moved on
            });
        });
    }

    private boolean updateWaits;

    /** A RimWorld update that is here goes in now, or as soon as the game that just closed is gone. */
    void updateAfterGame() {
        if (!updateWaits) updateAfterGame(10);
    }

    private void updateAfterGame(int tries) {
        updateWaits = false;
        if (isFinishing() || launching || AppUpdate.installing() || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                || GameUpdate.get().installReady(this) || tries == 0) return;
        updateWaits = true;   // the game's process can take a moment to go away
        ui.postDelayed(() -> updateAfterGame(tries - 1), 1000);
    }

    void openClassic(String screen) {
        Intent i = new Intent(this, LauncherActivity.class);
        if (screen != null) i.putExtra(LauncherActivity.EXTRA_OPEN, screen);
        startActivity(i);
    }

    private Bitmap decodeHero(File f) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int target = Math.max(getResources().getDisplayMetrics().widthPixels,
                    getResources().getDisplayMetrics().heightPixels);
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= target) sample *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (Throwable t) {
            return null;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
