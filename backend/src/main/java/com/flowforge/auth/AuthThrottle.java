package com.flowforge.auth;

import com.flowforge.common.ApiFailure;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class AuthThrottle {
    private static final long WINDOW = Duration.ofMinutes(10).toNanos();
    private static final int CAPACITY = 20000;
    private record Attempt(long until, int count) {}
    private final Map<String, Attempt> counters = new HashMap<>();

    public synchronized void check(String action, String address, String account, int ipLimit, int accountLimit) {
        long now = System.nanoTime();
        if (counters.size() >= CAPACITY - 2) counters.values().removeIf(attempt -> attempt.until() - now <= 0);
        if (counters.size() >= CAPACITY - 2) {
            throw limited();
        }
        increment(action + ":ip:" + address, ipLimit, now);
        increment(action + ":account:" + account.strip().toLowerCase(Locale.ROOT), accountLimit, now);
    }

    private void increment(String key, int maximum, long now) {
        var record = counters.get(key);
        if (record == null || record.until() - now <= 0) record = new Attempt(now + WINDOW, 0);
        if (record.count() >= maximum) throw limited();
        counters.put(key, new Attempt(record.until(), record.count() + 1));
    }

    private ApiFailure limited() {
        return new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT", "Too many requests. Please try again later.");
    }
}
