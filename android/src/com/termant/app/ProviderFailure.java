package com.termant.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recognises provider retry/error lines, not arbitrary page or tool output. */
final class ProviderFailure {
    private static final Pattern RATE = Pattern.compile("(?i)rate[ -]?limit|too many requests|\\b429\\b|resource_exhausted");
    private static final Pattern WAIT = Pattern.compile("(?i)retry\\s+(?:in|after)\\s+(\\d{1,4})\\s*(?:seconds?|secs?|s)\\b");
    private ProviderFailure() { }

    static int rateLimitWaitSeconds(String raw, String failure) {
        boolean found = failure != null && (failure.equals("provider.rate-limit") || failure.equals("provider.rate_limit"));
        int wait = 0;
        boolean toolOutput = false;
        if (raw != null) for (String line : raw.split("\\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("> ")) toolOutput = false;
            else if (trimmed.startsWith("$ ") || trimmed.startsWith("← ") || trimmed.startsWith("→ ")) toolOutput = true;
            boolean retry = trimmed.startsWith("! retrying (attempt ");
            if (!(retry || (!toolOutput && trimmed.startsWith("Error:")))) continue;
            if (!RATE.matcher(trimmed).find()) continue;
            found = true;
            Matcher m = WAIT.matcher(trimmed);
            if (m.find()) {
                try { wait = Math.min(3600, Integer.parseInt(m.group(1))); }
                catch (NumberFormatException ignored) { }
            }
        }
        return found ? wait : -1;
    }
}
