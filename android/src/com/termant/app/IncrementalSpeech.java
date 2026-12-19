package com.termant.app;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A deliberately small, speculative preview grammar; incomplete speech is not a final instruction. */
final class IncrementalSpeech {
    private static final Pattern APP = Pattern.compile("(?iu)(?:^|\\s)(?:whatsapp|what\\s*app|वॉट्सऐप|व्हाट्सएप|व्हाट्सऐप|वाट्सएप|व्हाट्स\\s*अप)(?=$|\\s|[,.])");
    private static final Pattern NEGATIVE = Pattern.compile("(?iu)(?:^|\\s)(?:मत|नहीं|नही|न|nahin|nahi|mat|don't|dont|not|never|cancel|रुको|रुक)(?:$|\\s|[,.])");
    private static final Pattern PERSON = Pattern.compile(
            "(?iu)(?:whatsapp|what\\s*app|वॉट्सऐप|व्हाट्सएप|व्हाट्सऐप|वाट्सएप|व्हाट्स\\s*अप)\\s+(?:पे|पर|में|pe|par|me|mein|on)\\s+(.+)$");
    private static final Pattern END = Pattern.compile("(?iu)(?:^|\\s)(?:को|ko|का|की|के|से|se|to|message|msg|मैसेज|मेसेज|संदेश|भेजो|भेजना|करो)(?:$|\\s).*");
    private static final Pattern NAME = Pattern.compile("(?U)^[\\p{L}\\p{M}][\\p{L}\\p{M} .'-]{0,39}$");

    private IncrementalSpeech() { }

    static boolean whatsapp(String partial) {
        if (partial == null || negative(partial)) return false;
        return APP.matcher(partial.trim()).find();
    }

    static boolean negative(String partial) {
        return partial != null && NEGATIVE.matcher(partial.trim()).find();
    }

    static String person(String partial) {
        if (!whatsapp(partial)) return "";
        Matcher m = PERSON.matcher(partial.trim().toLowerCase(Locale.ROOT));
        if (!m.find()) return "";
        String name = END.matcher(m.group(1)).replaceFirst("").trim().replaceAll("\\s+", " ");
        if (name.length() < 2 || !NAME.matcher(name).matches()) return "";
        return name;
    }
}
