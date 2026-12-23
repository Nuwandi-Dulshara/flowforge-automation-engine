package com.flowforge.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowforge.common.ApiFailure;
import com.flowforge.execution.lua.IsolatedLua;
import com.flowforge.integration.EmailTemplates;
import com.flowforge.integration.HttpTransientFailure;
import com.flowforge.integration.IntegrationHttp;
import com.flowforge.integration.IntegrationNotifications;
import com.flowforge.integration.IntegrationMail;
import jakarta.annotation.PreDestroy;
import java.sql.Types;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("!bootstrap-admin")
public class ExecutionWorker {
    private final JdbcTemplate db;
    private final Executions executions;
    private final ExecutionPlan plan;
    private final ExecutionEvents events;
    private final IsolatedLua lua;
    private final IntegrationHttp http;
    private final IntegrationMail mail;
    private final EmailTemplates templates;
    private final IntegrationNotifications notifications;
    private final TransactionTemplate transaction;
    private final ThreadPoolExecutor workers;

    private record Invocation(String execution, String lease, int index, int total, int attempt,
                              ExecutionPlan.PlannedNode planned, ObjectNode context, JsonNode input,
                              ExecutionRetry policy, AtomicLong heartbeat, UUID workspace, UUID actor) {}

    ExecutionWorker(JdbcTemplate db, Executions executions, ExecutionPlan plan, ExecutionEvents events,
                    IsolatedLua lua, IntegrationHttp http, IntegrationMail mail, EmailTemplates templates,
                    IntegrationNotifications notifications, PlatformTransactionManager transactions,
                    @Value("${flowforge.execution.workers:4}") int concurrency) {
        this.db = db;
        this.executions = executions;
        this.plan = plan;
        this.events = events;
        this.lua = lua;
        this.http = http;
        this.mail = mail;
        this.templates = templates;
        this.notifications = notifications;
        this.transaction = new TransactionTemplate(transactions);
        if (concurrency < 1 || concurrency > 8) {
            throw new IllegalArgumentException("Execution worker count must be between one and eight.");
        }
        workers = new ThreadPoolExecutor(0, concurrency, 30, TimeUnit.SECONDS,
                new SynchronousQueue<>(), Thread.ofVirtual().name("flowforge-execution-", 0).factory());
    }

    @Scheduled(fixedDelayString = "${flowforge.execution.poll-interval-ms:250}")
    public void poll() {
        try {
            workers.execute(() -> {
                try {
                    runNext();
                } catch (RuntimeException failure) {
                    System.getLogger(ExecutionWorker.class.getName()).log(System.Logger.Level.ERROR,
                            "An execution worker transaction did not complete.", failure);
                }
            });
        } catch (RejectedExecutionException busy) {
            // Eligible work remains in the database queue.
        }
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
    }

    public void runNext() {
        var invocation = transaction.execute(status -> next());
        if (invocation == null) return;
        JsonNode output = null;
        ApiFailure failure = null;
        try {
            var node = invocation.planned().definition();
            var config = node.path("config");
            if ("LUA_SCRIPT".equals(node.path("type").asText())) {
                output = lua.run(config.path("source").asText(), invocation.input(), invocation.context().path("variables"),
                        false, () -> active(invocation)).path("output");
            } else {
                var email = "SEND_EMAIL".equals(node.path("type").asText());
                var configured = email ? templates.apply(invocation.workspace(), invocation.actor(), config) : config;
                var resolved = plan.resolveIntegration(configured, invocation.input(), invocation.context(), invocation.execution());
                output = email
                        ? mail.send(invocation.workspace(), invocation.actor(), resolved, () -> active(invocation))
                        : http.execute(invocation.workspace(), invocation.actor(), resolved, () -> active(invocation));
            }
        } catch (ApiFailure error) {
            failure = error;
        }
        var result = output;
        var error = failure;
        transaction.executeWithoutResult(status -> complete(invocation, result, error));
    }

    private Invocation next() {
        var jobs = db.queryForList("""
                SELECT TOP (1) e.id,e.status,e.workspace_id,e.triggered_by,e.workflow_snapshot_encrypted,e.input_encrypted,
                    CONVERT(varchar(36),e.blocking_child_id) AS childId,
                    CASE WHEN DATEADD(second,e.timeout_seconds,e.started_at)<=SYSUTCDATETIME() THEN 1 ELSE 0 END AS expired
                FROM executions e WITH (UPDLOCK,READPAST,READCOMMITTEDLOCK)
                WHERE e.status='CANCEL_REQUESTED' OR (
                    e.status IN ('QUEUED','RUNNING','PAUSE_REQUESTED','RETRY_WAITING') AND
                    (e.lease_token IS NULL OR e.lease_until<=SYSUTCDATETIME()) AND
                    (e.next_attempt_at IS NULL OR e.next_attempt_at<=SYSUTCDATETIME() OR e.status='PAUSE_REQUESTED'
                        OR DATEADD(second,e.timeout_seconds,e.started_at)<=SYSUTCDATETIME())
                ) OR (e.status='WAITING_CHILD' AND (
                    DATEADD(second,e.timeout_seconds,e.started_at)<=SYSUTCDATETIME() OR EXISTS (
                        SELECT 1 FROM executions c WHERE c.id=e.blocking_child_id
                            AND c.status IN ('SUCCESS','FAILED','TIMED_OUT','CANCELLED')
                    )
                )
                ) OR (e.status='WAITING_PARALLEL' AND (
                    DATEADD(second,e.timeout_seconds,e.started_at)<=SYSUTCDATETIME() OR NOT EXISTS (
                        SELECT 1 FROM executions branch WHERE branch.parent_execution_id=e.id
                            AND branch.parent_parallel_step=e.parallel_step
                            AND branch.status NOT IN ('SUCCESS','FAILED','TIMED_OUT','CANCELLED')
                    ) OR (e.fail_fast=1 AND EXISTS (
                        SELECT 1 FROM executions branch WHERE branch.parent_execution_id=e.id
                            AND branch.parent_parallel_step=e.parallel_step
                            AND branch.status IN ('FAILED','TIMED_OUT','CANCELLED')
                    ))
                )
                )
                ORDER BY CASE WHEN e.status IN ('PAUSE_REQUESTED','CANCEL_REQUESTED') THEN 0 ELSE 1 END,e.created_at,e.id
                """);
        if (jobs.isEmpty()) return null;
        var run = jobs.getFirst();
        var id = run.get("id").toString();
        switch (ExecutionStatus.valueOf(run.get("status").toString())) {
            case PAUSE_REQUESTED -> {
                db.update("UPDATE executions SET status='PAUSED',lease_token=NULL,lease_until=NULL WHERE id=?", id);
                events.execution(id, "paused", ExecutionStatus.PAUSED);
            }
            case CANCEL_REQUESTED -> finish(id, ExecutionStatus.CANCELLED, null, null);
            case QUEUED, RUNNING, WAITING_CHILD, WAITING_PARALLEL, RETRY_WAITING -> {
                if (((Number) run.get("expired")).intValue() == 1) {
                    finish(id, ExecutionStatus.TIMED_OUT, null, "The execution exceeded its time limit.");
                } else {
                    return step(id, (byte[]) run.get("workflow_snapshot_encrypted"),
                            (byte[]) run.get("input_encrypted"), (String) run.get("childId"),
                            UUID.fromString(run.get("workspace_id").toString()), UUID.fromString(run.get("triggered_by").toString()));
                }
            }
            default -> throw new IllegalStateException("Invalid worker state.");
        }
        return null;
    }

    private Invocation step(String id, byte[] graph, byte[] input, String child, UUID workspace, UUID actor) {
        var rows = db.queryForList("""
                SELECT checkpoint_version,encrypted_context FROM execution_checkpoints WHERE execution_id=?
                """, id);
        var index = 0;
        ObjectNode context;
        if (rows.isEmpty()) {
            context = plan.checkpoint();
        } else {
            var saved = rows.getFirst();
            index = ((Number) saved.get("checkpoint_version")).intValue();
            context = (ObjectNode) executions.decode((byte[]) saved.get("encrypted_context"), id, "checkpoint/" + index);
        }
        var sequence = plan.sequence(executions.decode(graph, id, "snapshot"));
        if (index >= sequence.size()) {
            finish(id, ExecutionStatus.FAILED, null, "The execution checkpoint does not match the saved graph.");
            return null;
        }
        db.update("""
                UPDATE executions SET status='RUNNING',started_at=COALESCE(started_at,SYSUTCDATETIME()),
                    next_attempt_at=NULL WHERE id=?
                """, id);
        if (index == 0) events.execution(id, "started", ExecutionStatus.RUNNING);
        var inputValue = executions.decode(input, id, "input");
        var planned = plan.next(sequence, index, inputValue, context);
        var type = planned.definition().path("type").asText();
        if (java.util.List.of("EXECUTE_ANOTHER_WORKFLOW", "LOOP").contains(type)) {
            var values = plan.inputs(planned, inputValue, context);
            if (values.size() == 1) {
                if ("LOOP".equals(type)) {
                    loop(id, index, sequence.size(), planned, context, values.getFirst(), child);
                } else {
                    executeChild(id, index, sequence.size(), planned, context, values.getFirst(), child);
                }
                return null;
            }
        }
        if ("PARALLEL".equals(type)) {
            var values = plan.inputs(planned, inputValue, context);
            if (values.size() == 1) {
                parallel(id, index, sequence.size(), planned, context, values.getFirst());
                return null;
            }
        }
        if (java.util.Set.of("LUA_SCRIPT", "HTTP_REQUEST", "SEND_WEBHOOK", "SEND_EMAIL").contains(type)) {
            var values = plan.inputs(planned, inputValue, context);
            if (values.size() == 1) {
                var configuration = planned.definition().path("config");
                var policy = switch (type) {
                    case "LUA_SCRIPT" -> ExecutionRetry.from(configuration);
                    case "SEND_EMAIL" -> new ExecutionRetry(1, 0, 0, false, false, java.util.Set.of());
                    default -> ExecutionRetry.http(configuration);
                };
                db.update("""
                        UPDATE execution_attempts SET status='INTERRUPTED',finished_at=SYSUTCDATETIME(),
                            error_code='WORKER_LEASE_EXPIRED'
                        WHERE execution_id=? AND step_index=? AND status='RUNNING'
                        """, id, index);
                var attempt = db.queryForObject("""
                        SELECT COALESCE(MAX(attempt_number),0)+1 FROM execution_attempts WHERE execution_id=? AND step_index=?
                        """, Integer.class, id, index);
                if (attempt == null || attempt > policy.attempts()) {
                    var progress = plan.completeExternal(planned, context, null, "The node exhausted its execution attempts.");
                    persist(id, index, sequence.size(), context, progress, ExecutionStatus.FAILED);
                    return null;
                }
                var lease = UUID.randomUUID().toString();
                db.update("""
                        UPDATE executions SET lease_token=?,lease_until=DATEADD(second,45,SYSUTCDATETIME()) WHERE id=?
                        """, lease, id);
                db.update("""
                        INSERT INTO execution_attempts(execution_id,step_index,attempt_number,status)
                        VALUES (?,?,?,'RUNNING')
                        """, id, index, attempt);
                events.attempt(id, "started", index, attempt);
                return new Invocation(id, lease, index, sequence.size(), attempt, planned, context, values.getFirst(),
                        policy, new AtomicLong(System.nanoTime()), workspace, actor);
            }
        }
        var progress = plan.advance(planned, inputValue, context);
        persist(id, index, sequence.size(), context, progress, ExecutionStatus.FAILED);
        return null;
    }

    private boolean active(Invocation invocation) {
        var now = System.nanoTime();
        if (now - invocation.heartbeat().get() >= TimeUnit.SECONDS.toNanos(8)) {
            var renewed = db.update("""
                    UPDATE executions SET lease_until=DATEADD(second,45,SYSUTCDATETIME())
                    WHERE id=? AND lease_token=? AND lease_until>SYSUTCDATETIME()
                        AND status IN ('QUEUED','RUNNING','PAUSE_REQUESTED')
                        AND DATEADD(second,timeout_seconds,started_at)>SYSUTCDATETIME()
                    """, invocation.execution(), invocation.lease());
            if (renewed == 1) invocation.heartbeat().set(now);
            return renewed == 1;
        }
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT CAST(CASE WHEN EXISTS (
                    SELECT 1 FROM executions WHERE id=? AND lease_token=? AND lease_until>SYSUTCDATETIME()
                        AND status IN ('QUEUED','RUNNING','PAUSE_REQUESTED')
                        AND DATEADD(second,timeout_seconds,started_at)>SYSUTCDATETIME()
                ) THEN 1 ELSE 0 END AS bit)
                """, Boolean.class, invocation.execution(), invocation.lease()));
    }

    private void complete(Invocation invocation, JsonNode output, ApiFailure error) {
        var rows = db.queryForList("""
                SELECT status,CASE WHEN DATEADD(second,timeout_seconds,started_at)<=SYSUTCDATETIME()
                    THEN 1 ELSE 0 END AS expired FROM executions WITH (UPDLOCK)
                WHERE id=? AND lease_token=? AND lease_until>SYSUTCDATETIME()
                """, invocation.execution(), invocation.lease());
        if (rows.isEmpty()) return;
        var row = rows.getFirst();
        if ("CANCEL_REQUESTED".equals(row.get("status"))) {
            finish(invocation.execution(), ExecutionStatus.CANCELLED, null, null);
            return;
        }
        var expired = ((Number) row.get("expired")).intValue() == 1;
        var timeout = expired
                || (error != null && "LUA_TIMEOUT".equals(error.code()));
        db.update("""
                UPDATE execution_attempts SET status=?,error_code=?,finished_at=SYSUTCDATETIME()
                WHERE execution_id=? AND step_index=? AND attempt_number=?
                """, timeout ? "TIMED_OUT" : error == null ? "SUCCESS" : "FAILED",
                expired ? "RUN_TIMEOUT" : error == null ? null : error.code(),
                invocation.execution(), invocation.index(), invocation.attempt());
        if (!expired && error != null && invocation.attempt() < invocation.policy().attempts()
                && invocation.policy().retryable().contains(error.code())) {
            var requestedPause = "PAUSE_REQUESTED".equals(row.get("status"));
            var next = requestedPause ? ExecutionStatus.PAUSE_REQUESTED : ExecutionStatus.RETRY_WAITING;
            db.update("""
                    UPDATE executions SET status=?,lease_token=NULL,lease_until=NULL,
                        next_attempt_at=DATEADD(millisecond,?,SYSUTCDATETIME()) WHERE id=?
                    """, next.name(), Math.max(invocation.policy().delay(invocation.attempt()),
                            error instanceof HttpTransientFailure upstream ? upstream.retryAfterMillis() : 0), invocation.execution());
            events.attempt(invocation.execution(), "retry_scheduled", invocation.index(), invocation.attempt());
            return;
        }
        var message = timeout ? "The Lua invocation exceeded its time limit." : error == null ? null : error.getMessage();
        var progress = plan.completeExternal(invocation.planned(), invocation.context(), output, message);
        db.update("UPDATE executions SET lease_token=NULL,lease_until=NULL WHERE id=?", invocation.execution());
        persist(invocation.execution(), invocation.index(), invocation.total(), invocation.context(), progress,
                timeout ? ExecutionStatus.TIMED_OUT : ExecutionStatus.FAILED);
    }

    private void executeChild(String id, int index, int count, ExecutionPlan.PlannedNode planned,
                              ObjectNode context, JsonNode input, String child) {
        var configuration = planned.definition().path("config");
        try {
            if (child == null) {
                if (!configuration.path("wait").asBoolean(true)) {
                    throw ExecutionPlan.invalid("Sub-workflow nodes must wait for their child result.");
                }
                var mapped = plan.mapValues(configuration.path("inputMappings"), input, context);
                var queued = executions.queueChild(id, configuration.path("workflowId").asText(), mapped);
                db.update("UPDATE executions SET status='WAITING_CHILD',blocking_child_id=? WHERE id=?", queued, id);
                events.execution(id, "waiting_child", ExecutionStatus.WAITING_CHILD);
                return;
            }
            var childOutput = childOutput(child);
            if (childOutput == null) {
                db.update("UPDATE executions SET status='WAITING_CHILD' WHERE id=?", id);
                return;
            }
            var output = plan.mapValues(configuration.path("outputMappings"), childOutput, context);
            db.update("UPDATE executions SET blocking_child_id=NULL WHERE id=?", id);
            persist(id, index, count, context, plan.completeExternal(planned, context, output, null), ExecutionStatus.FAILED);
        } catch (ApiFailure error) {
            persist(id, index, count, context, plan.completeExternal(planned, context, null, error.getMessage()),
                    ExecutionStatus.FAILED);
        }
    }

    private JsonNode childOutput(String child) {
        var result = db.queryForMap("SELECT status,output_encrypted FROM executions WHERE id=?", child);
        return switch (result.get("status").toString()) {
            case "SUCCESS" -> executions.decode((byte[]) result.get("output_encrypted"), child, "output");
            case "FAILED", "TIMED_OUT", "CANCELLED" -> throw ExecutionPlan.invalid("The child workflow did not succeed.");
            default -> null;
        };
    }

    private void loop(String id, int index, int count, ExecutionPlan.PlannedNode planned,
                      ObjectNode context, JsonNode input, String child) {
        var configuration = planned.definition().path("config");
        var results = context.get("loopResults") instanceof com.fasterxml.jackson.databind.node.ArrayNode saved
                ? saved : context.putArray("loopResults");
        try {
            if (child != null) {
                var output = childOutput(child);
                if (output == null) {
                    db.update("UPDATE executions SET status='WAITING_CHILD' WHERE id=?", id);
                    return;
                }
                results.add(output);
            }
            var max = configuration.path("maxIterations").asInt(100);
            if (max < 1 || max > 100) throw ExecutionPlan.invalid("Loop limit must be between 1 and 100 iterations.");
            var position = results.size();
            ObjectNode loopInput = input instanceof ObjectNode object ? object.deepCopy()
                    : com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().set("value", input);
            var variables = loopInput.putObject("loop");
            variables.put("index", position).put("iteration", position + 1);
            variables.set("previous", results.isEmpty()
                    ? com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.nullNode() : results.get(position - 1));
            var more = switch (configuration.path("mode").asText("FOR_EACH").toUpperCase(java.util.Locale.ROOT)) {
                case "FIXED" -> {
                    var repetitions = configuration.path("count").asInt(-1);
                    if (repetitions < 0 || repetitions > max) throw ExecutionPlan.invalid("Loop count exceeds its limit.");
                    variables.put("count", repetitions);
                    yield position < repetitions;
                }
                case "FOR_EACH" -> {
                    var array = plan.resolve(configuration.path("collection").asText(), input, context);
                    if (!array.isArray() || array.size() > max) {
                        throw ExecutionPlan.invalid("Loop collection must be an array within the iteration limit.");
                    }
                    variables.put("count", array.size());
                    if (position < array.size()) variables.set("item", array.get(position));
                    yield position < array.size();
                }
                case "WHILE" -> {
                    var repeat = plan.condition(configuration.path("condition"), loopInput, context);
                    if (repeat && position >= max) throw ExecutionPlan.invalid("The loop reached its iteration limit.");
                    yield repeat;
                }
                default -> throw ExecutionPlan.invalid("Unknown loop mode.");
            };
            if (more) {
                var checkpoint = context.toString();
                if (checkpoint.length() > 2_000_000) throw ExecutionPlan.invalid("The loop state exceeds its size limit.");
                var next = executions.queueChild(id, configuration.path("bodyWorkflowId").asText(), loopInput);
                db.update("""
                        UPDATE execution_checkpoints SET encrypted_context=?,updated_at=SYSUTCDATETIME() WHERE execution_id=?
                        """, executions.encode(checkpoint, id, "checkpoint/" + index), id);
                db.update("UPDATE executions SET status='WAITING_CHILD',blocking_child_id=? WHERE id=?", next, id);
                events.execution(id, "waiting_child", ExecutionStatus.WAITING_CHILD);
            } else {
                context.remove("loopResults");
                db.update("UPDATE executions SET blocking_child_id=NULL WHERE id=?", id);
                persist(id, index, count, context, plan.completeExternal(planned, context, results, null),
                        ExecutionStatus.FAILED);
            }
        } catch (ApiFailure error) {
            persist(id, index, count, context, plan.completeExternal(planned, context, null, error.getMessage()),
                    ExecutionStatus.FAILED);
        }
    }

    private void parallel(String id, int index, int count, ExecutionPlan.PlannedNode planned,
                          ObjectNode context, JsonNode input) {
        var configuration = planned.definition().path("config");
        var policy = configuration.path("failurePolicy").asText("WAIT_ALL").toUpperCase(java.util.Locale.ROOT);
        try {
            if (!java.util.List.of("FAIL_FAST", "WAIT_ALL", "CONTINUE").contains(policy)) {
                throw ExecutionPlan.invalid("Unsupported parallel failure policy.");
            }
            if (!context.has("parallelChildren")) {
                startParallel(id, index, configuration, context, input, "FAIL_FAST".equals(policy));
                return;
            }
            var children = context.path("parallelChildren");
            var response = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
            var outcomes = response.putArray("branches");
            var failed = false;
            var active = false;
            for (var branch : children) {
                var child = branch.path("id").asText();
                var row = db.queryForMap("SELECT status,output_encrypted FROM executions WHERE id=?", child);
                var status = row.get("status").toString();
                var outcome = outcomes.addObject().put("name", branch.path("name").asText()).put("status", status);
                switch (status) {
                    case "SUCCESS" -> outcome.set("output", executions.decode((byte[]) row.get("output_encrypted"), child, "output"));
                    case "FAILED", "TIMED_OUT", "CANCELLED" -> failed = true;
                    default -> active = true;
                }
            }
            if (failed && ("FAIL_FAST".equals(policy) || (!active && "WAIT_ALL".equals(policy)))) {
                throw ExecutionPlan.invalid("A parallel branch did not succeed.");
            }
            if (active) {
                db.update("UPDATE executions SET status='WAITING_PARALLEL' WHERE id=?", id);
                return;
            }
            context.remove("parallelChildren");
            db.update("UPDATE executions SET parallel_step=NULL,fail_fast=NULL WHERE id=?", id);
            persist(id, index, count, context, plan.completeExternal(planned, context, response, null),
                    ExecutionStatus.FAILED);
        } catch (ApiFailure error) {
            persist(id, index, count, context, plan.completeExternal(planned, context, null, error.getMessage()),
                    ExecutionStatus.FAILED);
        }
    }

    private void startParallel(String id, int index, JsonNode configuration, ObjectNode context, JsonNode input,
                               boolean failFast) {
        var branches = configuration.path("branches");
        if (!branches.isArray() || branches.size() < 2 || branches.size() > 4) {
            throw ExecutionPlan.invalid("Parallel nodes require between two and four child workflows.");
        }
        var children = context.putArray("parallelChildren");
        for (var branch : branches) {
            var name = branch.path("name").asText();
            if (name.isBlank() || name.length() > 120) throw ExecutionPlan.invalid("Provide a valid parallel branch name.");
            var mapped = plan.mapValues(branch.path("inputMappings"), input, context);
            var child = executions.queueChild(id, branch.path("workflowId").asText(), mapped, index);
            children.addObject().put("id", child).put("name", name);
        }
        db.update("""
                UPDATE execution_checkpoints SET encrypted_context=?,updated_at=SYSUTCDATETIME() WHERE execution_id=?
                """, executions.encode(context.toString(), id, "checkpoint/" + index), id);
        db.update("UPDATE executions SET status='WAITING_PARALLEL',parallel_step=?,fail_fast=? WHERE id=?",
                index, failFast, id);
        events.execution(id, "waiting_parallel", ExecutionStatus.WAITING_PARALLEL);
    }

    private void persist(String id, int index, int count, ObjectNode context, ExecutionPlan.Advance progress,
                         ExecutionStatus failureStatus) {
        record(id, index, progress.step());
        events.node(id, index, progress.step());
        plan.completed(context, progress.step());
        if (progress.terminal()) {
            finish(id, failureStatus, null, progress.step().message());
        } else if (context.toString().length() > 2_000_000) {
            finish(id, ExecutionStatus.FAILED, null, "The execution exceeded its state size limit.");
        } else if (index + 1 == count) {
            finish(id, ExecutionStatus.SUCCESS, context.path("outputs").toString(), null);
        } else {
            saveCheckpoint(id, index, context.toString());
        }
    }

    private void saveCheckpoint(String id, int index, String context) {
        var next = index + 1;
        var encrypted = executions.encode(context, id, "checkpoint/" + next);
        if (index == 0) {
            db.update("""
                    INSERT INTO execution_checkpoints(execution_id,checkpoint_version,encrypted_context) VALUES (?,?,?)
                    """, id, next, encrypted);
        } else {
            db.update("""
                    UPDATE execution_checkpoints SET checkpoint_version=?,encrypted_context=?,updated_at=SYSUTCDATETIME()
                    WHERE execution_id=?
                    """, next, encrypted, id);
        }
    }

    private void record(String id, int index, ExecutionPlan.Step step) {
        var field = "step/" + index;
        db.update("""
                INSERT INTO node_executions(execution_id,step_index,node_id,node_name,node_type,status,
                    output_encrypted,message_encrypted)
                VALUES (?,?,?,?,?,?,?,?)
                """, id, index, step.id(), step.name(), step.type(), step.status(),
                binary(step.output() == null ? null : step.output().toString(), id, field + "/output"),
                binary(step.message(), id, field + "/message"));
    }

    private void finish(String id, ExecutionStatus state, String output, String error) {
        db.update("""
                UPDATE executions SET status=?,finished_at=SYSUTCDATETIME(),output_encrypted=?,error_message=?,
                    lease_token=NULL,lease_until=NULL,blocking_child_id=NULL,parallel_step=NULL,fail_fast=NULL,
                    next_attempt_at=NULL
                WHERE id=?
                """, state.name(), binary(output, id, "output"), error, id);
        db.update("DELETE FROM execution_checkpoints WHERE execution_id=?", id);
        if (state == ExecutionStatus.CANCELLED || state == ExecutionStatus.TIMED_OUT) {
            db.update("""
                    UPDATE execution_attempts SET status=?,finished_at=SYSUTCDATETIME()
                    WHERE execution_id=? AND status='RUNNING'
                    """, state.name(), id);
        }
        var event = switch (state) {
            case SUCCESS -> "succeeded";
            case FAILED -> "failed";
            case CANCELLED -> "cancelled";
            case TIMED_OUT -> "timed_out";
            default -> throw new IllegalStateException("Invalid execution terminal state.");
        };
        events.execution(id, event, state);
        notifications.executionFinished(id, state.name());
        if (state == ExecutionStatus.FAILED || state == ExecutionStatus.TIMED_OUT) {
            db.update("INSERT INTO execution_dead_letters(execution_id) VALUES (?)", id);
        }
        if (state != ExecutionStatus.SUCCESS) {
            executions.cancelChildren(id);
        }
    }

    private SqlParameterValue binary(String value, String id, String field) {
        return new SqlParameterValue(Types.VARBINARY, executions.encode(value, id, field));
    }
}
