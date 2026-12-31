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
        check(ProviderFailure.openRouterIssue("openrouter/test", "Error: No endpoints found that support zero data retention", null) == ProviderFailure.Issue.PRIVACY, "ZDR");
        check(ProviderFailure.openRouterIssue("openrouter/test", "! retrying (attempt 1): No endpoints found matching your data policy", null) == ProviderFailure.Issue.PRIVACY, "policy retry");
        check(ProviderFailure.openRouterIssue("openrouter/test", "Error: No endpoints found for this model", null) == ProviderFailure.Issue.NO_ENDPOINTS, "no endpoints");
        check(ProviderFailure.openRouterIssue("openrouter/test", "Error: 0 endpoints available", null) == ProviderFailure.Issue.NO_ENDPOINTS, "zero endpoints");
        check(ProviderFailure.openRouterIssue("openrouter/test", "", "provider error: zero data retention") == ProviderFailure.Issue.PRIVACY, "provider event");
        check(ProviderFailure.openRouterIssue("opencode/test", "Error: No endpoints found", null) == ProviderFailure.Issue.NONE, "other provider");
        check(ProviderFailure.openRouterIssue("openrouter/test", "$ curl example\nError: No endpoints found", null) == ProviderFailure.Issue.NONE, "tool output");
        check(ProviderFailure.openRouterIssue("openrouter/test", "A page said zero data retention", null) == ProviderFailure.Issue.NONE, "ordinary prose");
        check(ProviderFailure.openRouterIssue("openrouter/test", "Error: HTTP 429 rate limit", null) == ProviderFailure.Issue.NONE, "rate limit");
        check(ProviderFailure.openRouterIssue("openrouter/test", "Error: 0 endpoints found\n\nZDR violation (account settings)\n", null) == ProviderFailure.Issue.PRIVACY, "multiline ZDR must win");
        check(ProviderFailure.openRouterIssue("openrouter/test", "Error: 0 endpoints found\n$ cat output\nZDR violation", null) == ProviderFailure.Issue.NO_ENDPOINTS, "tool output not part of error");
        check(ProviderFailure.openRouterIssue("openrouter/test", "Error: HTTP 500\n> assistant · model\nA ZDR violation is mentioned on this page", null) == ProviderFailure.Issue.NONE, "assistant prose not error details");
        check(ProviderFailure.openRouterIssue("openrouter/test", "$ curl example\nError: 0 endpoints\nZDR violation", null) == ProviderFailure.Issue.NONE, "multiline tool output");
        check(ProviderFailure.openRouterIssue("openrouter/test", "Error: no endpoints\nZDR violation", "no endpoints found") == ProviderFailure.Issue.PRIVACY, "raw privacy overrides generic event");
        String longError = "Error: 0 endpoints found\n" + new String(new char[10000]).replace('\0', 'x') + "\nZDR violation";
        check(ProviderFailure.openRouterIssue("openrouter/test", longError, null) == ProviderFailure.Issue.PRIVACY, "late privacy detail must not be truncated");
        check(ProviderFailure.openRouterIssue("openrouter/test", "Error: no endpoints\n> ZDR violation", null) == ProviderFailure.Issue.PRIVACY, "quoted error detail");
        check(ProviderFailure.openRouterIssue("openrouter/test", "Error: no endpoints\nzero data\nretention", null) == ProviderFailure.Issue.PRIVACY, "privacy phrase across lines");
        check(ProviderFailure.hasNoEndpoints("openrouter/test", "Error: 0 endpoints\nZDR violation", null), "privacy priority must not hide endpoint cooldown");
        check(!ProviderFailure.hasNoEndpoints("openrouter/test", "$ curl\nError: 0 endpoints", null), "tool output must not cool a model");
        java.util.List<String> models = java.util.Arrays.asList("openrouter/a", "openrouter/b", "opencode/gemini-free", "openrouter/c", "local/qwen");
        check(ProviderFailure.nextOtherProvider(models, 0) == 2, "skip same-provider backups");
        check(ProviderFailure.nextOtherProvider(models, 2) == 4, "skip provider for rest of turn");
        check(ProviderFailure.nextOtherProvider(models, 4) == models.size(), "no other provider");
        check(ProviderFailure.safeToRetry(true, false, false, false), "clean drained refusal should retry");
        check(!ProviderFailure.safeToRetry(false, false, false, false), "undrained events may hide a side effect");
        check(!ProviderFailure.safeToRetry(true, true, false, false), "tool execution must not replay");
        check(!ProviderFailure.safeToRetry(true, false, true, false), "visible answer must not replay");
        check(!ProviderFailure.safeToRetry(true, false, false, true), "approval must not replay");
        System.out.println("provider-failure=PASS");
    }
}
