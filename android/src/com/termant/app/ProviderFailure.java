package com.termant.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recognises provider retry/error lines, not arbitrary page or tool output. */
final class ProviderFailure {
    private static final Pattern RATE = Pattern.compile("(?i)rate[ -]?limit|too many requests|\\b429\\b|resource_exhausted");
    private static final Pattern WAIT = Pattern.compile("(?i)retry\\s+(?:in|after)\\s+(\\d{1,4})\\s*(?:seconds?|secs?|s)\\b");
    private static final Pattern OPENROUTER_PRIVACY = Pattern.compile(
            "(?i)\\bZDR\\b|zero[ -]data[ -]retention|data[ -](?:retention|policy|policies)|privacy settings");
    private static final Pattern NO_ENDPOINTS = Pattern.compile(
            "(?i)(?:no|zero|0)\\s+(?:matching\\s+)?endpoints?(?:\\s+(?:found|available))?|endpoints?\\s*[:=]\\s*0\\b");
    enum Issue { NONE, PRIVACY, NO_ENDPOINTS }
    private ProviderFailure() { }

    /** Only provider errors for OpenRouter, never tool output or ordinary prose. */
    static Issue openRouterIssue(String model, String raw, String providerEvent) {
        if (model == null || !model.startsWith("openrouter/")) return Issue.NONE;
        Issue event = classify(providerEvent);
        if (event != Issue.NONE) return event;
        boolean toolOutput = false;
        if (raw != null) for (String line : raw.split("\\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("> ")) toolOutput = false;
            else if (trimmed.startsWith("$ ") || trimmed.startsWith("← ") || trimmed.startsWith("→ ")) toolOutput = true;
            if (toolOutput || !(trimmed.startsWith("Error:") || trimmed.startsWith("! retrying (attempt "))) continue;
            Issue found = classify(trimmed);
            if (found != Issue.NONE) return found;
        }
        return Issue.NONE;
    }

    private static Issue classify(String error) {
        if (error == null) return Issue.NONE;
        if (OPENROUTER_PRIVACY.matcher(error).find()) return Issue.PRIVACY;
        if (NO_ENDPOINTS.matcher(error).find()) return Issue.NO_ENDPOINTS;
        return Issue.NONE;
    }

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
