package com.rimdroid.premium;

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
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.rimdroid.InstanceShortcuts;
import com.rimdroid.LauncherActivity;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;
import com.rimdroid.game.DotnetEngine;
import com.rimdroid.game.GameInstance;
import com.rimdroid.game.SafeStart;

import java.io.File;

/**
 * The premium launcher's Home: the colony to continue, over its own snapshot, and one Play button
 * where the thumb rests. Landscape and portrait have their own layouts with the same ids.
 *
 * Screens that are not rebuilt yet (Colonies, Mods, Store, Settings) open in the classic launcher
 * (LauncherActivity, EXTRA_OPEN); long-pressing the brand opens the classic launcher itself.
 */
public class PremiumActivity extends AppCompatActivity {

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HomeModel model;
    private boolean launching;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_premium);
        immersive();

        View content = findViewById(R.id.pd_content);
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            // Edge to edge, but nothing tappable under the camera cutout or the gesture bar.
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });

        bindNav(R.id.pd_nav_home, null);
        bindNav(R.id.pd_nav_colonies, "cloud_saves");
        bindNav(R.id.pd_nav_mods, "mods");
        bindNav(R.id.pd_nav_store, "download");
        bindNav(R.id.pd_nav_settings, "settings");
        findViewById(R.id.pd_nav_home).setSelected(true);

        findViewById(R.id.pd_play).setOnClickListener(v -> play());
        findViewById(R.id.pd_more).setOnClickListener(this::showMore);
        findViewById(R.id.pd_more).setOnLongClickListener(v -> {
            startActivity(new Intent(this, WelcomeActivity.class).putExtra(WelcomeActivity.EXTRA_PREVIEW, true));
            return true;
        });
        findViewById(R.id.pd_brand).setOnLongClickListener(v -> { openClassic(null); return true; });
    }

    @Override
    protected void onResume() {
        super.onResume();
        launching = false;
        immersive();
        new Thread(() -> {
            HomeModel m = HomeModel.load();
            Bitmap hero = m.snapshot != null ? decodeHero(m.snapshot) : null;
            ui.post(() -> { if (!isFinishing()) bind(m, hero); });
        }, "rd-home").start();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    private void immersive() {
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsetsCompat.Type.systemBars());
    }

    private void bindNav(int id, String open) {
        View v = findViewById(id);
        if (v == null) return;
        if (open != null) v.setOnClickListener(x -> openClassic(open));
    }

    private void bind(HomeModel m, Bitmap hero) {
        model = m;
        if (m.instance == null) {
            // Nothing to play yet: the welcome screen signs in and gets the game, by itself.
            startActivity(new Intent(this, WelcomeActivity.class));
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            finish();
            return;
        }
        ImageView heroView = findViewById(R.id.pd_hero);
        if (hero != null) heroView.setImageBitmap(hero);
        else {
            // The glow alone fills the whole screen: cut at the art's height it would end in a hard edge.
            heroView.setImageResource(R.drawable.pd_hero_fallback);
            // The scrim over it stretches too, or its fade would stop in a line at the art's height.
            fillHeight(heroView);
            fillHeight(findViewById(R.id.pd_scrim));
        }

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
            label.setText(R.string.pd_continue);
            title.setText(m.colonyName);
            StringBuilder sb = new StringBuilder();
            if (m.day != null) sb.append(m.day);
            if (m.colonists != null) sep(sb).append(m.colonists);
            if (m.biome != null) sep(sb).append(m.biome);
            if (sb.length() == 0) sb.append(HomeModel.ago(m.savedAt, System.currentTimeMillis()));
            meta.setText(sb);
            playText.setText(R.string.pd_play);
        }
        meta.setVisibility(meta.length() == 0 ? View.GONE : View.VISIBLE);
        fitTitle(title);
        bindExpansions(m);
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
        });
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
            TextView t = new TextView(ctx);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.setMarginEnd(Math.round(4 * density));
            t.setLayoutParams(lp);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            t.setContentDescription(name);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(0x14FFFFFF);
            bg.setStroke(Math.round(density), 0x1AFFFFFF);
            t.setBackground(bg);
            switch (name) {
                case "Royalty": t.setText("♛"); t.setTextColor(0xFFE8C24A); break;
                case "Ideology": t.setText("♨"); t.setTextColor(0xFFE88A7A); break;
                case "Biotech": t.setText("⬡"); t.setTextColor(0xFF6CC0CF); break;
                case "Anomaly": t.setText("◆"); t.setTextColor(0xFFB0CD74); break;
                default: t.setText("✦"); t.setTextColor(0xFFB49AF0); break;
            }
            row.addView(t);
        }
    }

    private void showMore(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor, Gravity.END);
        menu.getMenu().add(0, 1, 0, R.string.pd_menu_classic);
        menu.getMenu().add(0, 2, 1, R.string.pd_menu_add_game);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) openClassic(null);
            else openClassic("download");
            return true;
        });
        menu.show();
    }

    private void play() {
        if (launching) return;
        if (InstanceShortcuts.bringRunningGameToFront(this)) return;
        GameInstance gi = model == null ? null : model.instance;
        if (gi == null) { startActivity(new Intent(this, WelcomeActivity.class)); return; }
        File gameDir = new File(gi.getGamePath());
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
        launching = true;
        new Thread(() -> {
            SafeStart.settle(getApplicationContext(), gameDir);
            BundledMobileUiMod.sync(getApplicationContext(), gameDir);
            LauncherPreferences.requireSingleton().setLastInstanceName(gi.getName());
            ui.post(() -> {
                if (isFinishing()) return;
                startActivity(DotnetEngine.launchIntent(this, gi));
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            });
        }, "rd-play").start();
    }

    private void openClassic(String screen) {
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
