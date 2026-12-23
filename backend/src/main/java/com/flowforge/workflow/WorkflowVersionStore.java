package com.flowforge.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import static com.flowforge.workspace.Workspaces.one;

@Repository
public class WorkflowVersionStore {
    public record Published(long revision, String definition) {}
    private final JdbcTemplate db;

    public WorkflowVersionStore(JdbcTemplate db) {
        this.db = db;
    }

    public long append(UUID workflow, UUID actor, long revision, String label, String description,
            JsonNode definition, boolean published) {
        var id = workflow.toString();
        var number = db.queryForObject("""
                SELECT COALESCE(MAX(version_number),0)+1 FROM workflow_versions WITH (UPDLOCK,HOLDLOCK)
                WHERE workflow_id=?
                """, Long.class, id);
        db.update("""
                INSERT INTO workflow_versions(workflow_id,version_number,draft_revision,label,description,
                    definition_json,created_by,published) VALUES (?,?,?,?,?,?,?,?)
                """, id, number, revision, label, description, definition.toString(), actor.toString(), published);
        return number;
    }

    public Published published(UUID workspace, UUID workflow) {
        var row = one(db.queryForList("""
                SELECT v.draft_revision, v.definition_json
                FROM workflows w JOIN workflow_versions v ON v.workflow_id=w.id AND v.version_number=w.published_version
                WHERE w.workspace_id=? AND w.id=?
                """, workspace.toString(), workflow.toString()));
        return new Published(((Number) row.get("draft_revision")).longValue(), row.get("definition_json").toString());
    }
}
