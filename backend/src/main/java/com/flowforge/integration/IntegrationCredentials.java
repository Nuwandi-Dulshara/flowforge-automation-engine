package com.flowforge.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.common.ApiFailure;
import com.flowforge.security.SecretEncryption;
import com.flowforge.workspace.Workspaces;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class IntegrationCredentials {
    public enum Type { API_KEY, BEARER_TOKEN, BASIC, OAUTH2, SMTP, WEBHOOK_SECRET, CUSTOM_SECRET }

    public record Input(String name, Type type, Boolean enabled, Long version, JsonNode secret) {}

    private static final String METADATA = """
            SELECT id, name, credential_type AS type, enabled, version, updated_at AS updatedAt
            FROM integration_credentials c WHERE workspace_id=?
            """;

    private final JdbcTemplate db;
    private final Workspaces workspaces;
    private final ObjectMapper json;
    private final int currentVersion;
    private final Map<Integer, SecretEncryption> keys;

    public IntegrationCredentials(JdbcTemplate db, Workspaces workspaces, ObjectMapper json,
            SecretEncryption platformKey, @Value("${APP_INTEGRATION_ENCRYPTION_KEY:}") String integrationKey) {
        this.db = db;
        this.workspaces = workspaces;
        this.json = json;
        currentVersion = integrationKey.isBlank() ? 1 : 2;
        keys = integrationKey.isBlank() ? Map.of(1, platformKey)
                : Map.of(1, platformKey, 2, new SecretEncryption(integrationKey));
    }

    public List<Map<String, Object>> list(UUID workspace, UUID actor, String query, int offset) {
        var membership = workspaces.require(workspace, actor, Workspaces.Role.DEVELOPER, false);
        if (offset < 0 || query.length() > 120) throw invalid();
        var administrator = "ADMIN".equals(membership.get("role"));
        return db.queryForList(METADATA + """
                AND (?=1 OR EXISTS (SELECT 1 FROM integration_credential_grants g
                    WHERE g.workspace_id=c.workspace_id AND g.credential_id=c.id AND g.user_id=?))
                AND (?='' OR CHARINDEX(?, name)>0) ORDER BY name,id OFFSET ? ROWS FETCH NEXT 50 ROWS ONLY
                """, workspace.toString(), administrator ? 1 : 0, actor.toString(), query, query, offset);
    }

    public Map<String, Object> save(UUID workspace, UUID actor, UUID id, Input input) {
        workspaces.require(workspace, actor, Workspaces.Role.ADMIN, true);
        if (input.name() == null || input.name().isBlank() || input.name().strip().length() > 120
                || input.type() == null || input.enabled() == null) throw invalid();
        var create = id == null;
        if (create) id = UUID.randomUUID();
        var secret = input.secret();
        var replaceSecret = secret != null && !secret.isNull();
        if (create && !replaceSecret || !create && (input.version() == null || input.version() < 1)) throw invalid();
        var encrypted = replaceSecret ? encrypt(workspace, id, input.type(), secret) : null;
        try {
            if (create) {
                db.update("""
                        INSERT INTO integration_credentials
                        (id, workspace_id, name, credential_type, secret_ciphertext, key_version, enabled)
                        VALUES (?,?,?,?,?,?,?)
                        """, id.toString(), workspace.toString(), input.name().strip(), input.type().name(),
                        encrypted, currentVersion, input.enabled());
            } else {
                var changed = db.update("""
                        UPDATE integration_credentials SET name=?, enabled=?, version=version+1,
                            secret_ciphertext=COALESCE(?,secret_ciphertext), key_version=COALESCE(?,key_version),
                            updated_at=SYSUTCDATETIME()
                        WHERE workspace_id=? AND id=? AND version=? AND credential_type=?
                        """, input.name().strip(), input.enabled(),
                        new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.VARBINARY, encrypted),
                        replaceSecret ? currentVersion : null,
                        workspace.toString(), id.toString(), input.version(), input.type().name());
                if (changed == 0) {
                    metadata(workspace, id);
                    throw new ApiFailure(HttpStatus.CONFLICT, "CREDENTIAL_CONFLICT",
                            "Reload the credential before updating it. Credential types are immutable.");
                }
            }
        } catch (DuplicateKeyException duplicate) {
            throw new ApiFailure(HttpStatus.CONFLICT, "CREDENTIAL_NAME_EXISTS", "That credential name is in use.");
        }
        var action = create ? "CREDENTIAL_CREATED" : replaceSecret ? "CREDENTIAL_ROTATED" : "CREDENTIAL_UPDATED";
        workspaces.activity(workspace, actor, action, "credential", id, null);
        return metadata(workspace, id);
    }

    public Map<String, Object> get(UUID workspace, UUID actor, UUID id) {
        var membership = workspaces.require(workspace, actor, Workspaces.Role.DEVELOPER, false);
        requireUse(workspace, actor, id, membership);
        return metadata(workspace, id);
    }

    public Map<String, Object> usage(UUID workspace, UUID actor, UUID id) {
        get(workspace, actor, id);
        var connections = db.queryForList("""
                SELECT id,name,enabled FROM integration_connections WHERE workspace_id=? AND credential_id=? ORDER BY name
                """, workspace.toString(), id.toString());
        var workflows = db.queryForList("""
                SELECT TOP (50) w.id,w.name FROM workflows w
                WHERE w.workspace_id=? AND w.deleted_at IS NULL AND EXISTS (
                    SELECT 1 FROM OPENJSON(w.definition_json,'$.nodes') n
                    WHERE TRY_CONVERT(uniqueidentifier,JSON_VALUE(n.value,'$.config.credentialRef'))=?
                        OR TRY_CONVERT(uniqueidentifier,JSON_VALUE(n.value,'$.config.signingCredentialRef'))=?
                )
                """ + com.flowforge.workflow.Workflows.VISIBLE + " ORDER BY w.name,w.id",
                workspace.toString(), id.toString(), id.toString(), actor.toString(), actor.toString());
        return Map.of("connections", connections, "workflows", workflows);
    }

    public List<Map<String, Object>> grants(UUID workspace, UUID actor, UUID id) {
        workspaces.require(workspace, actor, Workspaces.Role.ADMIN, false);
        metadata(workspace, id);
        return db.queryForList("""
                SELECT g.user_id AS userId,u.display_name AS displayName,u.email FROM integration_credential_grants g
                    JOIN users u ON u.id=g.user_id
                    JOIN workspace_members m ON m.user_id=g.user_id AND m.workspace_id=g.workspace_id
                WHERE g.workspace_id=? AND g.credential_id=? ORDER BY u.display_name,u.id
                """, workspace.toString(), id.toString());
    }

    public void grant(UUID workspace, UUID actor, UUID id, UUID user, boolean enabled) {
        workspaces.require(workspace, actor, Workspaces.Role.ADMIN, true);
        metadata(workspace, id);
        if (enabled) {
            workspaces.require(workspace, user, Workspaces.Role.OPERATOR, false);
            db.update("""
                    INSERT INTO integration_credential_grants(workspace_id,credential_id,user_id)
                    SELECT ?,?,? WHERE NOT EXISTS (
                        SELECT 1 FROM integration_credential_grants WHERE workspace_id=? AND credential_id=? AND user_id=?
                    )
                    """, workspace.toString(), id.toString(), user.toString(), workspace.toString(), id.toString(), user.toString());
        } else {
            db.update("DELETE FROM integration_credential_grants WHERE workspace_id=? AND credential_id=? AND user_id=?",
                    workspace.toString(), id.toString(), user.toString());
        }
        workspaces.activity(workspace, actor, enabled ? "CREDENTIAL_GRANTED" : "CREDENTIAL_REVOKED", "credential", id, actor);
    }

    private void requireUse(UUID workspace, UUID actor, UUID id, Map<String, Object> membership) {
        if ("ADMIN".equals(membership.get("role"))) return;
        var count = db.queryForObject("""
                SELECT COUNT(*) FROM integration_credential_grants WHERE workspace_id=? AND credential_id=? AND user_id=?
                """, Integer.class, workspace.toString(), id.toString(), actor.toString());
        if (count == null || count == 0) throw Workspaces.missing();
    }

    public void delete(UUID workspace, UUID actor, UUID id, long version) {
        workspaces.require(workspace, actor, Workspaces.Role.ADMIN, true);
        if (db.update("DELETE FROM integration_credentials WHERE workspace_id=? AND id=? AND version=?",
                workspace.toString(), id.toString(), version) == 0) {
            metadata(workspace, id);
            throw new ApiFailure(HttpStatus.CONFLICT, "CREDENTIAL_CONFLICT", "Reload the credential before deleting it.");
        }
        workspaces.activity(workspace, actor, "CREDENTIAL_DELETED", "credential", id, null);
    }

    JsonNode resolve(UUID workspace, UUID actor, UUID id, Type type) {
        var membership = workspaces.require(workspace, actor, Workspaces.Role.OPERATOR, true);
        requireUse(workspace, actor, id, membership);
        var result = db.query("""
                SELECT secret_ciphertext, key_version FROM integration_credentials
                WHERE workspace_id=? AND id=? AND credential_type=? AND enabled=1
                """, (row, index) -> {
            var key = keys.get(row.getInt("key_version"));
            if (key == null) throw new IllegalStateException("Credential encryption key is unavailable.");
            try {
                return json.readTree(key.decrypt(row.getBytes("secret_ciphertext"), context(workspace, id, type)));
            } catch (IOException failure) {
                throw new IllegalStateException("Credential could not be decoded.");
            }
        }, workspace.toString(), id.toString(), type.name());
        if (result.isEmpty()) throw Workspaces.missing();
        workspaces.activity(workspace, actor, "CREDENTIAL_ACCESSED", "credential", id, actor);
        return result.getFirst();
    }

    private byte[] encrypt(UUID workspace, UUID id, Type type, JsonNode secret) {
        var bytes = secret.toString().getBytes(StandardCharsets.UTF_8);
        if (!secret.isObject() || secret.isEmpty() || bytes.length > 16_384) throw invalid();
        return keys.get(currentVersion).encrypt(bytes, context(workspace, id, type));
    }

    private byte[] context(UUID workspace, UUID id, Type type) {
        return ("integration-credential:" + workspace + ":" + id + ":" + type).getBytes(StandardCharsets.UTF_8);
    }

    private Map<String, Object> metadata(UUID workspace, UUID id) {
        var rows = db.queryForList(METADATA + " AND id=?", workspace.toString(), id.toString());
        if (rows.isEmpty()) throw Workspaces.missing();
        return rows.getFirst();
    }

    private ApiFailure invalid() {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_CREDENTIAL", "Invalid credential configuration.");
    }
}
