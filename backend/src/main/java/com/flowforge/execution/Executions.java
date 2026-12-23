package com.flowforge.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.builder.GraphValidation;
import com.flowforge.builder.WorkflowDefinitions;
import com.flowforge.common.ApiFailure;
import com.flowforge.execution.lua.IsolatedLua;
import com.flowforge.security.SecretEncryption;
import com.flowforge.workflow.Workflows;
import com.flowforge.workspace.Workspaces;
import com.flowforge.workspace.Workspaces.Role;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Executions {
    private static final String SUMMARY = """
            SELECT CONVERT(varchar(36),id) AS id, CONVERT(varchar(36),workflow_id) AS workflowId,
                workflow_revision AS revision, status, error_message AS errorMessage,
                CONVERT(varchar(33),created_at,126) + 'Z' AS createdAt,
                CONVERT(varchar(33),started_at,126) + 'Z' AS startedAt,
                CONVERT(varchar(33),finished_at,126) + 'Z' AS finishedAt,
                DATEDIFF_BIG(millisecond,started_at,finished_at) AS durationMs
            FROM executions
            """;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final SecretEncryption encryption;
    private final Workspaces workspaces;
    private final Workflows workflows;
    private final WorkflowDefinitions definitions;
    private final com.flowforge.platform.ExecutionSettings settings;
    private final com.flowforge.workflow.WorkflowVersionStore versions;
    private final GraphValidation validation;
    private final ExecutionPlan plan;
    private final ExecutionEvents events;
    private final int timeoutSeconds;
    private final ExecutionPreview previews;
    private final IsolatedLua lua;

    public Executions(JdbcTemplate db, ObjectMapper json, SecretEncryption encryption,
                      Workspaces workspaces, Workflows workflows,
                      WorkflowDefinitions definitions, com.flowforge.platform.ExecutionSettings settings, com.flowforge.workflow.WorkflowVersionStore versions, GraphValidation validation, ExecutionPlan plan,
                      ExecutionEvents events, ExecutionPreview previews, IsolatedLua lua,
                      @Value("${flowforge.execution.timeout-seconds:300}") int timeoutSeconds) {
        this.db = db;
        this.json = json;
        this.encryption = encryption;
        this.workspaces = workspaces;
        this.workflows = workflows;
        this.definitions = definitions;
        this.settings = settings;
        this.versions = versions;
        this.validation = validation;
        this.plan = plan;
        this.events = events;
        this.previews = previews;
        this.lua = lua;
        if (timeoutSeconds < 1 || timeoutSeconds > 86_400) {
            throw new IllegalArgumentException("Execution timeout must be between 1 and 86400 seconds.");
        }
        this.timeoutSeconds = timeoutSeconds;
    }

    @Transactional
    public Map<String, Object> enqueue(UUID workspace, UUID user, UUID workflow, String key, JsonNode input) {
        return enqueue(workspace, user, workflow, key, input, "MANUAL_TRIGGER");
    }

    @Transactional
    public void validateTrigger(UUID workspace, UUID user, UUID workflow, String trigger) {
        workspaces.require(workspace, user, Role.DEVELOPER, true);
        executionGraph(workspace, user, workflow, trigger);
    }

    @Transactional
    public Map<String, Object> enqueueWebhook(UUID workspace, UUID user, UUID workflow, String key, JsonNode input) {
        workspaces.require(workspace, user, Role.DEVELOPER, true);
        return enqueue(workspace, user, workflow, key, input, "WEBHOOK_TRIGGER");
    }

    @Transactional
    public Map<String, Object> enqueueScheduled(UUID workspace, UUID user, UUID workflow, JsonNode input) {
        workspaces.require(workspace, user, Role.DEVELOPER, true);
        return enqueue(workspace, user, workflow, null, input, "SCHEDULE_TRIGGER");
    }

    @Transactional
    public Map<String, Object> replayWebhook(UUID workspace, UUID user, UUID workflow, UUID original) {
        workspaces.require(workspace, user, Role.ADMIN, true);
        var row = Workspaces.one(db.queryForList("""
                SELECT input_encrypted,status FROM executions WHERE workspace_id=? AND workflow_id=? AND id=?
                """, workspace.toString(), workflow.toString(), original.toString()));
        if (!java.util.Set.of("SUCCESS", "FAILED", "TIMED_OUT", "CANCELLED").contains(row.get("status").toString())) {
            throw Workspaces.conflict("Wait for the original webhook execution to finish.");
        }
        var input = decode((byte[]) row.get("input_encrypted"), original.toString(), "input");
        return enqueue(workspace, user, workflow, null, input, "WEBHOOK_TRIGGER");
    }

    private Map<String, Object> enqueue(UUID workspace, UUID user, UUID workflow, String key, JsonNode input,
            String trigger) {
        workspaces.require(workspace, user, Role.OPERATOR, true);
        if (workflows.get(workspace, user, workflow).get("deletedAt") != null) throw Workspaces.missing();
        if (input == null) input = json.createObjectNode();
        if (!input.isObject() || input.toString().length() > 16_384) {
            throw Workspaces.bad("Execution input must be a JSON object of at most 16,384 characters.");
        }
        if (key != null) {
            if (!key.matches("[A-Za-z0-9._-]{1,128}")) throw Workspaces.bad("Invalid idempotency key.");
            var matches = db.queryForList("""
                    SELECT id,input_encrypted FROM executions
                    WHERE workspace_id=? AND workflow_id=? AND triggered_by=? AND idempotency_key=?
                    """, workspace.toString(), workflow.toString(), user.toString(), key);
            if (!matches.isEmpty()) {
                var match = matches.getFirst();
                var existing = UUID.fromString(match.get("id").toString());
                if (!decode((byte[]) match.get("input_encrypted"), existing.toString(), "input").equals(input)) {
                    throw Workspaces.conflict("This idempotency key was used with different input.");
                }
                return summary(workspace, existing);
            }
        }
        settings.requireAdmission();
        var snapshot = executionGraph(workspace, user, workflow, trigger);
        var graph = snapshot.definition();
        queueCapacity(workspace);
        var submitted = db.queryForObject("""
                SELECT COUNT(*) FROM executions WHERE workspace_id=? AND triggered_by=?
                    AND parent_execution_id IS NULL AND created_at>=DATEADD(minute,-1,SYSUTCDATETIME())
                """, Integer.class, workspace.toString(), user.toString());
        if (submitted != null && submitted >= 20) {
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "EXECUTION_RATE_LIMIT", "Too many execution requests.");
        }
        var id = UUID.randomUUID();
        var publication = "MANUAL_TRIGGER".equals(trigger) ? null : db.queryForObject(
                "SELECT published_version FROM workflows WHERE id=? AND workspace_id=?",
                Long.class, workflow.toString(), workspace.toString());
        db.update("""
                INSERT INTO executions(id,workspace_id,workflow_id,workflow_revision,workflow_snapshot_encrypted,
                    triggered_by,idempotency_key,status,input_encrypted,timeout_seconds,workflow_publication)
                VALUES (?,?,?,?,?,?,?,'QUEUED',?,?,?)
                """, id.toString(), workspace.toString(), workflow.toString(), snapshot.revision(),
                encode(graph.toString(), id.toString(), "snapshot"), user.toString(), key,
                encode(input.toString(), id.toString(), "input"), timeoutSeconds, publication);
        events.execution(id.toString(), "queued", ExecutionStatus.QUEUED);
        return summary(workspace, id);
    }

    private WorkflowDefinitions.Snapshot executionGraph(UUID workspace, UUID user, UUID workflow, String trigger) {
        var workflowRow = workflows.get(workspace, user, workflow);
        if (workflowRow.get("deletedAt") != null) throw Workspaces.missing();
        if (!"MANUAL_TRIGGER".equals(trigger)) {
            if (!Boolean.TRUE.equals(workflowRow.get("active"))) throw Workspaces.conflict("Activate this workflow before using external triggers.");
            var activeActor = db.queryForObject("""
                    SELECT COUNT(*) FROM users WHERE id=? AND status='ACTIVE' AND email_verified_at IS NOT NULL
                    """, Integer.class, user.toString());
            if (activeActor == null || activeActor != 1) throw Workspaces.denied();
        }
        var snapshot = "MANUAL_TRIGGER".equals(trigger) ? definitions.load(workspace, user, workflow)
                : publishedSnapshot(workspace, workflow);
        var graph = snapshot.definition();
        var result = validation.validate(graph);
        if (!result.valid()) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY, "EXECUTION_VALIDATION",
                    result.errors().getFirst().message());
        }
        plan.validate(graph, trigger);
        validateRuntime(graph);
        return snapshot;
    }

    private WorkflowDefinitions.Snapshot publishedSnapshot(UUID workspace, UUID workflow) {
        var published = versions.published(workspace, workflow);
        try {
            return new WorkflowDefinitions.Snapshot(published.revision(), json.readTree(published.definition()), null, false);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("The published workflow definition is invalid.", invalid);
        }
    }

    private void queueCapacity(UUID workspace) {
        var queued = db.queryForObject("""
                SELECT COUNT(*) FROM executions WHERE workspace_id=? AND status IN
                    ('QUEUED','RUNNING','PAUSE_REQUESTED','PAUSED','CANCEL_REQUESTED','WAITING_CHILD',
                        'WAITING_PARALLEL','RETRY_WAITING')
                """, Integer.class, workspace.toString());
        if (queued != null && queued >= settings.current().workspaceQueueLimit()) {
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "EXECUTION_QUEUE_FULL", "The workspace queue is full.");
        }
    }

    public List<Map<String, Object>> history(UUID workspace, UUID user, UUID workflow, int page) {
        workflows.get(workspace, user, workflow);
        if (page < 0 || page > 10_000) throw Workspaces.bad("Invalid execution history page.");
        return db.queryForList(SUMMARY + """
                WHERE workspace_id=? AND workflow_id=? ORDER BY created_at DESC,id DESC
                OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, workspace.toString(), workflow.toString(), page * 25);
    }

    public List<Map<String, Object>> history(UUID workspace, UUID user, UUID workflow, int page,
                                            String status, int days, LocalDate from, LocalDate through) {
        workspaces.get(workspace, user);
        if (workflow != null) workflows.get(workspace, user, workflow);
        if (page < 0 || page > 10_000 || days < 1 || days > 365) {
            throw Workspaces.bad("Invalid execution history filters.");
        }
        if (!status.isBlank()) {
            try {
                ExecutionStatus.valueOf(status);
            } catch (IllegalArgumentException invalid) {
                throw Workspaces.bad("Unknown execution status.");
            }
        }
        var range = ExecutionDates.range(days, from, through);
        var parameters = new java.util.ArrayList<Object>(List.of(workspace.toString(), range.from().toString(),
                range.through().toString(), status, status, user.toString(), user.toString()));
        if (workflow != null) parameters.add(workflow.toString());
        parameters.add(page * 25);
        return db.queryForList(SUMMARY + """
                WHERE workspace_id=? AND created_at>=CAST(? AS date) AND created_at<DATEADD(day,1,CAST(? AS date))
                    AND (?='' OR status=?)
                    AND EXISTS (SELECT 1 FROM workflows w WHERE w.id=executions.workflow_id
                        AND w.workspace_id=executions.workspace_id
                """ + Workflows.VISIBLE + ")" + (workflow == null ? "\n" : " AND workflow_id=?\n") + """
                ORDER BY created_at DESC,id DESC OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, parameters.toArray());
    }

    @Transactional
    public String exportHistory(UUID workspace, UUID user, UUID workflow, int page) {
        workspaces.require(workspace, user, Role.DEVELOPER, false);
        var visible = workflows.get(workspace, user, workflow);
        var runs = history(workspace, user, workflow, page);
        var columns = List.of("id", "workflowId", "revision", "status", "createdAt", "startedAt", "finishedAt", "durationMs");
        var csv = new StringBuilder(String.join(",", columns)).append("\r\n");
        for (var run : runs) {
            csv.append(columns.stream().map(column -> csvValue(run.get(column)))
                    .collect(java.util.stream.Collectors.joining(","))).append("\r\n");
        }
        var audience = "PRIVATE".equals(visible.get("visibility"))
                ? UUID.fromString(visible.get("ownerId").toString()) : null;
        workspaces.activity(workspace, user, "EXECUTIONS_EXPORTED", "workflow", workflow, audience);
        return csv.toString();
    }

    private String csvValue(Object value) {
        if (value == null) return "\"\"";
        var text = value.toString();
        var first = text.stripLeading();
        if (!first.isEmpty() && "=+-@".indexOf(first.charAt(0)) >= 0) text = "'" + text;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    public Map<String, Object> detail(UUID workspace, UUID user, UUID id) {
        return authorisedSummary(workspace, user, id);
    }

    public List<Map<String, Object>> children(UUID workspace, UUID user, UUID id) {
        authorisedSummary(workspace, user, id);
        return db.queryForList(SUMMARY + """
                WHERE workspace_id=? AND parent_execution_id=?
                    AND EXISTS (SELECT 1 FROM workflows w WHERE w.id=executions.workflow_id
                        AND w.workspace_id=executions.workspace_id
                """ + Workflows.VISIBLE + """
                ) ORDER BY created_at,id OFFSET 0 ROWS FETCH NEXT 100 ROWS ONLY
                """, workspace.toString(), id.toString(), user.toString(), user.toString());
    }

    public List<Map<String, Object>> attempts(UUID workspace, UUID user, UUID id, int page) {
        authorisedSummary(workspace, user, id);
        if (page < 0 || page > 10_000) throw Workspaces.bad("Invalid attempt page.");
        return db.queryForList("""
                SELECT step_index AS stepIndex,attempt_number AS attempt,status,error_code AS errorCode,
                    CONVERT(varchar(33),started_at,126) + 'Z' AS startedAt,
                    CONVERT(varchar(33),finished_at,126) + 'Z' AS finishedAt
                FROM execution_attempts WHERE execution_id=? ORDER BY step_index,attempt_number
                OFFSET ? ROWS FETCH NEXT 50 ROWS ONLY
                """, id.toString(), page * 50);
    }

    public List<Map<String, Object>> logs(UUID workspace, UUID user, UUID id, int page) {
        workspaces.require(workspace, user, Role.DEVELOPER, false);
        authorisedSummary(workspace, user, id);
        if (page < 0 || page > 10_000) throw Workspaces.bad("Invalid execution log page.");
        return db.query("""
                SELECT step_index,node_name,status,message_encrypted,
                    CONVERT(varchar(33),finished_at,126) + 'Z' AS finishedAt
                FROM node_executions WHERE execution_id=? AND message_encrypted IS NOT NULL
                ORDER BY step_index OFFSET ? ROWS FETCH NEXT 10 ROWS ONLY
                """, (row, index) -> {
            var step = row.getInt("step_index");
            var message = encryption.decrypt(row.getBytes("message_encrypted"),
                    context(id.toString(), "step/" + step + "/message"));
            var preview = previews.render(json.getNodeFactory().textNode(new String(message, StandardCharsets.UTF_8)));
            return Map.<String, Object>of("stepIndex", step, "nodeName", row.getString("node_name"),
                    "status", row.getString("status"), "message", preview.value(),
                    "truncated", preview.truncated(), "createdAt", row.getString("finishedAt"));
        }, id.toString(), page * 10);
    }

    @Transactional
    public Map<String, Object> exportSummary(UUID workspace, UUID user, UUID id) {
        workspaces.require(workspace, user, Role.DEVELOPER, false);
        var run = authorisedSummary(workspace, user, id);
        var workflow = UUID.fromString(run.get("workflowId").toString());
        var visible = workflows.get(workspace, user, workflow);
        var audience = "PRIVATE".equals(visible.get("visibility"))
                ? UUID.fromString(visible.get("ownerId").toString()) : null;
        workspaces.activity(workspace, user, "EXECUTIONS_EXPORTED", "workflow", workflow, audience);
        return Map.of("execution", run, "nodes", nodes(workspace, user, id));
    }

    public List<Map<String, Object>> nodes(UUID workspace, UUID user, UUID id) {
        authorisedSummary(workspace, user, id);
        return db.queryForList("""
                SELECT step_index AS stepIndex,node_id AS nodeId,node_name AS name,node_type AS type,status,
                    CONVERT(varchar(33),finished_at,126) + 'Z' AS finishedAt
                FROM node_executions WHERE execution_id=? ORDER BY step_index
                """, id.toString());
    }

    public JsonNode snapshot(UUID workspace, UUID user, UUID id) {
        var run = authorisedSummary(workspace, user, id);
        var encrypted = db.queryForObject("""
                SELECT workflow_snapshot_encrypted FROM executions WHERE workspace_id=? AND id=?
                """, byte[].class, workspace.toString(), id.toString());
        var graph = decode(encrypted, id.toString(), "snapshot");
        var safe = json.createObjectNode();
        safe.put("schemaVersion", graph.path("schemaVersion").asInt());
        safe.put("revision", ((Number) run.get("revision")).longValue());
        var nodes = safe.putArray("nodes");
        for (var node : graph.path("nodes")) {
            var entry = nodes.addObject();
            for (var field : List.of("id", "type", "label", "position", "enabled")) {
                if (node.has(field)) entry.set(field, node.get(field));
            }
        }
        var edges = safe.putArray("edges");
        for (var edge : graph.path("edges")) {
            var entry = edges.addObject();
            for (var field : List.of("id", "source", "target", "sourceHandle", "targetHandle")) {
                if (edge.has(field)) entry.set(field, edge.get(field));
            }
        }
        return safe;
    }

    public ExecutionPreview.Preview preview(UUID workspace, UUID user, UUID id, String field, Integer step) {
        workspaces.require(workspace, user, Role.DEVELOPER, false);
        authorisedSummary(workspace, user, id);
        byte[] encrypted;
        String context;
        if (step != null) {
            if (step < 0 || !"output".equals(field)) throw Workspaces.bad("Invalid node preview parameters.");
            var row = Workspaces.one(db.queryForList("""
                    SELECT output_encrypted FROM node_executions WHERE execution_id=? AND step_index=?
                    """, id.toString(), step));
            encrypted = (byte[]) row.get("output_encrypted");
            context = "step/" + step + "/output";
        } else {
            var column = switch (field) {
                case "input" -> "input_encrypted";
                case "output" -> "output_encrypted";
                default -> throw Workspaces.bad("Choose an input or output preview.");
            };
            encrypted = db.queryForObject(
                    "SELECT " + column + " FROM executions WHERE workspace_id=? AND id=?",
                    byte[].class, workspace.toString(), id.toString());
            context = field;
        }
        return previews.render(encrypted == null ? json.nullNode() : decode(encrypted, id.toString(), context));
    }

    @Transactional
    public Map<String, Object> control(UUID workspace, UUID user, UUID id, ExecutionStatus.Command command) {
        workspaces.require(workspace, user, Role.OPERATOR, true);
        authorisedSummary(workspace, user, id);
        var status = ExecutionStatus.valueOf(db.queryForObject("""
                SELECT status FROM executions WITH (UPDLOCK) WHERE id=? AND workspace_id=?
                """, String.class, id.toString(), workspace.toString()));
        var next = status.requested(command);
        if (next != status) {
            db.update("""
                    UPDATE executions SET status=?,
                        finished_at=CASE WHEN ?='CANCELLED' THEN SYSUTCDATETIME() ELSE finished_at END
                    WHERE id=? AND workspace_id=?
                    """, next.name(), next.name(), id.toString(), workspace.toString());
            var event = switch (next) {
                case QUEUED -> "resumed";
                case PAUSED -> "paused";
                case PAUSE_REQUESTED -> "pause_requested";
                case CANCEL_REQUESTED -> "cancel_requested";
                case CANCELLED -> "cancelled";
                default -> throw new IllegalStateException("Invalid execution control transition.");
            };
            events.execution(id.toString(), event, next);
            if (next == ExecutionStatus.CANCELLED) cancelChildren(id.toString());
        }
        return summary(workspace, id);
    }

    @Transactional
    public Map<String, Object> retry(UUID workspace, UUID user, UUID original) {
        workspaces.require(workspace, user, Role.OPERATOR, true);
        var run = authorisedSummary(workspace, user, original);
        var workflow = UUID.fromString(run.get("workflowId").toString());
        if (workflows.get(workspace, user, workflow).get("deletedAt") != null) throw Workspaces.missing();
        var status = run.get("status").toString();
        if (!List.of("FAILED", "TIMED_OUT").contains(status)) {
            throw Workspaces.conflict("Only failed or timed-out executions can be retried.");
        }
        var existing = db.queryForList("SELECT id FROM executions WHERE retry_of_execution_id=?",
                original.toString());
        if (!existing.isEmpty()) {
            return summary(workspace, UUID.fromString(existing.getFirst().get("id").toString()));
        }
        settings.requireAdmission();
        queueCapacity(workspace);
        var stored = db.queryForMap("""
                SELECT workflow_snapshot_encrypted,input_encrypted,timeout_seconds,workflow_publication FROM executions WHERE id=?
                """, original.toString());
        var graph = decode((byte[]) stored.get("workflow_snapshot_encrypted"), original.toString(), "snapshot");
        var input = decode((byte[]) stored.get("input_encrypted"), original.toString(), "input");
        var trigger = java.util.stream.StreamSupport.stream(graph.path("nodes").spliterator(), false)
                .filter(node -> node.path("enabled").asBoolean(true))
                .map(node -> node.path("type").asText())
                .filter(type -> java.util.Set.of("MANUAL_TRIGGER","WEBHOOK_TRIGGER","SCHEDULE_TRIGGER").contains(type))
                .findFirst().orElse("MANUAL_TRIGGER");
        plan.validate(graph, trigger);
        validateRuntime(graph);
        var retry = UUID.randomUUID();
        db.update("""
                INSERT INTO executions(id,workspace_id,workflow_id,workflow_revision,workflow_snapshot_encrypted,
                    triggered_by,status,input_encrypted,timeout_seconds,retry_of_execution_id,workflow_publication)
                VALUES (?,?,?,?,?,?,'QUEUED',?,?,?,?)
                """, retry.toString(), workspace.toString(), workflow.toString(), run.get("revision"),
                encode(graph.toString(), retry.toString(), "snapshot"), user.toString(),
                encode(input.toString(), retry.toString(), "input"), stored.get("timeout_seconds"), original.toString(), stored.get("workflow_publication"));
        db.update("""
                UPDATE execution_dead_letters SET resolution_status='RETRIED',resolved_at=SYSUTCDATETIME(),resolved_by=?
                WHERE execution_id=? AND resolution_status='OPEN'
                """, user.toString(), original.toString());
        events.execution(retry.toString(), "queued", ExecutionStatus.QUEUED);
        return summary(workspace, retry);
    }

    public List<Map<String, Object>> deadLetters(UUID workspace, UUID user, int page, UUID workflow,
                                                 String category, String search) {
        workspaces.require(workspace, user, Role.ADMIN, false);
        if (page < 0 || page > 10_000 || search.length() > 120 || !List.of("", "FAILED", "TIMED_OUT").contains(category)) {
            throw Workspaces.bad("Invalid dead-letter filters.");
        }
        if (workflow != null) workflows.get(workspace, user, workflow);
        var args = new java.util.ArrayList<Object>(List.of(workspace.toString(), category, category,
                search, search, search, user.toString(), user.toString()));
        if (workflow != null) args.add(workflow.toString());
        args.add(page * 25);
        return db.queryForList("""
                SELECT CONVERT(varchar(36),e.id) AS executionId, CONVERT(varchar(36),e.workflow_id) AS workflowId,
                    w.name AS workflowName,e.status,e.error_message AS errorMessage,d.resolution_status AS resolutionStatus,
                    CONVERT(varchar(33),d.created_at,126) + 'Z' AS createdAt
                FROM execution_dead_letters d JOIN executions e ON e.id=d.execution_id
                JOIN workflows w ON e.workflow_id=w.id AND e.workspace_id=w.workspace_id
                WHERE e.workspace_id=? AND (?='' OR e.status=?)
                    AND (?='' OR CHARINDEX(?,w.name)>0 OR CHARINDEX(?,e.error_message)>0)
                """ + Workflows.VISIBLE + (workflow == null ? "\n" : " AND w.id=?\n") + """
                ORDER BY d.created_at DESC,e.id DESC OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, args.toArray());
    }

    private void validateRuntime(JsonNode graph) {
        if (lua.enabled()) return;
        for (var node : graph.path("nodes")) {
            if ("LUA_SCRIPT".equals(node.path("type").asText()) && node.path("enabled").asBoolean(true)) {
                throw ExecutionPlan.invalid("Isolated Lua is not configured.");
            }
        }
    }

    String queueChild(String parent, String workflow, JsonNode input) {
        return queueChild(parent, workflow, input, null);
    }

    String queueChild(String parent, String workflow, JsonNode input, Integer parallelStep) {
        UUID target;
        try {
            target = UUID.fromString(workflow);
        } catch (IllegalArgumentException invalid) {
            throw ExecutionPlan.invalid("Invalid child workflow identifier.");
        }
        if (!input.isObject() || input.toString().length() > 16_384) {
            throw ExecutionPlan.invalid("Child workflow input must be a bounded JSON object.");
        }
        var current = parent;
        String workspace = null;
        String actor = null;
        for (int depth = 0; current != null; depth++) {
            if (depth == 5) throw ExecutionPlan.invalid("Sub-workflow nesting limit reached.");
            var ancestor = db.queryForMap("""
                    SELECT workflow_id,workspace_id,triggered_by,parent_execution_id
                    FROM executions WHERE id=?
                    """, current);
            if (depth == 0) {
                workspace = ancestor.get("workspace_id").toString();
                actor = ancestor.get("triggered_by").toString();
            }
            if (target.equals(UUID.fromString(ancestor.get("workflow_id").toString()))) {
                throw ExecutionPlan.invalid("Recursive sub-workflows cannot execute.");
            }
            var previous = ancestor.get("parent_execution_id");
            current = previous == null ? null : previous.toString();
        }
        var accessible = db.queryForList("""
                SELECT w.version,w.definition_json
                FROM workflows w JOIN workspaces ws ON ws.id=w.workspace_id
                JOIN workspace_members m ON m.workspace_id=w.workspace_id
                WHERE w.workspace_id=? AND w.id=? AND m.user_id=? AND w.deleted_at IS NULL AND ws.archived_at IS NULL
                    AND m.role IN ('ADMIN','DEVELOPER','OPERATOR')
                """ + Workflows.VISIBLE, workspace, target.toString(), actor, actor, actor);
        if (accessible.isEmpty()) throw ExecutionPlan.invalid("The child workflow is unavailable.");
        var definition = accessible.getFirst();
        JsonNode graph;
        try {
            graph = json.readTree(definition.get("definition_json").toString());
        } catch (JsonProcessingException invalid) {
            throw ExecutionPlan.invalid("The child workflow definition is invalid.");
        }
        if (!validation.validate(graph).valid()) throw ExecutionPlan.invalid("The child workflow is incomplete.");
        plan.validate(graph);
        validateRuntime(graph);
        queueCapacity(UUID.fromString(workspace));
        var child = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO executions(id,workspace_id,workflow_id,workflow_revision,workflow_snapshot_encrypted,
                    triggered_by,status,input_encrypted,timeout_seconds,parent_execution_id,parent_parallel_step)
                VALUES (?,?,?,?,?,?,'QUEUED',?,?,?,?)
                """, child, workspace, target.toString(), definition.get("version"),
                encode(graph.toString(), child, "snapshot"), actor, encode(input.toString(), child, "input"),
                timeoutSeconds, parent, new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.INTEGER, parallelStep));
        events.execution(child, "queued", ExecutionStatus.QUEUED);
        return child;
    }

    void cancelChildren(String parent) {
        var children = db.queryForList("""
                UPDATE executions SET status='CANCEL_REQUESTED' OUTPUT CONVERT(varchar(36),inserted.id)
                WHERE parent_execution_id=? AND status IN
                    ('QUEUED','RUNNING','WAITING_CHILD','WAITING_PARALLEL','PAUSED','PAUSE_REQUESTED','RETRY_WAITING')
                """, String.class, parent);
        for (var child : children) events.execution(child, "cancel_requested", ExecutionStatus.CANCEL_REQUESTED);
    }

    @Transactional
    public void resolveDeadLetter(UUID workspace, UUID user, UUID run) {
        workspaces.require(workspace, user, Role.ADMIN, true);
        authorisedSummary(workspace, user, run);
        var updated = db.update("""
                UPDATE execution_dead_letters SET resolution_status='RESOLVED',resolved_at=SYSUTCDATETIME(),resolved_by=?
                WHERE execution_id=? AND resolution_status='OPEN'
                """, user.toString(), run.toString());
        if (updated == 0) throw Workspaces.conflict("Only open dead-letter entries can be resolved.");
    }

    public Map<String, Object> deadLetter(UUID workspace, UUID user, UUID run) {
        workspaces.require(workspace, user, Role.ADMIN, false);
        var details = authorisedSummary(workspace, user, run);
        var letter = Workspaces.one(db.queryForList("""
                SELECT resolution_status AS resolutionStatus,
                    CONVERT(varchar(33),created_at,126) + 'Z' AS createdAt,
                    CONVERT(varchar(33),resolved_at,126) + 'Z' AS resolvedAt
                FROM execution_dead_letters WHERE execution_id=?
                """, run.toString()));
        return Map.of("execution", details, "deadLetter", letter);
    }

    @Transactional
    public Map<String, Object> retryDeadLetter(UUID workspace, UUID user, UUID run) {
        workspaces.require(workspace, user, Role.ADMIN, true);
        deadLetter(workspace, user, run);
        return retry(workspace, user, run);
    }

    private Map<String, Object> authorisedSummary(UUID workspace, UUID user, UUID id) {
        workspaces.get(workspace, user);
        var run = summary(workspace, id);
        workflows.get(workspace, user, UUID.fromString(run.get("workflowId").toString()));
        return run;
    }

    private Map<String, Object> summary(UUID workspace, UUID id) {
        return Workspaces.one(db.queryForList(SUMMARY + " WHERE workspace_id=? AND id=?",
                workspace.toString(), id.toString()));
    }

    byte[] encode(String value, String id, String field) {
        return value == null ? null : encryption.encrypt(value.getBytes(StandardCharsets.UTF_8), context(id, field));
    }

    JsonNode decode(byte[] value, String id, String field) {
        try {
            return json.readTree(new String(encryption.decrypt(value, context(id, field)), StandardCharsets.UTF_8));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Stored execution data is invalid.", failure);
        }
    }

    private byte[] context(String id, String field) {
        return ("execution/" + id.toLowerCase(java.util.Locale.ROOT) + "/" + field)
                .getBytes(StandardCharsets.UTF_8);
    }
}
