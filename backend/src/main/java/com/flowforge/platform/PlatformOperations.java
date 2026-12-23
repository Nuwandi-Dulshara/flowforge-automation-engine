package com.flowforge.platform;

import com.flowforge.security.AccountPrincipal;
import com.flowforge.workspace.Workspaces;
import io.micrometer.core.instrument.MeterRegistry;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/platform")
public class PlatformOperations {
    private final JdbcTemplate db;
    private final HealthEndpoint health;
    private final MeterRegistry meters;
    private final ExecutionSettings settings;

    public PlatformOperations(JdbcTemplate db, HealthEndpoint health, MeterRegistry meters, ExecutionSettings settings) {
        this.db = db;
        this.health = health;
        this.meters = meters;
        this.settings = settings;
    }

    @GetMapping("/health")
    public Map<String,Object> current() {
        var memory = ManagementFactory.getMemoryMXBean();
        var threads = ManagementFactory.getThreadMXBean();
        var requests = meters.find("http.server.requests").timers();
        var output = new LinkedHashMap<String,Object>();
        output.put("status", health.health().getStatus().getCode());
        output.put("checkedAt", Instant.now());
        output.put("uptimeMs", ManagementFactory.getRuntimeMXBean().getUptime());
        output.put("heapUsedBytes", memory.getHeapMemoryUsage().getUsed());
        output.put("heapMaxBytes", memory.getHeapMemoryUsage().getMax());
        output.put("nonHeapUsedBytes", memory.getNonHeapMemoryUsage().getUsed());
        output.put("threadCount", threads.getThreadCount());
        output.put("peakThreadCount", threads.getPeakThreadCount());
        output.put("apiRequests", requests.stream().mapToLong(timer -> timer.count()).sum());
        output.put("apiRequestTimeMs", requests.stream()
                .mapToDouble(timer -> timer.totalTime(java.util.concurrent.TimeUnit.MILLISECONDS)).sum());
        try {
            output.put("executionCounts", db.queryForList("SELECT status,COUNT_BIG(*) AS total FROM executions GROUP BY status"));
            output.put("database", "UP");
        } catch (DataAccessException unavailable) {
            output.put("database", "DOWN");
        }
        return output;
    }

    @GetMapping("/execution-settings")
    public ExecutionSettings.Settings settings() {
        return settings.current();
    }

    @PutMapping("/execution-settings")
    public ExecutionSettings.Settings settings(@AuthenticationPrincipal AccountPrincipal account,
            @RequestBody ExecutionSettings.Settings request) {
        return settings.update(account.userId(), request);
    }

    @GetMapping("/security-events")
    public List<Map<String, Object>> securityEvents(@RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "0") int page) {
        if (query.length() > 120 || page < 0 || page > 1000) throw Workspaces.bad("Invalid security event filters.");
        return db.queryForList("""
                SELECT e.id,e.event_type AS eventType,e.outcome,u.display_name AS actor,
                    CONVERT(varchar(33),e.created_at,126)+'Z' AS createdAt
                FROM security_events e LEFT JOIN users u ON u.id=e.user_id
                WHERE ?='' OR CHARINDEX(?,e.event_type)>0 OR CHARINDEX(?,e.outcome)>0 OR CHARINDEX(?,u.display_name)>0
                ORDER BY e.created_at DESC,e.id DESC OFFSET ? ROWS FETCH NEXT 50 ROWS ONLY
                """, query, query, query, query, page * 50);
    }
}
