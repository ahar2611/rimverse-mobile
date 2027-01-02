package com.rimdroid;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rimdroid.game.DotnetEngine;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.List;

/**
 * RimWorld 1.7 on .NET (experimental): runs the game's RimWorld.dll on the stock .NET 10 runtime for
 * Android in this own process (":clr"). The SurfaceView is the game's window: our libglfw.so hands
 * its surface to the engine for Vulkan, and touches, keys and the Back button go through it as
 * GLFW events. The log grows in a strip on top and in the instance's dotnet.log, for reports.
 *
 * RimWorld 1.7.5013+ has no GLFW: its engine opens the window through its own Android backend, which
 * talks to this activity as a {@link com.ludeon.waylith.WaylithActivity} (see there). The game's
 * startup hook sets that backend up and calls {@link #onWaylithReady()}; from then on the surface,
 * lifecycle and input go to the engine's natives instead of libglfw.so (the in* methods below pick).
 */
public class ClrActivity extends com.ludeon.waylith.WaylithActivity {
    public static final String EXTRA_INSTANCE = "rimdroid.instance";
    /** A save for the Mobile UI mod to load straight away (crash recovery's "Restore last autosave"). */
    public static final String EXTRA_LOAD_SAVE = "rimverse.load_save";
    /** That save's mods were just sorted out in the launcher ("Fix and play"): the mod doesn't ask about them again. */
    public static final String EXTRA_LOAD_MODS_OK = "rimverse.load_mods_ok";
    /** The same with cloud saves: whether it still holds is known once they are in (SavesGate.modsFile). */
    public static final String EXTRA_LOAD_MODS_LATER = "rimverse.load_mods_later";
    /** Seamless start (L1): the picture Home showed (a file) and the colony's name, for the cover. */
    public static final String EXTRA_START_IMAGE = "rimverse.start_image";
    public static final String EXTRA_START_TITLE = "rimverse.start_title";
    public static final String EXTRA_SEAMLESS = "rimverse.seamless";
    /** The launcher is still getting saves from Steam Cloud (SavesGate). */
    public static final String EXTRA_SAVES_GATE = "rimverse.saves_gate";
    /** One start with only the core mods and the smallest pictures (CrashWatch, L19). */
    public static final String EXTRA_LIGHT = "rimverse.light_start";
    /** A test game of "Find the mod" (FindMod, L17) or a phone test (PhoneTest): a small throwaway colony, and no result of a played game is kept. */
    public static final String EXTRA_SEARCH = "rimverse.find_mod";
    private static final String TAG = "RimDroid/clr";
    private static boolean started;   // one runtime per process

    // ---- RimWorld 1.7.5013+: the engine's own Android backend ----

    private static volatile ClrActivity current;
    /** nativeCreate has been sent: the engine knows this activity. */
    private static volatile boolean waylithCreated;
    private static volatile boolean clrHostReady;
    private int displayW, displayH, displayHz;   // what the engine is told about the display

    private static final int MOD_FLAG_INIT         = 1 << 0;
    private static final int MOD_FLAG_RADIAL_MENU  = 1 << 1;
    private static final int MOD_FLAG_BACK_HANDLER = 1 << 2;
    private static final int MOD_FLAG_AUTOSAVE     = 1 << 3;
    private static final int MOD_FLAG_IN_GAME      = 1 << 4;
    private static final int MOD_FLAG_HAPTICS      = 1 << 5;
    /** The mod pauses the game when the app is left (its "resume paused" setting); it needs the leave signal too. */
    private static final int MOD_FLAG_PAUSE_ON_LEAVE = 1 << 6;
    /** The Mobile UI mod sets this while one of the game's text fields has the cursor. */
    private static final int MOD_FLAG_TEXT_FIELD   = 1 << 7;
    /** Bridge v2 (L1): the mod now draws the start cover itself, so the app's cover can go. */
    private static final int MOD_FLAG_START_COVER  = 1 << 8;
    /** The mod sets this while the game is paused (Balanced slows the screen down meanwhile). */
    private static final int MOD_FLAG_PAUSED       = 1 << 9;
    /** Bridge v4: the start is done (the main menu has drawn, or a colony asked for is up). */
    private static final int MOD_FLAG_START_DONE   = 1 << 10;
    private static final int ACTION_BACK             = 1;
    private static final int ACTION_TWO_FINGER_PAUSE = 3;

    private static native int nativeGetModFlags();
    private static native void nativePushAction(int action);
    private static native void nativeSetTouchHold(int holding, float x, float y);
    private static native void nativeSetFingerWay(int moved, float x, float y);
    private static native void nativeSetSafeInsets(int left, int top, int right, int bottom);
    /** The camera hole on one side (0 left, 1 top, 2 right, 3 bottom), in buffer pixels from the top left; w 0 = none. */
    private static native void nativeSetCutoutRect(int side, int x, int y, int w, int h);
    /** Returns once the save has begun (or the mod said there is none), not when it is written. */
    private static native void nativeBeginPauseSave(int timeoutMs);
    private static native int nativeSavePending();
    private static native int nativeGetModBridgeVersion();
    private static native void nativeSetBattery(int percent, int charging, int thermal);
    private static native void nativeSetFrameTarget(int fps);
    private static native void nativeSetBackground(boolean on);
    private static native void nativeSetLowPowerGlass(int on);
    private static native void nativeSetEaseOff(int value);
    private static native void nativeSetExtras(int mask);
    private static native void nativeSetCover(int bits);
    private static native void nativeSetRinger(int mode);
    private static native void nativeSetInputDevices(int bits);
    private static native void nativeSetAnimatorScale(int x100);
    /** Colonists and map size the mod last reported (rd_clr_set_colony_info), -1 when unknown. */
    private static native void nativeGetColonyInfo(int[] out);
    private static native String nativeScreenTags(long since);
    /** Speed (-2 not told, -1 no map, 0 paused, 1-4) and saving (-1 not told, 0, 1), as the mod last said. */
    private static native void nativeGetGameState(int[] out);

    private int cutLeft, cutTop, cutRight, cutBottom;
    /** The cutout's own shape on each side (window pixels; empty = none), for rd_clr_get_cutout_rect. */
    private final android.graphics.Rect[] cutRects = {
            new android.graphics.Rect(), new android.graphics.Rect(), new android.graphics.Rect(), new android.graphics.Rect()};

    /**
     * The game's own keyboard calls are empty on this engine, so the soft keyboard follows the mod's
     * text-field flag: shown when a field takes the cursor, hidden when it lets go. Checked ten times
     * a second while the game is in front.
     */
    private boolean textFieldShown;
    /** When the keyboard was last seen closed while a field kept the cursor (Back closes it), or 0. */
    private long keyboardClosedAt;
    /** The last finger down on the game. */
    private volatile long lastTouchDownMs;
    private final Runnable textFieldWatch = new Runnable() {
        @Override public void run() {
            boolean want = (safeModFlags() & MOD_FLAG_TEXT_FIELD) != 0;
            if (want != textFieldShown && input != null) {
                textFieldShown = want;
                keyboardClosedAt = 0;
                input.setKeyboard(want);
                if (!want && surface != null) surface.requestFocus();
            } else if (want && input != null && !imeVisible()) {
                // Closed with Back while the field kept the cursor: a tap brings it back. The tap
                // must have settled (0.25 s), so a tap that moves the cursor out doesn't flash it.
                long now = android.os.SystemClock.uptimeMillis();
                if (keyboardClosedAt == 0) keyboardClosedAt = now;
                else if (lastTouchDownMs > keyboardClosedAt && now - lastTouchDownMs > 250) {
                    keyboardClosedAt = 0;
                    input.setKeyboard(true);
                }
            } else {
                keyboardClosedAt = 0;
            }
            if (resumed) ui.postDelayed(this, 100);
        }
    };

    /** Whether the soft keyboard is on screen (API 30+; older ones are taken as shown). */
    private boolean imeVisible() {
        if (android.os.Build.VERSION.SDK_INT < 30) return true;
        android.view.WindowInsets wi = getWindow().getDecorView().getRootWindowInsets();
        return wi == null || wi.isVisible(android.view.WindowInsets.Type.ime());
    }

    private long lastBackHandledMs;
    private android.window.OnBackInvokedCallback backInvokedCallback;

    @SuppressWarnings("unused")
    static void onNativeHaptic(int kind) {
        ClrActivity a = current;
        if (a != null) a.triggerHaptic(kind);
    }

    // Haptic kinds from the Mobile UI mod (bridge): 0-2 since v1, 3-6 since v2, 7-14 since v3.
    // The effects live in Haptics, shared with the launcher so both feel the same.

    /** Plays the mod's haptic; the app's Haptics switch and Android's touch feedback gate it. */
    private void triggerHaptic(int kind) {
        if (!resumed) return;   // nothing while the game is in the background
        Haptics.play(this, kind);
    }

    /**
     * Bridge v2: the mod asks for Android's share sheet (a screenshot, a log, a save) with a short
     * text. Only files inside a game copy (files/instances) or cache/shared can be shared.
     */
    static void onNativeShare(String path, String text) {
        ClrActivity a = current;
        if (a == null) return;
        a.ui.post(() -> a.share(path, text));
    }

    /**
     * The game could not finish loading (LoadWatch.cs, on a thread of its own) and closes itself right after
     * this. The launcher, back in front, reads what is written here and says what happened.
     */
    @SuppressWarnings("unused")
    static void onLoadFailed(String error) {
        ClrActivity a = current;
        if (a != null) com.rimdroid.premium.StartMark.loadFailed(a.getApplicationContext(), error);
    }

    /** The mod could not get this screen of the game drawn (rd_clr_set_ui_fault). A test game of "Find the mod" tells nothing. */
    @SuppressWarnings("unused")
    static void onUiFault(String screen) {
        ClrActivity a = current;
        if (a != null && !a.getIntent().getBooleanExtra(EXTRA_SEARCH, false))
            com.rimdroid.premium.UiFault.set(a.getApplicationContext(), screen);
    }

    private void share(String path, String text) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            if (text != null) send.putExtra(Intent.EXTRA_TEXT, text);
            send.setType("text/plain");
            if (path != null) {
                java.io.File f = new java.io.File(path).getCanonicalFile();
                String files = getFilesDir().getCanonicalPath() + "/instances/",
                        cache = getCacheDir().getCanonicalPath() + "/shared/";
                if (!f.isFile() || !(f.getPath().startsWith(files) || f.getPath().startsWith(cache))) {
                    Log.w(TAG, "share refused: not one of the app's own files");
                    return;
                }
                android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(this,
                        BuildConfig.APPLICATION_ID + ".fileprovider", f);
                String type = getContentResolver().getType(uri);
                send.setType(type != null ? type : "application/octet-stream");
                send.putExtra(Intent.EXTRA_STREAM, uri);
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            startActivity(Intent.createChooser(send, null));
        } catch (Throwable t) {
            Log.w(TAG, "share failed: " + t);
        }
    }

    // Bridge v2: battery and thermal state for the mod, pushed on change and at most every 30 s
    // (a change of charging or thermal state goes at once).
    private int lastPct = -2, lastCharging = -1, lastThermal = -2;
    private long lastBatteryPushMs;
    private final android.content.BroadcastReceiver batteryReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) { pushBattery(i); }
    };
    private android.os.PowerManager.OnThermalStatusChangedListener thermalListener;

    private void startBatteryWatch() {
        if (!clrHostReady) return;
        Intent sticky = registerReceiver(batteryReceiver, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && thermalListener == null) {
            thermalListener = status -> pushBattery(null);
            try { pm.addThermalStatusListener(getMainExecutor(), thermalListener); } catch (Throwable ignored) {}
        }
        if (sticky != null) pushBattery(sticky);
    }

    private void stopBatteryWatch() {
        try { unregisterReceiver(batteryReceiver); } catch (Throwable ignored) {}
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && thermalListener != null) {
            try { pm.removeThermalStatusListener(thermalListener); } catch (Throwable ignored) {}
        }
        thermalListener = null;
    }

    private Intent lastBatteryIntent;

    private void pushBattery(Intent i) {
        if (i != null) lastBatteryIntent = i;
        Intent b = lastBatteryIntent;
        int pct = -1, charging = 0;
        if (b != null) {
            int level = b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int scale = b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1);
            if (level >= 0 && scale > 0) pct = Math.round(level * 100f / scale);
            int st = b.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
            charging = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                    || st == android.os.BatteryManager.BATTERY_STATUS_FULL ? 1 : 0;
        }
        int thermal = -1;
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) thermal = pm.getCurrentThermalStatus();
        long now = android.os.SystemClock.uptimeMillis();
        boolean urgent = charging != lastCharging || thermal != lastThermal;
        if (pct == lastPct && !urgent) return;
        if (!urgent && now - lastBatteryPushMs < 30_000) return;
        lastPct = pct; lastCharging = charging; lastThermal = thermal; lastBatteryPushMs = now;
        try { nativeSetBattery(pct, charging, thermal); } catch (UnsatisfiedLinkError ignored) {}
    }

    private static int safeModFlags() {
        if (!clrHostReady) return 0;
        try { return nativeGetModFlags(); } catch (UnsatisfiedLinkError e) { return 0; }
    }

    private void handleBackPress() {
        if (testRun != null && testRun.byPlayer()) { stopPhoneTest(com.rimdroid.premium.PhoneTest.BACK); return; }
        if (startCoverUp()) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastBackHandledMs < 80) return;
        lastBackHandledMs = now;
        if ((safeModFlags() & MOD_FLAG_BACK_HANDLER) != 0) {
            try { nativePushAction(ACTION_BACK); return; } catch (UnsatisfiedLinkError ignored) {}
        }
        ClrInput.tapKey(ClrInput.ESCAPE);
    }

    /** From libclrhost (rd_clr_waylith_ready), on the runtime's thread: AndroidHost.Initialize ran. */
    @SuppressWarnings("unused")
    static void onWaylithReady() {
        markEngineReady();
        Log.i(TAG, "Waylith Android backend ready");
        ClrActivity a = current;
        if (a != null) a.ui.post(a::startWaylith);
    }

    /** Introduces this activity to the engine, which then starts the game's Main on its own thread. */
    private void startWaylith() {
        if (waylithCreated || !engineReady()) return;
        android.content.res.Configuration c = getResources().getConfiguration();
        android.view.ViewConfiguration vc = android.view.ViewConfiguration.get(this);
        // Density 1: the game works in its buffer's pixels, as it did with GLFW (the UI scale is
        // RimDroid's, DotnetEngine.defaultUiScale).
        nativeConfiguration(1f, displayHz, displayW, displayH,
                (c.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES,
                c.fontScale, 0, true, android.view.ViewConfiguration.getDoubleTapTimeout(), vc.getScaledTouchSlop(),
                c.getLocales().toLanguageTags());
        nativeCreate(this, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        waylithCreated = true;
        nativeLifecycle(0);
        if (resumed) nativeLifecycle(1);
        front.focus(hasWindowFocus());
        tellFocus();
        nativeInsets(0, 0, 0, 0);
        if (surface != null && surface.getHolder().getSurface().isValid() && bufferW > 0)
            nativeSurfaceChanged(surface.getHolder().getSurface(), bufferW, bufferH);
        Log.i(TAG, "Waylith: activity created, display " + displayW + "x" + displayH + " @ " + displayHz + " Hz");
    }

    private boolean resumed;
    private volatile int surfaceTurn;   // goes up with every surface that comes or goes

    // The engine answers these from the game's own thread, which may be writing the save: LeaveWait.
    private final com.rimdroid.premium.LeaveWait leaving = new com.rimdroid.premium.LeaveWait(toGame);
    private LeaveSave leaveSave;
    private static final int ENGINE_WAIT_MS = 2000;   // as long as the engine itself waits

    /** While a save holds the game's thread there is no answer to wait for: only long enough that the engine has been told. */
    private static int engineWait() {
        try { return nativeSavePending() == 2 ? 200 : ENGINE_WAIT_MS; }
        catch (UnsatisfiedLinkError e) { return ENGINE_WAIT_MS; }
    }

    @Override protected void onStart() {
        super.onStart();
        inBackground(false);
        if (waylithCreated) leaving.returning(() -> nativeLifecycle(0));
    }

    @Override protected void onStop() {
        stopPhoneTest(com.rimdroid.premium.PhoneTest.LEFT);
        if (waylithCreated) leaving.call("stop", engineWait(), () -> nativeLifecycle(3));
        inBackground(true);
        super.onStop();
    }

    /** Out of sight, the .NET heap is tidied (clrhooks/HeapTidy.cs). */
    private static void inBackground(boolean on) {
        toGame.send(() -> { try { nativeSetBackground(on); } catch (UnsatisfiedLinkError ignored) {} });   // the libraries aren't loaded yet
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        // S7 first: the engine's own focus handling below may hold the main thread for a while.
        setCover(1, !focus);
        super.onWindowFocusChanged(focus);
        front.focus(focus);
        tellFocus();
    }

    // The engine stops drawing and loading without the focus; FrontWatch says when that is right.
    private final com.rimdroid.premium.FrontWatch front = new com.rimdroid.premium.FrontWatch(System.nanoTime());
    private int focusTold = -1;   // what the engine knows: -1 nothing yet, 0, 1

    private void tellFocus() {
        if (!waylithCreated) return;
        int now = front.draws() ? 1 : 0;
        if (now == focusTold) return;
        focusTold = now;
        toGame.send(() -> nativeFocus(now == 1));
        Log.i(TAG, "engine focus " + now + (hasWindowFocus() == (now == 1) ? "" : " (the window's is " + (1 - now) + ")"));
    }

    /** Once a second in front: whether a colony is up, and whether the picture still moves. */
    private void frontTick(int flags, long frames) {
        front.focus(hasWindowFocus());   // in case a callback was missed
        front.tick(System.nanoTime(), (flags & MOD_FLAG_INIT) != 0, (flags & MOD_FLAG_START_DONE) != 0,
                (flags & MOD_FLAG_IN_GAME) != 0, frames);
        tellFocus();
        trail.front(front.json(), front.news());
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        playedWith.touch(e);
        if (testRun != null && testRun.byPlayer() && !testFinger) {   // the player's own finger: for the Stop button, never for the game
            if (testCover != null && !startCoverUp()) testCover.touch(e);
            return true;
        }
        // A touch that gets here means the game is what the player looks at, whatever holds the focus.
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN && front.touch()) {
            setCover(1, false);
            tellFocus();
        }
        return super.dispatchTouchEvent(e);
    }

    // S7 (bridge 10): what covers the game, for the mod's "Pause when the shade comes down".
    // Bit 0 = the window lost focus, bit 1 = a call (audio mode IN_CALL or IN_COMMUNICATION).
    private int coverBits;
    private android.media.AudioManager.OnModeChangedListener callListener;

    private void setCover(int bit, boolean on) {
        int bits = on ? (coverBits | bit) : (coverBits & ~bit);
        if (bits == coverBits) return;
        coverBits = bits;
        pushCover();
    }

    /** Sends the cover bits to the bridge; logged, so a phone run can see each change in logcat. */
    private void pushCover() {
        if (!clrHostReady) { Log.i(TAG, "S7 cover " + coverBits + " (bridge not loaded yet)"); return; }
        try {
            nativeSetCover(coverBits);
            Log.i(TAG, "S7 cover " + coverBits);
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "S7 cover: bridge has no nativeSetCover", e);
        }
    }

    private static boolean inCall(int mode) {
        return mode == android.media.AudioManager.MODE_IN_CALL
                || mode == android.media.AudioManager.MODE_IN_COMMUNICATION;
    }

    private void watchCalls() {
        android.media.AudioManager am = getSystemService(android.media.AudioManager.class);
        if (am == null) return;
        try {
            callListener = mode -> setCover(2, inCall(mode));
            am.addOnModeChangedListener(getMainExecutor(), callListener);
            setCover(2, inCall(am.getMode()));
        } catch (Throwable ignored) { callListener = null; }
    }
    // A8 (bridge 13): the phone's ringer mode (silent / vibrate / normal) for the mod's "Hush on silent".
    private final android.content.BroadcastReceiver ringerReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) { pushRinger(); }
    };
    private boolean ringerWatched;

    private void pushRinger() {
        if (!clrHostReady) return;
        android.media.AudioManager am = getSystemService(android.media.AudioManager.class);
        if (am == null) return;
        int mode = am.getRingerMode();
        try {
            nativeSetRinger(mode);
            Log.i(TAG, "A8 ringer " + mode);
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "A8 ringer: bridge has no nativeSetRinger", e);
        }
    }

    private void watchRinger() {
        if (ringerWatched || !clrHostReady) return;
        try {
            registerReceiver(ringerReceiver, new android.content.IntentFilter(android.media.AudioManager.RINGER_MODE_CHANGED_ACTION));
            ringerWatched = true;
        } catch (Throwable ignored) { }
        pushRinger();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (waylithCreated) toGame.send(() -> nativeTrimMemory(level));
    }

    // The game's pointer and keys: libglfw.so up to 1.7.5005, the engine's natives from 5013.
    // Positions are the game's buffer pixels.
    private static float wx, wy;          // the pointer, last position sent
    private static int wButtons;          // MotionEvent.BUTTON_* bits held
    private static int wMeta;             // KeyEvent.META_* of the modifier keys held

    /** The way of all of these to the game: calling in from here would hold the main thread while .NET cleans up. */
    private static final com.rimdroid.premium.InputLine toGame = new com.rimdroid.premium.InputLine(
            () -> android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY));

    static void inTouch(int action, float x, float y) {
        if (!waylithCreated) { glfwTouch(action, x, y); return; }
        wx = x; wy = y;
        int buttons = wButtons, meta = wMeta;
        long t = android.os.SystemClock.uptimeMillis();
        toGame.move(() -> nativePointer(buttons != 0 ? 2 : 5, 0, 3, x, y, buttons != 0 ? 1f : 0f, 0f, 0f, buttons, meta, t));
    }

    /** button: 0 left, 1 right, 2 middle. */
    static void inMouse(int button, int down, float x, float y) {
        if (!waylithCreated) { glfwMouse(button, down, x, y); return; }
        int bit = button == 0 ? 1 : button == 1 ? 2 : 4;
        wButtons = down != 0 ? wButtons | bit : wButtons & ~bit;
        wx = x; wy = y;
        int buttons = wButtons, meta = wMeta;
        long t = android.os.SystemClock.uptimeMillis();
        toGame.button(() -> nativePointer(down != 0 ? 0 : 1, 0, 3, x, y, buttons != 0 ? 1f : 0f, 0f, 0f, buttons, meta, t));
    }

    // What the mod reads beside the touches (libclrhost) keeps its place among them.
    private static void touchHold(int holding, float x, float y) {
        toGame.send(() -> { try { nativeSetTouchHold(holding, x, y); } catch (UnsatisfiedLinkError ignored) {} });
    }

    private static void fingerWay(int moved, float x, float y) {
        toGame.send(() -> { try { nativeSetFingerWay(moved, x, y); } catch (UnsatisfiedLinkError ignored) {} });
    }

    private static void pushAction(int action) {
        toGame.send(() -> { try { nativePushAction(action); } catch (UnsatisfiedLinkError ignored) {} });
    }

    static void inScroll(float dx, float dy) {
        if (!waylithCreated) { glfwScroll(dx, dy); return; }
        float x = wx, y = wy;
        int meta = wMeta;
        long t = android.os.SystemClock.uptimeMillis();
        toGame.send(() -> nativeScroll(x, y, dx, dy, meta, t));
    }

    /** A GLFW key code (ClrInput's tables), as before. */
    static void inKey(int glfwKey, int pressed, int codepoint) {
        if (!waylithCreated) { glfwKey(glfwKey, pressed, codepoint); return; }
        int kc = ClrInput.glfwToAndroid(glfwKey);
        if (kc == 0) return;
        int meta = ClrInput.metaOf(kc);
        if (meta != 0) wMeta = pressed != 0 ? wMeta | meta : wMeta & ~meta;
        int now = wMeta;
        long t = android.os.SystemClock.uptimeMillis();
        toGame.send(() -> nativeKey(pressed != 0, kc, 0, now, 0, t));
    }

    /** One typed character (the soft keyboard, the controls' text keys). */
    static void inChar(int codepoint) {
        if (!waylithCreated) { glfwChar(codepoint); return; }
        long t = android.os.SystemClock.uptimeMillis();
        int meta = wMeta;
        toGame.send(() -> {
            nativeKey(true, 0, 0, meta, codepoint, t);
            nativeKey(false, 0, 0, meta, 0, t);
        });
    }

    /** A physical key as Android reports it, straight to the engine; false before 1.7.5013 is up. */
    static boolean inAndroidKey(android.view.KeyEvent e) {
        if (!waylithCreated) return false;
        int a = e.getAction();
        if (a != android.view.KeyEvent.ACTION_DOWN && a != android.view.KeyEvent.ACTION_UP) return false;
        boolean down = a == android.view.KeyEvent.ACTION_DOWN;
        int uc = down ? e.getUnicodeChar(e.getMetaState()) : 0;
        int code = e.getKeyCode(), scan = e.getScanCode(), meta = e.getMetaState();   // Android uses the event again
        long t = e.getEventTime();
        toGame.send(() -> nativeKey(down, code, scan, meta, uc, t));
        return true;
    }

    private TextView text;
    private android.view.View logStrip;
    /** Opens the log strip after a long press in the top-left corner (see the surface's touch listener). */
    private final Runnable showLogStrip = () -> { if (logStrip != null) logStrip.setVisibility(android.view.View.VISIBLE); };
    private File logFile;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /** Runs the game until its process ends; it never comes back (a start that fails ends as a crash, too). */
    static native void runClr(String coreclrPath, String assemblyPath, String logFile,
                              String[] keys, String[] values, String[] args);

    // libglfw.so (glfw_android.c)
    static native void glfwSurface(android.view.Surface surface, int width, int height);
    static native void glfwTouch(int action, float x, float y);
    static native void glfwKey(int glfwKey, int pressed, int codepoint);
    static native void glfwScroll(float dx, float dy);
    /** A mouse button: 0 left, 1 right, 2 middle; down 1/0. */
    static native void glfwMouse(int button, int down, float x, float y);
    /** One typed Unicode character. */
    static native void glfwChar(int codepoint);
    static native void glfwClose();
    /** The display the game is told about (size in landscape, refresh rate in Hz). */
    static native void glfwDisplayMode(int width, int height, int refreshHz);
    /** Frames presented so far (counted at vkQueuePresentKHR by the libvulkan.so wrapper). */
    static native long frameCount();
    /** Gaps of over 100 ms between presents so far (libglfw.so, rd_frame_tick): visible stutters. */
    static native long stutterCount();
    /** libglfw: the frame budget for the phone's performance hints (ADPF), as frames a second. */
    static native void perfHintFps(int fps);
    static native void perfHintEfficient(boolean on);
    /** X9: start times of the last 64 stutters (out[i % 64] for stutter i); returns the count so far. */
    static native long stutterStarts(long[] out);
    /** Even frame pacing: out[0] 1 when the phone can time frames, -1 when not; frames timed, and those shown on the beat. */
    static native void pacing(long[] out);
    /** The busier of the game's and the drawing thread since the last call, in ns of the fastest core at its highest clock; -1 not known. */
    static native long frameWork();
    /** What the graphics driver refused so far (TestRun.Hands.refused); false when it can't be told. */
    static native boolean gpuErrors(int[] out);
    /**
     * What the game is placing (RimDroidClrHooks, polled each frame): bits 0-1 the mode (0 none, 1 a single
     * building or item with a hover preview, 2 a line/box drag: walls, conduits, floors, zones, 3 nothing,
     * with a window under the pointer); for mode 1
     * also bits 2-9 the map cell size in game pixels and bits 10-20 / 21-31 the cell under the pointer.
     */
    static native int placingMode();
    /** How many times the game has answered placingMode() so far, once a frame at most; -1 when nothing answers. */
    static native int placingAnswers();
    /** Where the game last moved the pointer itself (glfwSetCursorPos), in game pixels; false if it didn't. */
    static native boolean glfwTakeCursorWarp(float[] out);

    // In-game overlay, the same global setting as 1.5/1.6 (Settings → Frame rate).
    private ClrInput input;   // on-screen controls, soft and physical keyboard
    private com.rimdroid.input.GamepadHandler gamepad;   // a physical controller, as on 1.6
    private android.view.SurfaceView surface;
    private int bufferW, bufferH;   // the game's window in game pixels (the surface buffer)
    private TextView fpsText;
    private PerfOverlayView perfView;
    private PerfSampler perfSampler;
    private android.os.HandlerThread perfThread;
    private Handler perfHandler;
    private long fpsLastCount, fpsLastTimeMs;

    // Real-device results (D2): a frame-rate record of this session, kept whether or not the player
    // shares it (the launcher decides; nothing leaves the phone from here).
    private final com.rimdroid.premium.DeviceResults.Session session = new com.rimdroid.premium.DeviceResults.Session();
    private final com.rimdroid.premium.PlayedWith playedWith = new com.rimdroid.premium.PlayedWith();
    // The game's memory over time and what was going on last, on disk for a report (a crash too).
    private final com.rimdroid.premium.GameTrail trail = new com.rimdroid.premium.GameTrail(System.currentTimeMillis());
    private GameInstance sessionInstance;
    private int sessionTicks;
    private boolean workWanted;   // the phone picked the preset, and may move it (AutoPreset)
    private final long[] paceBuf = new long[3];
    private final Runnable sessionTick = new Runnable() {
        @Override public void run() {
            long frames = -1;
            long stutters = -1;
            try { frames = frameCount(); stutters = stutterCount(); } catch (UnsatisfiedLinkError ignored) {}
            int flags = safeModFlags();
            if ((flags & MOD_FLAG_INIT) != 0) com.rimdroid.premium.MobileUiUpdate.markStarted(ClrActivity.this);
            if ((flags & MOD_FLAG_START_DONE) != 0) com.rimdroid.premium.StartMark.set(ClrActivity.this);
            boolean counted = session.tick(frames, stutters, (flags & MOD_FLAG_IN_GAME) != 0 && hasWindowFocus(), ranAt);
            if (workWanted) {
                try { session.work(frameWork(), counted, ranAt, easeState == com.rimdroid.premium.PerfPreset.EASE_HOT); }
                catch (UnsatisfiedLinkError ignored) {}
            }
            ranAt = ranAtNow;
            playedWith.second(counted);
            Intent battery = lastBatteryIntent;
            if (battery != null) session.battery(battery.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0), counted);
            screensTick(counted);
            try { pacing(paceBuf); session.pacing(paceBuf[0], paceBuf[1], paceBuf[2], counted); } catch (UnsatisfiedLinkError ignored) {}
            loadTick(flags);
            perfTick(flags);
            frontTick(flags, frames);
            trailTick();
            keepScreenTick(flags);
            // Kept on disk once a minute too: quitting from the game's menu ends the process at once.
            if (++sessionTicks % 60 == 0) saveSession();
            if (testRun != null && (flags & MOD_FLAG_START_DONE) != 0) testRun.started();
            if (testRun != null && testRun.tick(frames, stutters, (flags & MOD_FLAG_IN_GAME) != 0, trailState[0], testHands)) {
                endTestRun();
                return;
            }
            if (testCover != null && testRun.inColony()) {
                testCover.tell(testRun);
                if (testStopAt >= 0 && testRun.length() - testRun.left() >= testStopAt) pressStop();
            }
            ui.postDelayed(this, 1000);
        }
    };

    // Rimverse Test only: a game that plays by itself for a few minutes (TestRun), then closes. Else null.
    private com.rimdroid.premium.TestRun testRun;
    private final com.rimdroid.premium.TestRun.Hands testHands = new com.rimdroid.premium.TestRun.Hands() {
        // The rail is 9% of the height in from the right edge, its speeds (pause to 3x) around the middle.
        @Override public void tapSpeed(int speed) {
            float y = speed == 1 ? 0.491f : speed == 2 ? 0.567f : 0.642f;
            finger(y, y, 0);
        }
        @Override public void tapLeft(float y) {
            float h = getWindow().getDecorView().getHeight(), x = cutLeft + 0.094f * h;
            long down = android.os.SystemClock.uptimeMillis();
            touch(android.view.MotionEvent.ACTION_DOWN, down, x, y * h);
            ui.postDelayed(() -> touch(android.view.MotionEvent.ACTION_UP, down, x, y * h), 80);
        }
        // Ends below 3x but above the Menu button, which would open under the finger.
        @Override public void slideToFastest() { finger(0.5f, 0.72f, 10); }

        /** One finger on the right rail, from one height (part of the screen's) to another in so many steps. */
        private void finger(float from, float to, int steps) {
            android.view.View v = getWindow().getDecorView();
            float h = v.getHeight(), x = v.getWidth() - cutRight - 0.094f * h;
            long down = android.os.SystemClock.uptimeMillis();
            touch(android.view.MotionEvent.ACTION_DOWN, down, x, from * h);
            for (int i = 1; i <= steps; i++) {
                float y = (from + (to - from) * i / steps) * h;
                ui.postDelayed(() -> touch(android.view.MotionEvent.ACTION_MOVE, down, x, y), 200 + 40L * i);
            }
            ui.postDelayed(() -> touch(android.view.MotionEvent.ACTION_UP, down, x, to * h), steps == 0 ? 80 : 500 + 40L * steps);
        }
        @Override public void slide(float right, float up, int ms, int landsAfter) {
            android.view.View v = getWindow().getDecorView();
            float h = v.getHeight(), x = v.getWidth() / 2f, y = h / 2f;
            long down = android.os.SystemClock.uptimeMillis();
            touch(android.view.MotionEvent.ACTION_DOWN, down, x, y);
            // As a phone tells it: a place every 8 ms or so, from the first moment on.
            for (int t = 8; t < ms && (right != 0 || up != 0); t += 8) {
                float part = t / (float) ms;
                ui.postDelayed(() -> touch(android.view.MotionEvent.ACTION_MOVE, down, x + right * h * part, y - up * h * part), t);
            }
            ui.postDelayed(() -> touch(android.view.MotionEvent.ACTION_UP, down, x + right * h, y - up * h), ms);
            if (landsAfter > 0) ui.postDelayed(() -> slide(0, 0, 600, 0), ms + landsAfter);
        }
        private void touch(int action, long down, float x, float y) {
            android.view.MotionEvent e = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, x, y, 0);
            e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            testFinger = true;
            try { dispatchTouchEvent(e); } finally { testFinger = false; }
            e.recycle();
        }
        @Override public void scroll(float dy) {
            inTouch(2, bufferW / 2f, bufferH / 2f);
            inScroll(0, dy);
        }
        @Override public void leave(int seconds, int mb) {
            startActivity(new Intent().setClassName(ClrActivity.this, "com.rimdroid.premium.TestAwayActivity")
                    .putExtra("seconds", seconds).putExtra("mb", mb));
        }
        @Override public int[] refused() {
            int[] no = new int[5];
            try { return gpuErrors(no) ? no : null; } catch (UnsatisfiedLinkError e) { return null; }
        }
        @Override public long work() {
            try { return frameWork(); } catch (UnsatisfiedLinkError e) { return -1; }
        }
        @Override public void look(java.util.function.Consumer<int[]> then) {
            if (!surface.getHolder().getSurface().isValid()) return;
            int w = com.rimdroid.premium.TestRun.LOOK_WIDTH, h = com.rimdroid.premium.TestRun.LOOK_HEIGHT;
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
            android.view.PixelCopy.request(surface, b, result -> {
                if (result == android.view.PixelCopy.SUCCESS) {
                    int[] pixels = new int[w * h];
                    b.getPixels(pixels, 0, w, 0, 0, w, h);
                    then.accept(pixels);
                } else Log.i(TAG, "no copy of the picture: " + result);
                b.recycle();
            }, ui);
        }
        @Override public void picture(java.io.File to) {
            if (bufferW <= 0 || bufferH <= 0 || !surface.getHolder().getSurface().isValid()) return;
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(bufferW, bufferH, android.graphics.Bitmap.Config.ARGB_8888);
            android.view.PixelCopy.request(surface, b, result -> new Thread(() -> {
                java.io.File dir = to.getParentFile();
                if (dir != null) dir.mkdirs();
                java.io.File part = new java.io.File(to.getPath() + ".part");   // the game may end while it is written
                try {
                    if (result == android.view.PixelCopy.SUCCESS) {
                        try (java.io.OutputStream o = new java.io.FileOutputStream(part)) { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o); }
                        java.nio.file.Files.move(part.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                    Log.i(TAG, "test picture " + to.getName() + ": " + b.getWidth() + "x" + b.getHeight() + ", result " + result);
                } catch (java.io.IOException e) {
                    Log.w(TAG, "test picture not written: " + e);
                }
                b.recycle();
            }, "rd-test-picture").start(), ui);
        }
    };

    private boolean testFinger;   // the touch that comes now is the test's own
    private com.rimdroid.premium.PhoneTestCover testCover;   // over the game during a phone test

    private int testStopAt = -1;

    /** Rimverse Test only: one tap on Stop, the way a player's finger comes. */
    private void pressStop() {
        testStopAt = -1;
        float[] at = testCover.stopAt();
        Log.i(TAG, "a finger on Stop at " + at[0] + ", " + at[1]);
        long down = android.os.SystemClock.uptimeMillis();
        for (int action : new int[] { android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP }) ui.postDelayed(() -> {
            android.view.MotionEvent e = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, at[0], at[1], 0);
            e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            dispatchTouchEvent(e);
            e.recycle();
        }, action == android.view.MotionEvent.ACTION_DOWN ? 0 : 80);
    }

    /** Ends a phone test early and closes the game; its result says why. */
    private void stopPhoneTest(String why) {
        if (testRun == null || !testRun.byPlayer() || testEnded) return;
        testRun.stop(why);
        endTestRun();
    }

    private boolean testEnded;

    private void endTestRun() {
        if (testEnded) return;
        testEnded = true;
        ui.removeCallbacks(sessionTick);
        boolean keep = !getIntent().getBooleanExtra(EXTRA_SEARCH, false);
        int[] info = colonyInfo();
        String input = playedWith.mostly();
        new Thread(() -> {
            if (keep) session.save(getApplicationContext(), sessionInstance, info, input);
            ui.post(() -> {
                finish();
                ui.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 1500);
            });
        }, "rd-test-end").start();
    }

    // X9 stutters by screen: the screen tags the mod sent (clrhost) and the stutters' start times (libglfw)
    // read since the last tick; the session record splits this second's stutters and time between them.
    private long screenTagsSeen = 0;
    private final long[] stutterStartsBuf = new long[64];
    private void screensTick(boolean counted) {
        if (!clrHostReady) return;
        String tags;
        long total;
        try {
            tags = nativeScreenTags(screenTagsSeen);
            total = stutterStarts(stutterStartsBuf);
        } catch (UnsatisfiedLinkError e) {
            return;
        }
        String[] lines = tags.split("\n");
        int n = lines.length - 1;
        long[] tagNs = new long[n];
        String[] tagNames = new String[n];
        int k = 0;
        for (int i = 1; i < lines.length; i++) {
            int sp = lines[i].indexOf(' ');
            if (sp <= 0) continue;
            try { tagNs[k] = Long.parseLong(lines[i].substring(0, sp)); } catch (NumberFormatException e) { continue; }
            tagNames[k++] = lines[i].substring(sp + 1);
        }
        try { screenTagsSeen = Long.parseLong(lines[0]); } catch (NumberFormatException ignored) { }
        long now = System.nanoTime();
        tagNs = java.util.Arrays.copyOf(tagNs, k);
        tagNames = java.util.Arrays.copyOf(tagNames, k);
        session.screens(now, tagNs, tagNames, total, stutterStartsBuf, counted);
        trail.screens(now, tagNs, tagNames);
        for (int i = 0; i < k; i++) loads.screen(tagNs[i], tagNames[i]);
        if (k > 0) front.screen(tagNames[k - 1]);
    }

    // How long the start took, and getting into the first colony, for the game's record.
    private final com.rimdroid.premium.LoadTimes loads = new com.rimdroid.premium.LoadTimes(System.nanoTime());

    private void loadTick(int flags) {
        boolean starting = loads.menuSec() == 0;   // and nobody left the game meanwhile
        if (!loads.tick((flags & MOD_FLAG_START_DONE) != 0, (flags & MOD_FLAG_IN_GAME) != 0, System.nanoTime())) return;
        if (starting && startCover != null) startCover.ready();
        Log.i(TAG, "load times: menu " + loads.menuSec() + " s, colony " + loads.colonySec() + " s");
        session.loadTimes(loads.menuSec(), loads.colonySec());
    }

    private final int[] trailColony = { -1, -1 }, trailState = { -2, -1 };

    private void trailTick() {
        if (clrHostReady) {
            try { nativeGetColonyInfo(trailColony); nativeGetGameState(trailState); }
            catch (UnsatisfiedLinkError ignored) {}
        }
        trail.state(trailState[0], trailState[1], trailColony[0], trailColony[1]);
        trail.saveIfDue(getApplicationContext());
    }

    private void saveSession() {
        if (getIntent().getBooleanExtra(EXTRA_SEARCH, false)) return;
        int[] info = colonyInfo();
        String input = playedWith.mostly();
        GameInstance gi = sessionInstance;
        android.content.Context app = getApplicationContext();
        new Thread(() -> session.save(app, gi, info, input), "rd-session").start();
    }

    /** What the mod said about the colony, -1 for what it has not: colonists, map size, day, animals, loose things, save KB, step time. */
    private static int[] colonyInfo() {
        int[] info = { -1, -1, -1, -1, -1, -1, -1 };
        if (clrHostReady) { try { nativeGetColonyInfo(info); } catch (UnsatisfiedLinkError ignored) {} }
        return info;
    }

    /**
     * Called to the front in the moment the game ended: Android makes this screen anew, with no game to show. Its
     * process has to go too: an empty one counts as a running game (InstanceShortcuts), so Play would only call it
     * again. Marked, or its end would be taken for that of the game before it.
     */
    private void endWithoutGame() {
        finish();
        markProcess(NO_GAME);
        ui.postDelayed(() -> { if (!started) System.exit(0); }, 300);   // a start may have come into this process meanwhile
    }

    private void markProcess(byte[] mark) {
        android.app.ActivityManager am = getSystemService(android.app.ActivityManager.class);
        if (am != null) am.setProcessStateSummary(mark);
    }

    private static final byte[] NO_GAME = {'n', 'o', ' ', 'g', 'a', 'm', 'e'};

    /** A process that only began when its game was over already. */
    public static boolean hadNoGame(android.app.ApplicationExitInfo end) {
        return java.util.Arrays.equals(NO_GAME, end.getProcessStateSummary());
    }

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        android.content.res.Configuration language = com.rimdroid.game.AppLanguage.over(base);   // below Android 13 only
        if (language != null) applyOverrideConfiguration(language);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!started && getIntent().getStringExtra(EXTRA_INSTANCE) == null) { endWithoutGame(); return; }
        current = this;
        com.rimdroid.premium.StartMark.clear(this);   // also when the game restarts itself after its mods changed
        com.rimdroid.premium.SteamPlay.follow(this);
        try {
            System.loadLibrary("clrhost");
            clrHostReady = true;
            leaveSave = new LeaveSave(this, ClrActivity::nativeSavePending);
            leaveSave.prepare();
        } catch (Throwable ignored) {}
        tellExtras();
        watchCalls();
        watchRinger();
        // The side buttons change the media volume here even while nothing plays yet (loading, back from
        // Home). Android picks by itself only while there is sound, else it may turn the ringtone.
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        // A second source for S7's focus bit, in case the engine's window takes the activity's callback.
        getWindow().getDecorView().getViewTreeObserver()
                .addOnWindowFocusChangeListener(has -> setCover(1, !has));
        android.view.WindowManager.LayoutParams wlp = getWindow().getAttributes();
        wlp.layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        // The turn from the launcher's portrait to the game's landscape cross-fades instead of
        // spinning the old picture round.
        wlp.rotationAnimation = android.view.WindowManager.LayoutParams.ROTATION_ANIMATION_CROSSFADE;
        getWindow().setAttributes(wlp);
        // Android 13 and 14 still keep the content out of the camera's strip by themselves (a black bar on
        // that side and a squeezed picture: Galaxy A15, moto g04). From 15 on this is the default.
        getWindow().setDecorFitsSystemWindows(false);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            backInvokedCallback = this::handleBackPress;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backInvokedCallback);
        }
        System.loadLibrary("glfw");
        String instanceName = getIntent().getStringExtra(EXTRA_INSTANCE);
        InstanceSettings settings = instanceName != null ? new InstanceSettings(instanceName) : null;
        dragPan = settings == null || settings.isDragPan();
        // Performance preset (Settings, or Android's game mode): frame rate, screen rate and
        // sharpness. Battery's when the battery is already low or the phone already hot and "Ease off
        // when low or hot" is on.
        perfPreset = com.rimdroid.premium.PerfPreset.effective(this);
        perfBase = com.rimdroid.premium.PerfPreset.plan(perfPreset);
        Log.i(TAG, "phone class " + com.rimdroid.premium.DeviceClass.name(com.rimdroid.premium.DeviceClass.get(this))
                + ", preset " + perfPreset + com.rimdroid.premium.PerfPreset.autoNote(this));
        workWanted = com.rimdroid.premium.PerfPreset.measuresWork() && !getIntent().getBooleanExtra(EXTRA_SEARCH, false);
        perfLow = easeOffAtStart() != com.rimdroid.premium.PerfPreset.EASE_NONE;
        com.rimdroid.premium.PerfPreset.Plan startPlan = perfLow
                ? com.rimdroid.premium.PerfPreset.plan(com.rimdroid.premium.PerfPreset.BATTERY) : perfBase;
        float refresh = useDisplayMode(startPlan);
        surface = new android.view.SurfaceView(this);
        // The instance's render size (Settings: render scale or a black-margin preset), as on the 1.6
        // native engine: the game draws into a smaller buffer that the compositor scales up; a preset
        // also gets its own shape, centred with black margins.
        android.graphics.Point real = new android.graphics.Point();
        getWindowManager().getDefaultDisplay().getRealSize(real);
        int sw = Math.max(real.x, real.y), sh = Math.min(real.x, real.y);
        int[] renderSize = settings != null ? com.rimdroid.game.NativeEngine.renderSize(this, settings) : null;
        float boxAspect = settings != null ? com.rimdroid.game.NativeEngine.boxAspect(settings) : 0f;
        int boxW = sw, boxH = sh;
        if (boxAspect > 0f) {
            boxW = Math.round(sh * boxAspect);
            if (boxW > sw) { boxW = sw; boxH = Math.round(sw / boxAspect); }
        }
        renderW = renderSize != null ? renderSize[0] : boxW;
        renderH = renderSize != null ? renderSize[1] : boxH;
        if (boxAspect <= 0f) {
            renderSize = com.rimdroid.premium.PerfPreset.scaleRenderSize(startPlan, renderSize, sw, sh);
            if (renderSize != null) { renderW = renderSize[0]; renderH = renderSize[1]; }
        }
        if (renderSize != null) surface.getHolder().setFixedSize(renderSize[0], renderSize[1]);
        Log.i(TAG, "drawn at " + renderW + "x" + renderH + " of " + sw + "x" + sh);
        surface.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            updateInputGeometry();
            pushSafeInsetsToNative();   // the view's size settles after the keyboard goes
        });
        surface.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
            @Override public void surfaceCreated(android.view.SurfaceHolder h) {}
            @Override public void surfaceChanged(android.view.SurfaceHolder h, int format, int w, int hh) {
                // The game's frames come at the display's fastest rate; say so for this surface too.
                if (android.os.Build.VERSION.SDK_INT >= 30 && refresh > 0) {
                    try { h.getSurface().setFrameRate(refresh, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT); }
                    catch (RuntimeException ignored) {}
                }
                bufferW = w; bufferH = hh;
                updateInputGeometry();
                pushSafeInsetsToNative();
                glfwSurface(h.getSurface(), w, hh);
                android.view.Surface now = h.getSurface();
                int turn = ++surfaceTurn;
                if (waylithCreated) leaving.returning(() -> {
                    nativeInsets(0, 0, 0, 0);   // changes nothing, but is back only once .NET is free: the surface may be gone by then
                    if (turn == surfaceTurn && now.isValid()) nativeSurfaceChanged(now, w, hh);
                });
                front.surface(true);
                tellFocus();
            }
            @Override public void surfaceDestroyed(android.view.SurfaceHolder h) {
                glfwSurface(null, 0, 0);
                front.surface(false);
                surfaceTurn++;
                tellFocus();
                if (waylithCreated) leaving.call("surface", engineWait(), () -> nativeSurfaceDestroyed());
            }
        });
        TouchInput touch = new TouchInput();
        android.view.ScaleGestureDetector pinch = new android.view.ScaleGestureDetector(this, touch);
        surface.setOnTouchListener((v, e) -> {
            // The log strip opens on a 2 s press in the top-left corner: a tap there opened it by
            // accident (the game's resource list sits there), and the open strip covered the corner,
            // so the same tap could never close it (player report, 2026-11-12). A tap on the strip
            // itself closes it.
            int action = e.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) lastTouchDownMs = android.os.SystemClock.uptimeMillis();
            if (action == android.view.MotionEvent.ACTION_DOWN && logStrip != null && e.getX() < 60 && e.getY() < 60)
                v.postDelayed(showLogStrip, 2000);
            else if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL
                    || (action == android.view.MotionEvent.ACTION_MOVE && (e.getX() > 120 || e.getY() > 120)))
                v.removeCallbacks(showLogStrip);
            if (touch.onMouse(e)) return true;
            pinch.onTouchEvent(e);
            touch.onTouch(e);
            return true;
        });
        // A mouse that moves with no button down and its wheel come as generic (hover/scroll) events.
        surface.setOnGenericMotionListener((v, e) -> touch.onMouse(e));
        text = new TextView(this);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(9);
        text.setTextColor(0xFFE0E0E0);
        int pad = (int) (6 * getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0x88000000);
        scroll.addView(text);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(pad * 4);
        scroll.setFillViewport(true);   // the text fills the strip, so a tap anywhere on it closes it
        text.setOnClickListener(x -> scroll.setVisibility(android.view.View.GONE));
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        if (boxAspect > 0f) root.addView(surface, new android.widget.FrameLayout.LayoutParams(boxW, boxH, android.view.Gravity.CENTER));
        else root.addView(surface);
        root.setBackgroundColor(0xFF000000);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.view.DisplayCutout cutout = insets.getDisplayCutout();
            cutLeft = cutout != null ? cutout.getSafeInsetLeft() : 0;
            cutTop = cutout != null ? cutout.getSafeInsetTop() : 0;
            cutRight = cutout != null ? cutout.getSafeInsetRight() : 0;
            cutBottom = cutout != null ? cutout.getSafeInsetBottom() : 0;
            cutRects[0].set(cutout != null ? cutout.getBoundingRectLeft() : new android.graphics.Rect());
            cutRects[1].set(cutout != null ? cutout.getBoundingRectTop() : new android.graphics.Rect());
            cutRects[2].set(cutout != null ? cutout.getBoundingRectRight() : new android.graphics.Rect());
            cutRects[3].set(cutout != null ? cutout.getBoundingRectBottom() : new android.graphics.Rect());
            imeShown = insets.isVisible(android.view.WindowInsets.Type.ime());
            if (view.getPaddingLeft() != 0 || view.getPaddingTop() != 0
                    || view.getPaddingRight() != 0 || view.getPaddingBottom() != 0) {
                view.setPadding(0, 0, 0, 0);
            }
            pushSafeInsetsToNative();
            return insets;
        });
        // On-screen controls above the picture (below the log strip and the FPS overlay); touches
        // they do not take fall through to the surface (TouchInput).
        input = new ClrInput(this, root, instanceName);
        // A physical controller drives the on-screen controls' cursor and keys, as on the 1.6 engines
        // (GamepadHandler); 1.7 had no gamepad at all. Sticks and triggers come as generic motion to
        // the focused view only, so the surface takes focus.
        gamepad = new com.rimdroid.input.GamepadHandler(this, input.controls, new com.rimdroid.input.GamepadHandler.Mod() {
            @Override public void act(int action) { try { nativePushAction(action); } catch (UnsatisfiedLinkError ignored) {} }
            @Override public boolean back() {
                if ((safeModFlags() & MOD_FLAG_BACK_HANDLER) == 0) return false;
                handleBackPress();
                return true;
            }
            @Override public boolean placing() { int m = placingMode() & 3; return m == 1 || m == 2; }
        });
        surface.setFocusable(true);
        surface.setFocusableInTouchMode(true);
        // No grey focus highlight over the picture after a hardware key press (the theme says so too).
        surface.setDefaultFocusHighlightEnabled(false);
        surface.requestFocus();
        root.addView(scroll, new android.widget.FrameLayout.LayoutParams(
                (int) (getResources().getDisplayMetrics().widthPixels * 0.45f), android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        root.requestApplyInsets();
        addOverlay(root);
        // A physical mouse: Android's own pointer hidden, the drawn cursor is the only one
        // (TouchInput.mouseTo moves it); it doubled up with the drawn one (Mali tester, 2026-10-16).
        android.view.PointerIcon noPointer =
                android.view.PointerIcon.getSystemIcon(this, android.view.PointerIcon.TYPE_NULL);
        root.setPointerIcon(noPointer);
        surface.setPointerIcon(noPointer);
        input.controls.setPointerIcon(noPointer);
        // A game: the screen stays on while it runs (it went dark mid-menu).
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // The log strip starts hidden (it covered the loading screen for 8 s; dotnet.log and the game's
        // own Logs/Player.log keep everything). A long press on the top-left corner shows it, e.g. on a
        // hang; a tap on it hides it.
        logStrip = scroll;
        scroll.setVisibility(android.view.View.GONE);
        getWindow().getDecorView().setSystemUiVisibility(android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);

        String name = getIntent().getStringExtra(EXTRA_INSTANCE);
        GameInstance gi = name != null ? new GameInstance(name) : null;
        if (gi == null) { finish(); return; }
        sessionInstance = gi;
        testRun = com.rimdroid.premium.TestRun.of(this, getIntent());
        String lab = com.rimdroid.premium.TestRun.env(getIntent(), "");   // empty in players' builds
        // RIMVERSE_TEST_COVER=0: the game in the open, to compare its speed. RIMVERSE_TEST_STOP=20: a finger on Stop after 20 seconds.
        if (testRun != null && testRun.byPlayer() && !"0".equals(com.rimdroid.premium.TestRun.word(lab, "RIMVERSE_TEST_COVER"))) {
            String stop = com.rimdroid.premium.TestRun.word(lab, "RIMVERSE_TEST_STOP");
            testStopAt = stop == null ? -1 : Integer.parseInt(stop);
            testCover = new com.rimdroid.premium.PhoneTestCover(this, () -> stopPhoneTest(com.rimdroid.premium.PhoneTest.TOUCH));
            testCover.setVisibility(android.view.View.INVISIBLE);   // until the start picture fades
            root.addView(testCover, new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        logFile = new File(gi.getGamePath(), "dotnet.log");
        text.setText("RimWorld 1.7 on .NET (experimental)\n" + gi.getGamePath() + "\n\n");
        if (started) { tail(); return; }
        started = true;
        markProcess(null);
        new Thread(() -> run(gi), "rd-clr").start();   // first: the game starts loading while the picture is put together
        addStartCover(root);
        if (testCover != null && startCover == null) testCover.setVisibility(android.view.View.VISIBLE);
        tail();
    }

    private void run(GameInstance gi) {
        try {
            System.loadLibrary("clrhost");
            // .NET's Android crypto goes through Java (JNI): its JNI_OnLoad must see the VM, which only
            // happens when Java loads it. Loaded by .NET alone it crashed on the first hash (null JavaVM).
            System.loadLibrary("System.Security.Cryptography.Native.Android");
            DotnetEngine.setGpuBc(getIntent().getIntExtra(DotnetEngine.EXTRA_GPU_BC, -1));
            List<String[]> props = DotnetEngine.propertiesFor(this, gi);
            String[] keys = new String[props.size()], values = new String[props.size()];
            for (int i = 0; i < props.size(); i++) { keys[i] = props.get(i)[0]; values[i] = props.get(i)[1]; }
            String coreclr = new File(getApplicationInfo().nativeLibraryDir, "libcoreclr.so").getAbsolutePath();
            // Canonical game path, like DotnetEngine.propertiesFor (the engine compares paths as strings).
            String gamePath = new File(gi.getGamePath()).getCanonicalPath();
            String assembly = new File(gamePath, "RimWorld.dll").getAbsolutePath();
            // The game keeps its saves and settings where Linux does, under $XDG_CONFIG_HOME
            // (~/.config): the instance folder, as for 1.6 (unity3d/Ludeon Studios/...). Unset, it
            // tried /data/.config.
            android.system.Os.setenv("HOME", gamePath, true);
            memoryFileStart(new File(gamePath));   // before the libraries that add to it
            android.system.Os.setenv("XDG_CONFIG_HOME", gamePath, true);
            android.system.Os.setenv("XDG_DATA_HOME", gamePath, true);
            android.system.Os.setenv("TMPDIR", getCacheDir().getCanonicalPath(), true);
            // The runtime leaves two clr-debug-pipe-* files per start in TMPDIR and never removes
            // them (218 after a few weeks). None belongs to a running game yet: clear them.
            File[] pipes = getCacheDir().listFiles((d, n) -> n.startsWith("clr-debug-pipe-"));
            if (pipes != null) for (File p : pipes) //noinspection ResultOfMethodCallIgnored
                p.delete();
            // .NET's write-xor-execute maps JIT code twice (memfd + two mappings). It is a hardening
            // feature the game gains nothing from, startup is a bit faster without it, and a kernel may
            // refuse it. (coreclr_initialize -> 0x8007054F on Xiaomi phones, report 1958, came back with
            // it off: very likely the CPU affinity, tools/dotnet-runtime/patches/0003.)
            android.system.Os.setenv("DOTNET_EnableWriteXorExecute", "0", true);
            // The phone class (HIGH, MID, LOW) for the mod: thinner glass corner slices on slower phones
            // (In-Game UI, MobileDisplay.DeviceClass). Before the runtime starts: .NET copies the
            // environment once at start.
            android.system.Os.setenv("RIMVERSE_DEVICE_CLASS",
                    com.rimdroid.premium.DeviceClass.name(com.rimdroid.premium.DeviceClass.get(this)).toUpperCase(java.util.Locale.ROOT), true);
            // A bigger first-generation GC budget (check-1219p, S25 Ultra, Dec 19): .NET picks a tiny one
            // here (from the CPU cache size Android reports), so starting a colony ran 10,987 gen0
            // collections in 30 s with 7.1 s of pauses; with 64 MB it was 44 and 1.6 s, start to colony
            // 26-29 s instead of 35-41 s, play hitches no worse. 32 MB on phones with less than 8 GB
            // (the size another .NET Android app settled on for cheap phones). The environment field
            // below can still override it (DOTNET_GCgen0size=0 brings back .NET's own choice).
            int ramGb = com.rimdroid.premium.DeviceResults.ramGb(this);
            android.system.Os.setenv("DOTNET_GCgen0size", ramGb > 0 && ramGb < 8 ? "0x2000000" : "0x4000000", true);
            // The fast version of busy code at once (check-1223r, S25 Ultra, Dec 23): .NET first compiles
            // a method quickly and badly, and makes the good version only after 100 ms in which no new
            // method was called. A game start calls 1,000 to 3,000 new ones every second, so all of it
            // ran in the bad version. Without the wait the good versions are made beside the loading, on
            // a core that has nothing to do: start to menu 10.7 s instead of 14.6 s. 100 calls instead of
            // 30 before that, so .NET still knows how the code is used. Both numbers are read as hex;
            // DOTNET_TC_CallCountingDelayMs=64 in the environment field brings the wait back.
            android.system.Os.setenv("DOTNET_TC_CallCountingDelayMs", "0", true);
            android.system.Os.setenv("DOTNET_TC_CallCountThreshold", "64", true);
            // The parsers the game writes for its XML files (some 760, "ParseAnd...") are used only while
            // loading: compiled quickly instead of with full optimization (tools/dotnet-runtime, patch 0005).
            android.system.Os.setenv("DOTNET_QuickDynamicMethods", "ParseAnd", true);
            // How often code runs is counted in the code itself. .NET 10 calls a function of its own for every count, so that many
            // threads can count without losing one; while loading, that was a 17th of the busiest thread's work. A few
            // lost counts don't matter: they only say which way is the usual one. =1 in the environment field brings it back.
            android.system.Os.setenv("DOTNET_JitScalableProfiling", "0", true);
            // Which small methods the mods change: our mod writes them down when loading is over, and the start hook keeps
            // .NET from building those into other code (tools/rimworld17/clrhooks/SmallMethods.cs). In the cache folder,
            // without it one start is a little longer. RIMVERSE_SMALL_METHODS=0 in the environment field turns it off.
            android.system.Os.setenv("RIMVERSE_SMALL_METHODS", new java.io.File(getCacheDir(), "small-methods.txt").getPath(), true);
            // Harmony gets ready while the engine starts, when the mods are the same as last time (EarlyHarmony.cs): its
            // file and the mod list of the last start are kept here, one note per folder with a mod list (a light start
            // has its own). 0 turns it off.
            android.system.Os.setenv("RIMVERSE_EARLY_HARMONY", new File(getCacheDir(), "early-harmony-"
                    + Integer.toHexString(gi.getConfigDataDir().getPath().hashCode()) + ".txt").getPath(), true);
            // Speedups the phone list turns off on this chip (X10). Before the environment field, which wins.
            com.rimdroid.premium.Tricks.applyOff(this);
            // .NET prepares the engine's code on a thread of its own, from a list of what the last start needed (FirstList.cs).
            // It has to be the folder our mod keeps its own lists in. 0 turns it off. Only here: applyOff clears what it knows.
            if (!com.rimdroid.premium.Tricks.isOff(this, com.rimdroid.premium.Tricks.FIRST_LIST))
                android.system.Os.setenv("RIMVERSE_FIRST_LIST", new File(gi.getConfigDataDir(), "CodeLists").getPath(), true);
            // "Try new speedups" (X10): every other game runs with the one on trial.
            // A light start (L19) or a test game of "Find the mod" (L17) is no usual game, so it is no turn.
            boolean search = getIntent().getBooleanExtra(EXTRA_SEARCH, false);
            if (!search && !getIntent().getBooleanExtra(EXTRA_LIGHT, false))
                session.trial(com.rimdroid.premium.SpeedupTrial.begin(this, gi.settings().getEnvVars()));
            // Runtime tuning tests without a build (weaker phones, Dec 19): the instance's environment
            // field's DOTNET_* entries (e.g. DOTNET_GCgen0size=0x4000000, DOTNET_TieredPGO=0) reach
            // the runtime, and RIMVERSE_* entries the startup hook (RIMVERSE_PREJIT=1, RIMVERSE_PROBE=0;
            // tools/rimworld17/clrhooks/PerfProbe.cs). Nothing else from that field is applied here.
            try {
                String raw = com.rimdroid.premium.TestRun.env(getIntent(), gi.settings().getEnvVars());
                if (raw != null) for (String token : raw.trim().split("\\s+")) {
                    int eq = token.indexOf('=');
                    boolean runtime = token.startsWith("DOTNET_") && eq > 7;
                    boolean hook = token.startsWith("RIMVERSE_") && eq > 9;
                    if (!runtime && !hook) continue;
                    android.system.Os.setenv(token.substring(0, eq), token.substring(eq + 1), true);
                    Log.i(TAG, "runtime setting " + token);
                }
            } catch (Exception e) {
                Log.w(TAG, "runtime settings from the environment field not applied: " + e);
            }
            com.rimdroid.premium.KeptProfile.apply(this);
            // Harmony's MonoMod drops a native helper into /tmp, which Android does not have
            // (mkstemp: permission denied, every patch failed); librdglibc swaps the helper there.
            File monomodDrop = new File(getCacheDir(), "monomod");
            if (!monomodDrop.isDirectory()) monomodDrop.mkdirs();
            android.system.Os.setenv("MONOMOD_HelperDropPath", monomodDrop.getCanonicalPath(), true);
            // The project's links (Website, Discord, Ko-fi) for the Mobile UI mod's menu: same list as
            // the launcher's Settings.
            String links = com.rimdroid.premium.CommunityLinks.writeForGame(this);
            if (links != null) android.system.Os.setenv(com.rimdroid.premium.CommunityLinks.ENV, links, true);
            // Whether the launcher syncs this game's saves with Steam Cloud ("1"/"0"): the game can't
            // reach Steam itself, so the Mobile UI menu only asks for the switch when it is off.
            android.system.Os.setenv("RIMVERSE_CLOUD_SYNC",
                    com.rimdroid.premium.CloudSync.isOn(this) ? "1" : "0", true);
            // A save to open at once, skipping the main menu (name without .rws); unset = the menu.
            String load = getIntent().getStringExtra(EXTRA_LOAD_SAVE);
            if (load != null) android.system.Os.setenv("RIMVERSE_LOAD", load, true);
            else android.system.Os.unsetenv("RIMVERSE_LOAD");
            boolean modsOk = load != null && getIntent().getBooleanExtra(EXTRA_LOAD_MODS_OK, false);
            boolean modsLater = load != null && !modsOk && getIntent().getBooleanExtra(EXTRA_LOAD_MODS_LATER, false);
            if (modsOk) android.system.Os.setenv("RIMVERSE_LOAD_MODS_OK", "1", true);
            else if (modsLater) android.system.Os.setenv("RIMVERSE_LOAD_MODS_OK",
                    com.rimdroid.premium.SavesGate.modsFile(this).getAbsolutePath(), true);
            else android.system.Os.unsetenv("RIMVERSE_LOAD_MODS_OK");
            if (load != null) Log.i(TAG, "opens a save by itself" + (modsOk ? ", its mods were just sorted out"
                    : modsLater ? ", its mods were just sorted out, looked at again once the cloud's saves are in" : ""));
            // The mod goes straight into a small test colony and never saves anything in it.
            if (search) android.system.Os.setenv("RIMVERSE_TEST_COLONY", "1", true);
            else android.system.Os.unsetenv("RIMVERSE_TEST_COLONY");
            // Seamless start: the same picture and title the app's cover shows, for the mod to keep up
            // until the menu (or the save) is ready, then cross-fade into the game.
            String startImage = getIntent().getStringExtra(EXTRA_START_IMAGE);
            String startTitle = getIntent().getStringExtra(EXTRA_START_TITLE);
            if (startImage != null) android.system.Os.setenv("RIMVERSE_START_IMAGE", startImage, true);
            else android.system.Os.unsetenv("RIMVERSE_START_IMAGE");
            if (startTitle != null) android.system.Os.setenv("RIMVERSE_START_TITLE", startTitle, true);
            else android.system.Os.unsetenv("RIMVERSE_START_TITLE");
            // Saves still coming down from Steam Cloud while the game starts: the mod waits for this
            // file to go before it first reads the saves folder (bridge 6).
            if (getIntent().getBooleanExtra(EXTRA_SAVES_GATE, false))
                android.system.Os.setenv("RIMVERSE_SAVES_GATE",
                        com.rimdroid.premium.SavesGate.file(this).getAbsolutePath(), true);
            else android.system.Os.unsetenv("RIMVERSE_SAVES_GATE");
            // Texture compression tier (Settings → Video), on this engine the smallest texture side
            // that libvulkan.so's shrink takes (see vulkan_wrapper.c): No = only the giants, the
            // 8192 atlas pages and such; Low = the 1024 sprites too; Ultra low = from 512.
            int tier = gi.settings().getTexTier();
            android.system.Os.setenv("RIMDROID_TEX_SHRINK", "1", true);
            // From 1.7.5041 the game stores its menu pictures (backgrounds, expansion icons, title) with
            // their full-size level alone; shrunk, they would lose it (black or jagged menus). Their sizes
            // stay whole (see vulkan_wrapper.c, keep_full). 1.7.5028 has full chains and keeps shrinking.
            String gameVersion = GameBuilds.installedVersion(new File(gamePath));
            if (gameVersion != null && GameBuilds.compare(gameVersion, "1.7.5041") >= 0)
                android.system.Os.setenv("RIMDROID_TEX_KEEP", "8000x5000,5333x3000,3840x2160,3000x3000,1032x146", true);
            else android.system.Os.unsetenv("RIMDROID_TEX_KEEP");
            // Text size (Settings, 120 % by default; libimgui.so, see imgui_brutal.h): at phone size the
            // game's text was too small to read; windows and boxes keep their size.
            android.system.Os.setenv("RIMDROID_TEXT_SCALE", String.valueOf(gi.settings().getTextScale() / 100f), true);
            // The phone's real screen for the mod's automatic UI size (inside the game Screen.dpi is
            // always 96 and the size is the render-scaled one).
            android.system.Os.setenv("RIMVERSE_DISPLAY", displaySpec(), true);
            android.system.Os.setenv("RIMDROID_TEX_SHRINK_MIN", tier == com.rimdroid.InstanceSettings.TEX_ULTRA ? "512"
                    : tier == com.rimdroid.InstanceSettings.TEX_LOW ? "1024" : "2048", true);
            // GPUs without BC textures: libvulkan.so re-encodes them to ETC2/EAC; DotnetEngine has
            // turned the engine's GPU encoder off for it (propertiesFor, above).
            if (DotnetEngine.bcConversion(gi)) android.system.Os.setenv("RIMDROID_BC_CONVERT", "1", true);
            com.rimdroid.game.GameLanguage.syncToGame(this, gi, gi.settings());
            DotnetEngine.defaultUiScale(gi, gi.settings(), renderW, renderH);
            // The 1.6 built-in mod is no use on 1.7 (see BuiltinControllerUiMod.install): off if on.
            com.rimdroid.BuiltinControllerUiMod.setActive(new File(gamePath), false);
            String safe = com.rimdroid.game.SafeStart.gameArgument(new File(gamePath));   // a safe start's own data folder
            Log.i(TAG, "runtime starts " + (android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis())
                    + " ms after the game's process");
            runClr(coreclr, assembly, logFile.getAbsolutePath(), keys, values,
                    safe != null ? new String[] { safe } : new String[0]);
        } catch (Throwable t) {
            // Not a black screen: the process ends as a crash, and the launcher shows its crash card.
            throw new IllegalStateException("The game could not start", t);
        }
    }

    /** The soft keyboard is up: the view may be resized or panned for it, so its size says nothing about the screen. */
    private boolean imeShown;

    /** The game's safe area: the display cutout only, never the keyboard. While the keyboard is up the last values stand. */
    private void pushSafeInsetsToNative() {
        if (!clrHostReady || imeShown) return;
        int vw = surface != null ? surface.getWidth() : 0;
        int vh = surface != null ? surface.getHeight() : 0;
        int l = cutLeft, t = cutTop, r = cutRight, b = cutBottom;
        if (vw > 0 && vh > 0 && bufferW > 0 && bufferH > 0) {
            l = Math.round(cutLeft * (float) bufferW / vw);
            t = Math.round(cutTop * (float) bufferH / vh);
            r = Math.round(cutRight * (float) bufferW / vw);
            b = Math.round(cutBottom * (float) bufferH / vh);
        }
        try { nativeSetSafeInsets(l, t, r, b); } catch (UnsatisfiedLinkError ignored) {}
        // The camera hole's own rect, so the game can keep its 12 dp from the notch itself, not
        // from the whole cut-off strip. Window pixels to buffer pixels, the same scale as above.
        int[] at = new int[2];
        if (surface != null) surface.getLocationInWindow(at);
        float sx = vw > 0 && bufferW > 0 ? (float) bufferW / vw : 1f;
        float sy = vh > 0 && bufferH > 0 ? (float) bufferH / vh : 1f;
        for (int side = 0; side < 4; side++) {
            android.graphics.Rect c = cutRects[side];
            int x = 0, y = 0, w = 0, h = 0;
            if (!c.isEmpty()) {
                x = Math.round((c.left - at[0]) * sx);
                y = Math.round((c.top - at[1]) * sy);
                w = Math.round(c.width() * sx);
                h = Math.round(c.height() * sy);
            }
            try { nativeSetCutoutRect(side, x, y, w, h); } catch (UnsatisfiedLinkError ignored) { return; }
        }
    }

    // Back button / edge swipe: routed to the mobile mod's 4-step close/deselect/pause chain when active,
    // or Escape as on a PC otherwise.
    @Override public void onBackPressed() { handleBackPress(); }

    // A physical keyboard (and the soft keyboard's key events): keys and the characters they type.
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        playedWith.key(e);
        if (e.getKeyCode() == android.view.KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == android.view.KeyEvent.ACTION_UP) handleBackPress();
            return true;
        }
        if (startCoverUp() || testCover != null) return !e.isSystem() || super.dispatchKeyEvent(e);   // the volume keys still work
        // A controller's buttons and D-pad go to the gamepad first: the keyboard path would take its
        // D-pad for arrow keys. Everything else is the keyboard's first, as on 1.6.
        if (gamepad != null && e.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD)
                && (android.view.KeyEvent.isGamepadButton(e.getKeyCode()) || isDpad(e.getKeyCode()))
                && gamepad.onKey(e)) return true;
        if (ClrInput.onKeyEvent(e)) return true;
        if (gamepad != null && gamepad.onKey(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    private static boolean isDpad(int code) {
        return code == android.view.KeyEvent.KEYCODE_DPAD_UP || code == android.view.KeyEvent.KEYCODE_DPAD_DOWN
                || code == android.view.KeyEvent.KEYCODE_DPAD_LEFT || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                || code == android.view.KeyEvent.KEYCODE_DPAD_CENTER;
    }

    // A controller's sticks and triggers (a mouse is the surface's own, TouchInput.onMouse).
    @Override public boolean onGenericMotionEvent(android.view.MotionEvent e) {
        if (gamepad != null && gamepad.onMotion(e)) return true;
        return super.onGenericMotionEvent(e);
    }

    // The on-screen controls hide while a controller is connected and come back when it goes, as on
    // 1.6; only on a change, so the manual hide toggle is left alone.
    private android.hardware.input.InputManager inputManager;
    private boolean lastPadConnected;
    private final android.hardware.input.InputManager.InputDeviceListener padListener =
            new android.hardware.input.InputManager.InputDeviceListener() {
                @Override public void onInputDeviceAdded(int id)   { devicesChanged(); }
                @Override public void onInputDeviceRemoved(int id) { devicesChanged(); }
                @Override public void onInputDeviceChanged(int id) { devicesChanged(); }
            };

    private void devicesChanged() {
        refreshGamepadControls();
        tellDevices();
    }

    private int devices = -1;

    /** What is attached, for the game's settings that need a mouse or a keyboard (rd_clr_get_input_devices). */
    private void tellDevices() {
        int now = com.rimdroid.input.AttachedDevices.now();
        if (now == devices || !clrHostReady) return;
        devices = now;
        try {
            nativeSetInputDevices(now);
            Log.i(TAG, "attached: " + now + " (1 mouse, 2 keyboard, 4 controller)");
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "attached: bridge has no nativeSetInputDevices", e);
        }
    }

    private void refreshGamepadControls() {
        boolean pad = com.rimdroid.input.GamepadHandler.hasConnectedGamepad();
        if (pad == lastPadConnected) return;
        lastPadConnected = pad;
        if (input != null) input.controls.setControlsHidden(pad);
    }

    private long shown;

    /** Shows what the runtime writes to dotnet.log, twice a second. */
    private void tail() {
        ui.postDelayed(() -> {
            if (isFinishing()) return;
            try (RandomAccessFile f = new RandomAccessFile(logFile, "r")) {
                long len = f.length();
                if (len > shown) {
                    f.seek(shown);
                    byte[] b = new byte[(int) Math.min(len - shown, 256 * 1024)];
                    f.readFully(b);
                    shown += b.length;
                    text.append(new String(b, java.nio.charset.StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) {}
            tail();
        }, 500);
    }

    private int renderW, renderH;   // the size the game renders at (for the UI scale default)

    /**
     * Where the game is on screen and how big its pixels are: the on-screen controls hand the game
     * game pixels, and the touches on the map go through the same scale (TouchInput).
     */
    private void updateInputGeometry() {
        if (input == null || surface == null || surface.getWidth() <= 0 || bufferW <= 0) return;
        input.controls.setRenderScale(bufferW / (float) surface.getWidth());
        input.controls.setGameRect(surface.getLeft(), surface.getTop(), surface.getWidth(), surface.getHeight());
    }

    /**
     * "widthPx,heightPx,xdpi,ydpi,densityDpi" of the whole screen in landscape, before the render
     * scale: xdpi/ydpi are the panel's physical ones, densityDpi Android's own (it follows the user's
     * Display size setting). Read by the mod (RIMVERSE_DISPLAY) for its automatic UI size.
     */
    private String displaySpec() {
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        boolean portrait = dm.widthPixels < dm.heightPixels;
        int w = portrait ? dm.heightPixels : dm.widthPixels, h = portrait ? dm.widthPixels : dm.heightPixels;
        float xdpi = portrait ? dm.ydpi : dm.xdpi, ydpi = portrait ? dm.xdpi : dm.ydpi;
        return String.format(java.util.Locale.ROOT, "%d,%d,%.1f,%.1f,%d", w, h, xdpi, ydpi, dm.densityDpi);
    }

    // ---- Performance presets (X4 + X2) and low battery (X5) ----
    private com.rimdroid.premium.PerfPreset.Plan perfBase;
    private String perfPreset;
    private boolean perfLow;
    private final com.rimdroid.premium.PerfPreset.EaseOff ease = new com.rimdroid.premium.PerfPreset.EaseOff();
    private int easeState, easeTold = -1;
    private android.view.Display.Mode[] perfModes;     // the screen's rates at its current resolution
    private int perfModeId = -1, perfTarget = Integer.MIN_VALUE;

    private int easeOffAtStart() {
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        int thermal = pm != null ? pm.getCurrentThermalStatus() : -1;
        Intent b = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return easeState = ease.update(-1, false, thermal, android.os.SystemClock.uptimeMillis());
        int level = b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
        int scale = b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1);
        int st = b.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
        boolean charging = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                || st == android.os.BatteryManager.BATTERY_STATUS_FULL;
        int pct = level >= 0 && scale > 0 ? Math.round(level * 100f / scale) : -1;
        return easeState = ease.update(pct, charging, thermal, android.os.SystemClock.uptimeMillis());
    }

    /** The fastest of the screen's rates the plan allows (any rate when it sets no limit). */
    private android.view.Display.Mode modeFor(com.rimdroid.premium.PerfPreset.Plan plan) {
        android.view.Display.Mode best = null, slowest = null;
        for (android.view.Display.Mode m : perfModes) {
            if (slowest == null || m.getRefreshRate() < slowest.getRefreshRate()) slowest = m;
            if (plan.maxHz > 0 && m.getRefreshRate() > plan.maxHz + 0.5f) continue;
            if (best == null || m.getRefreshRate() > best.getRefreshRate()) best = m;
        }
        return best != null ? best : slowest;
    }

    /** The screen's slowest rate, but not under 30 Hz: the paused game's menus still need to feel quick. */
    private android.view.Display.Mode slowestMode() {
        android.view.Display.Mode pick = null;
        for (android.view.Display.Mode m : perfModes) {
            if (m.getRefreshRate() < 29.5f) continue;
            if (pick == null || m.getRefreshRate() < pick.getRefreshRate()) pick = m;
        }
        return pick != null ? pick : modeFor(perfBase);
    }

    /** The plan's rate for the screen, or the middle step's own while the phone is about to get hot (HeatForecast.middle). */
    private android.view.Display.Mode playMode(com.rimdroid.premium.PerfPreset.Plan plan) {
        if (!perfLow && heatCap > com.rimdroid.premium.HeatForecast.WARM_FPS)
            for (android.view.Display.Mode m : perfModes) if (Math.round(m.getRefreshRate()) == heatCap) return m;
        return modeFor(plan);
    }

    /**
     * Picks the screen's rate for the plan (Android otherwise may keep a game at 60 on a 120 Hz screen,
     * or at 120 when 60 is asked for) and tells the game: RimWorld caps its frame rate at the refresh
     * rate it hears. Returns the screen's rate, 0 if unknown.
     */
    private float useDisplayMode(com.rimdroid.premium.PerfPreset.Plan plan) {
        android.view.Display display = getWindowManager().getDefaultDisplay();
        android.view.Display.Mode current = display.getMode();
        java.util.List<android.view.Display.Mode> same = new java.util.ArrayList<>();
        for (android.view.Display.Mode m : display.getSupportedModes())
            if (m.getPhysicalWidth() == current.getPhysicalWidth() && m.getPhysicalHeight() == current.getPhysicalHeight())
                same.add(m);
        if (same.isEmpty()) same.add(current);
        perfModes = same.toArray(new android.view.Display.Mode[0]);
        android.view.Display.Mode best = modeFor(plan);
        applyMode(best);
        int w = Math.max(best.getPhysicalWidth(), best.getPhysicalHeight());
        int h = Math.min(best.getPhysicalWidth(), best.getPhysicalHeight());
        int hz = Math.round(best.getRefreshRate());
        int told = plan.fps > 0 ? Math.min(plan.fps, hz) : hz;
        glfwDisplayMode(w, h, told);
        displayW = w; displayH = h; displayHz = told;
        perfTarget = plan.fps;
        try { nativeSetFrameTarget(plan.fps); } catch (UnsatisfiedLinkError ignored) {} tellPerfHint(plan.fps);
        setEasyGlass(plan.easyGlass);
        tellAnimatorScale();
        tellEaseOff();
        Log.i(TAG, "display mode " + w + "x" + h + " @ " + best.getRefreshRate() + " Hz (was " + current.getRefreshRate()
                + "), fps cap " + plan.fps + (perfLow ? " (easing off: " + easeState + ")" : ""));
        return best.getRefreshRate();
    }

    private void applyMode(android.view.Display.Mode m) {
        if (m == null || m.getModeId() == perfModeId) return;
        perfModeId = m.getModeId();
        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.preferredDisplayModeId = m.getModeId();
        getWindow().setAttributes(lp);
        if (android.os.Build.VERSION.SDK_INT >= 30 && surface != null) {
            android.view.Surface s = surface.getHolder().getSurface();
            if (s != null && s.isValid()) {
                try { s.setFrameRate(m.getRefreshRate(), android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT); }
                catch (RuntimeException ignored) {}
            }
        }
    }

    /**
     * Once a second while playing: Battery while the battery is low (with a one-time notice), the
     * screen's slowest rate while paused on Balanced, and back again. The mod reads the frame target
     * through the bridge (rd_clr_get_frame_target); the screen's rate changes here.
     */
    private boolean screenKeptOn = true;
    private Boolean sleepWhenPaused;

    /**
     * B10 (Lanney, Dec 18): a paused colony lets the screen dim and sleep after the phone's own timeout,
     * like any other app. The mod's paused bit (TickManager.Paused, any reason) clears the keep-on flag;
     * time running, the main menu, loading and older mods without the bit keep the screen on as before.
     * Leaving the app when it sleeps saves and pauses as usual (S2).
     */
    private void keepScreenTick(int flags) {
        if (sleepWhenPaused == null) sleepWhenPaused = com.rimdroid.premium.PerfPreset.sleepWhenPaused();
        boolean keep = !(sleepWhenPaused && (flags & MOD_FLAG_IN_GAME) != 0 && (flags & MOD_FLAG_PAUSED) != 0);
        if (keep == screenKeptOn) return;
        screenKeptOn = keep;
        if (keep) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void perfTick(int flags) {
        memoryLog();
        if (perfBase == null || perfModes == null) return;
        // B8: Game Booster / Game Dashboard may have changed the mode while the game was in the background.
        String preset = com.rimdroid.premium.PerfPreset.effective(this);
        if (!preset.equals(perfPreset)) {
            perfPreset = preset;
            perfBase = com.rimdroid.premium.PerfPreset.plan(preset);
            Log.i(TAG, "preset now " + preset + " (game mode)");
        }
        int state = ease.update(lastPct, lastCharging == 1, lastThermal, android.os.SystemClock.uptimeMillis());
        if (state != easeState) {
            Log.i(TAG, "ease off: " + easeState + " -> " + state + " (battery " + lastPct + "%, charging "
                    + lastCharging + ", thermal " + lastThermal + ")");
            // A mod from before bridge 9 has no chip of its own: a plain note instead, on the way in only.
            if (state != com.rimdroid.premium.PerfPreset.EASE_NONE && modBridgeVersion() < 9)
                android.widget.Toast.makeText(this, state == com.rimdroid.premium.PerfPreset.EASE_HOT
                        ? R.string.pd_perf_hot_toast : R.string.pd_perf_low_toast, android.widget.Toast.LENGTH_LONG).show();
            easeState = state;
        }
        tellEaseOff();
        boolean low = state != com.rimdroid.premium.PerfPreset.EASE_NONE;
        perfLow = low;
        com.rimdroid.premium.PerfPreset.Plan plan = low
                ? com.rimdroid.premium.PerfPreset.plan(com.rimdroid.premium.PerfPreset.BATTERY) : perfBase;
        boolean touching = android.os.SystemClock.uptimeMillis() - lastTouchMs < PERF_TOUCH_FAST_MS;
        boolean slow = plan.slowWhenPaused && !touching
                && (flags & MOD_FLAG_PAUSED) != 0 && (flags & MOD_FLAG_IN_GAME) != 0;
        if (!slow && !low) heatTick(plan);
        android.view.Display.Mode mode = slow ? slowestMode() : playMode(plan);
        applyMode(mode);
        int target = slow ? Math.round(mode.getRefreshRate()) : plan.fps;
        ranAtNow = com.rimdroid.premium.PerfPreset.ranAt(slow, low, target, perfBase.fps);
        if (ranAtNow != com.rimdroid.premium.DeviceResults.Session.OWN) ranAt = ranAtNow;
        if (slow != perfEfficient) {
            perfEfficient = slow;
            try { perfHintEfficient(slow); } catch (UnsatisfiedLinkError ignored) {}
        }
        if (!slow) target = frameTarget(plan);
        setEasyGlass(plan.easyGlass);
        tellAnimatorScale();
        if (target != perfTarget) {
            perfTarget = target;
            try { nativeSetFrameTarget(target); } catch (UnsatisfiedLinkError ignored) {} tellPerfHint(target);
        }
    }

    // Heat forecast (2026-12-21): Android's thermal headroom forecast (PowerManager; 1.0 = the phone starts
    // throttling hard) read every 10 s. When the phone is about to reach MODERATE, where "Ease off when hot"
    // would go all the way to Battery and the system would cut the clocks, frames above 60 are dropped in
    // steps (Smooth on a 90-120 Hz screen only), so that it cools before. When that is: premium/HeatForecast.
    // Never below 60 (Lanney: the fps a preset promises never drops further than that).
    // Off with "Ease off when low or hot" off, or RIMVERSE_HEAT_FORECAST=0 in the instance's env ("steps" = a test).
    private boolean perfEfficient;
    // DeviceResults.Session's OWN, EASED or PAUSED: now, and for the second being counted (a part of it is enough).
    private int ranAtNow, ranAt;

    // Memory (2026-12-21): Android 17 gives each app a memory budget by the phone's RAM (Pixel first, other
    // makers through 2027). Past it the app's memory is pushed to zRAM, which stutters, and then the app is
    // killed (exit REASON_OTHER, "MemoryLimiter:AnonSwap"; ReportSummary.isMemoryLimit). Twice a minute the
    // game's resident memory, its peak and how much of it sits in swap are logged ("memory:"), so a report or
    // a test run shows how close a colony gets. Tag RimDroid/Clr.
    private long memoryLogMs, trailMemoryMs;

    private void memoryLog() {
        long now = android.os.SystemClock.uptimeMillis();
        if (memoryLogMs != 0 && now - memoryLogMs < 30_000) return;
        memoryLogMs = now;
        long rss = -1, peak = -1, swap = -1, own = -1, files = -1, shared = -1;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/self/status"))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("VmRSS:")) rss = kb(line);
                else if (line.startsWith("VmHWM:")) peak = kb(line);
                else if (line.startsWith("VmSwap:")) swap = kb(line);
                else if (line.startsWith("RssAnon:")) own = kb(line);
                else if (line.startsWith("RssFile:")) files = kb(line);
                else if (line.startsWith("RssShmem:")) shared = kb(line);
            }
        } catch (java.io.IOException | RuntimeException e) { return; }
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        try { ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi); }
        catch (RuntimeException ignored) {}
        if (trailMemoryMs == 0 || now - trailMemoryMs >= 59_000) {   // the trail keeps one point a minute
            trailMemoryMs = now;
            trail.memory((int) (rss / 1024), (int) (mi.availMem >> 20));
        }
        String line = "memory: rss " + (rss / 1024) + " MB, peak " + (peak / 1024) + " MB, swap " + (swap / 1024)
                + " MB; phone free " + (mi.availMem >> 20) + " of " + (mi.totalMem >> 20) + " MB, low under "
                + (mi.threshold >> 20) + " MB" + (mi.lowMemory ? " (LOW)" : "") + phoneSwap() + launcherState()
                // What rss is made of. A Galaxy A34 stood at 2,234 MB in the menu, 1 GB more than its mods, .NET and
                // pictures added up to (Dec 28 2026), and nothing in its log said which kind that was.
                + (own < 0 ? "" : "; rss is own " + (own / 1024) + ", files " + (files / 1024) + ", shared " + (shared / 1024) + " MB");
        Log.i(TAG, line);
        memoryFileLine(line);
        // Rimverse Test only: once a minute also what that memory is made of. On a thread of its own, it takes a while.
        if (BuildConfig.TEST_APP && (memoryMaps++ & 1) == 1) {
            Thread t = new Thread(() -> {
                String map = com.rimdroid.premium.MemoryMap.read();
                if (map == null) return;
                Log.i(TAG, map);
                memoryFileLine(map);
            }, "memory map");
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        }
    }

    private int memoryMaps;

    // Some makers' memory managers end the largest app when the phone's swap runs low, with RAM still free
    // (three such kills on a nubia NX711J, Dec 22 2026, are a possible case). So the line also says how much swap
    // the phone has left and, where Android lets an app read it, how long the last minute stood still for memory.
    private boolean pressureReadable = true;   // asked once: a phone that says no writes a line to logcat each time

    private String phoneSwap() {
        long total = -1, free = -1;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/meminfo"))) {
            for (String line; (line = r.readLine()) != null && (total < 0 || free < 0); ) {
                if (line.startsWith("SwapTotal:")) total = kb(line);
                else if (line.startsWith("SwapFree:")) free = kb(line);
            }
        } catch (java.io.IOException | RuntimeException ignored) {}
        String s = total < 0 || free < 0 ? "" : ", swap free " + (free / 1024) + " of " + (total / 1024) + " MB";
        if (!pressureReadable) return s;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/pressure/memory"))) {
            for (String line; (line = r.readLine()) != null; ) {   // some avg10=0.00 avg60=0.00 avg300=0.00 total=0
                String[] p = line.split(" ");
                if (p.length > 2 && p[2].startsWith("avg60=")) s += ", stalls " + p[0] + " " + p[2].substring(6) + "%";
            }
        } catch (java.io.IOException | RuntimeException e) { pressureReadable = false; }
        return s;
    }

    /** Whether the launcher's process still runs: Android ends that one long before the game on screen. */
    private String launcherState() {
        try {
            java.util.List<android.app.ActivityManager.RunningAppProcessInfo> own =
                    ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getRunningAppProcesses();
            if (own == null) return "";
            for (android.app.ActivityManager.RunningAppProcessInfo p : own) if (getPackageName().equals(p.processName)) return "; launcher running";
            return "; launcher gone";
        } catch (RuntimeException e) { return ""; }
    }

    /**
     * memory.log in the instance: these lines and the libraries' own (cpp/memfile/rd_memfile.h), for the
     * bug report. A nubia NX711J kills the game at 4.95 GB and drops apps' lines from logcat, so its report
     * could not say what the memory was. One file per game, the last game's is memory.prev.log.
     */
    public static final String MEMORY_FILE = "memory.log", MEMORY_FILE_PREV = "memory.prev.log";
    private static final long MEMORY_FILE_MAX = 1 << 20;   // about ten hours; then only the end matters
    private volatile File memoryFile;

    private void memoryFileStart(File gamePath) {
        memoryFile = new File(gamePath, MEMORY_FILE);
        memoryFileTurn();
        memoryFileLine("start " + new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date())
                + ", " + BuildConfig.VERSION_NAME + ", " + android.os.Build.MODEL);
    }

    /** Moves the file aside and makes a new, empty one: the libraries only add to a file that is there. */
    private void memoryFileTurn() {
        File prev = new File(memoryFile.getParentFile(), MEMORY_FILE_PREV);
        if (memoryFile.isFile() && !memoryFile.renameTo(prev)) Log.w(TAG, "memory.log: could not keep the last one");
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(memoryFile)) { o.flush(); }
        catch (java.io.IOException e) { Log.w(TAG, "memory.log: " + e); }
    }

    private void memoryFileLine(String line) {
        if (memoryFile == null) return;
        if (memoryFile.length() > MEMORY_FILE_MAX) memoryFileTurn();
        String at = new java.text.SimpleDateFormat("HH:mm:ss ", java.util.Locale.US).format(new java.util.Date());
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(memoryFile, true)) {
            o.write((at + line + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.IOException ignored) {}
    }

    private static long kb(String line) {
        String[] p = line.trim().split("\\s+");
        return p.length >= 2 ? Long.parseLong(p[1]) : -1;
    }
    private static final long HEAT_READ_MS = 10_000;
    private long heatReadMs;
    private int heatCap;   // the most frames a second for now, 0 = no cap
    private boolean heatOffTold, heatTold;
    private long heatLogMs;
    private final com.rimdroid.premium.HeatForecast heat = new com.rimdroid.premium.HeatForecast();

    private void heatTick(com.rimdroid.premium.PerfPreset.Plan plan) {
        if (!com.rimdroid.premium.PerfPreset.easeOffSwitch()) { heatCap = heat.reset(); return; }
        long now = android.os.SystemClock.uptimeMillis();
        if (now - heatReadMs < HEAT_READ_MS) return;
        heatReadMs = now;
        // Asked every time: this runs before the instance's environment field is applied, too.
        String set = android.system.Os.getenv("RIMVERSE_HEAT_FORECAST");
        if ("0".equals(set)) {
            if (!heatOffTold) Log.i(TAG, "heat forecast off (RIMVERSE_HEAT_FORECAST=0)");
            heatOffTold = true;
            heatCap = heat.reset();
            return;
        }
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        float h = Float.NaN, moderate = Float.NaN;
        try { if (pm != null) h = pm.getThermalHeadroom(10); } catch (Throwable ignored) {}
        if (Float.isNaN(h)) return;   // not supported here, or asked too soon
        String lines = "not told";
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            try {
                java.util.Map<Integer, Float> all = pm.getThermalHeadroomThresholds();
                Float m = all.get(android.os.PowerManager.THERMAL_STATUS_MODERATE);
                if (m != null) moderate = m;
                lines = String.valueOf(all);
            } catch (Throwable ignored) {}     // the phone's maker left it out
        }
        float[] rates = new float[perfModes.length];
        for (int i = 0; i < rates.length; i++) rates[i] = perfModes[i].getRefreshRate();
        int screen = Math.round(modeFor(plan).getRefreshRate());
        int middle = com.rimdroid.premium.HeatForecast.middle(rates, plan.fps > 0 ? Math.min(plan.fps, screen) : screen);
        int was = heatCap;
        heatCap = heat.update(h, moderate, middle, now);
        // For a phone in a test run that stays cool: each step for a minute, one after the other.
        if ("steps".equals(set)) heatCap = new int[] {0, middle, com.rimdroid.premium.HeatForecast.WARM_FPS}[(int) (now / 60_000 % 3)];
        String says = String.format(java.util.Locale.ROOT, "headroom in 10 s %.2f, line %.2f%s", h,
                com.rimdroid.premium.HeatForecast.line(moderate), Float.isNaN(moderate) ? ", guessed" : "");
        if (!heatTold) {
            Log.i(TAG, "heat forecast: watching (" + says + "); the phone's lines " + lines
                    + "; the screen's rates " + java.util.Arrays.toString(rates) + ", middle step " + middle);
            heatTold = true;
            heatLogMs = now;
        }
        if (heatCap != was) Log.i(TAG, "heat forecast: " + (heatCap != 0 && (was == 0 || heatCap < was) ? "hot soon" : "cooler again")
                + " (" + says + "), " + (heatCap == 0 ? "no frames dropped" : "frames above " + heatCap + " dropped"));
        else if (now - heatLogMs >= 60_000) Log.i(TAG, "heat: " + says + ", state " + lastThermal
                + ", battery " + batteryWarmth() + ", " + (heatCap == 0 ? "no frames dropped" : "frames above " + heatCap + " dropped"));
        else return;
        heatLogMs = now;
    }

    /** The battery's own temperature for the log, "?" when the phone doesn't say. */
    private String batteryWarmth() {
        android.content.Intent b = null;
        try { b = registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)); }
        catch (RuntimeException ignored) {}
        int t = b == null ? 0 : b.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0);
        return t == 0 ? "?" : String.format(java.util.Locale.ROOT, "%.1f C", t / 10f);
    }

    // The frame budget for the performance hints: the cap, or the screen's rate when there is none.
    private void tellPerfHint(int fps) {
        try { perfHintFps(fps > 0 ? fps : displayHz > 0 ? displayHz : 60); } catch (UnsatisfiedLinkError ignored) {}
    }

    private int easyGlassTold = -1;

    /** Bridge 11: the Built in extras switched on (Mods page), read by the mod at start. */
    private void tellExtras() {
        int mask;
        try { mask = com.rimdroid.premium.BuiltInExtras.mask(); } catch (RuntimeException e) { return; }
        try { nativeSetExtras(mask); } catch (UnsatisfiedLinkError ignored) {}
        Log.i(TAG, "built-in extras 0x" + Integer.toHexString(mask));
    }

    /** X1 + X5 (bridge 9): why the game eases off, whether the switch is on, and the player's own preset. */
    private void tellEaseOff() {
        int v = (easeState & 3) | (com.rimdroid.premium.PerfPreset.easeOffSwitch() ? 4 : 0)
                | (com.rimdroid.premium.PerfPreset.index(perfPreset) << 8);
        if (v == easeTold) return;
        easeTold = v;
        try { nativeSetEaseOff(v); } catch (UnsatisfiedLinkError ignored) {}
    }

    /** X6: tells the mod (through the bridge) whether the Battery preset rests its glass. */
    private void setEasyGlass(boolean on) {
        int v = on ? 1 : 0;
        if (v == easyGlassTold) return;
        easyGlassTold = v;
        try { nativeSetLowPowerGlass(v); } catch (UnsatisfiedLinkError ignored) {}
        Log.i(TAG, "battery glass " + (on ? "on" : "off"));
    }

    private int animScaleTold = -2;

    /** F3: tells the mod (through the bridge) the phone's animation speed; 0 = animations removed. */
    private void tellAnimatorScale() {
        int v;
        try {
            float f = android.provider.Settings.Global.getFloat(getContentResolver(),
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            v = Math.max(0, Math.round(f * 100));
        } catch (RuntimeException e) {
            v = -1;
        }
        if (v == animScaleTold) return;
        animScaleTold = v;
        try { nativeSetAnimatorScale(v); } catch (UnsatisfiedLinkError ignored) {}
        Log.i(TAG, "animation scale " + v);
    }

    /** How long after the last touch the screen stays at full speed, even paused on Balanced. */
    private static final long PERF_TOUCH_FAST_MS = 2000;
    private long lastTouchMs;

    /**
     * A finger on the game: back to full speed at once (the once-a-second tick may have dropped the
     * screen to its slowest rate while paused, which made one-finger panning choppy, 2026-12-11).
     */
    private void perfTouch() {
        lastTouchMs = android.os.SystemClock.uptimeMillis();
        if (perfBase == null || perfModes == null) return;
        com.rimdroid.premium.PerfPreset.Plan plan = perfLow
                ? com.rimdroid.premium.PerfPreset.plan(com.rimdroid.premium.PerfPreset.BATTERY) : perfBase;
        applyMode(playMode(plan));
        int target = frameTarget(plan);
        if (perfTarget != target) {
            perfTarget = target;
            try { nativeSetFrameTarget(target); } catch (UnsatisfiedLinkError ignored) {} tellPerfHint(target);
        }
    }

    /**
     * A plan's frames, fewer while the phone is about to get hot. The once-a-second tick and a touch both ask here: a touch
     * that forgot the heat let every slide start at 120 and drop to 60 within its first second.
     */
    private int frameTarget(com.rimdroid.premium.PerfPreset.Plan plan) {
        return com.rimdroid.premium.HeatForecast.frames(plan.fps, perfLow ? 0 : heatCap);
    }

    // ---- Seamless start (L1) ----
    private com.rimdroid.premium.StartCover startCover;

    /**
     * One calm picture from the tap on Play until the main menu has drawn (StartCover): the art,
     * the colony's name, the step and a bar that only moves forward, then a short fade.
     */
    /** The mod's bridge version (1 when it hasn't said, or the host isn't up). */
    private static int modBridgeVersion() {
        if (!clrHostReady) return 1;
        try { return nativeGetModBridgeVersion(); } catch (UnsatisfiedLinkError e) { return 1; }
    }

    /**
     * The start's picture hides the game: a key, a stick or a mouse wheel now would do something nobody sees
     * (touches: the picture takes them itself).
     */
    private boolean startCoverUp() { return startCover != null && startCover.up(); }

    @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
        playedWith.motion(e);
        return startCoverUp() || testCover != null || super.dispatchGenericMotionEvent(e);
    }

    private void addStartCover(android.widget.FrameLayout root) {
        if (!getIntent().getBooleanExtra(EXTRA_SEAMLESS, false) || startCover != null) return;
        startCover = com.rimdroid.premium.StartCover.show(this, root, new com.rimdroid.premium.StartCover.Source() {
            @Override public int flags() { return safeModFlags(); }
            @Override public int bridge() { return modBridgeVersion(); }
            @Override public void leaving() { if (testCover != null) testCover.setVisibility(android.view.View.VISIBLE); }
        }, sessionInstance);
    }

    private void addOverlay(android.widget.FrameLayout root) {
        LauncherPreferences prefs = LauncherPreferences.getSingleton();
        int hud = prefs != null ? prefs.getHudMode() : LauncherPreferences.HUD_OFF;
        float dp = getResources().getDisplayMetrics().density;
        if (hud == LauncherPreferences.HUD_FPS) {
            // The classic green "FPS: XX", top-left, moved right by its own width like on 1.6.
            fpsText = new TextView(this);
            fpsText.setText("FPS: --");
            fpsText.setTextColor(0xFF00FF66);
            fpsText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
            fpsText.setShadowLayer(4f, 0f, 0f, 0xFF000000);
            int m = Math.round(8 * dp);
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            lp.setMargins(m, m, 0, 0);
            root.addView(fpsText, lp);
            fpsText.post(() -> {
                android.widget.FrameLayout.LayoutParams l = (android.widget.FrameLayout.LayoutParams) fpsText.getLayoutParams();
                l.leftMargin = m + fpsText.getWidth();
                fpsText.setLayoutParams(l);
            });
        } else if (hud == LauncherPreferences.HUD_FULL) {
            // The full bar, top-centre; 1.7 draws with Vulkan directly.
            perfView = new PerfOverlayView(this, "VK");
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
            lp.setMargins(0, Math.round(4 * dp), 0, 0);
            root.addView(perfView, lp);
            perfSampler = new PerfSampler(this);
            perfThread = new android.os.HandlerThread("PerfOverlay");
            perfThread.start();
            perfHandler = new Handler(perfThread.getLooper());
        }
    }

    private final Runnable fpsTextTick = new Runnable() {
        @Override public void run() {
            if (fpsText == null) return;
            long now = android.os.SystemClock.elapsedRealtime(), count = frameCount();
            if (fpsLastTimeMs != 0 && now > fpsLastTimeMs)
                fpsText.setText("FPS: " + Math.round((count - fpsLastCount) * 1000.0 / (now - fpsLastTimeMs)));
            fpsLastCount = count;
            fpsLastTimeMs = now;
            ui.postDelayed(this, 1000);
        }
    };

    private final Runnable perfTick = new Runnable() {
        @Override public void run() {
            if (perfView == null || perfSampler == null || perfHandler == null) return;
            final PerfSampler.Stats stats = perfSampler.sample(frameCount());
            ui.post(() -> { if (perfView != null) perfView.setStats(stats); });
            perfHandler.postDelayed(this, 1000);
        }
    };

    /**
     * When the game moves the pointer itself (a mod calling glfwSetCursorPos, as on desktop), the drawn
     * cursor follows on the next frame, so the stick and the next tap carry on from there.
     */
    private final float[] cursorWarpPos = new float[2];
    private final android.view.Choreographer.FrameCallback cursorWarp = new android.view.Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            if (input != null && glfwTakeCursorWarp(cursorWarpPos)) input.controls.setCursorFromGame(cursorWarpPos[0], cursorWarpPos[1]);
            android.view.Choreographer.getInstance().postFrameCallback(this);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        leaving.back();
        if (waylithCreated) leaving.returning(() -> nativeLifecycle(1));
        front.resumed(true);
        tellFocus();
        if (fpsText != null) { fpsLastTimeMs = 0; ui.removeCallbacks(fpsTextTick); ui.postDelayed(fpsTextTick, 1000); }
        if (perfHandler != null) { perfHandler.removeCallbacks(perfTick); perfHandler.post(perfTick); }
        if (gamepad != null) gamepad.start();
        android.view.Choreographer.getInstance().postFrameCallback(cursorWarp);
        if (surface != null) surface.requestFocus();
        textFieldShown = false;   // a field still focused on return shows the keyboard again
        ui.removeCallbacks(textFieldWatch);
        ui.post(textFieldWatch);
        inputManager = (android.hardware.input.InputManager) getSystemService(INPUT_SERVICE);
        if (inputManager != null) inputManager.registerInputDeviceListener(padListener, null);
        devicesChanged();
        startBatteryWatch();
        ui.removeCallbacks(sessionTick);
        ui.post(sessionTick);
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
        // Our own part first: if Android closes the game during the save, it still counts as left.
        if (gamepad != null) gamepad.stop();
        android.view.Choreographer.getInstance().removeFrameCallback(cursorWarp);
        if (inputManager != null) inputManager.unregisterInputDeviceListener(padListener);
        if (input != null) input.controls.resetAll();   // nothing stays held while away
        ui.removeCallbacks(fpsTextTick);
        ui.removeCallbacks(textFieldWatch);
        if (perfHandler != null) perfHandler.removeCallbacks(perfTick);
        stopBatteryWatch();
        ui.removeCallbacks(sessionTick);
        session.pause();
        trail.pause();
        front.resumed(false);
        trail.front(front.json(), front.news());
        trailTick();
        loads.paused();
        saveSession();

        int flags = safeModFlags();
        // The leave signal: the mod saves (background autosave) and/or pauses (resume paused); it skips what is off.
        if (waylithCreated && (flags & (MOD_FLAG_AUTOSAVE | MOD_FLAG_PAUSE_ON_LEAVE)) != 0 && (flags & MOD_FLAG_IN_GAME) != 0) {
            // A pop-up or split-screen window that lost focus runs no frames, so the save would wait
            // out its time and only happen on return. Let it run for the save, then unfocus again.
            boolean unfocused = focusTold != 1;
            if (unfocused) toGame.send(() -> nativeFocus(true));
            long t0 = leaving.now();
            try { nativeBeginPauseSave(leaving.share(ENGINE_WAIT_MS)); } catch (UnsatisfiedLinkError ignored) {}
            leaving.spent(t0);
            if (leaveSave != null) leaveSave.hold();
            if (unfocused) toGame.send(() -> nativeFocus(false));
        }
        toGame.settle(100);   // the last touch and the focus come before the pause
        if (waylithCreated) leaving.call("pause", engineWait(), () -> nativeLifecycle(2));
        tellFocus();
    }

    @Override protected void onDestroy() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && backInvokedCallback != null) {
            try { getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backInvokedCallback); }
            catch (Throwable ignored) {}
        }
        if (callListener != null) {
            android.media.AudioManager am = getSystemService(android.media.AudioManager.class);
            if (am != null) try { am.removeOnModeChangedListener(callListener); } catch (Throwable ignored) {}
            callListener = null;
        }
        if (ringerWatched) {
            try { unregisterReceiver(ringerReceiver); } catch (Throwable ignored) {}
            ringerWatched = false;
        }
        if (leaveSave != null) leaveSave.close();
        leaving.settle();   // a stop still under way must not come in after the end
        if (!toGame.settle(100)) toGame.drop();
        if (waylithCreated) nativeDestroy(isFinishing());
        if (current == this) current = null;
        super.onDestroy();
        if (perfThread != null) perfThread.quitSafely();
    }

    /**
     * One finger is the mouse. A tap is a left click; a finger held still is a right click (orders
     * menu). A finger that moves pans the map with the middle button held, as RimWorld does with a
     * mouse, so the map follows the finger one to one (Settings → "Drag the map to pan", on by
     * default; 1.7 had no finger panning at all, 2026-10-22); with that setting off it drags with
     * the left button held (box selection, sliders).
     * Two fingers pinch-zoom: RimWorld zooms with the mouse wheel, so the pinch turns into wheel
     * steps, with the cursor between the fingers; moving both fingers pans the map (middle button held
     * at their midpoint; from the Wishing-Qi fork, 2026-11-19). The left button goes down only once the
     * finger moves or lifts, so a second finger landing first makes a clean pinch with no click.
     * Building (from the same fork, on test): RimWorld places a single building on mouse down and shows
     * its ghost only while the pointer hovers with no button. So while one is selected (placingMode()
     * 1) a moving finger moves the ghost, and a tap on the ghost's cell places it; a tap elsewhere on
     * the map moves the ghost there; a tap on the screen's edges (menus, the gizmo bar) is a plain click.
     * Walls, conduits, floors and zones (placingMode() 2) drag with the left button even when "Drag the
     * map to pan" is on.
     * Touches act where the finger is, but the drawn cursor (the on-screen controls' stick and
     * trackpad) stays where it was, as on the other engines: players who aim with the stick lost the
     * pointer after every tap (1.6 native engine, 2026-10-13).
     */
    /** Settings → "Drag the map to pan" (on by default), as on the 1.6 engines. */
    private boolean dragPan = true;
    /** Two-finger pan on every engine (ClrActivity, GameActivity, NativeGameOverlay). */
    static final boolean TWO_FINGER_PAN = true;
    /**
     * RimWorld's Linux build moves the camera on a middle-button drag by how far the pointer went since
     * the previous frame, the frame the button goes down included (UnityGUIBugsFixer.EnsureFrameMouseDelta).
     * The pointer is still where the previous touch left it, so moving it to the finger and pressing in
     * the same frame made the map jump by that distance (2026-11-19). The pointer goes first, the middle
     * button a few frames later.
     */
    static final long PAN_PRESS_DELAY_MS = 50;
    /**
     * With "Drag the map with a finger to pan" a slide holds the middle button on the map and the left one
     * over a window, whose sliders take no other. Which of the two it is only the game knows, and only once
     * it has seen the pointer arrive: this long after the finger landed at the earliest, and never before
     * the game's second answer since then (TouchInput.gameSaw). A slow slide is past that already, a fast
     * one waits for the rest of it. It covers PAN_PRESS_DELAY_MS too: the pointer has been at the landing
     * spot all along.
     */
    static final long WINDOW_ANSWER_MS = 65;
    /**
     * What a finger does reaches the game a frame at a time. A press sent together with the pointer's way to the
     * finger is one frame for it: it looked for what lies under the press where the finger already was, and a drag
     * that began on a small thing did nothing about every second time (S25, 2026-12-23). So the pointer waits for
     * the game to have seen the press (TouchInput.gameSaw), whatever its frame rate, but no longer than this: a
     * game that is loading or saving says nothing.
     */
    static final long GAME_SAW_MAX_MS = 300;

    private final class TouchInput extends android.view.ScaleGestureDetector.SimpleOnScaleGestureListener {
        private static final long LONG_PRESS_MS = 350;   // as on the other engines
        private static final float STEP = 1.12f;   // pinch scale change per wheel step
        private boolean pending, pressed, gesture, rightClicked, radialHolding;
        // After the long-press buzz (no radial menu): lifting there right-clicks, dragging draws the
        // game's selection box with the left button.
        private boolean longHeld;
        private int dragButton;   // the button a moving finger holds: 2 middle (pan) or 0 left
        private float downX, downY, scaleAcc = 1f;
        // Two-finger pan & two-finger quick-tap pause
        private boolean twoPanning, twoTapMoved, twoTapFired;
        private float twoDownX, twoDownY, twoDownSpan, focusX, focusY;
        private long twoTapDownMs;
        // Building preview: the mode at the finger's landing, whether it is moving the ghost, and where
        // the ghost was left (view pixels, its map cell as placingMode() packs it, -1 for none).
        private int placeMode, previewCell = -1;
        private boolean hovering, hasPreview;
        private float previewX, previewY;
        // Whether the two-finger middle button really went down (it waits PAN_PRESS_DELAY_MS), and where
        // the dragging finger is now.
        private boolean twoDown, tapUpPending;
        private float lastX, lastY, pendingTapX, pendingTapY;
        private final Runnable pendingTapUp = () -> {
            if (!tapUpPending) return;
            tapUpPending = false;
            inMouse(0, 0, pendingTapX, pendingTapY);
        };
        // A slide of a finger that may pan: held back until the game has said whether a window lies under it
        // (WINDOW_ANSWER_MS), then pressed where the finger landed. A window's list measures from the frame
        // it sees the press in, and a drag begins on what lies under it there, so with the left button the
        // pointer stays for another 40 ms at least before it goes to the finger, panning on or off.
        // A flick whose finger is up by then is played back in four steps.
        private boolean heldBack, flicked, flickOnWindow;
        private int flickStep;
        private long downMs, followedMs;
        // What gameSaw counts from, and whether the mod still thinks the finger is down (a flick over before the
        // game's answer: told of the lift, the mod takes the pointer away, and the answer would be "no window").
        private int answersBefore;
        private long sawBy;
        private boolean liftUntold;
        // This touch has left the spot it landed on. The press waits there with the pointer, so the mod can't see
        // from them which way the finger goes, and a swipe up or down over a slider moved the slider instead of
        // the list (S25, 2026-12-24): it is told where the finger is.
        private boolean onItsWay;
        private final Runnable follow = () -> {
            if (!this.heldBack) return;
            if (!gameSaw()) { ui.postDelayed(this.follow, 8); return; }
            if (!this.flicked) {
                this.heldBack = false;
                this.followedMs = android.os.SystemClock.uptimeMillis();
                pointerTo(this.lastX, this.lastY);
                expectGame();
            } else if (this.flickStep < 4) {
                float part = ++this.flickStep / 4f;
                pointerTo(this.downX + (this.lastX - this.downX) * part, this.downY + (this.lastY - this.downY) * part);
                if (this.flickStep == 4) expectGame();   // the end of the way is seen before the button is up
                ui.postDelayed(this.follow, 16);
            } else {
                endFlick();
            }
        };
        private final Runnable decide = () -> {
            if (!this.heldBack) return;
            if (!gameSaw()) { ui.postDelayed(this.decide, 8); return; }
            int button = (placingMode() & 3) == 3 || this.flicked && this.flickOnWindow ? 0 : 2;
            tellLift();
            pressThenFollow(button);
        };
        private final Runnable delayedTwoPress = () -> {
            if (twoPanning && !twoDown) { inMouse(2, 1, gx(focusX), gy(focusY)); twoDown = true; }
        };
        private final Runnable longPress = () -> {
            if (!pending || gesture) return;
            pending = false;
            hasPreview = false; previewCell = -1;
            int flags = safeModFlags();
            if ((flags & MOD_FLAG_INIT) == 0 || (flags & MOD_FLAG_HAPTICS) != 0) {
                triggerHaptic(1);
            }
            if ((flags & MOD_FLAG_RADIAL_MENU) != 0) {
                radialHolding = true;
                touchHold(1, gx(downX), gy(downY));
                float rx = gx(downX), ry = gy(downY);
                inMouse(1, 1, rx, ry);
                ui.postDelayed(() -> inMouse(1, 0, rx, ry), 40);
            } else {
                // 2 tells the mod the long press has fired (it shows what is under the finger).
                longHeld = true;
                touchHold(2, gx(downX), gy(downY));
            }
        };

        /** The game's pointer to the finger; the drawn cursor stays. */
        private void pointerTo(float x, float y) { inTouch(2, gx(x), gy(y)); }

        // Touch positions are the surface's view pixels; the game's are its buffer's.
        private float gx(float x) { return surface.getWidth() > 0 && bufferW > 0 ? x * bufferW / surface.getWidth() : x; }
        private float gy(float y) { return surface.getHeight() > 0 && bufferH > 0 ? y * bufferH / surface.getHeight() : y; }

        private void pressLeft() { press(0); }

        private void flushPendingTapUp() {
            if (!tapUpPending) return;
            ui.removeCallbacks(pendingTapUp);
            tapUpPending = false;
            inMouse(0, 0, pendingTapX, pendingTapY);
        }

        private void tapClick(float x, float y) {
            flushPendingTapUp();
            pending = false;
            float tx = gx(x), ty = gy(y);
            pointerTo(x, y);
            inMouse(0, 1, tx, ty);
            pendingTapX = tx;
            pendingTapY = ty;
            tapUpPending = true;
            ui.postDelayed(pendingTapUp, 40);
        }

        private void press(int button) {
            pending = false;
            pressed = true;
            dragButton = button;
            lastX = downX; lastY = downY;
            pointerTo(downX, downY);
            inMouse(button, 1, gx(downX), gy(downY));
        }

        /** The button where the finger landed, then the pointer to the finger once the game has seen the press. */
        private void pressThenFollow(int button) {
            float x = lastX, y = lastY;
            press(button);
            lastX = x; lastY = y;
            heldBack = true;
            flickStep = 0;
            if (button == 0) { expectGame(); ui.postDelayed(follow, 40); } else follow.run();
        }

        /** From here on gameSaw waits for the game to take in what it was just sent. */
        private void expectGame() {
            try { answersBefore = placingAnswers(); } catch (UnsatisfiedLinkError e) { answersBefore = -1; }
            sawBy = android.os.SystemClock.uptimeMillis() + GAME_SAW_MAX_MS;
        }

        /**
         * Whether the game has run a frame with what it was sent before expectGame. It answers once a frame, while
         * it takes in the frame's input: the first answer may still be from before, the second one is not.
         */
        private boolean gameSaw() {
            if (answersBefore < 0 || android.os.SystemClock.uptimeMillis() >= sawBy) return true;
            return placingAnswers() - answersBefore >= 2;
        }

        /** The lift of a flick that was over before the game's answer, told once the answer is in. */
        private void tellLift() {
            if (!liftUntold) return;
            liftUntold = false;
            touchHold(0, gx(lastX), gy(lastY));
        }

        /** The finger is on its way, and here now: told before the press goes out. */
        private void fingerAt(float x, float y) {
            onItsWay = true;
            fingerWay(1, gx(x), gy(y));
        }

        /** The drag of a finger that may pan: its button once the game knows what lies under it. */
        private void pressOnceKnown() {
            pending = false;
            heldBack = true;
            long wait = downMs + WINDOW_ANSWER_MS - android.os.SystemClock.uptimeMillis();
            if (wait <= 0) decide.run(); else ui.postDelayed(decide, wait);
        }

        /** Lets go of the drag's button, if it went down at all. */
        private void release(float x, float y) {
            ui.removeCallbacks(decide);
            ui.removeCallbacks(follow);
            heldBack = false;
            if (pressed) inMouse(dragButton, 0, gx(x), gy(y));
            pressed = false;
        }

        /**
         * The finger is up. True when the game has not seen all of its drag yet: decide and follow finish it. One
         * not begun is played back, of one whose pointer has only just gone to the finger the game sees the end.
         */
        private boolean finishLater(float x, float y) {
            boolean unseen = pressed && !heldBack && followedMs >= downMs
                    && (android.os.SystemClock.uptimeMillis() - followedMs < 40 || !gameSaw());
            if (!heldBack && !unseen) return false;
            flicked = true;
            if (unseen) {
                heldBack = true;
                flickStep = 4;
                pointerTo(x, y);
                expectGame();
                ui.postDelayed(follow, 40);
            }
            // Asked here too: with the finger up the mod takes the pointer off the screen.
            flickOnWindow = (placingMode() & 3) == 3;
            lastX = x; lastY = y;
            fingerAt(x, y);
            return true;
        }

        /** Ends a flick whose finger is up already: now, or before the next touch begins. */
        private void endFlick() {
            tellLift();
            if (!flicked) return;
            flicked = false;
            release(lastX, lastY);
        }

        private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

        private void endTwoPan() {
            ui.removeCallbacks(delayedTwoPress);
            if (!twoPanning) return;
            if (twoDown) inMouse(2, 0, gx(focusX), gy(focusY));
            twoPanning = false;
            twoDown = false;
        }

        /** A tap on the screen's edges while placing: the menus and the gizmo bar, not the map. */
        private boolean isEdgeTap(float x, float y) {
            int w = surface.getWidth(), h = surface.getHeight();
            if (w <= 0 || h <= 0) return false;
            // The right rail (pause, speed, views) too: it used to only move the ghost (2026-12-12).
            return y >= h * 0.72f || x <= w * 0.32f || y <= h * 0.08f || x >= w * 0.90f;
        }

        /** One map cell in view pixels, from placingMode()'s packed cell size. */
        private float cellViewPx(int raw) {
            int gameCellPx = (raw >>> 2) & 0xFF;
            if (gameCellPx <= 0) return dp(16);
            return surface.getWidth() > 0 && bufferW > 0 ? gameCellPx * (float) surface.getWidth() / bufferW : gameCellPx;
        }

        /**
         * Whether a tap lands on the ghost, by where the finger left it on screen. Not by its map cell:
         * the cell was read 25 ms after the move, before a slow paused frame (about 15 fps) had seen the
         * pointer, so it was often the old one, and a 1x2 ghost's middle lies on the next cell; every
         * tap then only moved the ghost and nothing was ever placed (phone, 2026-12-12).
         */
        private boolean onGhost(int raw) {
            if (!hasPreview) return false;
            float d = (float) Math.hypot(downX - previewX, downY - previewY);
            float r = Math.max(cellViewPx(raw) * 1.15f, dp(28));
            boolean on = d <= r;
            Log.i(TAG, "placing tap " + (on ? "places" : "moves the ghost") + " (" + Math.round(d) + " px from it, limit " + Math.round(r) + ")");
            return on;
        }

        /** Remembers the ghost's cell; read again a frame later, once the game has seen the pointer move. */
        private void latchPreviewCell() {
            int raw = placingMode();
            if ((raw & 3) == 1) previewCell = raw >>> 10;
            ui.postDelayed(() -> {
                int r = placingMode();
                if (hasPreview && (r & 3) == 1) previewCell = r >>> 10;
            }, 25);
        }

        /**
         * A click at (x, y). With restorePreview, a single building still being placed afterwards (the
         * tap was on the Rotate gizmo, say) gets the pointer back over its ghost, so it stays visible.
         */
        private void click(float x, float y, boolean restorePreview) {
            pending = false;
            final float tx = gx(x), ty = gy(y), px = previewX, py = previewY;
            pointerTo(x, y);
            inMouse(0, 1, tx, ty);
            ui.postDelayed(() -> {
                inMouse(0, 0, tx, ty);
                if (restorePreview && (placingMode() & 3) == 1)
                    ui.postDelayed(() -> { if ((placingMode() & 3) == 1) pointerTo(px, py); }, 35);
            }, 50);
        }

        void onTouch(android.view.MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    flushPendingTapUp();
                    endFlick();
                    if (input != null) input.controls.setCursorVisible(false);
                    perfTouch();
                    gesture = false; pressed = false; rightClicked = false; radialHolding = false; longHeld = false;
                    pending = true; hovering = false;
                    twoPanning = false;
                    placeMode = placingMode() & 3;
                    if (placeMode != 1) { hasPreview = false; previewCell = -1; }
                    downX = x; downY = y;                     // the clicks carry the finger's position
                    onItsWay = false;
                    fingerWay(0, gx(x), gy(y));
                    downMs = android.os.SystemClock.uptimeMillis();
                    // Always move the game's pointer immediately on finger down so hover state updates
                    // before ACTION_UP (Waylith/ImGui widgets ignore clicks if hover + down + up share 1 frame).
                    if (placeMode != 1 || !isEdgeTap(x, y)) pointerTo(x, y);
                    expectGame();
                    // The mod sees a hold from the first touch (R2 hold-to-confirm), not only after the long press.
                    touchHold(1, gx(x), gy(y));
                    ui.postDelayed(longPress, LONG_PRESS_MS);
                    break;
                case android.view.MotionEvent.ACTION_POINTER_DOWN:
                    ui.removeCallbacks(longPress);
                    radialHolding = false;
                    longHeld = false;
                    // The ghost follows the pointer to the gesture's middle: forget where it was left.
                    hasPreview = false; previewCell = -1;
                    // A second finger is a gesture, not a hold.
                    touchHold(0, gx(x), gy(y));
                    pending = false;
                    release(x, y);
                    endTwoPan();
                    if (e.getPointerCount() >= 2) {
                        twoDownX = focusX = (e.getX(0) + e.getX(1)) * 0.5f;
                        twoDownY = focusY = (e.getY(0) + e.getY(1)) * 0.5f;
                        twoDownSpan = (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
                        if (e.getPointerCount() == 2) {
                            twoTapDownMs = android.os.SystemClock.uptimeMillis();
                            twoTapMoved = false;
                            twoTapFired = false;
                        } else {
                            twoTapMoved = true;
                        }
                    }
                    gesture = true;
                    scaleAcc = 1f;
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    lastTouchMs = android.os.SystemClock.uptimeMillis();
                    if (gesture) {
                        // Two fingers: once their midpoint moves, it drags the map with the middle button.
                        if (e.getPointerCount() < 2) break;
                        focusX = (e.getX(0) + e.getX(1)) * 0.5f;
                        focusY = (e.getY(0) + e.getY(1)) * 0.5f;
                        float curSpan = (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
                        if (!twoTapMoved && (Math.hypot(focusX - twoDownX, focusY - twoDownY) > dp(14)
                                || Math.abs(curSpan - twoDownSpan) > dp(18))) {
                            twoTapMoved = true;
                        }
                        if (TWO_FINGER_PAN && !twoPanning && Math.hypot(focusX - twoDownX, focusY - twoDownY) > dp(6)) {
                            pointerTo(focusX, focusY);
                            twoPanning = true;
                            twoDown = false;
                            ui.postDelayed(delayedTwoPress, PAN_PRESS_DELAY_MS);   // see PAN_PRESS_DELAY_MS
                        } else if (twoPanning) {
                            pointerTo(focusX, focusY);
                        }
                        break;
                    }
                    if (radialHolding) {
                        pointerTo(x, y);
                        touchHold(1, gx(x), gy(y));
                        break;
                    }
                    if (rightClicked) break;
                    if (onItsWay) fingerAt(x, y);
                    if (longHeld) {
                        // Dragging after the buzz: the left button from where the finger landed, so the
                        // game draws its selection box.
                        lastX = x; lastY = y;
                        if (!pressed && placeMode != 1 && Math.hypot(x - downX, y - downY) > dp(8)) {
                            fingerAt(x, y);
                            pressThenFollow(0);
                        }
                        if (pressed && !heldBack) pointerTo(x, y);
                        break;
                    }
                    if (placeMode == 1) {
                        // A single building: sliding moves its ghost, no button down.
                        if (pending && Math.hypot(x - downX, y - downY) > dp(6)) {
                            ui.removeCallbacks(longPress);
                            pending = false;
                            hovering = true;
                        }
                        if (hovering) {
                            previewX = x; previewY = y; hasPreview = true;
                            pointerTo(x, y);
                        }
                        break;
                    }
                    if (pending && Math.hypot(x - downX, y - downY) > dp(placeMode == 2 ? 6 : 12)) {
                        ui.removeCallbacks(longPress);
                        lastX = x; lastY = y;
                        fingerAt(x, y);
                        if (placeMode == 2) press(0); else if (dragPan) pressOnceKnown(); else pressThenFollow(0);
                    }
                    if (heldBack) { lastX = x; lastY = y; break; }   // the pointer stays where the finger landed
                    if (pressed) { lastX = x; lastY = y; pointerTo(x, y); }
                    break;
                case android.view.MotionEvent.ACTION_POINTER_UP:
                    if (gesture && e.getPointerCount() == 2 && !twoPanning && !twoTapMoved && !twoTapFired
                            && (android.os.SystemClock.uptimeMillis() - twoTapDownMs) <= 280) {
                        twoTapFired = true;
                        if ((safeModFlags() & (MOD_FLAG_INIT | MOD_FLAG_IN_GAME)) == (MOD_FLAG_INIT | MOD_FLAG_IN_GAME)) {
                            pushAction(ACTION_TWO_FINGER_PAUSE); triggerHaptic(0);
                        }
                    }
                    endTwoPan();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    ui.removeCallbacks(longPress);
                    if (radialHolding) {
                        radialHolding = false;
                        pointerTo(x, y);
                        touchHold(0, gx(x), gy(y));
                        pending = false; pressed = false; gesture = false; rightClicked = false;
                        placeMode = 0; hovering = false;
                        break;
                    }
                    lastTouchMs = android.os.SystemClock.uptimeMillis();
                    if (longHeld) {
                        longHeld = false;
                        if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP && finishLater(x, y)) {
                            // the game sees the box first
                        } else if (pressed) {
                            release(x, y);                    // the selection box ends here
                        } else if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                            // Lifted without dragging: the order menu opens now, where the finger was.
                            final float rx = gx(downX), ry = gy(downY);
                            pointerTo(downX, downY);
                            inMouse(1, 1, rx, ry);
                            ui.postDelayed(() -> inMouse(1, 0, rx, ry), 40);
                        }
                        touchHold(0, gx(x), gy(y));
                        endTwoPan();
                        pending = false; pressed &= flicked; gesture = false; rightClicked = false;
                        placeMode = 0; hovering = false;
                        break;
                    }
                    liftUntold = heldBack && !pressed && !gameSaw() && e.getActionMasked() == android.view.MotionEvent.ACTION_UP;
                    if (!liftUntold) touchHold(0, gx(x), gy(y));
                    if (!gesture && !rightClicked) {
                        if (hovering) {
                            latchPreviewCell();               // the ghost stays where the finger left it
                        } else if (pending && placeMode == 1) {
                            int raw = placingMode();
                            if (isEdgeTap(downX, downY)) {
                                click(downX, downY, hasPreview);
                            } else if (onGhost(raw)) {
                                hasPreview = false; previewCell = -1;
                                click(previewX, previewY, false);   // a tap on the ghost places it
                            } else {
                                pending = false;              // elsewhere on the map: the ghost moves there
                                previewX = downX; previewY = downY; hasPreview = true;
                                pointerTo(downX, downY);
                                latchPreviewCell();
                            }
                        } else if (pending) {
                            tapClick(downX, downY);           // hold 40ms so Waylith/ImGui widgets register click
                        }
                        if (e.getActionMasked() != android.view.MotionEvent.ACTION_UP || !finishLater(x, y)) release(x, y);
                    }
                    endTwoPan();
                    pending = false; pressed &= flicked; gesture = false; rightClicked = false;
                    placeMode = 0; hovering = false;
                    break;
            }
        }

        private int mouseButtons;   // MotionEvent.BUTTON_* the game was told are down

        /**
         * A physical mouse: the pointer follows it with no button down, the wheel zooms, and its
         * buttons are the game's buttons as they are, with none of the finger gestures (long press,
         * pinch). Only 1.6 had this; on 1.7 a mouse did nothing (Mali tester, 2026-10-16).
         * Returns false for anything that is not a mouse.
         */
        boolean onMouse(android.view.MotionEvent e) {
            if (!e.isFromSource(android.view.InputDevice.SOURCE_MOUSE)
                    || e.getToolType(0) != android.view.MotionEvent.TOOL_TYPE_MOUSE) return false;
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_SCROLL:
                    mouseTo(x, y);
                    float v = e.getAxisValue(android.view.MotionEvent.AXIS_VSCROLL);
                    float h = e.getAxisValue(android.view.MotionEvent.AXIS_HSCROLL);
                    if (v != 0 || h != 0) inScroll(h, v);
                    return true;
                case android.view.MotionEvent.ACTION_HOVER_ENTER:
                case android.view.MotionEvent.ACTION_HOVER_MOVE:
                case android.view.MotionEvent.ACTION_MOVE:
                    mouseTo(x, y);
                    break;
                case android.view.MotionEvent.ACTION_HOVER_EXIT:
                    return true;
            }
            // Buttons from the state, not the action: press and release events differ by device.
            int now = e.getButtonState();
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP
                    || e.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) now = 0;
            mouseButton(now, android.view.MotionEvent.BUTTON_PRIMARY, 0, x, y);
            mouseButton(now, android.view.MotionEvent.BUTTON_SECONDARY, 1, x, y);
            mouseButton(now, android.view.MotionEvent.BUTTON_TERTIARY, 2, x, y);
            return true;
        }

        /**
         * The drawn cursor (the on-screen controls') and the game's pointer to the mouse: one cursor
         * on screen, as on 1.6. The controls work in the root's pixels, the mouse in the surface's;
         * the game's pointer is set last from the surface position, the exact one.
         */
        private void mouseTo(float x, float y) {
            if (input != null) input.controls.moveCursorTo(x + surface.getLeft(), y + surface.getTop());
            pointerTo(x, y);
        }

        private void mouseButton(int now, int mask, int button, float x, float y) {
            boolean down = (now & mask) != 0;
            if (down == ((mouseButtons & mask) != 0)) return;
            mouseButtons = down ? mouseButtons | mask : mouseButtons & ~mask;
            mouseTo(x, y);
            inMouse(button, down ? 1 : 0, gx(x), gy(y));
        }

        @Override public boolean onScale(android.view.ScaleGestureDetector d) {
            if (!gesture) return true;
            scaleAcc *= d.getScaleFactor();
            pointerTo(d.getFocusX(), d.getFocusY());          // zoom where the fingers are
            while (scaleAcc >= STEP) { inScroll(0, 1); scaleAcc /= STEP; }     // spread: zoom in
            while (scaleAcc <= 1f / STEP) { inScroll(0, -1); scaleAcc *= STEP; } // pinch: zoom out
            return true;
        }
    }
}
