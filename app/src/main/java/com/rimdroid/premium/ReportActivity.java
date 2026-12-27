package com.rimdroid.premium;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.rimdroid.Haptics;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * Report a problem (D1): what happened, how to make it happen (optional), the log (on), a
 * screenshot (optional) and a Discord name (optional, so we can answer). "What gets sent" opens
 * the info block. Send goes to the Rimverse Discord; "Share instead" is the old share sheet.
 */
public class ReportActivity extends AppCompatActivity {
    /** The launcher's Tap on every pressable view (see TouchHaptics). */
    private TouchHaptics touchHaptics;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (touchHaptics == null) touchHaptics = new TouchHaptics(getWindow().getDecorView());
        touchHaptics.onTouch(e);
        return super.dispatchTouchEvent(e);
    }

    public static final String EXTRA_INSTANCE = "instance";
    public static final String EXTRA_AREA = "area";
    /** Text to start the "What happened" field with (D8: "Problem with RimWorld build ..."). */
    public static final String EXTRA_WHAT = "what";
    private static final int WHAT_MIN = 10, WHAT_MAX = 1000;

    private GameInstance gi;
    private EditText what, steps, discord;
    private LinearLayout matches;
    private int lookupGen;
    private final Runnable lookup = this::lookUpMatches;
    private MaterialSwitch withLog;
    private Uri screenshot;
    private LinearLayout shotRow;
    private TextView send, error;
    private boolean sending;
    private ActivityResultLauncher<PickVisualMediaRequest> pick;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());

    @Override
    protected void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        HomeBackground.applyAccent(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        String name = getIntent().getStringExtra(EXTRA_INSTANCE);
        gi = name != null ? new GameInstance(name) : null;
        boolean port = PdUi.portrait(this);
        pick = registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
            if (uri != null) { screenshot = uri; updateShot(); }
        });

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0E0F11);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(PdUi.dp(this, 8), 0, PdUi.dp(this, 16), 0);
        ImageView back = PdUi.iconButton(this, R.drawable.ic_pd_back, getString(R.string.pd_back), v -> finish());
        back.setBackground(PdUi.pressable(this, new android.graphics.drawable.ColorDrawable(0), PdUi.BUTTON_RADIUS));
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(PdUi.dp(this, 48), PdUi.dp(this, 48));
        backLp.setMarginEnd(PdUi.dp(this, 6));   // a gap, so the pressed tile never touches the title
        top.addView(back, backLp);
        TextView title = PdUi.oneLine(PdUi.text(this, getString(R.string.pd_rp_title), 16, 700, PdUi.TEXT));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.setMarginStart(PdUi.dp(this, 4));
        top.addView(title, tlp);
        root.addView(top, new LinearLayout.LayoutParams(-1, PdUi.dp(this, 52)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        PdUi.fadeV(scroll);
        FrameLayout center = new FrameLayout(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(PdUi.dp(this, 16), PdUi.dp(this, 4), PdUi.dp(this, 16), PdUi.dp(this, 16));
        center.addView(col, new FrameLayout.LayoutParams(Math.min(getResources().getDisplayMetrics().widthPixels,
                PdUi.dp(this, 680)), -2, Gravity.CENTER_HORIZONTAL));
        scroll.addView(center);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        what = field(getString(R.string.pd_rp_what), 4, WHAT_MAX);
        String start = getIntent().getStringExtra(EXTRA_WHAT);
        if (start != null) { what.setText(start); what.setSelection(what.length()); }
        what.setMinHeight(PdUi.dp(this, 112));
        col.addView(what, fieldLp(0, -2));
        // D9: open bug posts that match what they're typing, each with a one-tap +1.
        matches = new LinearLayout(this);
        matches.setOrientation(LinearLayout.VERTICAL);
        matches.setVisibility(View.GONE);
        col.addView(matches, fieldLp(10, -2));
        steps = field(getString(R.string.pd_rp_steps), 3, 1000);
        steps.setMinHeight(PdUi.dp(this, 88));
        col.addView(steps, fieldLp(10, -2));

        LinearLayout g = PdUi.group(this);
        withLog = PdUi.toggle(this, true);
        LinearLayout lr = PdUi.row(this, getString(R.string.pd_rp_log), getString(R.string.pd_rp_log_meta), withLog);
        lr.setOnClickListener(v -> withLog.toggle());
        PdUi.addRow(g, lr);
        shotRow = PdUi.linkRow(this, getString(R.string.pd_rp_shot), getString(R.string.pd_rp_shot_none), v -> {
            if (screenshot != null) { screenshot = null; updateShot(); return; }
            pick.launch(new PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
        });
        PdUi.addRow(g, shotRow);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, -2);
        glp.topMargin = PdUi.dp(this, 14);
        col.addView(g, glp);

        discord = field(getString(R.string.pd_rp_discord), 1, 40);
        discord.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        // In long languages the hint takes two lines, so its end ("optional") is never cut off.
        discord.setHorizontallyScrolling(false);
        discord.setMaxLines(3);
        discord.setMinHeight(PdUi.dp(this, 52));
        discord.setPaddingRelative(PdUi.dp(this, 16), PdUi.dp(this, 8), PdUi.dp(this, 16), PdUi.dp(this, 8));
        col.addView(discord, fieldLp(14, -2));

        col.addView(infoBlock(), fieldLp(14, -2));
        TextView privacy = PdUi.text(this, getString(R.string.pd_rp_privacy), 13, 600, PdUi.MUTED);
        privacy.setMinHeight(PdUi.dp(this, 44));
        privacy.setGravity(Gravity.CENTER_VERTICAL);
        privacy.setBackground(PdUi.pressable(this, new android.graphics.drawable.ColorDrawable(0), PdUi.BUTTON_RADIUS));
        privacy.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.pd_privacy_url)))); }
            catch (Exception e) { android.util.Log.w("RimDroid", "opening the privacy page: " + e.getClass().getSimpleName()); }
        });
        col.addView(privacy, fieldLp(0, -2));

        error = PdUi.text(this, "", 13, 400, PdUi.AMBER_TEXT);
        error.setVisibility(View.GONE);
        col.addView(error, fieldLp(10, -2));

        int h = getResources().getDimensionPixelSize(R.dimen.pd_play_height);
        TextView share = PdUi.ghostButton(this, getString(R.string.pd_rp_share), v -> {
            setResult(RESULT_FIRST_USER);   // Home opens its share sheet
            finish();
        });
        send = PdUi.primaryButton(this, getString(R.string.pd_rp_send), v -> send());
        // "Share instead" is long in some languages, "Send" short: they share the line by what each needs.
        float shareNeeds = PdUi.need(share), sendNeeds = PdUi.need(send);
        LinearLayout bar = new PairBar(this, h, PdUi.dp(this, 10), 0.5f, PdUi.fitOneLine(share), () -> shareNeeds,
                PdUi.fitOneLine(send), () -> sendNeeds);
        bar.setPadding(PdUi.dp(this, 12), PdUi.dp(this, 10), PdUi.dp(this, 12), PdUi.dp(this, port ? 14 : 10));
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { finish(); }
        });
        what.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                updateSend();
                ui.removeCallbacks(lookup);
                lookupGen++;
                if (words(s.toString()) >= 3) ui.postDelayed(lookup, 600);
                else matches.setVisibility(View.GONE);
            }
        });
        if (saved != null) restore(saved);
        updateSend();
    }

    private static final String STATE_WHAT = "rp_what", STATE_STEPS = "rp_steps", STATE_DISCORD = "rp_discord",
            STATE_LOG = "rp_log", STATE_SHOT = "rp_shot";

    /** Android may close the app while the picture picker is open (little memory): what was typed so far stays. */
    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_WHAT, what.getText().toString());
        out.putString(STATE_STEPS, steps.getText().toString());
        out.putString(STATE_DISCORD, discord.getText().toString());
        out.putBoolean(STATE_LOG, withLog.isChecked());
        out.putParcelable(STATE_SHOT, screenshot);
    }

    private void restore(Bundle saved) {
        what.setText(saved.getString(STATE_WHAT, ""));
        what.setSelection(what.length());
        steps.setText(saved.getString(STATE_STEPS, ""));
        discord.setText(saved.getString(STATE_DISCORD, ""));
        withLog.setChecked(saved.getBoolean(STATE_LOG, true));
        screenshot = androidx.core.os.BundleCompat.getParcelable(saved, STATE_SHOT, Uri.class);
        updateShot();
    }

    private static int words(String s) {
        String t = s.trim();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }

    private void lookUpMatches() {
        String typed = what.getText().toString().trim();
        int gen = lookupGen;
        new Thread(() -> {
            List<KnownIssues.Issue> found = KnownIssues.match(typed, 2);
            ui.post(() -> { if (!isFinishing() && gen == lookupGen) showMatches(found); });
        }, "rd-report-match").start();
    }

    private void showMatches(List<KnownIssues.Issue> found) {
        matches.removeAllViews();
        if (found.isEmpty()) { matches.setVisibility(View.GONE); return; }
        TextView head = PdUi.text(this, getString(R.string.pd_rp_match_head), 13, 600, PdUi.MUTED);
        head.setPadding(PdUi.dp(this, 4), 0, 0, PdUi.dp(this, 8));
        matches.addView(head);
        LinearLayout g = PdUi.group(this);
        for (KnownIssues.Issue is : found) {
            TextView it = PdUi.ghostButton(this, getString(R.string.pd_rp_this_is_it), null);
            it.setPadding(PdUi.dp(this, 14), 0, PdUi.dp(this, 14), 0);
            it.setMinHeight(PdUi.dp(this, 44));
            LinearLayout row = PdUi.row(this, is.title, statusLabel(is.status), it);
            it.setOnClickListener(v -> plusOne(is, it, row));
            PdUi.addRow(g, row);
        }
        matches.addView(g, new LinearLayout.LayoutParams(-1, -2));
        matches.setVisibility(View.VISIBLE);
    }

    private String statusLabel(String status) {
        switch (status) {
            case "confirmed": return getString(R.string.pd_rp_st_confirmed);
            case "fixed_next_build": return getString(R.string.pd_rp_st_fixed_next);
            default: return getString(R.string.pd_rp_st_open);
        }
    }

    private void plusOne(KnownIssues.Issue is, TextView button, View row) {
        button.setEnabled(false);
        button.setAlpha(0.45f);
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            KnownIssues.PlusOne r = KnownIssues.plusOne(app, is.id, ReportSender.info(app, gi));
            ui.post(() -> {
                if (isFinishing()) return;
                button.setEnabled(true);
                button.setAlpha(1f);
                switch (r.kind) {
                    case ADDED:
                    case ALREADY: {
                        Haptics.play(this, Haptics.SUCCESS);
                        String url = r.url != null && !r.url.isEmpty() ? r.url : is.url;
                        Sheet sh = new Sheet(this, getString(R.string.pd_rp_plus_done)).icon(R.drawable.ic_pd_s_check, Sheet.TINT_OK)
                                .message(getString(R.string.pd_rp_plus_meta));
                        if (url != null && !url.isEmpty()) sh.item(R.drawable.ic_pd_s_link, getString(R.string.pd_rp_open_discord), () -> {
                            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception e) { android.util.Log.w("RimDroid", "opening Discord: " + e.getClass().getSimpleName()); }
                            finish();
                        });
                        sh.ok(getString(R.string.pd_rp_done), this::finish).show();
                        break;
                    }
                    case GONE:
                        ((ViewGroup) row.getParent()).removeView(row);
                        showError(getString(R.string.pd_rp_plus_gone));
                        break;
                    default:
                        showError(r.message != null ? r.message : getString(R.string.pd_report_failed));
                }
            });
        }, "rd-report-plus1").start();
    }

    private EditText field(String hint, int lines, int max) {
        // Keep the platform EditText style (focus, touch, selection) and dress it like PdField.
        // new EditText(ctx, null, 0, R.style.PdField) drops editTextStyle, so the field never takes focus.
        EditText e = new EditText(this);
        e.setTypeface(PdUi.inter(this, 400));
        e.setTextColor(getColor(R.color.pd_text));
        e.setHintTextColor(getColor(R.color.pd_text_faint));
        e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
        e.setBackgroundResource(R.drawable.pd_field);
        int ph = PdUi.dp(this, 16), pv = PdUi.dp(this, lines > 1 ? 12 : 0);
        e.setPaddingRelative(ph, pv, ph, pv);
        e.setTextCursorDrawable(null);
        e.setHint(hint);
        e.setFilters(new InputFilter[]{ new InputFilter.LengthFilter(max) });
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | (lines > 1 ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN);
        if (lines > 1) {
            e.setGravity(Gravity.TOP | Gravity.START);
            // Grows with what is typed, and with a hint that needs more lines at large text.
            e.setMinLines(lines);
            e.setMaxLines(lines * 2);
            PdUi.fadeV(e, 12);
        }
        return e;
    }

    private LinearLayout.LayoutParams fieldLp(int topDp, int heightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, heightDp < 0 ? -2 : PdUi.dp(this, heightDp));
        lp.topMargin = PdUi.dp(this, topDp);
        return lp;
    }

    /** "What gets sent": collapsed; a tap shows the info lines. */
    private View infoBlock() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView head = PdUi.text(this, getString(R.string.pd_rp_info) + "  ▾", 13, 600, PdUi.MUTED);
        head.setMinHeight(PdUi.dp(this, 44));
        head.setGravity(Gravity.CENTER_VERTICAL);
        box.addView(head);
        TextView lines = PdUi.text(this, "", 12, 400, PdUi.MUTED);
        lines.setLineSpacing(PdUi.dp(this, 2), 1f);
        lines.setVisibility(View.GONE);
        box.addView(lines);
        // One line with the number of changed settings, one with that of changed mods; a tap opens the names.
        TextView[] changed = fold(box), modded = fold(box);
        head.setOnClickListener(v -> {
            boolean open = lines.getVisibility() != View.VISIBLE;
            head.setText(getString(R.string.pd_rp_info) + (open ? "  ▴" : "  ▾"));
            if (open && lines.length() == 0) {
                new Thread(() -> {
                    JsonObject info = ReportSender.info(getApplicationContext(), gi);
                    StringBuilder sb = new StringBuilder();
                    for (Map.Entry<String, JsonElement> e : info.entrySet()) {
                        if (sb.length() > 0) sb.append('\n');
                        JsonElement val = e.getValue();
                        String s = val.isJsonArray() ? (val.getAsJsonArray().size() == 0 ? "-" : join(val)) : val.getAsString();
                        sb.append(label(e.getKey())).append(": ").append(s);
                    }
                    sb.append('\n').append(getString(R.string.pd_rpi_last_game)).append(": ").append(getString(R.string.pd_rpi_last_game_val));
                    // The full set of logs, by name (LogExporter): the switch above turns all of it off.
                    sb.append('\n').append(getString(R.string.pd_rp_log)).append(": ").append(getString(R.string.pd_rpi_logs))
                            .append(" (Player.log, dotnet.log, logcat, Prefs.xml, ModsConfig.xml)");
                    java.util.List<ChangedSettings.One> moved = ChangedSettings.of(this, gi);
                    StringBuilder settings = new StringBuilder();
                    for (ChangedSettings.One o : moved)
                        settings.append(settings.length() == 0 ? "" : "\n").append(o.label).append(": ").append(o.shown);
                    com.google.gson.JsonArray mods = ModHistory.sent(gi);
                    String mod = ModHistorySheet.lines(this, mods);
                    ui.post(() -> {
                        lines.setText(sb);
                        // Closed again meanwhile: they come with the next opening.
                        fill(changed, R.string.pd_rpi_changed, moved.size(), settings, lines.getVisibility());
                        fill(modded, R.string.pd_rpi_mod_history, mods.size(), mod, lines.getVisibility());
                    });
                }, "rd-report-info").start();
            }
            lines.setVisibility(open ? View.VISIBLE : View.GONE);
            for (TextView[] f : new TextView[][] { changed, modded }) {
                f[0].setVisibility(open && f[0].length() > 0 ? View.VISIBLE : View.GONE);
                if (!open && f[1].getVisibility() == View.VISIBLE) f[0].performClick();
            }
        });
        return box;
    }

    /** Two hidden texts under each other: a line to tap, and what it opens. */
    private TextView[] fold(LinearLayout box) {
        TextView head = PdUi.text(this, "", 12, 600, PdUi.MUTED);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinHeight(PdUi.dp(this, 44));
        head.setVisibility(View.GONE);
        box.addView(head);
        TextView names = PdUi.text(this, "", 12, 400, PdUi.MUTED);
        names.setLineSpacing(PdUi.dp(this, 2), 1f);
        names.setVisibility(View.GONE);
        box.addView(names);
        return new TextView[] { head, names };
    }

    /** "Settings you changed: 3", opening to "UI size: Larger" and so on; nothing for none. */
    private void fill(TextView[] fold, int title, int count, CharSequence names, int visibility) {
        if (count == 0) return;
        String label = getString(title) + ": " + count;
        fold[0].setText(label + "  ▾");
        fold[1].setText(names);
        fold[0].setOnClickListener(v -> {
            boolean open = fold[1].getVisibility() != View.VISIBLE;
            fold[0].setText(label + (open ? "  ▴" : "  ▾"));
            fold[1].setVisibility(open ? View.VISIBLE : View.GONE);
        });
        fold[0].setVisibility(visibility);
    }

    private static String join(JsonElement arr) {
        StringBuilder sb = new StringBuilder();
        for (JsonElement e : arr.getAsJsonArray()) { if (sb.length() > 0) sb.append(", "); sb.append(e.getAsString()); }
        return sb.toString();
    }

    private String label(String key) {
        switch (key) {
            case "appVersion": return getString(R.string.pd_rpi_app);
            case "modVersion": return "Mobile UI";
            case "gameVersion": return getString(R.string.pd_set_rimworld);
            case "device": return getString(R.string.pd_rpi_phone);
            case "android": return "Android";
            case "chip": return getString(R.string.pd_rpi_chip);
            case "ramGb": return getString(R.string.pd_rpi_memory);
            case "gpuDriver": return getString(R.string.pd_rpi_graphics);
            case "mods": return getString(R.string.pd_sc_mods);
            case "build": return getString(R.string.pd_rpi_build);
            case "channel": return getString(R.string.pd_rpi_updates);
            default: return key;
        }
    }

    private void updateShot() {
        PdUi.setValue(shotRow, getString(screenshot != null ? R.string.pd_rp_shot_added : R.string.pd_rp_shot_none));
    }

    private void updateSend() {
        boolean ok = !sending && what.getText().toString().trim().length() >= WHAT_MIN;
        send.setEnabled(ok);
        send.setAlpha(ok ? 1f : 0.45f);
    }

    private void showError(CharSequence s) {
        Haptics.play(this, Haptics.ERROR);
        error.setText(s);
        error.setVisibility(View.VISIBLE);
    }

    private void send() {
        String w = what.getText().toString().trim();
        if (w.length() < WHAT_MIN) { showError(getString(R.string.pd_rp_too_short)); return; }
        sending = true;
        updateSend();
        send.setText(R.string.pd_rp_sending);
        error.setVisibility(View.GONE);
        JsonObject report = new JsonObject();
        OurPhone.sign(this, report);
        report.addProperty("what", w);
        String st = steps.getText().toString().trim();
        if (!st.isEmpty()) report.addProperty("steps", st);
        String dn = discord.getText().toString().trim();
        if (!dn.isEmpty()) report.addProperty("discordName", dn);
        String area = getIntent().getStringExtra(EXTRA_AREA);
        report.addProperty("area", area != null ? area : "launcher");
        boolean log = withLog.isChecked();
        Uri shot = screenshot;
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            report.add("info", ReportSender.info(app, gi));
            ChangedSettings.addTo(report, app, gi);
            ModHistory.addTo(report, gi);
            File dir = ReportSender.build(app, gi, report, log, shot, null);
            ReportSender.Outcome o = dir == null ? null : ReportSender.sendBuilt(app, dir);
            ui.post(() -> done(o));
        }, "rd-report-send").start();
    }

    private void done(ReportSender.Outcome o) {
        if (isFinishing()) return;
        sending = false;
        send.setText(R.string.pd_rp_send);
        updateSend();
        if (o == null) { showError(getString(R.string.pd_report_failed)); return; }
        switch (o.kind) {
            case SENT: {
                Haptics.play(this, Haptics.SUCCESS);
                ReportSheets.sent(this, o.code, o.url, this::finish);
                break;
            }
            case QUEUED:
                ReportJob.schedule(getApplicationContext());
                new Sheet(this, getString(R.string.pd_rp_queued)).icon(R.drawable.ic_pd_s_cloudoff, Sheet.TINT_AMBER).message(getString(R.string.pd_rp_queued_meta))
                        .ok(getString(R.string.pd_rp_done), this::finish).show();
                break;
            case REFUSED:
                showError(o.message != null ? o.message : getString(R.string.pd_report_failed));
                break;
        }
    }
}
