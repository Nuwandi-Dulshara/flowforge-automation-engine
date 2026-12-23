package com.flowforge.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.common.ApiFailure;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionRetryTest {
    @Test
    void capsExponentialDelayAndRetriesTimeoutsOnlyWhenEnabled() throws Exception {
        var json = new ObjectMapper();
        var policy = ExecutionRetry.from(json.readTree("""
                {"retryPolicy":{"initialDelayMs":100,"maxDelayMs":250,"maxAttempts":5}}
                """));
        assertEquals(100, policy.delay(1));
        assertEquals(200, policy.delay(2));
        assertEquals(250, policy.delay(3));
        assertFalse(policy.retryable().contains("LUA_TIMEOUT"));
        var fixed = ExecutionRetry.from(json.readTree("""
                {"retryPolicy":{"initialDelayMs":200,"strategy":"FIXED","retryOnTimeout":true}}
                """));
        assertEquals(200, fixed.delay(3));
        assertTrue(fixed.retryable().contains("LUA_TIMEOUT"));
        assertThrows(ApiFailure.class, () -> ExecutionRetry.from(json.readTree("""
                {"retryPolicy":{"maxAttempts":999}}
                """)));
    }
}
