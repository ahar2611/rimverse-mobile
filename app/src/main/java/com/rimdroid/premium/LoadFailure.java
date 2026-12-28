package com.rimdroid.premium;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The game could not finish loading, nearly always because of a mod (Dec 24): what its own error says, short
 * enough for a crash report and the same for every phone with the same mod. The error comes from the game's
 * process (tools/rimworld17/clrhooks/LoadWatch.cs) through {@link StartMark}. No Android here: unit-tested.
 */
final class LoadFailure {
    /** The reason in a crash report, beside Android's own names. */
    static final String REASON = "LOAD_FAILED";

    private static final Pattern FRAME = Pattern.compile("^\\s+at (?:\\(wrapper [\\w-]+\\) ?)?([^\\s(]+)", Pattern.MULTILINE);
    private static final Pattern TYPE = Pattern.compile("(?:^|event: |---> )([\\w.`+]+(?:Exception|Error))\\b");

    /** The exception's type without its namespace, and the first method of the stack that isn't .NET's; "" when not said. */
    final String type, at;

    LoadFailure(String error) {
        String s = error == null ? "" : error;
        Matcher f = FRAME.matcher(s);
        String frame = "";
        int stack = s.length();
        while (f.find()) {
            if (stack == s.length()) stack = f.start();
            if (f.group(1).startsWith("System.")) continue;
            frame = f.group(1).replaceAll("_Patch\\d+$", "").replaceFirst("^\\.+", "");
            break;
        }
        // The stack starts with the innermost exception's, which is the last one named before it.
        String type = "";
        Matcher t = TYPE.matcher(s.substring(0, stack));
        while (t.find()) type = t.group(1);
        this.type = type.substring(type.lastIndexOf('.') + 1);
        this.at = frame;
    }

    /** "NullReferenceException in Verse.ThingFilter.SetAllow", or "". */
    String where() { return at.isEmpty() ? type : (type.isEmpty() ? "Error" : type) + " in " + at; }

    /** As {@link #where}, without the namespace: "NullReferenceException in ThingFilter.SetAllow". */
    String inShort() {
        return at.isEmpty() ? type : (type.isEmpty() ? "error" : type) + " in " + at.replaceFirst("^(?:[\\w`+]+\\.)*(?=[\\w`+<>]+\\.[^.]+$)", "");
    }

    /** One line for the report's title; the names that follow are cut there, not here. */
    String summary() { return inShort().isEmpty() ? "Loading failed" : "Loading failed: " + inShort(); }
}
