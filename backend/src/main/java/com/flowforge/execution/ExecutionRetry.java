package com.flowforge.execution;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

record ExecutionRetry(int attempts, int initialDelay, int maxDelay, boolean exponential, boolean jitter,
                      Set<String> retryable) {
    private static final Set<String> TRANSIENT = Set.of("LUA_BUSY", "LUA_UNAVAILABLE", "LUA_INTERRUPTED");

    static ExecutionRetry from(JsonNode configuration) {
        var policy = configuration.path("retryPolicy");
        if (!policy.isMissingNode() && !policy.isNull() && !policy.isObject()) {
            throw ExecutionPlan.invalid("Retry policy must be a JSON object.");
        }
        var attempts = integer(policy, "maxAttempts", 3);
        var initial = integer(policy, "initialDelayMs", 500);
        var maximum = integer(policy, "maxDelayMs", 30_000);
        var strategy = policy.path("strategy").asText("EXPONENTIAL").toUpperCase(Locale.ROOT);
        if (attempts < 1 || attempts > 5 || initial < 50 || maximum < initial || maximum > 300_000
                || !Set.of("EXPONENTIAL", "FIXED").contains(strategy)) {
            throw ExecutionPlan.invalid("The retry policy exceeds the supported limits.");
        }
        var codes = new java.util.HashSet<>(TRANSIENT);
        if (policy.path("retryOnTimeout").asBoolean(false)) codes.add("LUA_TIMEOUT");
        return new ExecutionRetry(attempts, initial, maximum, "EXPONENTIAL".equals(strategy),
                policy.path("jitter").asBoolean(false), Set.copyOf(codes));
    }

    static ExecutionRetry http(JsonNode configuration) {
        var retries = integer(configuration, "retries", 0);
        if (retries < 0 || retries > 4) throw ExecutionPlan.invalid("HTTP retry count must be between zero and four.");
        var method = configuration.path("method").asText();
        var repeatable = Set.of("GET", "HEAD", "OPTIONS").contains(method)
                || configuration.path("safeToRepeat").asBoolean();
        return new ExecutionRetry(repeatable ? retries + 1 : 1, 500, 30_000, true, true,
                Set.of("HTTP_TRANSIENT"));
    }

    private static int integer(JsonNode policy, String field, int fallback) {
        var value = policy.path(field);
        if (value.isMissingNode()) return fallback;
        if (!value.isIntegralNumber() || !value.canConvertToInt()) throw ExecutionPlan.invalid("Invalid retry limit.");
        return value.intValue();
    }

    int delay(int completedAttempt) {
        var upper = Math.min(maxDelay, exponential ? initialDelay * (1 << (completedAttempt - 1)) : initialDelay);
        return jitter ? ThreadLocalRandom.current().nextInt(upper / 2, upper + 1) : upper;
    }
}
