package com.flowforge.builder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowforge.security.AccountPrincipal;
import com.flowforge.workflow.Workflows;
import com.flowforge.workspace.Workspaces;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/templates")
public class WorkflowTemplates {
    public record Create(UUID workflow, String name, String description, String category) {}
    public record Install(String name, UUID folderId, UUID sourceWorkspace) {}
    public record Portable(int schemaVersion, String name, String description, String category, JsonNode definition) {}

    private static final String VISIBLE = " WHERE (t.workspace_id IS NULL OR (t.workspace_id=? AND (t.author_id=? OR t.published=1)))";
    private final Workspaces workspaces;
    private final Workflows workflows;
    private final WorkflowDefinitions definitions;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final GraphValidation validation;

    public WorkflowTemplates(Workspaces workspaces, Workflows workflows, WorkflowDefinitions definitions,
            JdbcTemplate db, ObjectMapper json, GraphValidation validation) {
        this.workspaces = workspaces;
        this.workflows = workflows;
        this.definitions = definitions;
        this.db = db;
        this.json = json;
        this.validation = validation;
    }

    @GetMapping
    public List<Map<String,Object>> list(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @RequestParam(defaultValue="") String query, @RequestParam(defaultValue="") String category,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="recent") String sort,
            @RequestParam(defaultValue="false") boolean favourites) {
        workspaces.get(workspace, account.userId());
        if (page < 0 || page > 10000 || query.length()>120 || category.length()>80) throw Workspaces.bad("Invalid template filters.");
        var order = switch (sort) {
            case "recent" -> "t.created_at DESC,t.id";
            case "popular" -> "installations DESC,t.created_at DESC,t.id";
            case "name" -> "t.name,t.id";
            default -> throw Workspaces.bad("Invalid template sort.");
        };
        return db.queryForList("""
                SELECT t.id,t.name,t.description,t.category,t.published,COALESCE(u.display_name,'FlowForge') AS author,t.created_at AS createdAt, t.author_id AS authorId,
                    (SELECT COUNT(*) FROM OPENJSON(t.definition_json,'$.nodes')) AS nodeCount,
                    (SELECT COUNT(*) FROM workflow_template_installations i WHERE i.template_id=t.id) AS installations,
                    CAST(CASE WHEN f.user_id IS NULL THEN 0 ELSE 1 END AS bit) AS favourite
                FROM workflow_templates t LEFT JOIN users u ON u.id=t.author_id
                LEFT JOIN workflow_template_favourites f ON f.template_id=t.id AND f.user_id=?
                """ + VISIBLE + """
                 AND (?='' OR CHARINDEX(?,t.name)>0 OR CHARINDEX(?,t.description)>0 OR CHARINDEX(?,u.display_name)>0)
                 AND (?='' OR t.category=?) AND (?=0 OR f.user_id IS NOT NULL) ORDER BY
                """ + order + " OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY", account.userId().toString(), workspace.toString(), account.userId().toString(), query, query, query, query,
                category, category, favourites ? 1 : 0, page*25);
    }

    @GetMapping("/{id}")
    public Map<String,Object> preview(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        var row = entry(workspace, account.userId(), id);
        return Map.of("name", row.get("name"), "description", row.get("description"), "category", row.get("category"),
                "definition", graph(row));
    }

    @PostMapping
    @Transactional
    public Map<String,UUID> create(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @RequestBody Create input) {
        var actor = account.userId();
        workspaces.require(workspace, actor, Workspaces.Role.DEVELOPER, true);
        var name = bounded(input.name(),120);
        var description = input.description()==null ? "" : input.description().strip();
        if (description.length()>500 || input.workflow()==null) throw Workspaces.bad("Invalid template description or workflow.");
        var category = bounded(input.category(),80);
        var graph = definitions.export(workspace, actor, input.workflow());
        return store(workspace, actor, name, description, category, graph);
    }

    @GetMapping("/{id}/export")
    public Portable export(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        var row = entry(workspace, account.userId(), id);
        return new Portable(1, row.get("name").toString(), row.get("description").toString(),
                row.get("category").toString(), graph(row));
    }

    @PostMapping("/import")
    @Transactional
    public Map<String,UUID> importTemplate(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestBody Portable input) {
        var actor = account.userId();
        workspaces.require(workspace, actor, Workspaces.Role.DEVELOPER, true);
        if (input.schemaVersion()!=1 || input.definition()==null) throw Workspaces.bad("Unsupported template format.");
        validation.validate(input.definition());
        var name = bounded(input.name(),120);
        var category = bounded(input.category(),80);
        var description = input.description()==null ? "" : input.description().strip();
        if (description.length()>500) throw Workspaces.bad("Template description is too long.");
        return store(workspace, actor, name, description, category, input.definition().deepCopy());
    }

    @PutMapping("/{id}/favourite")
    @Transactional
    public void favourite(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        var actor = account.userId();
        entry(workspace, actor, id);
        db.update("""
                INSERT INTO workflow_template_favourites(template_id,user_id)
                SELECT ?,? WHERE NOT EXISTS (
                    SELECT 1 FROM workflow_template_favourites WITH (UPDLOCK,HOLDLOCK) WHERE template_id=? AND user_id=?
                )
                """, id.toString(), actor.toString(), id.toString(), actor.toString());
    }

    @DeleteMapping("/{id}/favourite")
    public void unfavourite(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        entry(workspace, account.userId(), id);
        db.update("DELETE FROM workflow_template_favourites WHERE template_id=? AND user_id=?",
                id.toString(), account.userId().toString());
    }

    private Map<String,UUID> store(UUID workspace, UUID actor, String name, String description, String category, JsonNode graph) {
        if (graph instanceof ObjectNode definition) definition.remove("notes");
        for (var node : graph.path("nodes")) {
            if (node instanceof ObjectNode descriptor) descriptor.remove(List.of("description","notes"));
            if (node.path("config") instanceof ObjectNode config) {
                config.remove(List.of("source","url","exampleInput","requestSchema","inputSchema","outputSchema",
                        "recipient","cc","bcc","subject","message","credentialRef","connectionRef","templateRef",
                        "signingCredentialRef","headers","query","body","jsonBody","attachments","pathParameters"));
            }
        }
        var id = UUID.randomUUID();
        db.update("""
                INSERT INTO workflow_templates(id,workspace_id,author_id,name,description,category,definition_json)
                VALUES (?,?,?,?,?,?,?)
                """, id.toString(), workspace.toString(), actor.toString(), name, description, category, graph.toString());
        workspaces.activity(workspace, actor, "TEMPLATE_CREATED", "template", id, actor);
        return Map.of("id", id);
    }

    @PostMapping("/{id}/publication")
    @Transactional
    public void publication(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @RequestParam boolean publish) {
        var actor = account.userId();
        var membership = workspaces.require(workspace, actor, Workspaces.Role.DEVELOPER, true);
        var current = entry(workspace, actor, id);
        if (current.get("author_id")==null) throw Workspaces.denied();
        if (!actor.toString().equalsIgnoreCase(current.get("author_id").toString())
                && (publish || !"ADMIN".equals(membership.get("role")))) throw Workspaces.denied();
        Workspaces.changed(db.update("UPDATE workflow_templates SET published=? WHERE id=? AND workspace_id=?",
                publish, id.toString(), workspace.toString()));
        workspaces.activity(workspace, actor, publish ? "TEMPLATE_PUBLISHED" : "TEMPLATE_UNPUBLISHED", "template", id, null);
    }

    @PostMapping("/{id}/install")
    @Transactional
    public Map<String,UUID> install(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @RequestBody Install input) {
        var actor = account.userId();
        workspaces.require(workspace, actor, Workspaces.Role.DEVELOPER, true);
        var template = entry(input.sourceWorkspace()==null ? workspace : input.sourceWorkspace(), actor, id);
        var created = workflows.create(workspace, actor, new Workflows.Input(bounded(input.name(),120),
                template.get("description").toString(), template.get("category").toString(), Workflows.Visibility.PRIVATE,
                input.folderId(), List.of(), null, null));
        var workflow = UUID.fromString(created.get("id").toString());
        definitions.save(workspace, actor, workflow, new WorkflowDefinitions.Save(0L, graph(template)), true);
        db.update("INSERT INTO workflow_template_installations VALUES (?,?,?,SYSUTCDATETIME())",
                workflow.toString(), id.toString(), actor.toString());
        workspaces.activity(workspace, actor, "TEMPLATE_INSTALLED", "template", id, actor);
        return Map.of("workflowId", workflow);
    }

    private Map<String,Object> entry(UUID workspace, UUID actor, UUID id) {
        workspaces.get(workspace, actor);
        return Workspaces.one(db.queryForList("SELECT t.* FROM workflow_templates t" + VISIBLE + " AND t.id=?",
                workspace.toString(), actor.toString(), id.toString()));
    }

    private JsonNode graph(Map<String,Object> row) {
        try { return json.readTree(row.get("definition_json").toString()); }
        catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid stored template.", invalid);
        }
    }

    private String bounded(String value, int maximum) {
        if (value==null || value.isBlank() || value.strip().length()>maximum) throw Workspaces.bad("Invalid template metadata.");
        return value.strip();
    }
}
