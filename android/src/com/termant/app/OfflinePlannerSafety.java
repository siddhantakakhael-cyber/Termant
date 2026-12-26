package com.termant.app;

import java.util.Locale;
import java.util.regex.Pattern;

/** Conservative, model-independent limits on what an offline planner may propose. */
final class OfflinePlannerSafety {
    private static final Pattern DANGEROUS = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{N}])(?:send|submit|post|publish|share|upload|call|dial|pay|payment|purchase|buy|order|book|transfer|delete|remove|erase|clear|confirm|allow|grant|install|uninstall|subscribe|save|reply|forward|accept|agree|continue|next|ok|yes|proceed|भेजो|भेजें|भेजना|भेज|मिटाओ|हटाओ|भुगतान|कॉल|खरीदो|भेजिए|अनुमति|स्वीकार|हाँ|bhejo|bhejna|hatao|bhej|bhejiye)(?:$|[^\\p{L}\\p{N}])");
    private static final Pattern NEGATIVE = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{N}])(?:don't|dont|do not|not|never|cancel|मत|नहीं|नही|nahi|nahin|mat)(?:$|[^\\p{L}\\p{N}])");
    private static final Pattern TYPE_INTENT = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{N}])(?:type|write|draft|search|find|look|message|text|लिखो|लिखें|लिखना|ढूंढो|ढूँढो|खोजो|मैसेज|संदेश|likho|dhundo|message)(?:$|[^\\p{L}\\p{N}])");
    private OfflinePlannerSafety() { }

    static boolean taskAllowed(String task) {
        return task != null && !task.trim().isEmpty() && task.length() <= 512
                && !DANGEROUS.matcher(task).find() && !NEGATIVE.matcher(task).find();
    }
    static boolean safeLabel(String label) {
        return label != null && !label.trim().isEmpty() && label.length() <= 100
                && !DANGEROUS.matcher(label).find()
                && !label.matches(".*[\\r\\n\\p{Cntrl}].*");
    }
    static boolean targetAllowed(String task, String label) {
        if (!taskAllowed(task) || !safeLabel(label) || label.trim().matches("[0-9]+")) return false;
        String target = label.trim().toLowerCase(Locale.ROOT);
        // Only the user's own words, or a clearly named search navigation control.
        return task.toLowerCase(Locale.ROOT).contains(target) || target.equals("search")
                || target.equals("खोजें") || target.equals("खोज");
    }
    static boolean typeAllowed(String task, String text) {
        return taskAllowed(task) && TYPE_INTENT.matcher(task).find() && text != null
                && !text.trim().isEmpty() && text.length() <= 120
                && !text.matches(".*[\\r\\n\\p{Cntrl}].*")
                && task.toLowerCase(Locale.ROOT).contains(text.trim().toLowerCase(Locale.ROOT));
    }
}
