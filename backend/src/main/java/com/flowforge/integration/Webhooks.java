package com.flowforge.integration;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.common.ApiFailure;
import com.flowforge.execution.Executions;
import com.flowforge.workspace.Workspaces;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class Webhooks {
    public enum Auth { HMAC_SHA256, SHARED_SECRET, API_KEY, NONE }

    public record Input(String name, UUID workflowId, String method, Auth authentication, UUID credentialId,
                        Boolean enabled, Long version) {}

    record Headers(String eventId, String timestamp, String signature, String secret, String apiKey) {}

    private static final String METADATA = """
            SELECT id, workflow_id AS workflowId, name, hook_key AS webhookKey, auth_mode AS authentication,
                credential_id AS credentialId, http_method AS method, enabled, version, created_at AS createdAt
            FROM integration_webhooks WHERE workspace_id=? AND deleted_at IS NULL
            """;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate db;
    private final Workspaces workspaces;
    private final IntegrationCredentials credentials;
    private final Executions executions;
    private final ObjectMapper json;
    private final int windowSeconds;

    Webhooks(JdbcTemplate db, Workspaces workspaces, IntegrationCredentials credentials, Executions executions,
            ObjectMapper json, @Value("${flowforge.integrations.webhook-window-seconds:300}") int windowSeconds) {
        if (windowSeconds < 30 || windowSeconds > 900) throw new IllegalArgumentException("Invalid webhook replay window.");
        this.db = db;
        this.workspaces = workspaces;
        this.credentials = credentials;
        this.executions = executions;
        this.json = json.copy().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
        this.json.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(32)
                .maxStringLength(16_384).maxNumberLength(128).build());
        this.windowSeconds = windowSeconds;
    }

    public List<Map<String, Object>> list(UUID workspace, UUID user, int page) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, false);
        return db.queryForList(METADATA + " ORDER BY created_at DESC,id OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY",
                workspace.toString(), offset(page));
    }

    public Map<String, Object> save(UUID workspace, UUID user, UUID id, Input input) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, true);
        if (input.name() == null || input.name().isBlank() || input.name().strip().length() > 120
                || input.workflowId() == null || input.method() == null || !Set.of("POST", "PUT", "PATCH").contains(input.method())
                || input.authentication() == null || input.enabled() == null
                || (input.authentication() == Auth.NONE) != (input.credentialId() == null)) {
            throw Workspaces.bad("Invalid webhook configuration.");
        }
        if (input.enabled()) {
            executions.validateTrigger(workspace, user, input.workflowId(), "WEBHOOK_TRIGGER");
            if (input.credentialId() != null) secret(workspace, user, input.credentialId());
        }
        var credential = input.credentialId() == null ? null : input.credentialId().toString();
        if (id == null) {
            id = UUID.randomUUID();
            db.update("""
                    INSERT INTO integration_webhooks(id,workspace_id,workflow_id,actor_id,name,hook_key,auth_mode,
                        credential_id,http_method,enabled) VALUES (?,?,?,?,?,?,?,?,?,?)
                    """, id.toString(), workspace.toString(), input.workflowId().toString(), user.toString(),
                    input.name().strip(), hookKey(), input.authentication().name(), credential, input.method(), input.enabled());
        } else {
            Workspaces.changed(db.update("""
                    UPDATE integration_webhooks SET workflow_id=?,actor_id=?,name=?,auth_mode=?,credential_id=?,
                        http_method=?,enabled=?,version=version+1 WHERE workspace_id=? AND id=? AND version=? AND deleted_at IS NULL
                    """, input.workflowId().toString(), user.toString(), input.name().strip(), input.authentication().name(),
                    credential, input.method(), input.enabled(), workspace.toString(), id.toString(), Workspaces.version(input.version())));
        }
        workspaces.activity(workspace, user, "WEBHOOK_SAVED", "webhook", id, null);
        return metadata(workspace, id);
    }

    public Map<String, Object> rotate(UUID workspace, UUID user, UUID id, long version) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, true);
        Workspaces.changed(db.update("""
                UPDATE integration_webhooks SET hook_key=?,version=version+1 WHERE workspace_id=? AND id=? AND version=? AND deleted_at IS NULL
                """, hookKey(), workspace.toString(), id.toString(), version));
        workspaces.activity(workspace, user, "WEBHOOK_KEY_ROTATED", "webhook", id, null);
        return metadata(workspace, id);
    }

    public void delete(UUID workspace, UUID user, UUID id, long version) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, true);
        Workspaces.changed(db.update("""
                UPDATE integration_webhooks SET deleted_at=SYSUTCDATETIME(),enabled=0,version=version+1
                WHERE workspace_id=? AND id=? AND version=? AND deleted_at IS NULL
                """, workspace.toString(), id.toString(), version));
        workspaces.activity(workspace, user, "WEBHOOK_DELETED", "webhook", id, null);
    }

    public Map<String, Object> replay(UUID workspace, UUID user, UUID id, String event) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, true);
        var hook = metadata(workspace, id);
        if (!Boolean.TRUE.equals(hook.get("enabled"))) throw Workspaces.conflict("Enable the webhook before replaying an event.");
        var original = Workspaces.one(db.queryForList("""
                SELECT execution_id FROM integration_webhook_events WHERE webhook_id=? AND event_id=?
                """, id.toString(), event)).get("execution_id").toString();
        var workflow = UUID.fromString(hook.get("workflowId").toString());
        var replay = executions.replayWebhook(workspace, user, workflow, UUID.fromString(original));
        var execution = replay.get("id").toString();
        db.update("INSERT INTO integration_webhook_events(webhook_id,event_id,execution_id) VALUES (?,?,?)",
                id.toString(), "replay-" + UUID.randomUUID(), execution);
        workspaces.activity(workspace, user, "WEBHOOK_REPLAYED", "webhook", id, user);
        return replay;
    }

    public List<Map<String, Object>> history(UUID workspace, UUID user, UUID id, int page) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, false);
        metadata(workspace, id);
        return db.queryForList("""
                SELECT h.event_id AS eventId,h.execution_id AS executionId,
                    CONVERT(varchar(33),h.received_at,126) + 'Z' AS receivedAt,e.status
                FROM integration_webhook_events h LEFT JOIN executions e ON e.id=h.execution_id
                WHERE h.webhook_id=? ORDER BY h.received_at DESC,h.event_id
                OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, id.toString(), offset(page));
    }

    public Map<String, Object> receive(String key, String method, Headers headers, byte[] body) {
        if (!key.matches("whk_[A-Za-z0-9_-]{32}")) throw Workspaces.missing();
        var workspace = UUID.fromString(Workspaces.one(db.queryForList(
                "SELECT workspace_id FROM integration_webhooks WHERE hook_key=? AND enabled=1 AND deleted_at IS NULL", key))
                .get("workspace_id").toString());
        workspaces.lock(workspace);
        var hook = Workspaces.one(db.queryForList(METADATA + " AND hook_key=? AND enabled=1", workspace.toString(), key));
        if (!method.equals(hook.get("method"))) {
            throw new ApiFailure(HttpStatus.METHOD_NOT_ALLOWED, "WEBHOOK_METHOD", "Unsupported webhook method.");
        }
        var id = UUID.fromString(hook.get("id").toString());
        var actor = UUID.fromString(db.queryForObject("SELECT CONVERT(varchar(36),actor_id) FROM integration_webhooks WHERE id=?",
                String.class, id.toString()));
        workspaces.require(workspace, actor, Workspaces.Role.ADMIN, true);
        var event = headers.eventId();
        if (event == null || !event.matches("[A-Za-z0-9._-]{1,128}")) throw Workspaces.bad("A valid X-Event-ID is required.");
        var auth = Auth.valueOf(hook.get("authentication").toString());
        if (auth != Auth.NONE) {
            var credential = UUID.fromString(hook.get("credentialId").toString());
            var secret = secret(workspace, actor, credential);
            switch (auth) {
                case HMAC_SHA256 -> verify(secret, key, method, headers, body);
                case SHARED_SECRET -> compare(secret, headers.secret());
                case API_KEY -> compare(secret, headers.apiKey());
                default -> throw unauthorized();
            }
        }
        var existing = db.queryForList("""
                SELECT execution_id AS executionId FROM integration_webhook_events WHERE webhook_id=? AND event_id=?
                """, id.toString(), event);
        if (!existing.isEmpty()) return Map.of("executionId", existing.getFirst().get("executionId"), "duplicate", true);
        var recent = db.queryForObject("""
                SELECT COUNT(*) FROM integration_webhook_events
                WHERE webhook_id=? AND received_at>=DATEADD(minute,-1,SYSUTCDATETIME())
                """, Integer.class, id.toString());
        if (recent != null && recent >= 20) {
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "WEBHOOK_RATE_LIMIT", "Webhook event rate limit reached.");
        }
        JsonNode payload;
        try {
            payload = json.readTree(body);
        } catch (IOException malformed) {
            throw Workspaces.bad("Webhook payload must be a valid JSON object.");
        }
        if (payload == null || !payload.isObject()) throw Workspaces.bad("Webhook payload must be a JSON object.");
        var input = json.createObjectNode().put("eventId", event).put("method", method);
        input.set("body", payload);
        var workflow = UUID.fromString(hook.get("workflowId").toString());
        var run = executions.enqueueWebhook(workspace, actor, workflow, null, input);
        var execution = run.get("id").toString();
        db.update("INSERT INTO integration_webhook_events(webhook_id,event_id,execution_id) VALUES (?,?,?)",
                id.toString(), event, execution);
        return Map.of("executionId", execution, "duplicate", false);
    }

    private void verify(byte[] secret, String key, String method, Headers headers, byte[] body) {
        var timestamp = headers.timestamp();
        var signature = headers.signature();
        if (timestamp == null || !timestamp.matches("[0-9]{1,12}")) throw unauthorized();
        long epoch = Long.parseLong(timestamp);
        long now = Instant.now().getEpochSecond();
        if (epoch < now - windowSeconds || epoch > now + windowSeconds
                || !WebhookSignature.verify(secret, key, method, headers.eventId(), timestamp, body, signature)) {
            throw unauthorized();
        }
    }

    private byte[] secret(UUID workspace, UUID actor, UUID credential) {
        var value = credentials.resolve(workspace, actor, credential, IntegrationCredentials.Type.WEBHOOK_SECRET)
                .path("secret").asText();
        return WebhookSignature.secret(value);
    }

    private void compare(byte[] secret, String submitted) {
        if (submitted == null || !MessageDigest.isEqual(secret, submitted.getBytes(StandardCharsets.UTF_8))) {
            throw unauthorized();
        }
    }

    private ApiFailure unauthorized() {
        return new ApiFailure(HttpStatus.UNAUTHORIZED, "WEBHOOK_AUTHENTICATION", "Webhook authentication failed.");
    }

    private String hookKey() {
        var bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return "whk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private Map<String, Object> metadata(UUID workspace, UUID id) {
        return Workspaces.one(db.queryForList(METADATA + " AND id=?", workspace.toString(), id.toString()));
    }

    private int offset(int page) {
        if (page < 0 || page > 10_000) throw Workspaces.bad("Invalid webhook history page.");
        return page * 25;
    }
}
