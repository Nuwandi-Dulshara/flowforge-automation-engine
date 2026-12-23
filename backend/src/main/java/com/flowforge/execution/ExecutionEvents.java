package com.flowforge.execution;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.flowforge.common.ApiFailure;
import com.flowforge.workspace.Workspaces;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
class ExecutionEvents {
    private final JdbcTemplate db;
    private final Semaphore connections = new Semaphore(24);
    private final ScheduledThreadPoolExecutor polling = new ScheduledThreadPoolExecutor(2);
    private final int retentionDays;

    ExecutionEvents(JdbcTemplate db, @Value("${flowforge.execution.event-retention-days:30}") int retentionDays) {
        this.db = db;
        if (retentionDays < 1 || retentionDays > 365) {
            throw new IllegalArgumentException("Execution event retention must be between 1 and 365 days.");
        }
        this.retentionDays = retentionDays;
        polling.setRemoveOnCancelPolicy(true);
    }

    void execution(String id, String event, ExecutionStatus state) {
        append(id, "execution." + event, JsonNodeFactory.instance.objectNode()
                .put("status", state.name()).toString());
    }

    void node(String id, int index, ExecutionPlan.Step step) {
        var type = switch (step.status()) {
            case "SUCCESS" -> "succeeded";
            case "SKIPPED" -> "skipped";
            case "FAILED" -> "failed";
            default -> throw new IllegalStateException("Invalid execution result.");
        };
        append(id, "node." + type, JsonNodeFactory.instance.objectNode()
                .put("stepIndex", index).put("status", step.status()).toString());
    }

    void attempt(String id, String event, int index, int attempt) {
        append(id, "node." + event, JsonNodeFactory.instance.objectNode()
                .put("stepIndex", index).put("attempt", attempt).toString());
    }

    private void append(String id, String event, String data) {
        db.update("INSERT INTO execution_events(execution_id,event_type,safe_event_data) VALUES (?,?,?)",
                id, event, data);
    }

    private record Event(long sequence, String type, String data) {}

    private List<Event> after(UUID run, long sequence) {
        return db.query("""
                SELECT TOP (100) event_sequence,event_type,safe_event_data FROM execution_events
                WHERE execution_id=? AND event_sequence>? ORDER BY event_sequence
                """, (result, index) -> new Event(result.getLong(1), result.getString(2), result.getString(3)),
                run.toString(), sequence);
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 600_000)
    void prune() {
        db.update("DELETE TOP (10000) FROM execution_events WHERE created_at<DATEADD(day,?,SYSUTCDATETIME())",
                -retentionDays);
    }

    SseEmitter stream(UUID run, String lastId, Runnable authorise) {
        long sequence;
        try {
            sequence = lastId == null || lastId.isBlank() ? 0 : Long.parseLong(lastId);
            if (sequence < 0) throw new NumberFormatException();
        } catch (NumberFormatException invalid) {
            throw Workspaces.bad("Invalid execution event cursor.");
        }
        authorise.run();
        if (!connections.tryAcquire()) {
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "EXECUTION_STREAM_LIMIT", "Execution streams are busy.");
        }
        var emitter = new SseEmitter(30_000L);
        var future = polling.scheduleWithFixedDelay(new Runnable() {
            private long cursor = sequence;
            private boolean checkReplay = sequence != 0;

            @Override
            public void run() {
                try {
                    authorise.run();
                    if (checkReplay) {
                        checkReplay = false;
                        var retained = db.queryForObject("""
                                SELECT COUNT(*) FROM execution_events WHERE execution_id=? AND event_sequence=?
                                """, Integer.class, run.toString(), cursor);
                        if (retained != null && retained == 0) {
                            emitter.send(SseEmitter.event().id(Long.toString(cursor)).name("execution.refresh").data("{}"));
                        }
                    }
                    var events = after(run, cursor);
                    if (events.isEmpty()) emitter.send(SseEmitter.event().comment("heartbeat"));
                    for (var event : events) {
                        emitter.send(SseEmitter.event().id(Long.toString(event.sequence())).name(event.type())
                                .data(event.data()));
                        cursor = event.sequence();
                    }
                } catch (IOException | RuntimeException closed) {
                    emitter.completeWithError(closed);
                }
            }
        }, 500, 1500, TimeUnit.MILLISECONDS);
        emitter.onCompletion(() -> {
            future.cancel(false);
            connections.release();
        });
        emitter.onTimeout(emitter::complete);
        return emitter;
    }

    @PreDestroy
    void stop() {
        polling.shutdownNow();
    }
}
