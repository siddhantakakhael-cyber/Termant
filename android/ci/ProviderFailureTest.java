package com.termant.app;

public final class ProviderFailureTest {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    public static void main(String[] args) {
        String retry = "! retrying (attempt 2): Rate limit exceeded for model gemini-3.5-flash-lite "
                + "(limit: 250000 input tokens per minute on Free Tier). Please retry in 54s or upgrade your tier";
        check(ProviderFailure.rateLimitWaitSeconds(retry, null) == 54, "retry time");
        check(ProviderFailure.rateLimitWaitSeconds("Error: HTTP 429 too many requests", null) == 0, "429");
        check(ProviderFailure.rateLimitWaitSeconds("", "provider.rate-limit") == 0, "event");
        check(ProviderFailure.rateLimitWaitSeconds("$ curl website\nError: 429 rate limit", null) == -1, "tool error");
        check(ProviderFailure.rateLimitWaitSeconds("$ curl website\n> build · test\nError: HTTP 429", null) == 0, "provider error after tool");
        check(ProviderFailure.rateLimitWaitSeconds("Error: network failed", null) == -1, "network");
        check(ProviderFailure.rateLimitWaitSeconds("! retrying (attempt 3): rate limit retry in 9999 seconds", null) == 3600, "bounded wait");
        System.out.println("provider-failure=PASS");
    }
}
