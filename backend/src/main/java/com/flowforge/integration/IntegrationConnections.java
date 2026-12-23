package com.flowforge.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowforge.common.ApiFailure;
import com.flowforge.workspace.Workspaces;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IntegrationConnections {
    public record Input(String name, String category, String baseUrl, String authentication, UUID credentialId,
                        Boolean enabled, Long version) {}

    private static final String SELECT = """
            SELECT id,name,category,base_url AS baseUrl,auth_mode AS authentication,credential_id AS credentialId,
                enabled,version,last_success_at AS lastSuccessAt,last_failure_at AS lastFailureAt
            FROM integration_connections WHERE workspace_id=?
            """;
    private final JdbcTemplate db;
    private final Workspaces workspaces;
    private final IntegrationCredentials credentials;
    private final ObjectMapper json;

    IntegrationConnections(JdbcTemplate db, Workspaces workspaces, IntegrationCredentials credentials, ObjectMapper json) {
        this.db = db;
        this.workspaces = workspaces;
        this.credentials = credentials;
        this.json = json;
    }

    public List<Map<String, Object>> list(UUID workspace, UUID user, String query, int page) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, false);
        if (page < 0 || page > 10_000 || query.length() > 120) throw Workspaces.bad("Invalid connection search.");
        return db.queryForList(SELECT + """
                AND (?='' OR CHARINDEX(?,name)>0) ORDER BY name,id OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, workspace.toString(), query, query, page * 25);
    }

    @Transactional
    public Map<String, Object> save(UUID workspace, UUID user, UUID id, Input input) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, true);
        if (input.name() == null || input.name().isBlank() || input.name().strip().length() > 120
                || input.category() == null || input.category().length() > 80 || input.enabled() == null
                || input.authentication() == null || !Set.of("NONE", "BASIC", "BEARER_TOKEN", "API_KEY", "OAUTH2").contains(input.authentication())
                || "NONE".equals(input.authentication()) != (input.credentialId() == null)) {
            throw Workspaces.bad("Invalid API connection.");
        }
        var base = uri(input.baseUrl());
        if (base.getHost() == null || base.getRawQuery() != null || base.getFragment() != null || base.getRawUserInfo() != null
                || !("https".equalsIgnoreCase(base.getScheme()) || "http".equalsIgnoreCase(base.getScheme()))
                || !("NONE".equals(input.authentication()) || "https".equalsIgnoreCase(base.getScheme()))) {
            throw Workspaces.bad("Use an HTTP or HTTPS base URL without embedded credentials, a query or fragment.");
        }
        if (input.credentialId() != null && input.enabled()) {
            credentials.resolve(workspace, user, input.credentialId(), IntegrationCredentials.Type.valueOf(input.authentication()));
        }
        String credential = input.credentialId() == null ? null : input.credentialId().toString();
        try {
            if (id == null) {
                id = UUID.randomUUID();
                db.update("""
                        INSERT INTO integration_connections(id,workspace_id,name,category,base_url,auth_mode,credential_id,enabled)
                        VALUES (?,?,?,?,?,?,?,?)
                        """, id.toString(), workspace.toString(), input.name().strip(), input.category().strip(),
                        base.toASCIIString(), input.authentication(), credential, input.enabled());
            } else {
                Workspaces.changed(db.update("""
                        UPDATE integration_connections SET name=?,category=?,base_url=?,auth_mode=?,credential_id=?,
                            enabled=?,version=version+1,last_success_at=NULL,last_failure_at=NULL
                        WHERE workspace_id=? AND id=? AND version=?
                        """, input.name().strip(), input.category().strip(), base.toASCIIString(), input.authentication(),
                        credential, input.enabled(), workspace.toString(), id.toString(), Workspaces.version(input.version())));
            }
        } catch (DuplicateKeyException duplicate) {
            throw Workspaces.conflict("That API connection name is already in use.");
        }
        workspaces.activity(workspace, user, "API_CONNECTION_SAVED", "api-connection", id, null);
        return entry(workspace, id);
    }

    @Transactional
    public void delete(UUID workspace, UUID user, UUID id, long version) {
        workspaces.require(workspace, user, Workspaces.Role.ADMIN, true);
        Workspaces.changed(db.update("DELETE FROM integration_connections WHERE workspace_id=? AND id=? AND version=?",
                workspace.toString(), id.toString(), version));
        workspaces.activity(workspace, user, "API_CONNECTION_DELETED", "api-connection", id, null);
    }

    public Map<String, Object> stats(UUID workspace, UUID user) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, false);
        return db.queryForMap("""
                SELECT COUNT(*) AS total,
                    COUNT(CASE WHEN enabled=1 AND last_success_at IS NOT NULL
                        AND (last_failure_at IS NULL OR last_success_at>last_failure_at) THEN 1 END) AS connected,
                    COUNT(CASE WHEN enabled=1 AND last_failure_at IS NOT NULL
                        AND (last_success_at IS NULL OR last_failure_at>=last_success_at) THEN 1 END) AS failed
                FROM integration_connections WHERE workspace_id=?
                """, workspace.toString());
    }

    record Prepared(UUID id, long version, JsonNode configuration) {}

    Prepared prepare(UUID workspace, UUID user, JsonNode config) {
        var reference = config.path("connectionRef").asText();
        if (reference.isBlank()) return new Prepared(null, 0, config);
        workspaces.require(workspace, user, Workspaces.Role.OPERATOR, false);
        UUID id;
        try {
            id = UUID.fromString(reference);
        } catch (IllegalArgumentException malformed) {
            throw Workspaces.bad("Invalid API connection reference.");
        }
        var connection = entry(workspace, id);
        if (!Boolean.TRUE.equals(connection.get("enabled"))) throw Workspaces.conflict("This API connection is disabled.");
        var configured = (ObjectNode) config.deepCopy();
        var destination = uri(connection.get("baseUrl").toString());
        var path = config.path("url").asText();
        var relative = uri(path);
        if (relative.isAbsolute() || relative.getRawAuthority() != null || relative.getRawFragment() != null
                || path.startsWith("//") || path.contains("\\")) {
            throw Workspaces.bad("Use a relative request URL with an API connection.");
        }
        var base = destination.toASCIIString();
        var combined = URI.create(base.endsWith("/") ? base : base + "/").resolve(relative);
        if (!destination.getHost().equalsIgnoreCase(combined.getHost())) throw Workspaces.bad("Invalid API connection path.");
        configured.put("url", path.isBlank() ? base : combined.toASCIIString());
        configured.put("authentication", connection.get("authentication").toString());
        configured.remove("credentialRef");
        var credential = connection.get("credentialId");
        if (credential != null) configured.put("credentialRef", credential.toString());
        return new Prepared(id, ((Number) connection.get("version")).longValue(), configured);
    }

    JsonNode test(UUID workspace, UUID user, UUID id, IntegrationHttp http) throws ApiFailure {
        var config = json.createObjectNode().put("connectionRef", id.toString()).put("method", "HEAD");
        return http.execute(workspace, user, config, () -> true);
    }

    public Map<String, Object> get(UUID workspace, UUID user, UUID id) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, false);
        return entry(workspace, id);
    }

    public List<Map<String, Object>> history(UUID workspace, UUID user, UUID id, int page) {
        get(workspace, user, id);
        if (page < 0 || page > 10_000) throw Workspaces.bad("Invalid connection history page.");
        return db.queryForList("""
                SELECT id,successful,status_code AS statusCode,error_code AS errorCode,duration_ms AS durationMs,
                    CONVERT(varchar(33),created_at,126) + 'Z' AS createdAt
                FROM integration_connection_attempts WHERE workspace_id=? AND connection_id=?
                ORDER BY id DESC OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, workspace.toString(), id.toString(), page * 25);
    }

    @Transactional
    public void record(UUID workspace, Prepared connection, boolean success, Integer status, String error, long duration) {
        if (connection.id() == null) return;
        var column = success ? "last_success_at" : "last_failure_at";
        if (db.update("UPDATE integration_connections SET " + column + "=SYSUTCDATETIME() WHERE workspace_id=? AND id=? AND version=?",
                workspace.toString(), connection.id().toString(), connection.version()) == 1) {
            db.update("""
                    INSERT INTO integration_connection_attempts(workspace_id,connection_id,successful,status_code,error_code,duration_ms)
                    VALUES (?,?,?,?,?,?)
                    """, workspace.toString(), connection.id().toString(), success, status, error, duration);
        }
    }

    private URI uri(String value) {
        try {
            if (value == null || value.length() > 2048) throw new IllegalArgumentException();
            return URI.create(value.strip());
        } catch (IllegalArgumentException invalid) {
            throw Workspaces.bad("Invalid API connection URL.");
        }
    }

    private Map<String, Object> entry(UUID workspace, UUID id) {
        return Workspaces.one(db.queryForList(SELECT + " AND id=?", workspace.toString(), id.toString()));
    }
}
