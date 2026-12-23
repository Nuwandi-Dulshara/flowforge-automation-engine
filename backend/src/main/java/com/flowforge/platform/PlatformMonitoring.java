package com.flowforge.platform;

import com.flowforge.workspace.Workspaces;
import io.micrometer.core.instrument.MeterRegistry;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap-admin")
public class PlatformMonitoring {
    public record Rule(String metric, double threshold, int cooldownMinutes, boolean enabled) {}

    private final JdbcTemplate db;
    private final MeterRegistry meters;
    private final boolean enabled;
    private final int intervalSeconds;
    private final int retentionDays;
    private long previousCount;
    private double previousTime;
    private boolean baselineAvailable;

    PlatformMonitoring(JdbcTemplate db, MeterRegistry meters,
            @Value("${FLOWFORGE_METRICS_ENABLED:true}") boolean enabled,
            @Value("${FLOWFORGE_METRICS_INTERVAL_SECONDS:60}") int intervalSeconds,
            @Value("${FLOWFORGE_METRICS_RETENTION_DAYS:7}") int retentionDays) {
        if (intervalSeconds < 10 || intervalSeconds > 3600 || retentionDays < 1 || retentionDays > 90) {
            throw new IllegalArgumentException("Metrics require a 10–3600 second interval and 1–90 retention days.");
        }
        this.db = db;
        this.meters = meters;
        this.enabled = enabled;
        this.intervalSeconds = intervalSeconds;
        this.retentionDays = retentionDays;
    }

    @Scheduled(fixedDelayString = "${FLOWFORGE_METRICS_INTERVAL_SECONDS:60}", timeUnit = TimeUnit.SECONDS,
            initialDelayString = "${flowforge.monitoring.initial-delay-seconds:10}")
    @Transactional
    public void collect() {
        if (!enabled) return;
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        Double heapPercent = heap.getMax() > 0 ? 100.0 * heap.getUsed() / heap.getMax() : null;
        var os = ManagementFactory.getOperatingSystemMXBean();
        double cpu = os instanceof com.sun.management.OperatingSystemMXBean extended ? extended.getProcessCpuLoad() : -1;
        Double cpuPercent = cpu >= 0 ? cpu * 100 : null;
        var requests = meters.find("http.server.requests").timers();
        long count = requests.stream().mapToLong(timer -> timer.count()).sum();
        double time = requests.stream().mapToDouble(timer -> timer.totalTime(TimeUnit.MILLISECONDS)).sum();
        Double mean = baselineAvailable && count > previousCount && time >= previousTime
                ? (time - previousTime) / (count - previousCount) : null;
        var connections = meters.find("hikaricp.connections.active").gauges();
        Integer active = connections.isEmpty() ? null : connections.stream().mapToInt(gauge -> (int) gauge.value()).sum();
        var sampledAt = LocalDateTime.ofEpochSecond(
                Math.floorDiv(Instant.now().getEpochSecond(), intervalSeconds) * intervalSeconds, 0, ZoneOffset.UTC);
        int inserted = db.update("""
                INSERT INTO platform_metric_samples(sampled_at,heap_percent,process_cpu_percent,api_mean_ms,active_connections)
                SELECT ?,?,?,?,? WHERE NOT EXISTS (
                    SELECT 1 FROM platform_metric_samples WITH (UPDLOCK,HOLDLOCK) WHERE sampled_at=?
                )
                """, sampledAt, heapPercent, cpuPercent, mean, active, sampledAt);
        previousCount = count;
        previousTime = time;
        baselineAvailable = true;
        if (inserted == 0) return;
        db.update("""
                DECLARE @fired TABLE (metric varchar(32),observed float,threshold float,fired_at datetime2(0));
                UPDATE configured SET last_fired_at=sample.sampled_at
                OUTPUT inserted.metric, reading.observed, inserted.threshold, inserted.last_fired_at INTO @fired
                FROM platform_alert_rules configured
                CROSS JOIN platform_metric_samples sample
                CROSS APPLY (VALUES (CASE configured.metric
                    WHEN 'HEAP_PERCENT' THEN sample.heap_percent
                    WHEN 'PROCESS_CPU_PERCENT' THEN sample.process_cpu_percent
                    WHEN 'API_MEAN_MS' THEN sample.api_mean_ms
                    WHEN 'ACTIVE_CONNECTIONS' THEN sample.active_connections END)) reading(observed)
                WHERE sample.sampled_at=? AND configured.enabled=1 AND reading.observed>=configured.threshold
                    AND (configured.last_fired_at IS NULL
                        OR DATEADD(minute,configured.cooldown_minutes,configured.last_fired_at)<=sample.sampled_at);
                INSERT INTO platform_alert_events(metric,observed,threshold,fired_at)
                SELECT metric,observed,threshold,fired_at FROM @fired;
                """, sampledAt);
        db.update("DELETE TOP (1000) FROM platform_metric_samples WHERE sampled_at < DATEADD(day,?,SYSUTCDATETIME())",
                -retentionDays);
    }

    Map<String, Object> history(int hours) {
        if (hours < 1 || hours > 168) throw Workspaces.bad("Select a monitoring interval between 1 and 168 hours.");
        return Map.of("enabled", enabled, "samples", db.queryForList("""
                SELECT * FROM (
                    SELECT TOP (1000) CONVERT(varchar(33),sampled_at,126)+'Z' AS sampledAt,
                        heap_percent AS heapPercent,process_cpu_percent AS processCpuPercent,
                        api_mean_ms AS apiMeanMs,active_connections AS activeConnections
                    FROM platform_metric_samples WHERE sampled_at>=DATEADD(hour,?,SYSUTCDATETIME())
                    ORDER BY sampled_at DESC
                ) recent ORDER BY sampledAt
                """, -hours));
    }

    List<Rule> rules() {
        return db.query("SELECT metric,threshold,cooldown_minutes,enabled FROM platform_alert_rules ORDER BY metric",
                (row, index) -> new Rule(row.getString(1), row.getDouble(2), row.getInt(3), row.getBoolean(4)));
    }

    void updateRule(String metric, Rule rule) {
        double max = metric.endsWith("_PERCENT") ? 100 : Integer.MAX_VALUE;
        if (!metric.equals(rule.metric()) || !Double.isFinite(rule.threshold()) || rule.threshold() < 0
                || rule.threshold() > max || rule.cooldownMinutes() < 1 || rule.cooldownMinutes() > 1440) {
            throw Workspaces.bad("Enter a valid monitoring threshold and a cooldown between 1 and 1,440 minutes.");
        }
        if (db.update("""
                UPDATE platform_alert_rules SET threshold=?,cooldown_minutes=?,enabled=?
                WHERE metric=?
                """, rule.threshold(), rule.cooldownMinutes(), rule.enabled(), metric) == 0) {
            throw Workspaces.bad("Unknown monitoring metric.");
        }
    }

    List<Map<String, Object>> events() {
        return db.queryForList("""
                SELECT TOP (100) id,metric,observed,threshold,CONVERT(varchar(33),fired_at,126)+'Z' AS firedAt,
                    CONVERT(varchar(33),acknowledged_at,126)+'Z' AS acknowledgedAt
                FROM platform_alert_events ORDER BY fired_at DESC,id DESC
                """);
    }

    void acknowledge(long id, UUID user) {
        db.update("""
                UPDATE platform_alert_events SET acknowledged_at=SYSUTCDATETIME(),acknowledged_by=?
                WHERE id=? AND acknowledged_at IS NULL
                """, user.toString(), id);
    }
}
