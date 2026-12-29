package com.rimdroid.premium;

import android.content.Context;
import android.content.res.Configuration;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.InstanceSettings;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.game.GameLanguage;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * The settings that aren't at their normal, for the reports a player sends (D19, Dec 25): a page with text
 * lying on text took a day to work out, because the report didn't say that one old switch was on.
 *
 * <p>The in-game ones come from the mod's own settings file, which leaves out nearly everything that is at
 * its normal. A few values stand in it all the same, so each is compared with the normal in
 * assets/mod-settings.json (made by tools/settings_names.py in the mod's repository, copied here when
 * settings are added). A name that isn't in that list is left out, and so is every list the file holds
 * (pinned and favorite buttons). The launcher's own: only those that change the picture or the speed.
 *
 * <p>Goes along with bug reports, crash reports and Send to devs, and is shown in "What gets sent". Never
 * with the results of games or the answers to "How did it run?".
 */
public final class ChangedSettings {
    private static final String TAG = "RimDroid/Changed";
    /** What the report service takes. */
    static final int MOST = 60, LONGEST = 40;

    private ChangedSettings() {}

    /** One setting that isn't at its normal. */
    static final class One {
        /** Sent: the mod's own name for it, or a launcher setting's English one. */
        final String name;
        /** Sent: true, false, a number or a short text. */
        final Object value;
        /** The same two as the player reads them. */
        final String label, shown;

        One(String name, Object value, String label, String shown) {
            this.name = name; this.value = value; this.label = label; this.shown = shown;
        }
    }

    /** A setting the mod has, from assets/mod-settings.json. */
    static final class Known {
        final String name, label;
        final Object normal;       // Boolean or BigDecimal
        final String[] choices;    // the words for 0, 1, 2 or for off, on; null = a switch or a number
        Known(String name, String label, Object normal, String[] choices) {
            this.name = name; this.label = label; this.normal = normal; this.choices = choices;
        }
    }

    /** The player's words for the mod's English ones, and for on and off. */
    static final class Words {
        final Map<String, String> own;
        final String on, off;
        Words(Map<String, String> own, String on, String off) { this.own = own; this.on = on; this.off = off; }
        String of(String english) {
            String s = own.get(english);
            return s != null && !s.isEmpty() ? s : english;
        }
    }

    // ---- For the launcher ----

    /** Adds what was changed to a report; nothing when nothing was. Call off the UI thread. */
    static void addTo(JsonObject report, Context c, GameInstance gi) {
        JsonArray a = json(of(c, gi));
        if (a.size() > 0) report.add("changed", a);
    }

    /** Everything that isn't at its normal, in the mod's order, the launcher's own last. Call off the UI thread. */
    static List<One> of(Context c, GameInstance gi) {
        return of(c, gi, words(c, gi));
    }

    /** One line in English for report.txt. */
    public static String line(Context c, GameInstance gi) {
        StringBuilder sb = new StringBuilder();
        for (One o : of(english(c), gi, new Words(Collections.emptyMap(), "on", "off"))) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(o.label).append(" (").append(o.shown).append(')');
        }
        return sb.length() == 0 ? "nothing" : sb.toString();
    }

    private static List<One> of(Context c, GameInstance gi, Words w) {
        List<One> l = new ArrayList<>();
        if (gi == null) return l;
        try {
            File f = file(new File(gi.getUserDataDir(), "Config"));
            if (f != null) l.addAll(mod(known(c), values(Files.readAllBytes(f.toPath())), w));
        } catch (Throwable t) {
            Log.w(TAG, "the mod's settings can't be read: " + t);
        }
        try {
            launcher(c, gi, w, l);
        } catch (Throwable t) {
            Log.w(TAG, "the launcher's settings can't be read: " + t);
        }
        return l.size() > MOST ? l.subList(0, MOST) : l;
    }

    /** The launcher's own settings that change the picture or the speed. The preset is in the session already. */
    private static void launcher(Context c, GameInstance gi, Words w, List<One> to) {
        Context en = english(c);
        for (BuiltInExtras.Group g : BuiltInExtras.GROUPS) if (!BuiltInExtras.on(g)) own(to, c, en, w, g.name, false);
        InstanceSettings is = gi.settings();
        // Not when the launcher itself chose the smallest pictures (LowMemory).
        if (is.getTexTier() == InstanceSettings.TEX_ULTRA && !LowMemory.smallPictures()) own(to, c, en, w, R.string.pd_set_small_pics, true);
        if (!PerfPreset.easeOffSwitch()) own(to, c, en, w, R.string.pd_perf_low, false);
        if (!PerfPreset.sleepWhenPaused()) own(to, c, en, w, R.string.pd_perf_sleep, false);
        if (SpeedupTrial.switchedOn()) own(to, c, en, w, R.string.pd_perf_try, true);
        if (!SeamlessStart.switchedOn()) own(to, c, en, w, R.string.pd_set_seamless, false);
        String size = drawnAt(is.hasRenderScale(), is.getRenderScalePercent(), Sharpness.automatic(c));
        if (size != null) to.add(new One(plain(en.getString(R.string.pd_sharp_title)), size, c.getString(R.string.pd_sharp_title), size));
        if (is.getTextScale() != 120) {
            String percent = is.getTextScale() + " %";
            to.add(new One(plain(en.getString(R.string.text_scale_label)), percent, c.getString(R.string.text_scale_label), percent));
        }
    }

    private static void own(List<One> to, Context c, Context en, Words w, int name, boolean on) {
        to.add(new One(plain(en.getString(name)), on, c.getString(name), on ? w.on : w.off));
    }

    private static Context english(Context c) {
        Configuration cf = new Configuration(c.getResources().getConfiguration());
        cf.setLocale(Locale.ENGLISH);
        return c.createConfigurationContext(cf);
    }

    private static List<Known> known(Context c) throws java.io.IOException {
        try (InputStream in = c.getAssets().open("mod-settings.json")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return known(out.toString("UTF-8"));
        }
    }

    /** The mod's own translations, so a setting has the name its page in the game shows. */
    private static Words words(Context c, GameInstance gi) {
        Map<String, String> own = new HashMap<>();
        try {
            File langs = new File(gi.getGamePath(), "Mods/RimWorldMobileUI/Languages");
            String folder = GameLanguage.folderFor(c.getResources().getConfiguration().getLocales().get(0), langs);
            if (folder != null && !"English".equals(folder)) own = pairs(
                    values(Files.readAllBytes(keyed(langs, "English").toPath())),
                    values(Files.readAllBytes(keyed(langs, folder).toPath())));
        } catch (Throwable t) {
            Log.w(TAG, "no translated names: " + t);
        }
        return new Words(own, c.getString(R.string.vk_compat_on), c.getString(R.string.vk_compat_off));
    }

    private static File keyed(File langs, String folder) {
        return new File(langs, folder + "/Keyed/RimverseMobileUI.xml");
    }

    // ---- The rules ----

    /** Sharpness as a report says it: the player's own size, or null when that is what Automatic draws here anyway. */
    static String drawnAt(boolean own, int percent, int automatic) {
        return own && percent != automatic ? percent + " %" : null;
    }

    static JsonArray json(List<One> list) {
        JsonArray a = new JsonArray();
        for (One one : list) {
            JsonObject o = new JsonObject();
            o.addProperty("name", one.name);
            if (one.value instanceof Boolean) o.addProperty("value", (Boolean) one.value);
            else if (one.value instanceof Number) o.addProperty("value", (Number) one.value);
            else o.addProperty("value", String.valueOf(one.value));
            a.add(o);
        }
        return a;
    }

    /** The mod's settings file (Mod_&lt;its folder&gt;_MobileUiMod.xml), the newest if the folder was another once. */
    static File file(File config) {
        File[] all = config.listFiles((d, n) -> n.startsWith("Mod_") && n.endsWith("_MobileUiMod.xml"));
        File newest = null;
        if (all != null) for (File f : all) if (newest == null || f.lastModified() > newest.lastModified()) newest = f;
        return newest;
    }

    static List<Known> known(String json) {
        List<Known> l = new ArrayList<>();
        for (JsonElement e : JsonParser.parseString(json).getAsJsonArray()) {
            JsonObject o = e.getAsJsonObject();
            com.google.gson.JsonPrimitive n = o.getAsJsonPrimitive("normal");
            String[] choices = null;
            if (o.has("choices")) {
                JsonArray a = o.getAsJsonArray("choices");
                choices = new String[a.size()];
                for (int i = 0; i < choices.length; i++) choices[i] = a.get(i).getAsString();
            }
            l.add(new Known(o.get("name").getAsString(), o.get("label").getAsString(),
                    n.isBoolean() ? (Object) n.getAsBoolean() : n.getAsBigDecimal(), choices));
        }
        return l;
    }

    /** Every plain value of a settings or language file, by its name. Lists and whatever has parts are left out. */
    static Map<String, String> values(byte[] xml) throws Exception {
        Map<String, String> m = new LinkedHashMap<>();
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setExpandEntityReferences(false);
        Element root = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml)).getDocumentElement();
        Node in = root;
        for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling())
            if ("ModSettings".equals(n.getNodeName())) in = n;
        next:
        for (Node n = in.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            for (Node k = n.getFirstChild(); k != null; k = k.getNextSibling())
                if (k.getNodeType() == Node.ELEMENT_NODE) continue next;
            String text = n.getTextContent().trim();
            if (!text.isEmpty()) m.put(n.getNodeName(), text);
        }
        return m;
    }

    /** English text to the player's, over the keys both files share. */
    static Map<String, String> pairs(Map<String, String> english, Map<String, String> own) {
        Map<String, String> m = new HashMap<>();
        for (Map.Entry<String, String> e : english.entrySet()) {
            String o = own.get(e.getKey());
            if (o != null) m.put(e.getValue(), o);
        }
        return m;
    }

    /** Which of the mod's settings aren't at their normal. */
    static List<One> mod(List<Known> known, Map<String, String> file, Words w) {
        List<One> l = new ArrayList<>();
        for (Known k : known) {
            String text = file.get(k.name);
            if (text == null) continue;
            One one = k.normal instanceof Boolean ? flag(k, text, w) : number(k, text, w);
            if (one != null) l.add(one);
        }
        // The look tuner writes ten numbers; one line says it was used.
        for (String name : file.keySet())
            if (name.matches("tune[A-Z][A-Za-z]*")) { l.add(new One("Look tuner", "moved", w.of("Look tuner"), w.on)); break; }
        return l;
    }

    private static One flag(Known k, String text, Words w) {
        boolean on = "true".equalsIgnoreCase(text);
        if (!on && !"false".equalsIgnoreCase(text) || on == (Boolean) k.normal) return null;
        String shown = k.choices != null && k.choices.length == 2 ? w.of(k.choices[on ? 1 : 0]) : on ? w.on : w.off;
        return new One(k.name, on, w.of(k.label), shown);
    }

    private static One number(Known k, String text, Words w) {
        BigDecimal v;
        try { v = new BigDecimal(text); } catch (NumberFormatException e) { return null; }
        v = v.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros();
        if (v.scale() < 0) v = v.setScale(0);
        if (v.compareTo((BigDecimal) k.normal) == 0 || v.toPlainString().length() > LONGEST) return null;
        int i = v.scale() == 0 && v.abs().compareTo(BigDecimal.TEN) < 0 ? v.intValue() : -1;
        String shown = k.choices != null && i >= 0 && i < k.choices.length ? w.of(k.choices[i]) : v.toPlainString();
        return new One(k.name, v, w.of(k.label), shown);
    }

    /** Only what the report service keeps in a name. */
    static String plain(String s) {
        String p = s.replace("&", "and").replaceAll("[^\\p{L}\\p{N} .,:%+/_-]", "").trim();
        return p.length() > LONGEST ? p.substring(0, LONGEST).trim() : p;
    }
}
