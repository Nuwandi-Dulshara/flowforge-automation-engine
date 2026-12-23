package com.flowforge.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.common.ApiFailure;
import com.flowforge.execution.Executions;
import com.flowforge.workspace.Workspaces;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Profile("!bootstrap-admin")
public class IntegrationSchedules {
    public enum Type { ONCE, INTERVAL, CRON }
    public enum Misfire { SKIP, FIRE_ONCE, CATCH_UP }
    public enum Overlap { SKIP, ALLOW, QUEUE }

    private static final int CATCH_UP_LIMIT = 5;
    private static final int MISFIRE_GRACE_SECONDS = 30;

    public record Timing(Type type, String cron, Integer intervalSeconds, String timeZone, Instant startsAt) {}
    public record Input(String name, UUID workflowId, Timing timing, Boolean enabled, Long version,
                        Misfire misfirePolicy, Overlap overlapPolicy) {}
    public record Occurrence(UUID scheduleId, String name, Instant at, String timeZone) {}
    private record CalendarEntry(UUID id, String name, Timing timing, Instant at) {}

    private static final String DETAILS = """
            SELECT id,workflow_id AS workflowId,actor_id AS actorId,name,schedule_type AS type,cron_expression AS cron,
                interval_seconds AS intervalSeconds,time_zone AS timeZone,CONVERT(varchar(33),starts_at,126) + 'Z' AS startsAt,
                CONVERT(varchar(33),next_run_at,126) + 'Z' AS nextRunAt,
                last_execution_id AS lastExecutionId,last_status AS lastStatus,enabled,version,
                misfire_policy AS misfirePolicy,overlap_policy AS overlapPolicy,recovery_count AS recoveryCount,dispatch_after AS dispatchAfter
            FROM integration_schedules WHERE workspace_id=? AND deleted_at IS NULL
            """;
    private final JdbcTemplate db;
    private final Workspaces workspaces;
    private final Executions executions;
    private final com.flowforge.platform.ExecutionSettings executionSettings;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    IntegrationSchedules(JdbcTemplate db, Workspaces workspaces, Executions executions, ObjectMapper json,
            com.flowforge.platform.ExecutionSettings executionSettings, PlatformTransactionManager transactions) {
        this.db = db;
        this.workspaces = workspaces;
        this.executions = executions;
        this.executionSettings = executionSettings;
        this.json = json;
        this.transaction = new TransactionTemplate(transactions);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(UUID workspace, UUID user, int page) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, false);
        return db.queryForList(DETAILS + " ORDER BY name,id OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY",
                workspace.toString(), offset(page));
    }

    @Transactional
    public Map<String, Object> save(UUID workspace, UUID user, UUID id, Input input) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, true);
        if (input.name() == null || input.name().isBlank() || input.name().strip().length() > 120
                || input.workflowId() == null || input.enabled() == null) throw Workspaces.bad("Invalid schedule.");
        var timing = input.timing();
        validate(timing);
        var misfire = input.misfirePolicy() == null ? Misfire.SKIP : input.misfirePolicy();
        var overlap = input.overlapPolicy() == null ? Overlap.SKIP : input.overlapPolicy();
        if (input.enabled()) executions.validateTrigger(workspace, user, input.workflowId(), "SCHEDULE_TRIGGER");
        var next = input.enabled() ? next(timing, Instant.now().minusSeconds(1)) : null;
        if (input.enabled() && next == null) throw Workspaces.bad("The schedule has no future occurrence.");
        if (id == null) {
            id = UUID.randomUUID();
            db.update("""
                    INSERT INTO integration_schedules(id,workspace_id,workflow_id,actor_id,name,schedule_type,
                        cron_expression,interval_seconds,time_zone,starts_at,next_run_at,enabled,misfire_policy,overlap_policy)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, id.toString(), workspace.toString(), input.workflowId().toString(), user.toString(),
                    input.name().strip(), timing.type().name(), timing.cron(), timing.intervalSeconds(), timing.timeZone(),
                    timestamp(timing.startsAt()), timestamp(next), input.enabled(), misfire.name(), overlap.name());
        } else {
            Workspaces.changed(db.update("""
                    UPDATE integration_schedules SET workflow_id=?,actor_id=?,name=?,schedule_type=?,
                        cron_expression=?,interval_seconds=?,time_zone=?,starts_at=?,next_run_at=?,enabled=?,version=version+1,
                        misfire_policy=?,overlap_policy=?,recovery_count=0,dispatch_after=NULL
                    WHERE workspace_id=? AND id=? AND version=? AND deleted_at IS NULL
                    """, input.workflowId().toString(), user.toString(), input.name().strip(), timing.type().name(),
                    timing.cron(), timing.intervalSeconds(), timing.timeZone(), timestamp(timing.startsAt()), timestamp(next),
                    input.enabled(), misfire.name(), overlap.name(), workspace.toString(), id.toString(), Workspaces.version(input.version())));
        }
        workspaces.activity(workspace, user, "SCHEDULE_SAVED", "schedule", id, null);
        return entry(workspace, id);
    }

    @Transactional
    public void delete(UUID workspace, UUID user, UUID id, long version) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, true);
        Workspaces.changed(db.update("""
                UPDATE integration_schedules SET deleted_at=SYSUTCDATETIME(),enabled=0,next_run_at=NULL,version=version+1
                WHERE workspace_id=? AND id=? AND version=? AND deleted_at IS NULL
                """, workspace.toString(), id.toString(), version));
        workspaces.activity(workspace, user, "SCHEDULE_DELETED", "schedule", id, null);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(UUID workspace, UUID user, UUID id, int page) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, false);
        entry(workspace, id);
        return db.queryForList("""
                SELECT CONVERT(varchar(33),scheduled_at,126) + 'Z' AS scheduledAt,execution_id AS executionId,status FROM integration_schedule_runs
                WHERE schedule_id=? ORDER BY scheduled_at DESC OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, id.toString(), offset(page));
    }

    public List<Instant> preview(UUID workspace, UUID user, Timing timing) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, false);
        validate(timing);
        var dates = new ArrayList<Instant>();
        var candidate = Instant.now();
        for (int index = 0; index < 10; index++) {
            candidate = next(timing, candidate);
            if (candidate == null) break;
            dates.add(candidate);
        }
        return dates;
    }

    public List<Occurrence> calendar(UUID workspace, UUID user, LocalDate start, LocalDate end) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, false);
        if (start == null || end == null || !start.isBefore(end) || start.plusDays(42).isBefore(end)) {
            throw Workspaces.bad("Choose a calendar range of one to 42 days.");
        }
        var from = start.atStartOfDay(ZoneOffset.UTC).toInstant();
        var until = end.atStartOfDay(ZoneOffset.UTC).toInstant();
        var entries = new java.util.PriorityQueue<CalendarEntry>(java.util.Comparator.comparing(CalendarEntry::at)
                .thenComparing(CalendarEntry::id));
        db.queryForList(DETAILS + """
                AND enabled=1 AND next_run_at IS NOT NULL AND next_run_at<? ORDER BY next_run_at,id
                OFFSET 0 ROWS FETCH NEXT 100 ROWS ONLY
                """, workspace.toString(), timestamp(until)).forEach(row -> {
            var nextRun = Instant.parse(row.get("nextRunAt").toString());
            var timing = timing(row);
            var first = nextRun.isBefore(from) ? next(timing, from.minusNanos(1)) : nextRun;
            if (first != null && first.isBefore(until)) {
                entries.add(new CalendarEntry(UUID.fromString(row.get("id").toString()), row.get("name").toString(), timing, first));
            }
        });
        var occurrences = new ArrayList<Occurrence>();
        while (!entries.isEmpty() && occurrences.size() < 500) {
            var entry = entries.remove();
            occurrences.add(new Occurrence(entry.id(), entry.name(), entry.at(), entry.timing().timeZone()));
            var following = next(entry.timing(), entry.at());
            if (following != null && following.isBefore(until)) {
                entries.add(new CalendarEntry(entry.id(), entry.name(), entry.timing(), following));
            }
        }
        return occurrences;
    }

    private Timing timing(Map<String, Object> row) {
        return new Timing(Type.valueOf(row.get("type").toString()), (String) row.get("cron"),
                (Integer) row.get("intervalSeconds"), row.get("timeZone").toString(),
                Instant.parse(row.get("startsAt").toString()));
    }

    @Scheduled(fixedDelayString = "${flowforge.integrations.schedule-poll-ms:2000}")
    public void poll() {
        if (executionSettings.current().maintenance()) return;
        var due = db.query("""
                SELECT TOP (10) id,workspace_id,next_run_at FROM integration_schedules
                WHERE enabled=1 AND next_run_at<=SYSUTCDATETIME()
                    AND (dispatch_after IS NULL OR dispatch_after<=SYSUTCDATETIME()) ORDER BY next_run_at,id
                """, (row, index) -> new Candidate(UUID.fromString(row.getString(1)), UUID.fromString(row.getString(2)), row.getObject(3, LocalDateTime.class)));
        for (var candidate : due) {
            try {
                transaction.executeWithoutResult(status -> fire(candidate, true));
            } catch (ApiFailure failed) {
                if ("MAINTENANCE_MODE".equals(failed.code())) return;
                transaction.executeWithoutResult(status -> fire(candidate, false));
            }
        }
    }

    private void fire(Candidate candidate, boolean submit) {
        var workspace = candidate.workspace();
        var id = candidate.id();
        workspaces.lock(workspace);
        var rows = db.queryForList(DETAILS + """
                AND id=? AND enabled=1 AND next_run_at=? AND next_run_at<=SYSUTCDATETIME()
                    AND (dispatch_after IS NULL OR dispatch_after<=SYSUTCDATETIME())
                """, workspace.toString(), id.toString(), candidate.scheduled());
        if (rows.isEmpty()) return;
        var row = rows.getFirst();
        var scheduled = Instant.parse(row.get("nextRunAt").toString());
        var now = Instant.now();
        var timing = timing(row);
        var misfire = Misfire.valueOf(row.get("misfirePolicy").toString());
        var overlap = Overlap.valueOf(row.get("overlapPolicy").toString());
        var recoveryCount = ((Number) row.get("recoveryCount")).intValue();
        var late = row.get("dispatchAfter") == null && scheduled.plusSeconds(MISFIRE_GRACE_SECONDS).isBefore(now);
        var overlapping = overlap != Overlap.ALLOW && inProgress(id);
        if (submit && overlapping && overlap == Overlap.QUEUE && (!late || misfire != Misfire.SKIP)) {
            db.update("""
                    UPDATE integration_schedules SET dispatch_after=DATEADD(second,10,SYSUTCDATETIME()),last_status='WAITING'
                    WHERE id=?
                    """, id.toString());
            return;
        }
        var reference = now.isAfter(scheduled) ? now : scheduled;
        if (late && misfire == Misfire.CATCH_UP && recoveryCount + 1 < CATCH_UP_LIMIT) reference = scheduled;
        var following = next(timing, reference);
        String execution = null;
        String status;
        if (!submit) status = "REJECTED";
        else if (late && misfire == Misfire.SKIP) status = "SKIPPED_MISFIRE";
        else if (overlapping) status = "SKIPPED_OVERLAP";
        else {
            var input = json.createObjectNode().put("scheduleId", id.toString()).put("scheduledAt", scheduled.toString())
                    .put("firedAt", now.toString()).put("timeZone", timing.timeZone());
            var run = executions.enqueueScheduled(workspace, UUID.fromString(row.get("actorId").toString()),
                    UUID.fromString(row.get("workflowId").toString()), input);
            execution = run.get("id").toString();
            status = "QUEUED";
        }
        db.update("""
                INSERT INTO integration_schedule_runs(schedule_id,scheduled_at,execution_id,status) VALUES (?,?,?,?)
                """, id.toString(), timestamp(scheduled), execution, status);
        int nextRecoveryCount = following != null && following.isBefore(now) ? recoveryCount + 1 : 0;
        db.update("""
                UPDATE integration_schedules SET next_run_at=?,last_execution_id=COALESCE(?,last_execution_id),
                    last_status=?,enabled=?,recovery_count=?,dispatch_after=NULL WHERE id=?
                """, timestamp(following), execution, status, following != null, nextRecoveryCount, id.toString());
    }

    private boolean inProgress(UUID schedule) {
        var running = db.queryForObject("""
                SELECT CAST(CASE WHEN EXISTS (
                    SELECT 1 FROM integration_schedule_runs s JOIN executions e ON e.id=s.execution_id
                    WHERE s.schedule_id=? AND e.status NOT IN ('SUCCESS','FAILED','TIMED_OUT','CANCELLED')
                ) THEN 1 ELSE 0 END AS bit)
                """, Boolean.class, schedule.toString());
        return Boolean.TRUE.equals(running);
    }

    static Instant next(Timing timing, Instant after) {
        var starts = timing.startsAt();
        return switch (timing.type()) {
            case ONCE -> starts.isAfter(after) ? starts : null;
            case INTERVAL -> {
                if (starts.isAfter(after)) yield starts;
                long elapsed = java.time.Duration.between(starts, after).getSeconds();
                yield starts.plusSeconds((elapsed / timing.intervalSeconds() + 1) * timing.intervalSeconds());
            }
            case CRON -> {
                var reference = after.isBefore(starts) ? starts.minusNanos(1) : after;
                var zone = ZoneId.of(timing.timeZone());
                ZonedDateTime occurrence = CronExpression.parse(timing.cron()).next(reference.atZone(zone));
                yield occurrence == null ? null : occurrence.toInstant();
            }
        };
    }

    private void validate(Timing timing) {
        if (timing == null || timing.type() == null || timing.startsAt() == null || timing.timeZone() == null
                || timing.timeZone().length() > 80 || !ZoneId.getAvailableZoneIds().contains(timing.timeZone())
                || timing.startsAt().isBefore(Instant.parse("2000-01-01T00:00:00Z"))
                || timing.startsAt().isAfter(Instant.parse("2100-01-01T00:00:00Z"))) {
            throw Workspaces.bad("Provide a schedule type, start time and IANA time zone.");
        }
        if (timing.type() == Type.INTERVAL && (timing.intervalSeconds() == null || timing.intervalSeconds() < 60
                || timing.intervalSeconds() > 31_536_000)) throw Workspaces.bad("Use an interval of 60 seconds to one year.");
        if (timing.type() == Type.CRON && (timing.cron() == null || timing.cron().length() > 120
                || !timing.cron().strip().startsWith("0 ") || !CronExpression.isValidExpression(timing.cron()))) {
            throw Workspaces.bad("Enter a valid six-field cron expression with zero seconds.");
        }
        if ((timing.type() != Type.CRON && timing.cron() != null)
                || (timing.type() != Type.INTERVAL && timing.intervalSeconds() != null)) {
            throw Workspaces.bad("Remove settings that do not apply to the selected schedule type.");
        }
    }

    private Map<String, Object> entry(UUID workspace, UUID id) {
        return Workspaces.one(db.queryForList(DETAILS + " AND id=?", workspace.toString(), id.toString()));
    }

    private LocalDateTime timestamp(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private int offset(int page) {
        if (page < 0 || page > 10_000) throw Workspaces.bad("Invalid schedule history page.");
        return page * 25;
    }

    private record Candidate(UUID id, UUID workspace, LocalDateTime scheduled) {}
}
