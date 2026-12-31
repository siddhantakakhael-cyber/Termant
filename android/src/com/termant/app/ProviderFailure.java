package com.termant.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recognises provider retry/error lines, not arbitrary page or tool output. */
final class ProviderFailure {
    private static final Pattern RATE = Pattern.compile("(?i)rate[ -]?limit|too many requests|\\b429\\b|resource_exhausted");
    private static final Pattern WAIT = Pattern.compile("(?i)retry\\s+(?:in|after)\\s+(\\d{1,4})\\s*(?:seconds?|secs?|s)\\b");
    private static final Pattern HEADER = Pattern.compile("^> \\S+ \u00b7 \\S.*$");
    private static final Pattern OPENROUTER_PRIVACY = Pattern.compile(
            "(?i)\\bZDR\\b|zero[ -]data[ -]retention|data[ -](?:retention|policy|policies)|privacy settings");
    private static final Pattern NO_ENDPOINTS = Pattern.compile(
            "(?i)(?:no|zero|0)\\s+(?:matching\\s+)?endpoints?(?:\\s+(?:found|available))?|endpoints?\\s*[:=]\\s*0\\b");
    enum Issue { NONE, PRIVACY, NO_ENDPOINTS }
    private ProviderFailure() { }

    /** Only provider errors for OpenRouter, never tool output or ordinary prose. */
    static Issue openRouterIssue(String model, String raw, String providerEvent) {
        return openRouterIssue(model, raw, providerEvent, false);
    }

    static boolean hasNoEndpoints(String model, String raw, String providerEvent) {
        return openRouterIssue(model, raw, providerEvent, true) == Issue.NO_ENDPOINTS;
    }

    private static Issue openRouterIssue(String model, String raw, String providerEvent, boolean endpointsOnly) {
        if (model == null || !model.startsWith("openrouter/")) return Issue.NONE;
        Issue result = classify(providerEvent, endpointsOnly);
        boolean toolOutput = false;
        StringBuilder tail = null;
        if (raw != null) for (String line : raw.split("\\n", -1)) {
            String trimmed = line.trim();
            boolean header = HEADER.matcher(trimmed).matches();
            boolean tool = trimmed.startsWith("$ ") || trimmed.startsWith("← ") || trimmed.startsWith("→ ");
            boolean error = trimmed.startsWith("Error:") || trimmed.startsWith("! retrying (attempt ");
            if (header || tool || error) {
                tail = null;
                if (header) toolOutput = false;
                if (tool) toolOutput = true;
                if (error && !toolOutput) tail = new StringBuilder();
            }
            if (tail != null) {
                // Classify the entire block incrementally, keeping only a small
                // overlap for phrases split over lines. Tool/assistant output is excluded.
                tail.append(' ').append(trimmed);
                result = merge(result, classify(tail.toString(), endpointsOnly));
                if (tail.length() > 256) tail.delete(0, tail.length() - 256);
            }
        }
        return result;
    }

    /** Privacy details take priority when the first line only reported zero endpoints. */
    static Issue merge(Issue a, Issue b) {
        if (a == Issue.PRIVACY || b == Issue.PRIVACY) return Issue.PRIVACY;
        if (a == Issue.NO_ENDPOINTS || b == Issue.NO_ENDPOINTS) return Issue.NO_ENDPOINTS;
        return Issue.NONE;
    }

    /** Only use models already allowed and ordered by the user's backup settings. */
    static int nextOtherProvider(java.util.List<String> models, int after) {
        for (int i = after + 1; i < models.size(); i++)
            if (!models.get(i).startsWith("openrouter/")) return i;
        return models.size();
    }

    /** Never replay a turn when the event feed or side effects are uncertain. */
    static boolean safeToRetry(boolean drained, boolean toolWork, boolean displayedAnswer, boolean approvalPending) {
        return drained && !toolWork && !displayedAnswer && !approvalPending;
    }

    private static Issue classify(String error, boolean endpointsOnly) {
        if (error == null) return Issue.NONE;
        if (!endpointsOnly && OPENROUTER_PRIVACY.matcher(error).find()) return Issue.PRIVACY;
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
