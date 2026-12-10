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
 * Colonies, Mods and Settings are pages of this screen: the rail stays, the art dims and the page
 * takes the space. Store and the tools behind Developer mode still open the classic launcher
 * (LauncherActivity, EXTRA_OPEN); long-pressing the brand opens the classic launcher itself.
 */
public class PremiumActivity extends AppCompatActivity {

    static final String PAGE_HOME = "home", PAGE_COLONIES = "colonies", PAGE_MODS = "mods",
            PAGE_SETTINGS = "settings";
    private static final String STATE_PAGE = "pd_page";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HomeModel model;
    private Bitmap heroBitmap;
    private boolean launching;
    private String page = PAGE_HOME;
    private ColoniesPage colonies;
    private ModsPage mods;
    private File pendingExport;

    private final androidx.activity.result.ActivityResultLauncher<String[]> importPicker =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                    this::onImportPicked);
    private final androidx.activity.result.ActivityResultLauncher<String> exportPicker =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream"),
                    this::onExportPicked);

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

        bindPage(R.id.pd_nav_home, PAGE_HOME);
        bindPage(R.id.pd_nav_colonies, PAGE_COLONIES);
        bindPage(R.id.pd_nav_mods, PAGE_MODS);
        bindNav(R.id.pd_nav_store, "download");
        bindPage(R.id.pd_nav_settings, PAGE_SETTINGS);

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                // Back from a page returns Home; Back on Home leaves the app as usual.
                if (!PAGE_HOME.equals(page)) { showPage(PAGE_HOME); return; }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });
        String restored = savedInstanceState != null ? savedInstanceState.getString(STATE_PAGE) : null;
        page = restored != null ? restored : PAGE_HOME;
        selectNav();

        findViewById(R.id.pd_play).setOnClickListener(v -> play());
        findViewById(R.id.pd_more).setOnClickListener(this::showMore);
        // Shortcuts for testing, in Developer mode only: the first-run screens, and the classic launcher.
        findViewById(R.id.pd_more).setOnLongClickListener(v -> {
            if (!SettingsPage.devMode()) return false;
            openWelcomePreview();
            return true;
        });
        findViewById(R.id.pd_brand).setOnLongClickListener(v -> {
            if (!SettingsPage.devMode()) return false;
            openClassic(null);
            return true;
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_PAGE, page);
    }

    @Override
    protected void onResume() {
        super.onResume();
        launching = false;
        immersive();
        new Thread(() -> {
            HomeModel m = HomeModel.load();
            Bitmap hero = m.snapshot != null ? decodeHero(m.snapshot) : null;
            ui.post(() -> {
                if (isFinishing()) return;
                bind(m, hero);
                // Pages show what may have changed while away (a new save, a downloaded mod).
                showPage(page);
            });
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

    private void bindPage(int id, String target) {
        View v = findViewById(id);
        if (v != null) v.setOnClickListener(x -> showPage(target));
    }

    private void selectNav() {
        int[] ids = {R.id.pd_nav_home, R.id.pd_nav_colonies, R.id.pd_nav_mods, R.id.pd_nav_settings};
        String[] pages = {PAGE_HOME, PAGE_COLONIES, PAGE_MODS, PAGE_SETTINGS};
        for (int i = 0; i < ids.length; i++) {
            View v = findViewById(ids[i]);
            if (v != null) v.setSelected(pages[i].equals(page));
        }
    }

    /** Swaps the space beside the rail between Home and a page; the rail and the art stay. */
    void showPage(String target) {
        if (model == null || model.instance == null) target = PAGE_HOME;
        page = target;
        selectNav();
        boolean home = PAGE_HOME.equals(target);
        int homeVis = home ? View.VISIBLE : View.GONE;
        for (int id : new int[]{R.id.pd_brand, R.id.pd_info, R.id.pd_actions}) {
            View v = findViewById(id);
            if (v != null) v.setVisibility(homeVis);
        }
        View update = findViewById(R.id.pd_update);
        if (update != null && !home) update.setVisibility(View.GONE);
        findViewById(R.id.pd_dim).setVisibility(home ? View.GONE : View.VISIBLE);
        android.widget.FrameLayout holder = findViewById(R.id.pd_page);
        holder.removeAllViews();
        colonies = null;
        mods = null;
        if (home) {
            holder.setVisibility(View.GONE);
            return;
        }
        View content;
        switch (target) {
            case PAGE_COLONIES: colonies = new ColoniesPage(this); content = colonies.build(); break;
            case PAGE_MODS: mods = new ModsPage(this); content = mods.build(); break;
            default: content = new SettingsPage(this).build(); break;
        }
        holder.addView(content, new android.widget.FrameLayout.LayoutParams(-1, -1));
        holder.setVisibility(View.VISIBLE);
        content.setAlpha(0f);
        content.animate().alpha(1f).setDuration(160).start();
    }

    // ---- what the pages use ----

    GameInstance instance() {
        return model == null ? null : model.instance;
    }

    /** The colony snapshot Home shows, for the newest save's card; null until the mod writes one. */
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

    void openWorkshop(String url) {
        Intent i = new Intent(this, LauncherActivity.class)
                .putExtra(LauncherActivity.EXTRA_OPEN, "workshop")
                .putExtra(LauncherActivity.EXTRA_URL, url);
        startActivity(i);
    }

    void openWelcomePreview() {
        startActivity(new Intent(this, WelcomeActivity.class).putExtra(WelcomeActivity.EXTRA_PREVIEW, true));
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
            say(getString(R.string.pd_c_not_a_save));
            return;
        }
        new Thread(() -> {
            File dest = null;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                if (in != null) dest = SaveFiles.importFrom(gi, in, name);
            } catch (Exception ignored) { }
            File done = dest;
            ui.post(() -> {
                say(getString(done != null ? R.string.pd_c_imported : R.string.pd_c_failed));
                if (colonies != null) colonies.refresh();
                refreshHome();
            });
        }, "rd-import").start();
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
                 java.io.OutputStream out = getContentResolver().openOutputStream(uri, "w")) {
                if (out != null) { SaveFiles.pipe(in, out); ok = true; }
            } catch (Exception ignored) { }
            boolean done = ok;
            ui.post(() -> say(getString(done ? R.string.pd_c_exported : R.string.pd_c_failed)));
        }, "rd-export").start();
    }

    private String displayName(android.net.Uri uri) {
        try (android.database.Cursor cur = getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Exception ignored) { }
        return null;
    }

    private void bindNav(int id, String open) {
        View v = findViewById(id);
        if (v == null) return;
        if (open != null) v.setOnClickListener(x -> openClassic(open));
    }

    private void bind(HomeModel m, Bitmap hero) {
        model = m;
        heroBitmap = hero;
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
        Sheet sheet = new Sheet(this, null);
        // The classic launcher is a developer tool now; everyone else gets the rebuilt screens.
        if (SettingsPage.devMode()) sheet.item(getString(R.string.pd_menu_classic), () -> openClassic(null));
        sheet.item(getString(R.string.pd_menu_add_game), () -> openClassic("download"));
        sheet.show();
    }

    private TextView note;
    private final Runnable hideNote = () -> {
        if (note != null) note.animate().alpha(0f).setDuration(200).start();
    };

    /** A short line at the top of the screen, in the app's own style (not a system toast). */
    void say(CharSequence text) {
        if (note == null) {
            note = PdUi.text(this, "", 14, 500, PdUi.TEXT);
            note.setGravity(Gravity.CENTER);
            note.setPadding(dp(18), dp(10), dp(18), dp(10));
            note.setBackground(PdUi.rounded(PdUi.SHEET, 0x24FFFFFF, this, 100));
            note.setElevation(dp(12));
            note.setMaxWidth(getResources().getDisplayMetrics().widthPixels - dp(64));
            // Portrait: just above the bottom bar, where Android's own notes go, so it never sits on
            // a page title. Landscape: top centre, clear of the title on the left. It takes no
            // touches, so anything under it still works.
            boolean port = PdUi.portrait(this);
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(-2, -2,
                    (port ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL);
            if (port) lp.bottomMargin = dp(112); else lp.topMargin = dp(18);
            ((android.widget.FrameLayout) findViewById(R.id.pd_content)).addView(note, lp);
        }
        note.setText(text);
        note.setAlpha(0f);
        note.animate().alpha(1f).setDuration(150).start();
        ui.removeCallbacks(hideNote);
        ui.postDelayed(hideNote, 2600);
    }

    void play() {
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
