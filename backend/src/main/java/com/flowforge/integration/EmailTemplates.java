package com.flowforge.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.workspace.Workspaces;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EmailTemplates {
    public record Input(String name, String subject, String body, String contentType, Long version) {}

    private static final String SELECT = """
            SELECT id,name,subject,body,content_type AS contentType,version
            FROM integration_email_templates WHERE workspace_id=?
            """;
    private final JdbcTemplate db;
    private final Workspaces workspaces;
    private final ObjectMapper json;

    EmailTemplates(JdbcTemplate db, Workspaces workspaces, ObjectMapper json) {
        this.db = db;
        this.workspaces = workspaces;
        this.json = json;
    }

    public List<Map<String, Object>> list(UUID workspace, UUID user, int page) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, false);
        if (page < 0 || page > 10_000) throw Workspaces.bad("Invalid email template page.");
        return db.queryForList(SELECT + " ORDER BY name,id OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY",
                workspace.toString(), page * 25);
    }

    @Transactional
    public Map<String, Object> save(UUID workspace, UUID user, UUID id, Input input) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, true);
        if (input.name() == null || input.name().isBlank() || input.name().strip().length() > 120
                || input.subject() == null || input.subject().isBlank() || input.subject().length() > 240
                || input.subject().chars().anyMatch(value -> value < 32)
                || input.body() == null || input.body().length() > 10_000
                || input.contentType() == null || !Set.of("text/html", "text/plain").contains(input.contentType())) {
            throw Workspaces.bad("Invalid email template.");
        }
        try {
            if (id == null) {
                id = UUID.randomUUID();
                db.update("""
                        INSERT INTO integration_email_templates(id,workspace_id,name,subject,body,content_type)
                        VALUES (?,?,?,?,?,?)
                        """, id.toString(), workspace.toString(), input.name().strip(), input.subject(), input.body(), input.contentType());
            } else {
                Workspaces.changed(db.update("""
                        UPDATE integration_email_templates SET name=?,subject=?,body=?,content_type=?,version=version+1
                        WHERE workspace_id=? AND id=? AND version=?
                        """, input.name().strip(), input.subject(), input.body(), input.contentType(),
                        workspace.toString(), id.toString(), Workspaces.version(input.version())));
            }
        } catch (DuplicateKeyException duplicate) {
            throw Workspaces.conflict("That email template name is already in use.");
        }
        workspaces.activity(workspace, user, "EMAIL_TEMPLATE_SAVED", "email-template", id, null);
        return entry(workspace, id);
    }

    @Transactional
    public void delete(UUID workspace, UUID user, UUID id, long version) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, true);
        Workspaces.changed(db.update("DELETE FROM integration_email_templates WHERE workspace_id=? AND id=? AND version=?",
                workspace.toString(), id.toString(), version));
        workspaces.activity(workspace, user, "EMAIL_TEMPLATE_DELETED", "email-template", id, null);
    }

    public JsonNode apply(UUID workspace, UUID user, JsonNode config) {
        var reference = config.path("templateRef").asText();
        if (reference.isBlank()) return config;
        workspaces.require(workspace, user, Workspaces.Role.OPERATOR, false);
        UUID id;
        try {
            id = UUID.fromString(reference);
        } catch (IllegalArgumentException invalid) {
            throw Workspaces.bad("Invalid email template reference.");
        }
        var template = entry(workspace, id);
        var result = json.createObjectNode();
        config.properties().forEach(field -> result.set(field.getKey(), field.getValue()));
        for (var key : List.of("subject", "body", "contentType")) result.put(key, template.get(key).toString());
        return result;
    }

    private Map<String, Object> entry(UUID workspace, UUID id) {
        return Workspaces.one(db.queryForList(SELECT + " AND id=?", workspace.toString(), id.toString()));
    }
}
