package com.rimdroid.premium;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.graphics.PathParser;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.rimdroid.Haptics;
import com.rimdroid.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The Thrumbo's page, opened from its icon on Home: the Thrumbo on its world's planet under the night sky with
 * a berry bush beside it, a speech bubble, and a glass panel with its hearts, happiness, tummy, the
 * news it brings and Feed / Pat. Tapping the Thrumbo pats it; tapping the bush feeds it.
 *
 * <p>Portrait: the planet above, the panel below. Landscape: the planet on the left, the panel on the right.
 */
public class ThrumboActivity extends AppCompatActivity {
    private static final int CREAM = 0xFFF3EFE6, INK = 0xFF15130F, PINK = 0xFFF27D8E, BERRY = 0xFFD04A62;

    private final TouchHaptics[] haptics = new TouchHaptics[1];
    private HomeModel model;
    private FrameLayout root;
    private View sky;
    private PetView pet;
    private TextView bubble, subtitle, happyNote, tummyNote, feedLeft;
    private LinearLayout hearts, newsList;
    private View happyFill, tummyFill;
    private View feed;
    private int talk;

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (haptics[0] == null) haptics[0] = new TouchHaptics(getWindow().getDecorView());
        haptics[0].onTouch(e);
        return super.dispatchTouchEvent(e);
    }

    /**
     * Opened from Home: where Home's planet is on screen ({x, y, radius}). The planet glides from there
     * to its place under the Thrumbo, and back again on the way out.
     */
    static final String EXTRA_FROM = "pd_planet_from";
    private float[] from;
    private boolean arriveFromZoom;
    private int arrive;   // 0 none, 1 waiting for the first layout, 2 gliding in, 3 gliding back out
    private Flyer flyer;
    private String pendingSay;
    private View panelView, backView;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        HomeBackground.applyAccent(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        boolean port = PdUi.portrait(this);

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0E1A);
        sky = new View(this);
        sky.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(sky, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        // The glass panel shows the sky and the planet behind it, blurred.
        GlassLook.scene(root, sky);
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });

        // The stage: Back, the Thrumbo with its bush, and what it says.
        FrameLayout stage = new FrameLayout(this);
        pet = new PetView(this, port);
        stage.addView(pet, new FrameLayout.LayoutParams(-1, -1));
        bubble = PdUi.text(this, "", 13, 600, INK);
        bubble.setLineSpacing(0, 1.2f);
        bubble.setMaxWidth(PdUi.dp(this, port ? 190 : 180));
        bubble.setPadding(PdUi.dp(this, 13), PdUi.dp(this, 9), PdUi.dp(this, 13), PdUi.dp(this, 9) + PdUi.dp(this, 9));
        bubble.setBackground(new Bubble(this));
        bubble.setElevation(PdUi.dp(this, 6));
        bubble.setVisibility(View.INVISIBLE);
        stage.addView(bubble, new FrameLayout.LayoutParams(-2, -2));
        ImageView back = PdUi.iconButton(this, R.drawable.ic_pd_back, getString(R.string.pd_back), v -> finish());
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(PdUi.dp(this, 44), PdUi.dp(this, 44), Gravity.TOP | Gravity.START);
        blp.topMargin = PdUi.dp(this, port ? 12 : 16);
        blp.setMarginStart(PdUi.dp(this, port ? 18 : 22));
        stage.addView(back, blp);

        View panel = buildPanel(port);
        panelView = panel;
        backView = back;
        from = getIntent().getFloatArrayExtra(EXTRA_FROM);
        if (from != null && from.length < 3) from = null;
        arriveFromZoom = from != null;
        if (arriveFromZoom && saved == null && Motion.on(this)) {
            arrive = 1;
            panel.setAlpha(0f);
            back.setAlpha(0f);
            pet.setAlpha(0f);
        }
        back.setOnClickListener(v -> leave());
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { leave(); }
        });
        if (port) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1f));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
            plp.setMargins(PdUi.dp(this, 18), 0, PdUi.dp(this, 18), PdUi.dp(this, 18));
            col.addView(panel, plp);
            content.addView(col, new FrameLayout.LayoutParams(-1, -1));
        } else {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(stage, new LinearLayout.LayoutParams(0, -1, 1f));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(PdUi.dp(this, 300), -1);
            plp.setMargins(0, PdUi.dp(this, 16), PdUi.dp(this, 18), PdUi.dp(this, 16));
            row.addView(panel, plp);
            content.addView(row, new FrameLayout.LayoutParams(-1, -1));
        }
        setContentView(root);
        immersive();

        pet.onPat = this::pat;
        pet.onFeed = this::feed;
        // The planet sits under the Thrumbo's feet, wherever the layout puts it; the bubble above its head.
        root.getViewTreeObserver().addOnGlobalLayoutListener(this::placeScene);
        // The glass waits while the scene flies in (the panel is hidden until it lands).
        if (arrive == 1) GlassLook.hold(root, true);
    }

    @Override
    public void finish() {
        super.finish();
        // Back to Home, which pulls out of the planet under this fading page.
        if (arriveFromZoom) overridePendingTransition(0, R.anim.pd_fade_out);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        GlassLook.hold(root, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        immersive();
        bind();
        new Thread(() -> {
            HomeModel m = HomeModel.load();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                model = m;
                ThrumboPet.meet(this, m);
                ThrumboPet.markSeen(this, m);
                bind();
                say(ThrumboPet.greeting(m));
            });
        }, "rd-thrumbo").start();
        DiscordNews.refreshIfDue(this, () -> {
            if (isFinishing()) return;
            if (model != null) ThrumboPet.markSeen(this, model);   // else the model's own load marks it
            bindNews();
        });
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

    // ---- the panel ----

    private View buildPanel(boolean port) {
        Context c = this;
        LinearLayout p = new LinearLayout(c);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(PdUi.dp(c, 16), PdUi.dp(c, 14), PdUi.dp(c, 16), PdUi.dp(c, 16));
        p.setBackground(GlassLook.of(c, PdUi.CARD_RADIUS));

        // Name, hearts, mood; the gear opens Settings (where it can be hidden from Home).
        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout names = new LinearLayout(c);
        names.setOrientation(LinearLayout.VERTICAL);
        LinearLayout nameRow = new LinearLayout(c);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        nameRow.addView(PdUi.text(c, "Thrumbo", 17, 800, PdUi.TEXT));
        hearts = new LinearLayout(c);
        hearts.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.setMarginStart(PdUi.dp(c, 8));
        nameRow.addView(hearts, hlp);
        names.addView(nameRow);
        subtitle = PdUi.text(c, "", 12, 400, PdUi.MUTED);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.topMargin = PdUi.dp(c, 2);
        names.addView(subtitle, slp);
        head.addView(names, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView gear = new ImageView(c);
        gear.setImageResource(R.drawable.ic_pd_settings);
        gear.setColorFilter(0xFFC9C3BA);
        gear.setScaleType(ImageView.ScaleType.CENTER);
        gear.setBackground(PdUi.pressable(c, null, PdUi.BUTTON_RADIUS));
        gear.setContentDescription(getString(R.string.pd_th_settings));
        gear.setOnClickListener(v -> {
            PremiumActivity.openPageOnReturn(PremiumActivity.PAGE_SETTINGS);
            finish();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(PdUi.dp(c, 44), PdUi.dp(c, 44));
        glp.topMargin = -PdUi.dp(c, 8);
        glp.setMarginEnd(-PdUi.dp(c, 8));
        head.addView(gear, glp);
        p.addView(head);

        View[] h = bar(p, getString(R.string.pd_th_happiness), PINK, 10);
        happyNote = (TextView) h[0];
        happyFill = h[1];
        View[] t = bar(p, getString(R.string.pd_th_tummy), BERRY, 10);
        tummyNote = (TextView) t[0];
        tummyFill = t[1];

        View div = new View(c);
        div.setBackgroundColor(PdUi.DIVIDER);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, PdUi.dp(c, 1));
        dlp.topMargin = PdUi.dp(c, 12);
        dlp.bottomMargin = PdUi.dp(c, 4);
        p.addView(div, dlp);
        newsList = new LinearLayout(c);
        newsList.setOrientation(LinearLayout.VERTICAL);
        p.addView(newsList, new LinearLayout.LayoutParams(-1, -2));
        if (!port) p.addView(new View(c), new LinearLayout.LayoutParams(-1, 0, 1f));

        // Feed and Pat, where the thumb rests.
        LinearLayout f = new LinearLayout(c);
        f.setOrientation(LinearLayout.HORIZONTAL);
        f.setGravity(Gravity.CENTER);
        f.setBackground(c.getDrawable(R.drawable.pd_play));
        f.setElevation(PdUi.dp(c, 6));
        ImageView berry = new ImageView(c);
        berry.setImageResource(R.drawable.ic_pd_berry);
        f.addView(berry, new LinearLayout.LayoutParams(PdUi.dp(c, 22), PdUi.dp(c, 22)));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, -2);
        flp.setMarginStart(PdUi.dp(c, 8));
        TextView feedText = PdUi.oneLine(PdUi.capScale(
                PdUi.text(c, getString(R.string.pd_th_feed), 15, 700, PdUi.ON_PRIMARY), 15, 1.3f));
        feedLeft = PdUi.oneLine(PdUi.capScale(PdUi.text(c, "", 12, 600, 0xFF6B655C), 12, 1.3f));
        // A large system font: the count goes under the word, beside it there's no room.
        boolean big = PdUi.bigText(c);
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(big ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        words.setGravity(big ? Gravity.START : Gravity.CENTER_VERTICAL);
        // Its own size: added plainly to the stacked pair it takes the count's width and gets cut.
        words.addView(feedText, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-2, -2);
        if (!big) llp.setMarginStart(PdUi.dp(c, 8));
        words.addView(feedLeft, llp);
        f.addView(words, flp);
        // A long word ("Beri makan") in the narrow panel of a phone held sideways: the count goes under it as well.
        f.addOnLayoutChangeListener((v, x0, y0, x1, y1, ox0, oy0, ox1, oy1) -> {
            if (words.getOrientation() == LinearLayout.VERTICAL) return;
            float need = PdUi.dp(c, 22 + 8 + 8 + 8) + feedText.getPaint().measureText(feedText.getText().toString())
                    + feedLeft.getPaint().measureText(feedLeft.getText().toString());
            if (need <= x1 - x0) return;
            v.post(() -> {
                words.setOrientation(LinearLayout.VERTICAL);
                words.setGravity(Gravity.START);
                llp.setMarginStart(0);
                feedLeft.setLayoutParams(llp);
            });
        });
        f.setClickable(true);
        f.setFocusable(true);
        f.setOnClickListener(v -> feed());
        feed = f;
        LinearLayout pt = new LinearLayout(c);
        pt.setOrientation(LinearLayout.HORIZONTAL);
        pt.setGravity(Gravity.CENTER);
        pt.setBackground(PdUi.pressable(c, PdUi.rounded(PdUi.GHOST, PdUi.GHOST_STROKE, c, PdUi.BUTTON_RADIUS), PdUi.BUTTON_RADIUS));
        ImageView heart = new ImageView(c);
        heart.setImageResource(R.drawable.ic_pd_heart);
        pt.addView(heart, new LinearLayout.LayoutParams(PdUi.dp(c, 16), PdUi.dp(c, 16)));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.setMarginStart(PdUi.dp(c, 8));
        TextView patText = PdUi.oneLine(PdUi.capScale(PdUi.text(c, getString(R.string.pd_th_pat), 15, 700, PdUi.TEXT), 15, 1.3f));
        pt.addView(patText, tlp);
        pt.setClickable(true);
        pt.setFocusable(true);
        pt.setOnClickListener(v -> pat());
        LinearLayout actions;
        if (big) {
            // A large system font: each button starts from what its words need, or a long one ("Streicheln") gets cut.
            actions = new LinearLayout(c);
            actions.addView(f, new LinearLayout.LayoutParams(-2, PdUi.dp(c, 56), 1f));
            LinearLayout.LayoutParams plp2 = new LinearLayout.LayoutParams(-2, PdUi.dp(c, 56), 1f);
            plp2.setMarginStart(PdUi.dp(c, 10));
            actions.addView(pt, plp2);
        } else {
            // The icon, the gap, the word, and 8 on each side.
            float feedNeeds = PdUi.dp(c, 22 + 8 + 16) + feedText.getPaint().measureText(feedText.getText().toString());
            float patNeeds = PdUi.dp(c, 16 + 8 + 16) + patText.getPaint().measureText(patText.getText().toString());
            actions = new PairBar(c, PdUi.dp(c, 56), PdUi.dp(c, 10), 1.25f / 2.25f, f, () -> feedNeeds, pt, () -> patNeeds);
        }
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.topMargin = PdUi.dp(c, 12);
        p.addView(actions, alp);
        return p;
    }

    /** A labelled bar: returns its note (right of the label) and its fill. */
    private View[] bar(LinearLayout p, String label, int color, int topDp) {
        Context c = this;
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        // The label keeps its whole width; a long note wraps beside it (a large system font broke
        // "Happiness" in two when the note took the room).
        row.addView(PdUi.text(c, label, 12, 700, PdUi.TEXT), new LinearLayout.LayoutParams(-2, -2));
        TextView note = PdUi.text(c, "", 12, 400, PdUi.MUTED);
        note.setGravity(Gravity.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, -2, 1f);
        nlp.setMarginStart(PdUi.dp(c, 10));
        row.addView(note, nlp);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = PdUi.dp(c, topDp);
        p.addView(row, rlp);
        LinearLayout track = new LinearLayout(c);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(PdUi.rounded(0x14FFFFFF, 0, c, 4));
        track.setClipToOutline(true);
        View fill = new View(c);
        fill.setBackground(PdUi.rounded(color, 0, c, 4));
        track.addView(fill, new LinearLayout.LayoutParams(0, -1, 0.5f));
        track.addView(new View(c), new LinearLayout.LayoutParams(0, -1, 0.5f));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, PdUi.dp(c, 8));
        tlp.topMargin = PdUi.dp(c, 6);
        p.addView(track, tlp);
        return new View[]{note, fill};
    }

    private static void setFill(View fill, float f) {
        f = Math.max(0f, Math.min(1f, f));
        fill.setVisibility(f > 0.001f ? View.VISIBLE : View.INVISIBLE);
        f = Math.max(0.02f, f);
        ((LinearLayout.LayoutParams) fill.getLayoutParams()).weight = f;
        View rest = ((ViewGroup) fill.getParent()).getChildAt(1);
        ((LinearLayout.LayoutParams) rest.getLayoutParams()).weight = 1f - f;
        fill.getParent().requestLayout();
    }

    private void bind() {
        int n = ThrumboPet.hearts();
        hearts.removeAllViews();
        for (int i = 0; i < 5; i++) {
            ImageView h = new ImageView(this);
            h.setImageResource(R.drawable.ic_pd_heart);
            if (i >= n) h.setColorFilter(0x40F3EFE6, PorterDuff.Mode.SRC_IN);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(PdUi.dp(this, 10), PdUi.dp(this, 10));
            if (i > 0) lp.setMarginStart(PdUi.dp(this, 3));
            hearts.addView(h, lp);
        }
        int days = ThrumboPet.friendDays();
        subtitle.setText(getResources().getQuantityString(R.plurals.pd_th_friends, days, ThrumboPet.moodWord(), days));
        float happy = ThrumboPet.happiness();
        setFill(happyFill, happy);
        happyNote.setText(getString(happy >= 0.7f ? R.string.pd_th_loves : R.string.pd_th_wants));
        int fed = ThrumboPet.berriesToday();
        setFill(tummyFill, fed / (float) ThrumboPet.BERRIES_PER_DAY);
        tummyNote.setText(getString(R.string.pd_th_berries, fed, ThrumboPet.BERRIES_PER_DAY));
        int left = ThrumboPet.berriesLeft();
        feedLeft.setText(left > 0 ? getString(R.string.pd_th_left, left) : getString(R.string.pd_th_full));
        feed.setAlpha(left > 0 ? 1f : 0.6f);
        pet.berries = left;
        pet.nap = ThrumboPet.napping();
        pet.invalidate();
        bindNews();
    }

    private void bindNews() {
        newsList.removeAllViews();
        for (ThrumboPet.News n : ThrumboPet.news(this, model)) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(PdUi.dp(this, 40));
            ImageView dot = new ImageView(this);
            boolean discord = n.kind == ThrumboPet.DISCORD;
            int color = n.kind == ThrumboPet.SYNC ? 0xFF9FD3B0 : n.kind == ThrumboPet.UPDATE ? 0xFFF2B347
                    : discord ? CREAM : 0xFFB9A7F2;
            dot.setBackground(PdUi.rounded(color, 0, this, 11));
            dot.setImageResource(n.kind == ThrumboPet.SYNC ? R.drawable.ic_pd_s_check
                    : n.kind == ThrumboPet.UPDATE ? R.drawable.ic_pd_s_download
                    : discord ? R.drawable.ic_pd_link_discord : R.drawable.ic_pd_s_sparkle);
            if (!discord) dot.setColorFilter(INK);   // Discord's mark keeps its own Blurple
            int pad = PdUi.dp(this, 4);
            dot.setPadding(pad, pad, pad, pad);
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(dot, new LinearLayout.LayoutParams(PdUi.dp(this, 22), PdUi.dp(this, 22)));
            TextView text = PdUi.text(this, n.text, 12.5f, 500, PdUi.TEXT);
            if (discord) {
                // One line: the announcement's title, a tap opens it in Discord.
                PdUi.oneLine(text);
                String label = n.post.kind != null && !n.post.kind.isEmpty() ? n.post.kind : "Discord";
                row.setContentDescription(label + ": " + n.post.title
                        + (n.post.text.isEmpty() ? "" : ". " + n.post.text) + ". " + getString(R.string.pd_th_opens_discord));
                row.setBackground(PdUi.pressable(this, new android.graphics.drawable.ColorDrawable(0), 16));
                row.setOnClickListener(v -> openAnnouncement(n.post));
            }
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
            tlp.setMarginStart(PdUi.dp(this, 10));
            row.addView(text, tlp);
            if (n.kind == ThrumboPet.UPDATE) {
                TextView up = PdUi.oneLine(PdUi.text(this, getString(R.string.pd_th_update), 12, 700, PdUi.ON_PRIMARY));
                up.setGravity(Gravity.CENTER);
                up.setPadding(PdUi.dp(this, 14), 0, PdUi.dp(this, 14), 0);
                up.setBackground(getDrawable(R.drawable.pd_play));
                up.setOnClickListener(v -> {
                    PremiumActivity.openUpdateOnReturn();
                    finish();
                });
                row.addView(up, new LinearLayout.LayoutParams(-2, PdUi.dp(this, 36)));
            }
            newsList.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        if (newsList.getChildCount() == 0) {
            TextView quiet = PdUi.text(this, getString(R.string.pd_th_quiet), 12.5f, 400, PdUi.MUTED);
            quiet.setMinHeight(PdUi.dp(this, 40));
            quiet.setGravity(Gravity.CENTER_VERTICAL);
            newsList.addView(quiet, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    // ---- actions ----

    private void openAnnouncement(DiscordNews.Post post) {
        String to = DiscordNews.tapTarget(this, post);
        if (to == null || to.isEmpty()) return;
        Haptics.play(newsList, Haptics.SELECT);
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(to)));
        } catch (android.content.ActivityNotFoundException e) {
            say(getString(R.string.pd_th_no_discord));
        }
    }

    private void feed() {
        if (ThrumboPet.feed()) {
            Haptics.play(pet, Haptics.SELECT);
            pet.feed();
            String[] lines = getResources().getStringArray(pet.nap ? R.array.pd_th_eat_nap : R.array.pd_th_eat);
            say(lines[talk++ % lines.length]);
            bind();
        } else {
            say(getString(R.string.pd_th_full_say));
        }
    }

    private void pat() {
        ThrumboPet.pat();
        Haptics.play(pet, Haptics.SELECT);
        pet.pat();
        // Asleep it doesn't wake up: it smiles in its sleep.
        String[] lines = getResources().getStringArray(pet.nap ? R.array.pd_th_pat_nap : R.array.pd_th_pat_lines);
        say(lines[talk++ % lines.length]);
        bind();
    }

    private void say(String s) {
        if (arrive != 0) { pendingSay = s; return; }
        bubble.setText(s);
        bubble.requestLayout();
        bubble.post(this::placeBubble);
        if (bubble.getVisibility() != View.VISIBLE || Motion.on(this)) {
            bubble.setVisibility(View.VISIBLE);
            Motion.pop(bubble);   // from 0.7 on Bouncy
        }
    }

    // ---- placing the planet and the bubble ----

    private float planetX = -1, planetY = -1, planetR = -1;
    private Bitmap planetArt;

    private void placeScene() {
        if (pet.getWidth() == 0 || root.getWidth() == 0 || pet.planetR <= 0) return;
        // Where the pet view sits in root, by layout alone (its own zoom while flying in doesn't count).
        float ox = 0, oy = 0;
        for (View v = pet; v != root && v != null; v = (View) v.getParent()) { ox += v.getLeft(); oy += v.getTop(); }
        float x = ox + pet.planetX;
        float y = oy + pet.planetY;
        float r = pet.planetR;
        if (Math.abs(x - planetX) > 0.5f || Math.abs(y - planetY) > 0.5f || Math.abs(r - planetR) > 0.5f) {
            planetX = x;
            planetY = y;
            planetR = r;
            if (planetArt == null) planetArt = BitmapFactory.decodeResource(getResources(), HomeBackground.petPlanet(this));
            // A new drawable each time, so the glass re-blurs the sky with the planet in its new place.
            // While the planet glides in from Home it's drawn on its own layer, so the sky holds no planet.
            sky.setBackground(new Sky(this, arrive == 0 ? planetArt : null, x, y, r));
        }
        if (arrive == 1) glideIn();
        placeBubble();
    }

    /**
     * Coming from Home: Home's own planet (its picture, cut round) glides and grows from where it sat on
     * Home to its place on this page, turning into this page's close-up of it on the way; then the
     * Thrumbo hops onto it and the panel, Back and its first words come in.
     */
    private void glideIn() {
        arrive = 2;
        flyer = new Flyer(this, planetArt);
        root.addView(flyer, root.indexOfChild(sky) + 1, new FrameLayout.LayoutParams(-1, -1));
        flyer.set(from[0], from[1], from[2], 0f);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f).setDuration(Motion.ms(this, 620));
        a.setInterpolator(new android.view.animation.PathInterpolator(0.3f, 0f, 0.15f, 1f));
        a.addUpdateListener(v -> glide((float) v.getAnimatedValue()));
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator x) {
                arrive = 0;
                land();
                // The Thrumbo hops onto its planet.
                pet.setTranslationY(-PdUi.dp(ThrumboActivity.this, 22));
                Motion.spring(pet, Motion.BOUNCY).alpha(1f).translationY(0f).start();
                // The glass blurs the landed scene before the panel shows.
                GlassLook.hold(root, false);
                panelView.setTranslationY(PdUi.dp(ThrumboActivity.this, 14));
                Motion.spring(panelView, Motion.SMOOTH).setStartDelay(120).translationY(0f).start();
                Motion.fadeAlong(panelView, 1f, 120);
                Motion.fadeAlong(backView, 1f, 120);
                if (pendingSay != null) {
                    String s = pendingSay;
                    pendingSay = null;
                    bubble.postDelayed(() -> say(s), 260);
                }
            }
        });
        a.start();
    }

    /** t 0: the planet as Home showed it; t 1: in its place on this page. */
    private void glide(float t) {
        float x = from[0] + (planetX - from[0]) * t;
        float y = from[1] + (planetY - from[1]) * t;
        float r = from[2] + (planetR - from[2]) * t;
        float f = Math.max(0f, Math.min(1f, (t - 0.5f) / 0.45f));
        flyer.set(x, y, r, f * f * (3 - 2 * f));
    }

    /** The planet is in place: the sky draws it again and its own layer goes. */
    private void land() {
        sky.setBackground(new Sky(this, planetArt, planetX, planetY, planetR));
        if (flyer != null) { root.removeView(flyer); flyer = null; }
    }

    /**
     * Back to Home, the way it came: the panel and the Thrumbo go, the planet glides back to where Home
     * shows it, and the page fades over Home. Opened another way (or with motion off) it just closes.
     */
    private void leave() {
        if (arrive != 0) return;
        if (!arriveFromZoom || !Motion.on(this) || planetArt == null) { finish(); return; }
        arrive = 3;
        for (View v : new View[]{panelView, backView, bubble, pet}) v.animate().cancel();
        panelView.animate().alpha(0f).translationY(PdUi.dp(this, 10)).setStartDelay(0).setDuration(Motion.ms(this, 150)).start();
        backView.animate().alpha(0f).setStartDelay(0).setDuration(Motion.ms(this, 150)).start();
        bubble.animate().alpha(0f).setDuration(Motion.ms(this, 120)).start();
        pet.animate().alpha(0f).translationY(-PdUi.dp(this, 14)).setDuration(Motion.ms(this, 170)).withEndAction(() -> {
            // Nothing glassy is showing now: the blur rests while the planet moves.
            GlassLook.hold(root, true);
            flyer = new Flyer(this, planetArt);
            root.addView(flyer, root.indexOfChild(sky) + 1, new FrameLayout.LayoutParams(-1, -1));
            glide(1f);
            sky.setBackground(new Sky(this, null, planetX, planetY, planetR));
            ValueAnimator a = ValueAnimator.ofFloat(1f, 0f).setDuration(Motion.ms(this, 520));
            a.setInterpolator(new android.view.animation.PathInterpolator(0.3f, 0f, 0.15f, 1f));
            a.addUpdateListener(v -> glide((float) v.getAnimatedValue()));
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator x) { finish(); }
            });
            a.start();
        }).start();
    }

    /**
     * The planet on its way between Home and this page: Home's own picture of it, cut round, changing
     * into this page's close-up (drawn exactly as the sky draws it) as it arrives.
     */
    private static final class Flyer extends View {
        private final Bitmap home, close;
        private final RectF homeSrc = new RectF();
        private final android.graphics.Rect src = new android.graphics.Rect();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF dst = new RectF();
        private float x, y, r, mix;

        Flyer(Context c, Bitmap close) {
            super(c);
            this.close = close;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            Bitmap b = null;
            float[] a = PlanetMotion.artPlanet(c);
            try { b = BitmapFactory.decodeResource(c.getResources(), HomeBackground.art(c)); } catch (Throwable ignored) { }
            if (b != null && a != null) {
                float k = b.getWidth() / a[0];
                homeSrc.set((a[2] - a[4]) * k, (a[3] - a[4]) * k, (a[2] + a[4]) * k, (a[3] + a[4]) * k);
                homeSrc.round(src);
            }
            home = a != null ? b : null;
        }

        void set(float x, float y, float r, float mix) {
            this.x = x;
            this.y = y;
            this.r = r;
            this.mix = home == null ? 1f : mix;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            if (r <= 0) return;
            if (mix < 1f && home != null) {
                int save = c.save();
                clip.reset();
                clip.addCircle(x, y, r, Path.Direction.CW);
                c.clipPath(clip);
                dst.set(x - r, y - r, x + r, y + r);
                paint.setAlpha(255);
                c.drawBitmap(home, src, dst, paint);
                c.restoreToCount(save);
            }
            if (mix > 0f && close != null) {
                dst.set(x - Sky.ART_L * r, y - Sky.ART_T * r, x + Sky.ART_L * r, y + Sky.ART_B * r);
                paint.setAlpha(Math.round(255 * mix));
                c.drawBitmap(close, null, dst, paint);
            }
        }
    }

    private void placeBubble() {
        if (bubble.getWidth() == 0 || pet.getWidth() == 0) return;
        // The tail points at the Thrumbo's mouth; the bubble sits up and to its right.
        float mouthX = pet.img.left + pet.img.width() * 0.28f;
        float x = mouthX - PdUi.dp(this, 22);
        float y = pet.img.top + pet.img.height() * 0.08f - bubble.getHeight();
        x = Math.max(PdUi.dp(this, 74), Math.min(x, pet.getWidth() - bubble.getWidth() - PdUi.dp(this, 12)));
        int top = PdUi.dp(this, 64);
        if (y < top) {
            // No room above the head (a long sentence, the phone on its side): beside it, so the face stays free.
            y = top;
            x = Math.min(pet.img.left + pet.img.width() * 0.66f, pet.getWidth() - bubble.getWidth() - PdUi.dp(this, 12));
        }
        bubble.setX(x);
        bubble.setY(y);
        bubble.setPivotX(PdUi.dp(this, 22));
        bubble.setPivotY(bubble.getHeight());
        ((Bubble) bubble.getBackground()).tailX = mouthX - x;
        bubble.invalidate();
    }

    // ---- drawing ----

    /** The speech bubble: cream, 16 dp corners, a small tail at the bottom pointing down-left. */
    private static final class Bubble extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tail = new Path();
        private final float r, tailH, tailW;
        float tailX;

        Bubble(Context c) {
            p.setColor(0xF5F3EFE6);
            r = PdUi.dp(c, 16);
            tailH = PdUi.dp(c, 9);
            tailW = PdUi.dp(c, 16);
            tailX = PdUi.dp(c, 30);
        }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            float bottom = b.bottom - tailH;
            c.drawRoundRect(b.left, b.top, b.right, bottom, r, r, p);
            float x = Math.max(r, Math.min(tailX, b.width() - r - tailW));
            tail.reset();
            tail.moveTo(b.left + x, bottom - 1);
            tail.lineTo(b.left + x + tailW, bottom - 1);
            tail.lineTo(b.left + x + tailW * 0.25f, b.bottom);
            tail.close();
            c.drawPath(tail, p);
        }

        @Override public void getOutline(android.graphics.Outline o) {
            android.graphics.Rect b = getBounds();
            o.setRoundRect(b.left, b.top, b.right, (int) (b.bottom - tailH), r);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * The picked world's sky with stars, and its planet up close: the Thrumbo stands on top of it.
     * The art is the same planet Home shows, drawn with its centre at (x, y) and radius r.
     */
    private static final class Sky extends Drawable {
        // Where the disc sits in the art: centre at (1.6, 1.5) radii from the top left; 3.2 x 2.25 radii in all.
        private static final float ART_L = 1.6f, ART_T = 1.5f, ART_B = 0.75f;
        private final float px, py, pr, dp;
        private final int[] cols;
        private final Bitmap planet;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint art = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final RectF dst = new RectF();

        Sky(Context c, Bitmap planet, float x, float y, float r) {
            this.planet = planet;
            px = x;
            py = y;
            pr = r;
            cols = HomeBackground.petSky(c);
            dp = c.getResources().getDisplayMetrics().density;
        }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            int w = b.width(), h = b.height();
            p.setShader(new LinearGradient(0, 0, 0, h, cols, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(b, p);
            p.setShader(null);
            // Stars: the same sky every time.
            Random r = new Random(60);
            int n = (int) (w * h / (dp * dp * 2200));
            for (int i = 0; i < n; i++) {
                float sx = r.nextFloat() * w, sy = r.nextFloat() * h;
                float[] sizes = {0.7f, 0.9f, 1.2f, 1.6f};
                float[] alphas = {0.35f, 0.5f, 0.7f, 0.9f};
                p.setColor(0xFFE8E4FF);
                p.setAlpha(Math.round(255 * alphas[r.nextInt(4)]));
                c.drawCircle(sx, sy, sizes[r.nextInt(4)] * dp, p);
            }
            p.setAlpha(255);
            if (planet != null) {
                dst.set(px - ART_L * pr, py - ART_T * pr, px + ART_L * pr, py + ART_B * pr);
                c.drawBitmap(planet, null, dst, art);
            }
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /**
     * The Thrumbo standing on its planet, and the berry bush beside it. It breathes and blinks; a pat
     * shuts its eyes happily and sends hearts up; a berry drops into its mouth and it chews; late at
     * night it naps.
     */
    static final class PetView extends View {
        private static final float IW = 728f, IH = 1184f;
        /** Each foot in the art: left, right, bottom (fractions of the picture). */
        private static final float[][] FEET = {{0.03f, 0.25f, 0.972f}, {0.28f, 0.49f, 0.996f}, {0.68f, 0.87f, 0.982f}};
        private final Bitmap body;
        private final boolean port;
        private final float dp;
        private final Paint art = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path patEyes, napEyes, napSmile, bushShape, bushLeaves;
        private final Drawable heart;
        private final Matrix m = new Matrix();
        final RectF img = new RectF();
        /** The planet under its feet, in this view's coordinates. */
        float planetX, planetY, planetR;
        private final RectF bush = new RectF(), tmp = new RectF();
        private float bushTilt;   // degrees, so the bush stands square on the curve
        private final long start = SystemClock.uptimeMillis();
        private long patAt = -1, eatAt = -1, berryAt = -1;
        private final List<long[]> hearts = new ArrayList<>();   // {start, x·100, y·100}
        int berries = 3;
        boolean nap;
        Runnable onPat, onFeed;
        private int downOn;   // 1 Thrumbo, 2 bush

        PetView(Context c, boolean port) {
            super(c);
            this.port = port;
            dp = c.getResources().getDisplayMetrics().density;
            body = BitmapFactory.decodeResource(getResources(), R.drawable.pd_thrumbo_stand);
            // Shut eyes as filled crescents (thick in the middle, round tapered ends), in the art's own
            // filled style: happy arches when patted awake, a sleepy curve down while it naps.
            patEyes = new Path();
            crescent(patEyes, 107, 365, 145, 365, 126, 324, 348);
            crescent(patEyes, 222, 363, 270, 363, 246, 320, 346);
            napEyes = new Path();
            crescent(napEyes, 107, 349, 145, 349, 126, 378, 360);
            crescent(napEyes, 222, 347, 270, 347, 246, 380, 362);
            napSmile = new Path();
            crescent(napSmile, 136, 470, 182, 470, 159, 500, 482);
            // Three round lobes on a flat base (62 x 50 units, the base on y 46), one clean outline.
            bushShape = new Path();
            bushShape.addCircle(17, 33, 13, Path.Direction.CW);
            Path p = new Path();
            p.addCircle(32, 23, 16, Path.Direction.CW);
            bushShape.op(p, Path.Op.UNION);
            p.reset();
            p.addCircle(47, 32, 12.5f, Path.Direction.CW);
            bushShape.op(p, Path.Op.UNION);
            p.reset();
            p.addRoundRect(new RectF(5, 32, 57, 46), new float[]{0, 0, 0, 0, 7, 7, 7, 7}, Path.Direction.CW);
            bushShape.op(p, Path.Op.UNION);
            bushLeaves = PathParser.createPathFromPathData("M12,29 q5,-5 10,-2 M27,17 q5,-4 10,0 M43,27 q4,-3 8,0");
            heart = c.getDrawable(R.drawable.ic_pd_heart);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            setContentDescription(getContext().getString(R.string.pd_th_cd));
            setClickable(true);
        }

        float feetY() { return img.bottom; }

        /** The planet's top edge at x. */
        float surfaceY(float x) {
            float dx = Math.min(Math.abs(x - planetX), planetR);
            return planetY - (float) Math.sqrt(planetR * planetR - dx * dx);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            float ih = Math.min(h * (port ? 0.56f : 0.54f), 240 * dp);
            float iw = ih * IW / IH;
            // In the middle of the stage, the planet right under it; the bush stands to its right.
            float cx = w * 0.5f;
            float feet = h - (port ? 70 : 84) * dp;
            img.set(cx - iw / 2, feet - ih, cx + iw / 2, feet);
            // The planet's edge passes just behind the feet, so every foot (the far ones stand a little
            // higher in the art) lands on its face, not on the rim's line.
            planetR = Math.max(port ? w * 0.8f : w * 0.62f, 260 * dp);
            planetX = cx;
            planetY = feet - ih * 0.075f + planetR;
            float bw = 62 * dp, bh = 50 * dp;
            float bx = img.right + 16 * dp, bc = bx + bw / 2;
            // Its base sits on the planet at its middle (a little under, on its face like the feet, so the flat base never shows a
            // gap at the ends) and it leans with the curve.
            float by = surfaceY(bc) + 6 * dp;
            bush.set(bx, by - bh, bx + bw, by);
            float dx = Math.max(-planetR * 0.95f, Math.min(planetR * 0.95f, bc - planetX));
            bushTilt = (float) Math.toDegrees(Math.asin(dx / planetR));
        }

        void pat() {
            patAt = SystemClock.uptimeMillis();
            for (int i = 0; i < 2; i++) {
                float x = img.left + img.width() * (0.25f + 0.22f * i);
                float y = img.top + img.height() * 0.2f;
                hearts.add(new long[]{patAt + i * 180L, (long) (x * 100), (long) (y * 100)});
            }
            invalidate();
        }

        void feed() {
            berryAt = SystemClock.uptimeMillis();
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                tmp.set(bush);
                tmp.inset(-10 * dp, -10 * dp);
                downOn = tmp.contains(e.getX(), e.getY()) ? 2 : img.contains(e.getX(), e.getY()) ? 1 : 0;
                return downOn != 0;
            }
            if (e.getAction() == MotionEvent.ACTION_UP && downOn != 0) {
                Runnable r = downOn == 2 ? onFeed : onPat;
                downOn = 0;
                if (r != null) r.run();
                performClick();
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_CANCEL) downOn = 0;
            return downOn != 0;
        }

        @Override public boolean performClick() { return super.performClick(); }

        @Override protected void onDraw(Canvas c) {
            if (img.isEmpty() || body == null) return;
            // Its idle life is ambient: it rests easing off (low battery, hot).
            boolean moving = Motion.on(getContext()) && !Motion.easedOff(getContext()) && isShown();
            long now = SystemClock.uptimeMillis();
            float t = moving ? (now - start) / 1000f : 0f;
            boolean patting = patAt > 0 && now - patAt < 1600;
            boolean eating = eatAt > 0 && now - eatAt < 1400;

            drawBush(c);
            // A soft shadow under the body, and one under each foot so it sits on the ground.
            fill.setColor(0x33000000);
            tmp.set(img.left + img.width() * 0.02f, img.bottom - img.height() * 0.035f,
                    img.left + img.width() * 0.9f, img.bottom + img.height() * 0.012f);
            c.drawOval(tmp, fill);
            fill.setColor(0x59000000);
            for (float[] f : FEET) {
                float fx0 = img.left + img.width() * f[0], fx1 = img.left + img.width() * f[1];
                float fy = img.top + img.height() * f[2], fh = img.height() * 0.018f;
                tmp.set(fx0 - fh * 0.6f, fy - fh * 0.9f, fx1 + fh * 0.6f, fy + fh * 0.7f);
                c.drawOval(tmp, fill);
            }

            c.save();
            if (patting && moving) {
                float k = (now - patAt) / 1600f;
                c.translate(0, (float) -Math.sin(Math.min(1f, k * 3.5f) * Math.PI) * 10 * dp);
            }
            c.rotate(patting ? -4f : 0f, img.centerX(), img.bottom);
            c.scale(1f, 1f + 0.03f * ThrumboIcon.wave(t, nap ? 5.5f : 3.2f), img.centerX(), img.bottom);
            if (eating && moving) c.translate(0, 2 * dp * ThrumboIcon.wave((now - eatAt) / 1000f, 0.28f));
            c.drawBitmap(body, null, img, art);
            boolean shut = patting || nap;
            float lids = shut ? 1f : ThrumboIcon.blink(t);
            // The lids reach a little past the painted eyes, so no dark edge of them peeks out.
            // A plain blink draws its line on the lid; a shut state draws its own eye shape instead,
            // so the two never stack into stray dark bits.
            if (lids > 0.01f) {
                drawLid(c, 0.1264f, 0.2677f, 0.0824f, 0.0608f, lids, !shut);
                drawLid(c, 0.2871f, 0.2601f, 0.1016f, 0.0701f, lids, !shut);
            }
            c.save();
            m.setRectToRect(new RectF(0, 0, IW, IH), img, Matrix.ScaleToFit.FILL);
            c.concat(m);
            if (shut) {
                // Napping it stays asleep through a pat or a berry: sleepy eyes, never the awake grin.
                fill.setColor(0xFF141826);
                fill.setStyle(Paint.Style.FILL_AND_STROKE);
                fill.setStrokeWidth(5);
                fill.setStrokeJoin(Paint.Join.ROUND);
                c.drawPath(nap ? napEyes : patEyes, fill);
                fill.setStyle(Paint.Style.FILL);
            }
            if (nap) {
                fill.setColor(0xFFFDF6F4);
                c.drawRoundRect(96, 418, 220, 532, 46, 46, fill);
                fill.setColor(0xFF8E2A2A);
                if (patting) {
                    fill.setStyle(Paint.Style.FILL_AND_STROKE);
                    fill.setStrokeWidth(4);
                    c.drawPath(napSmile, fill);
                    fill.setStyle(Paint.Style.FILL);
                } else {
                    // A small sleeping "o"; while it eats in its sleep, it chews.
                    float chew = eating && moving ? 4 * ThrumboIcon.wave((now - eatAt) / 1000f, 0.28f) : 0f;
                    c.drawOval(146, 462 + chew, 170, 492 - chew, fill);
                }
            }
            c.restore();
            c.restore();

            // A berry drops into the mouth, then the chewing starts.
            if (berryAt > 0) {
                float k = (now - berryAt) / 500f;
                if (k >= 1f || !moving) { berryAt = -1; eatAt = now; }
                else {
                    float mx = img.left + img.width() * 0.215f, my = img.top + img.height() * 0.40f;
                    fill.setColor(BERRY);
                    fill.setAlpha(Math.round(255 * Math.min(1f, k / 0.3f)));
                    c.drawCircle(mx, my - 46 * dp * (1 - k * k), 6 * dp, fill);
                    fill.setAlpha(255);
                }
            }
            // Hearts float up and fade.
            for (int i = hearts.size() - 1; i >= 0; i--) {
                long[] hh = hearts.get(i);
                float k = (now - hh[0]) / 1300f;
                if (k >= 1f || !moving) { hearts.remove(i); continue; }
                if (k < 0) continue;
                float s = (0.5f + 0.65f * k) * 18 * dp;
                float x = hh[1] / 100f, y = hh[2] / 100f - 64 * dp * k;
                heart.setBounds((int) (x - s / 2), (int) (y - s / 2), (int) (x + s / 2), (int) (y + s / 2));
                heart.setAlpha(Math.round(255 * (k < 0.2f ? k / 0.2f : 1f - (k - 0.2f) / 0.8f)));
                heart.draw(c);
            }
            if (nap && moving) {
                fill.setColor(CREAM);
                fill.setTypeface(PdUi.inter(getContext(), 800));
                for (int i = 0; i < 2; i++) {
                    float k = ((t + 2.6f - i * 1.3f) % 2.6f) / 2.6f;
                    fill.setTextSize((14 - i * 3) * dp);
                    fill.setAlpha(Math.round(255 * Math.max(0, k < 0.3f ? k / 0.3f : 1f - (k - 0.3f) / 0.7f)));
                    c.drawText("z", img.left + img.width() * 0.55f + k * 14 * dp + i * 8 * dp,
                            img.top + img.height() * 0.12f - k * 30 * dp - i * 10 * dp, fill);
                }
                fill.setAlpha(255);
            }
            if (moving) postInvalidateOnAnimation();
        }

        private void drawLid(Canvas c, float x, float y, float w, float h, float shut, boolean withLine) {
            float l = img.left + img.width() * x, tp = img.top + img.height() * y;
            float r = l + img.width() * w, b = tp + img.height() * h * shut;
            fill.setColor(0xFFFDF6F4);
            tmp.set(l, tp, r, b);
            c.drawOval(tmp, fill);
            // Also while napping or patted: a lid with no line read as eyes gone, not shut.
            if (withLine && shut > 0.6f) {
                line.setColor(0xFF141826);
                line.setStrokeWidth(1.6f * dp);
                c.drawArc(tmp, 20, 140, false, line);
            }
        }

        /** A closed crescent from (x0,y0) to (x1,y1): outer curve through cy, inner curve back through iy. */
        private static void crescent(Path p, float x0, float y0, float x1, float y1, float cx, float cy, float iy) {
            p.moveTo(x0, y0);
            p.quadTo(cx, cy, x1, y1);
            p.quadTo(cx, iy, x0, y0);
            p.close();
        }

        private void drawBush(Canvas c) {
            c.save();
            c.rotate(bushTilt, bush.centerX(), bush.bottom);
            // A soft contact shadow on the ground, like the Thrumbo's.
            fill.setColor(0x4D000000);
            tmp.set(bush.left + bush.width() * 0.04f, bush.bottom - 3.5f * dp, bush.right - bush.width() * 0.04f, bush.bottom + 2.5f * dp);
            c.drawOval(tmp, fill);
            c.translate(bush.left, bush.top);
            c.scale(bush.width() / 62f, bush.height() / 50f);
            fill.setColor(0xFF3E6A3A);
            c.drawPath(bushShape, fill);
            c.save();
            c.clipPath(bushShape);
            // Light from the upper left (the same side as the Thrumbo's), shade along the base.
            fill.setColor(0xFF5C8F4C);
            c.drawCircle(13, 28, 8, fill);
            c.drawCircle(27, 17, 10, fill);
            c.drawCircle(43, 27, 7.5f, fill);
            fill.setColor(0xFF7DB062);
            c.drawCircle(25, 13, 4.5f, fill);
            c.drawCircle(11, 25, 3.5f, fill);
            fill.setColor(0xFF2B4B2C);
            c.drawRect(0, 40, 62, 50, fill);
            c.restore();
            line.setColor(0xFF141826);
            line.setStrokeWidth(2.6f);
            c.drawPath(bushShape, line);
            line.setColor(0xFF2B4B2C);
            line.setStrokeWidth(1.8f);
            c.drawPath(bushLeaves, line);
            // The berries still left today.
            float[][] at = {{20, 36}, {34, 29}, {46, 37}};
            for (int i = 0; i < Math.min(berries, at.length); i++) {
                fill.setColor(0xFF141826);
                c.drawCircle(at[i][0], at[i][1], 6.2f, fill);
                fill.setColor(BERRY);
                c.drawCircle(at[i][0], at[i][1], 5, fill);
                fill.setColor(0xFFF7B3BE);
                c.drawCircle(at[i][0] - 1.5f, at[i][1] - 1.5f, 1.4f, fill);
            }
            c.restore();
        }
    }
}
