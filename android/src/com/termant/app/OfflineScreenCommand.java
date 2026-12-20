package com.termant.app;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Conservative parser for a single, completed offline screen command.
 * This is not an AI planner: unsupported or ambiguous phrases fail closed.
 */
final class OfflineScreenCommand {
    enum Kind { TAP, SCROLL, TYPE, BACK, HOME, OPEN_APP, STOP }
    final Kind kind;
    final String argument;

    private OfflineScreenCommand(Kind kind, String argument) {
        this.kind = kind;
        this.argument = argument;
    }

    private static final Pattern NEGATION = Pattern.compile(
            "(?iu)(?:^|[\\s,])(?:don't|dont|do not|not|never|cancel|नहीं|नही|मत|न|nahi|nahin|mat)(?=$|[\\s,.!?])");
    private static final Pattern TAP = Pattern.compile(
            "(?iu)^(?:tap|click|press|टैप|क्लिक)(?:\\s+on)?\\s+(.+)$");
    private static final Pattern TYPE = Pattern.compile(
            "(?iu)^(?:type|write|टाइप|लिखो|लिखें)\\s+(.+)$");
    private static final Pattern OPEN = Pattern.compile(
            "(?iu)^(?:open|खोलो|खोलें)\\s+(.+)$");
    private static final Pattern SCROLL = Pattern.compile(
            "(?iu)^(?:scroll|swipe|स्क्रॉल|स्वाइप)\\s+(up|down|left|right|ऊपर|नीचे|बाएं|बाएँ|दाएं|दाएँ)$");
    // These actions are intentionally not triggered by an unchecked transcript.
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{N}])(?:send|submit|pay|payment|buy|purchase|delete|remove|transfer|confirm|भेजो|भेजें|भेजना|हटाओ|मिटाओ|भुगतान)(?:$|[^\\p{L}\\p{N}])");

    static OfflineScreenCommand parse(String utterance) {
        if (utterance == null) return null;
        String raw = utterance.trim();
        if (raw.isEmpty() || raw.length() > 512) return null;
        Matcher m = TYPE.matcher(raw);
        // Negation and punctuation within dictated text are data, not a screen command.
        if (m.matches()) {
            String value = m.group(1).trim();
            return value.isEmpty() ? null : new OfflineScreenCommand(Kind.TYPE, value);
        }
        String s = raw.replaceAll("[\\s.!?।]+$", "").trim();
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.equals("stop") || lower.equals("stop listening") || lower.equals("रुको")
                || lower.equals("बंद करो")) return new OfflineScreenCommand(Kind.STOP, "");
        if (NEGATION.matcher(s).find()) return null;
        if (lower.equals("back") || lower.equals("go back") || lower.equals("पीछे"))
            return new OfflineScreenCommand(Kind.BACK, "");
        if (lower.equals("home") || lower.equals("go home") || lower.equals("होम"))
            return new OfflineScreenCommand(Kind.HOME, "");
        m = SCROLL.matcher(s);
        if (m.matches()) {
            String d = m.group(1).toLowerCase(Locale.ROOT);
            if (d.equals("ऊपर")) d = "up";
            else if (d.equals("नीचे")) d = "down";
            else if (d.equals("बाएं") || d.equals("बाएँ")) d = "left";
            else if (d.equals("दाएं") || d.equals("दाएँ")) d = "right";
            return new OfflineScreenCommand(Kind.SCROLL, d);
        }
        m = TAP.matcher(s);
        if (m.matches()) {
            String target = m.group(1).trim();
            if (target.isEmpty() || target.length() > 100 || SENSITIVE.matcher(target).find()) return null;
            return new OfflineScreenCommand(Kind.TAP, target);
        }
        m = OPEN.matcher(s);
        if (m.matches()) {
            String app = m.group(1).trim();
            if (app.isEmpty() || app.length() > 100 || SENSITIVE.matcher(app).find()) return null;
            return new OfflineScreenCommand(Kind.OPEN_APP, app);
        }
        return null;
    }
}
