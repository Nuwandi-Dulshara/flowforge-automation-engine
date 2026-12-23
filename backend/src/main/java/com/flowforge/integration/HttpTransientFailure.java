package com.flowforge.integration;

import com.flowforge.common.ApiFailure;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import org.springframework.http.HttpStatus;

public final class HttpTransientFailure extends ApiFailure {
    private final int retryAfterMillis;
    private final int upstreamStatus;

    HttpTransientFailure(int upstreamStatus, String retryAfter) {
        super(HttpStatus.BAD_GATEWAY, "HTTP_TRANSIENT", "The upstream server returned HTTP " + upstreamStatus + ".");
        this.upstreamStatus = upstreamStatus;
        retryAfterMillis = retryAfterMillis(retryAfter);
    }

    int upstreamStatus() { return upstreamStatus; }

    public int retryAfterMillis() {
        return retryAfterMillis;
    }

    private static int retryAfterMillis(String value) {
        if (value == null || value.length() > 80) return 0;
        if (value.matches("[0-9]+")) {
            if (value.length() > 6) return 300_000;
            return Math.min(Integer.parseInt(value), 300) * 1_000;
        }
        try {
            var until = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            return (int) Math.clamp(Duration.between(Instant.now(), until).toMillis(), 0, 300_000);
        } catch (DateTimeParseException invalid) {
            return 0;
        }
    }
}
