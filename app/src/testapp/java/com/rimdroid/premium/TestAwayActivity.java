package com.rimdroid.premium;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.WindowManager;
import android.widget.TextView;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Rimverse Test only: plays the other app a player opens in the middle of a game. It covers the game, takes
 * memory step by step in a process of its own, goes away again after a while, and the game is back in front
 * ({@link TestRun}).
 */
public final class TestAwayActivity extends Activity {
    private static final String TAG = "RimverseTest";
    private static final int STEP_MB = 25;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<ByteBuffer> held = new ArrayList<>();
    private int left;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        TextView t = new TextView(this);
        t.setTextSize(24);
        t.setPadding(60, 120, 60, 60);
        t.setText("Another app");
        setContentView(t);
        getWindow().getDecorView().setBackgroundColor(0xFF20303A);
        left = getIntent().getIntExtra("mb", 0);
        Log.i(TAG, "another app is open");
        ui.postDelayed(take, 1000);
        ui.postDelayed(() -> {
            Log.i(TAG, "the other app closes");
            finish();
        }, getIntent().getIntExtra("seconds", 30) * 1000L);
    }

    // 25 MB four times a second, about as fast as an app opens. Half of it doesn't shrink in compressed memory.
    private final Runnable take = new Runnable() {
        @Override public void run() {
            if (left <= 0 || isFinishing()) { Log.i(TAG, "the other app holds " + held.size() * STEP_MB + " MB"); return; }
            left -= STEP_MB;
            try {
                ByteBuffer b = ByteBuffer.allocateDirect(STEP_MB << 20);
                byte[] noise = new byte[2048], same = new byte[2048];
                Random r = new Random(held.size());
                while (b.remaining() >= 4096) { r.nextBytes(noise); b.put(noise).put(same); }
                held.add(b);
            } catch (OutOfMemoryError e) {
                left = 0;
                Log.w(TAG, "the other app got no more memory: " + e.getMessage());
            }
            ui.postDelayed(this, 250);
        }
    };
}
