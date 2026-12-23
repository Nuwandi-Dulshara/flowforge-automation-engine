package com.flowforge.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.flowforge.common.ApiFailure;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class PlatformMonitoringTest {
    @Test
    void rejectsOutOfRangeAlertAndHistoryValuesBeforeQuerying() {
        var db = mock(JdbcTemplate.class);
        var monitoring = new PlatformMonitoring(db, new SimpleMeterRegistry(), true, 60, 7);
        assertThrows(ApiFailure.class, () -> monitoring.history(169));
        assertThrows(ApiFailure.class, () -> monitoring.updateRule("HEAP_PERCENT",
                new PlatformMonitoring.Rule("HEAP_PERCENT", 101, 30, true)));
        assertThrows(ApiFailure.class, () -> monitoring.updateRule("API_MEAN_MS",
                new PlatformMonitoring.Rule("API_MEAN_MS", 1000, 0, true)));
        verifyNoInteractions(db);
    }
}
