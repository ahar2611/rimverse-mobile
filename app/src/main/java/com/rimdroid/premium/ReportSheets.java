package com.rimdroid.premium;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.Haptics;
import com.rimdroid.R;

import java.util.List;

/** The sheets around a sent report: its code, our answer to it, and the list of reports sent (ReportBook). */
final class ReportSheets {
    private ReportSheets() {}

    /** "Sent. Thanks!", the report's code with Copy, and the Discord post. {@code done} runs when it closes (may be null). */
    static void sent(Activity a, String code, String url, Runnable done) {
        Sheet sh = new Sheet(a, a.getString(R.string.pd_rp_sent)).icon(R.drawable.ic_pd_s_check, Sheet.TINT_OK);
        if (code != null) sh.content(codeRow(a, code, a.getString(R.string.pd_rb_code_meta)));
        openInDiscord(a, sh, url);
        if (done != null) sh.onClose(done);
        sh.ok(a.getString(R.string.pd_rp_done), null).show();
    }

    /** We answered a report, or it's fixed in the next build: shown once on Home. */
    static void news(Activity a, ReportBook.Entry e) {
        ReportBook.seen(a, e.code());
        show(a, e, a.getString(R.string.pd_rb_news), R.drawable.ic_pd_s_info, Sheet.TINT_OK);
    }

    private static void show(Activity a, ReportBook.Entry e, String title, int icon, int tint) {
        StringBuilder m = new StringBuilder();
        if (!title.equals(name(a, e))) m.append(name(a, e)).append("\n");
        m.append(status(a, e));
        List<String> answers = e.answers();
        for (String t : answers) m.append("\n\n").append(t);
        if (answers.isEmpty() && !ReportBook.FIXED.equals(e.status())) m.append("\n\n").append(a.getString(R.string.pd_rb_no_answer));
        Sheet sh = new Sheet(a, title).icon(icon, tint).message(m)
                .content(codeRow(a, e.code(), null));
        openInDiscord(a, sh, e.url());
        sh.ok(a.getString(R.string.pd_rp_done), null).show();
    }

    /** Settings > Your reports: each with its code, day and where it stands; a tap opens the answers. */
    static void list(Activity a) {
        LinearLayout g = PdUi.group(a);
        Sheet sh = new Sheet(a, a.getString(R.string.pd_rb_title)).icon(R.drawable.ic_pd_s_doc, Sheet.TINT_AMBER);
        for (ReportBook.Entry e : ReportBook.entries(a)) {
            String day = android.text.format.DateUtils.formatDateTime(a, e.at(),
                    android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_ABBREV_MONTH);
            PdUi.addRow(g, PdUi.linkRow(a, name(a, e), e.code() + " · " + day, status(a, e), v -> {
                ReportBook.seen(a, e.code());
                sh.dismiss();
                show(a, e, name(a, e), R.drawable.ic_pd_s_doc, Sheet.TINT_AMBER);
            }));
        }
        sh.content(g).ok(a.getString(R.string.pd_rp_done), null).show();
    }

    /** What the player wrote, or which one-tap report it was. */
    private static String name(Activity a, ReportBook.Entry e) {
        if (!e.title().isEmpty()) return e.title();
        return a.getString(ReportSender.KIND_CRASH.equals(e.kind()) ? R.string.pd_crash_title
                : ReportSender.KIND_SEND.equals(e.kind()) ? R.string.pd_perf_send : R.string.pd_rp_title);
    }

    static String status(Activity a, ReportBook.Entry e) {
        switch (e.status()) {
            case "confirmed": return a.getString(R.string.pd_rp_st_confirmed);
            case ReportBook.FIXED: return a.getString(R.string.pd_rp_st_fixed_next);
            case "wont_fix": return a.getString(R.string.pd_rb_wont_fix);
            default: return a.getString(R.string.pd_rp_st_open);
        }
    }

    private static View codeRow(Activity a, String code, String meta) {
        TextView copy = PdUi.ghostButton(a, a.getString(R.string.pd_rb_copy), null);
        copy.setMinHeight(PdUi.dp(a, 44));
        // Room for both words from the start, or "Copied" would wrap the code beside it and the sheet would jump.
        copy.setMinWidth((int) Math.ceil(Math.max(copy.getPaint().measureText(a.getString(R.string.pd_rb_copy)),
                copy.getPaint().measureText(a.getString(R.string.pd_rb_copied)))) + copy.getPaddingLeft() + copy.getPaddingRight());
        copy.setOnClickListener(v -> {
            ClipboardManager cm = a.getSystemService(ClipboardManager.class);
            if (cm == null) return;
            cm.setPrimaryClip(ClipData.newPlainText("Rimverse report", code));
            copy.setText(R.string.pd_rb_copied);
            Haptics.play(a, Haptics.SUCCESS);
        });
        LinearLayout row = PdUi.row(a, code, meta, copy);
        LinearLayout g = PdUi.group(a);
        PdUi.addRow(g, row);
        return g;
    }

    private static void openInDiscord(Activity a, Sheet sh, String url) {
        if (url == null || !url.startsWith("https://")) return;
        sh.item(R.drawable.ic_pd_s_link, a.getString(R.string.pd_rp_open_discord), () -> {
            try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception e) { android.util.Log.w("RimDroid", "opening Discord: " + e.getClass().getSimpleName()); }
        });
    }
}
