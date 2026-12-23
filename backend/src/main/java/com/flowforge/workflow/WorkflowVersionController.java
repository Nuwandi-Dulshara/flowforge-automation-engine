package com.flowforge.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.builder.WorkflowDefinitions;
import com.flowforge.security.AccountPrincipal;
import com.flowforge.workspace.Workspaces;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/workflows/{workflow}/versions")
public class WorkflowVersionController {
    public record Snapshot(String label, String description, long revision) {}
    public record Revision(long revision) {}
    public record Comparison(long before, long after) {}

    private final Workflows workflows;
    private final WorkflowDefinitions definitions;
    private final WorkflowVersionStore versions;
    private final Workspaces workspaces;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public WorkflowVersionController(Workflows workflows, WorkflowDefinitions definitions, WorkflowVersionStore versions,
            Workspaces workspaces, JdbcTemplate db, ObjectMapper json) {
        this.workflows = workflows;
        this.definitions = definitions;
        this.versions = versions;
        this.workspaces = workspaces;
        this.db = db;
        this.json = json;
    }

    @GetMapping
    public List<Map<String,Object>> list(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID workflow, @RequestParam(defaultValue="0") int page) {
        workflows.get(workspace, account.userId(), workflow);
        if (page < 0 || page > 10000) throw Workspaces.bad("Invalid history page.");
        return db.queryForList("""
                SELECT v.version_number AS version,v.label,v.description,v.created_at AS createdAt,u.display_name AS author,
                    v.published,CASE WHEN w.published_version=v.version_number THEN 1 ELSE 0 END AS currentPublication,
                    (SELECT COUNT(*) FROM OPENJSON(v.definition_json,'$.nodes')) AS nodeCount
                FROM workflow_versions v JOIN workflows w ON w.id=v.workflow_id JOIN users u ON u.id=v.created_by
                WHERE v.workflow_id=? ORDER BY v.version_number DESC OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, workflow.toString(), page * 25);
    }

    @PostMapping
    @Transactional
    public Map<String,Long> snapshot(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID workflow, @RequestBody Snapshot input) {
        var actor = account.userId();
        workspaces.require(workspace, actor, Workspaces.Role.DEVELOPER, true);
        var draft = definitions.load(workspace, actor, workflow);
        if (!draft.editable()) throw Workspaces.denied();
        if (draft.revision()!=input.revision()) Workspaces.changed(0);
        if (input.label()==null || input.label().isBlank() || input.label().length()>120
                || input.description()==null || input.description().length()>500) throw Workspaces.bad("Invalid snapshot label or description.");
        var prior = db.queryForList("""
                SELECT TOP (1) version_number,definition_json FROM workflow_versions
                WHERE workflow_id=? ORDER BY version_number DESC
                """, workflow.toString());
        if (!prior.isEmpty() && draft.definition().toString().equals(prior.getFirst().get("definition_json"))) {
            return Map.of("version", ((Number) prior.getFirst().get("version_number")).longValue());
        }
        var version = versions.append(workflow, actor, draft.revision(), input.label().strip(), input.description(), draft.definition(), false);
        workspaces.activity(workspace, actor, "WORKFLOW_SNAPSHOT", "workflow", workflow, actor);
        return Map.of("version", version);
    }

    @PostMapping("/compare")
    public Map<String,Object> compare(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID workflow, @RequestBody Comparison input) {
        workflows.get(workspace, account.userId(), workflow);
        var before = definition(workflow, input.before());
        var after = definition(workflow, input.after());
        return Map.of("nodes", changes(before.path("nodes"), after.path("nodes")),
                "edges", changes(before.path("edges"), after.path("edges")),
                "beforeGraph", topology(before), "afterGraph", topology(after));
    }

    @PostMapping("/{number}/restore")
    @Transactional
    public WorkflowDefinitions.Snapshot restore(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID workflow, @PathVariable long number, @RequestBody Revision input) {
        var actor = account.userId();
        workspaces.require(workspace, actor, Workspaces.Role.DEVELOPER, true);
        workflows.get(workspace, actor, workflow);
        var graph = definition(workflow, number);
        var saved = definitions.save(workspace, actor, workflow, new WorkflowDefinitions.Save(input.revision(), graph), false);
        versions.append(workflow, actor, saved.revision(), "Restore of " + number, "", saved.definition(), false);
        workspaces.activity(workspace, actor, "WORKFLOW_VERSION_RESTORED", "workflow", workflow, actor);
        return saved;
    }

    @PostMapping("/{number}/rollback")
    @Transactional
    public void rollback(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID workflow, @PathVariable long number, @RequestBody Revision input) {
        var actor = account.userId();
        workspaces.require(workspace, actor, Workspaces.Role.ADMIN, true);
        var draft = definitions.load(workspace, actor, workflow);
        if (!draft.editable()) throw Workspaces.denied();
        if (draft.revision()!=input.revision()) Workspaces.changed(0);
        var graph = definition(workflow, number);
        var validation = definitions.validate(workspace, actor, workflow, graph);
        if (!validation.valid()) throw Workspaces.conflict(validation.errors().getFirst().message());
        var published = versions.append(workflow, actor, draft.revision(), "Rollback to " + number,
                "", graph, true);
        Workspaces.changed(db.update("""
                UPDATE workflows SET published_version=?,lifecycle_status='PUBLISHED',
                    version=version+1,updated_at=SYSUTCDATETIME()
                WHERE id=? AND workspace_id=? AND version=?
                """, published, workflow.toString(), workspace.toString(), input.revision()));
        workspaces.activity(workspace, actor, "WORKFLOW_VERSION_ROLLBACK", "workflow", workflow, actor);
    }

    private JsonNode definition(UUID workflow, long number) {
        var rows = db.queryForList("SELECT definition_json FROM workflow_versions WHERE workflow_id=? AND version_number=?",
                String.class, workflow.toString(), number);
        if (rows.isEmpty()) throw Workspaces.missing();
        try { return json.readTree(rows.getFirst()); }
        catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid stored version.", invalid);
        }
    }

    private Map<String,List<String>> changes(JsonNode before, JsonNode after) {
        var left = index(before);
        var right = index(after);
        return Map.of("added", right.keySet().stream().filter(id -> !left.containsKey(id)).toList(),
                "removed", left.keySet().stream().filter(id -> !right.containsKey(id)).toList(),
                "modified", left.keySet().stream().filter(id -> right.containsKey(id) && !left.get(id).equals(right.get(id))).toList());
    }

    private Map<String,List<Map<String,Object>>> topology(JsonNode graph) {
        var nodes = new java.util.ArrayList<Map<String,Object>>();
        var edges = new java.util.ArrayList<Map<String,Object>>();
        graph.path("nodes").forEach(node -> nodes.add(Map.of(
                "id", node.path("id").asText(),
                "label", node.path("label").asText(),
                "position", Map.of("x", node.path("position").path("x").asDouble(),
                        "y", node.path("position").path("y").asDouble()))));
        graph.path("edges").forEach(edge -> edges.add(Map.of(
                "id", edge.path("id").asText(),
                "source", edge.path("source").asText(),
                "target", edge.path("target").asText())));
        return Map.of("nodes", nodes, "edges", edges);
    }

    private Map<String,JsonNode> index(JsonNode entries) {
        var result = new LinkedHashMap<String,JsonNode>();
        entries.forEach(entry -> result.put(entry.path("id").asText(), entry));
        return result;
    }
}
