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
            "(?iu)^(?:tap\\s+karo|click\\s+karo|dabao|tap|click|press|टैप|क्लिक)(?:\\s+on)?\\s+(.+)$");
    private static final Pattern TYPE = Pattern.compile(
            "(?iu)^(?:type|write|टाइप|लिखो|लिखें)\\s+(.+)$");
    private static final Pattern OPEN = Pattern.compile(
            "(?iu)^(?:chalu\\s+karo|kholo|khol|open|खोलो|खोलें)\\s+(.+)$");
    private static final String DIRECTIONS = "(up|down|left|right|upar|neeche|niche|ऊपर|नीचे|बाएं|बाएँ|दाएं|दाएँ)";
    private static final Pattern SCROLL = Pattern.compile(
            "(?iu)^(scroll|swipe|स्क्रॉल|स्वाइप)\\s+" + DIRECTIONS + "(?:\\s+(?:करो|करें|karo))?$");
    private static final Pattern SCROLL_REVERSED = Pattern.compile(
            "(?iu)^" + DIRECTIONS + "\\s+(scroll|swipe|स्क्रॉल|स्वाइप)(?:\\s+(?:करो|करें|karo))?$");
    private static final Pattern OPEN_SUFFIX = Pattern.compile("(?iu)^(.+?)\\s+(?:kholo|khol|khol\\s+do|chalu\\s+karo|खोलो|खोलें|खोल दो)$");
    private static final Pattern TAP_SUFFIX = Pattern.compile("(?iu)^(.+?)\\s+(?:(?:पर|पे|par|pe)\\s+)?(?:क्लिक|टैप|click|tap|dabao)(?:\\s+(?:करो|करें|karo))?$");
    // These actions are intentionally not triggered by an unchecked transcript.
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{N}])(?:send|submit|pay|payment|buy|purchase|delete|remove|transfer|confirm|bhejo|bhej|hatao|mitao|bhugtan|खरीदो|भेजो|भेजें|भेजना|हटाओ|मिटाओ|भुगतान)(?:$|[^\\p{L}\\p{N}])");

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
                || lower.equals("बंद करो") || lower.equals("ruko") || lower.equals("band karo")) return new OfflineScreenCommand(Kind.STOP, "");
        if (NEGATION.matcher(s).find()) return null;
        if (lower.equals("back") || lower.equals("go back") || lower.equals("पीछे") || lower.equals("wapas") || lower.equals("peeche") || lower.equals("piche"))
            return new OfflineScreenCommand(Kind.BACK, "");
        if (lower.equals("home") || lower.equals("go home") || lower.equals("होम"))
            return new OfflineScreenCommand(Kind.HOME, "");
        if (lower.equals("upar") || lower.equals("neeche") || lower.equals("niche"))
            return scroll("scroll", lower);
        m = SCROLL.matcher(s);
        if (m.matches()) return scroll(m.group(1), m.group(2));
        m = SCROLL_REVERSED.matcher(s);
        if (m.matches()) return scroll(m.group(2), m.group(1));
        m = TAP.matcher(s);
        if (m.matches()) return named(Kind.TAP, m.group(1));
        m = TAP_SUFFIX.matcher(s);
        if (m.matches()) return named(Kind.TAP, m.group(1));
        m = OPEN.matcher(s);
        if (m.matches()) return named(Kind.OPEN_APP, m.group(1));
        m = OPEN_SUFFIX.matcher(s);
        if (m.matches()) return named(Kind.OPEN_APP, m.group(1));
        return null;
    }

    private static OfflineScreenCommand named(Kind kind, String text) {
        String value = text.trim();
        if (value.isEmpty() || value.length() > 100 || SENSITIVE.matcher(value).find()) return null;
        // A multi-step request must not be mistaken for one app name or label.
        if (value.matches("(?iu).*(?:\\b(?:and|then|after|aur|phir|fir)\\b|और|फिर|\\s+(?:find|search|write|type|open|लिखो|खोजो)\\b).*")) return null;
        if (kind == Kind.OPEN_APP && value.matches(
                "(?iu)^(?:whatsapp|what\\s*app|what's\\s*app|वॉट्सऐप|व्हाट्सएप|व्हाट्सऐप|वाट्सएप|व्हाट्स\\s*अप)$"))
            value = "com.whatsapp";
        return new OfflineScreenCommand(kind, value);
    }

    private static OfflineScreenCommand scroll(String verb, String direction) {
        String d = direction.toLowerCase(Locale.ROOT);
        if (d.equals("ऊपर") || d.equals("upar")) d = "up";
        else if (d.equals("नीचे") || d.equals("neeche") || d.equals("niche")) d = "down";
        else if (d.equals("बाएं") || d.equals("बाएँ")) d = "left";
        else if (d.equals("दाएं") || d.equals("दाएँ")) d = "right";
        // ScreenService.swipe takes finger direction; scrolling names the direction
        // the user wants to move through content, which is the opposite.
        if (verb.equalsIgnoreCase("scroll") || verb.equals("स्क्रॉल")) {
            switch (d) {
                case "up": d = "down"; break;
                case "down": d = "up"; break;
                case "left": d = "right"; break;
                case "right": d = "left"; break;
                default: return null;
            }
        }
        return new OfflineScreenCommand(Kind.SCROLL, d);
    }
}
