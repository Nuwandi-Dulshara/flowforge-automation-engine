package com.flowforge.builder;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowforge.workflow.Workflows;
import com.flowforge.workspace.Workspaces;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.flowforge.workspace.Workspaces.*;

@Service
@Transactional
public class WorkflowDefinitions {
    public record Save(@NotNull @PositiveOrZero Long revision, @NotNull JsonNode definition) {}
    public record Imported(UUID workflowId, Snapshot snapshot) {}
    public record Snapshot(long revision, JsonNode definition, Object savedAt, boolean editable) {}

    private final JdbcTemplate db;
    private final Workspaces workspaces;
    private final Workflows workflows;
    private final GraphValidation validator;
    private final ObjectMapper json;

    public WorkflowDefinitions(JdbcTemplate db, Workspaces workspaces, Workflows workflows,
                               GraphValidation validator, ObjectMapper json) {
        this.db = db;
        this.workspaces = workspaces;
        this.workflows = workflows;
        this.validator = validator;
        this.json = json;
    }

    public Snapshot load(UUID workspace, UUID user, UUID id) {
        var membership = workspaces.get(workspace,user);
        var workflow = workflows.get(workspace,user,id);
        var row = stored(workspace,id);
        var editable = workflow.get("deletedAt")==null && membership.get("archivedAt")==null
                && List.of("ADMIN","DEVELOPER").contains(membership.get("role"));
        return new Snapshot(((Number)row.get("version")).longValue(), graph(row),row.get("savedAt"),editable);
    }

    public GraphValidation.Result validate(UUID workspace, UUID user, UUID id, JsonNode definition) {
        writable(workspace,user,id,false);
        var result = validator.validate(definition);
        references(workspace,user,id,definition);
        return result;
    }

    public GraphValidation.Result savedValidation(UUID workspace, UUID user, UUID id) {
        return validator.validate(load(workspace,user,id).definition());
    }

    public Snapshot save(UUID workspace, UUID user, UUID id, Save input, boolean imported) {
        var workflow = writable(workspace,user,id,true);
        validator.validate(input.definition());
        var graph = clean(input.definition());
        if (imported) remap(graph);
        references(workspace,user,id,graph);
        changed(db.update("""
                UPDATE workflows SET definition_json=?,definition_saved_at=SYSUTCDATETIME(),definition_saved_by=?,
                    updated_at=SYSUTCDATETIME(),version=version+1
                WHERE workspace_id=? AND id=? AND version=?
                """,graph.toString(),user.toString(),workspace.toString(),id.toString(),input.revision()));
        var audience = "PRIVATE".equals(workflow.get("visibility")) ? UUID.fromString(workflow.get("ownerId").toString()) : null;
        workspaces.activity(workspace,user,imported ? "DEFINITION_IMPORTED" : "DEFINITION_SAVED","workflow",id,audience);
        return load(workspace,user,id);
    }

    public Imported importNew(UUID workspace,UUID user,UUID source,JsonNode definition) {
        var workflow = writable(workspace,user,source,true);
        validator.validate(definition);
        var title = workflow.get("name").toString();
        var end = title.offsetByCodePoints(0,Math.min(50,title.codePointCount(0,title.length())));
        var created = workflows.create(workspace,user,new Workflows.Input(title.substring(0,end)+" (import)",
                "", "", Workflows.Visibility.PRIVATE,null,List.of(),null,null));
        var id = UUID.fromString(created.get("id").toString());
        return new Imported(id,save(workspace,user,id,new Save(0L,definition),true));
    }

    public JsonNode export(UUID workspace, UUID user, UUID id) {
        workspaces.require(workspace,user,Role.DEVELOPER,false);
        var graph = clean(load(workspace,user,id).definition());
        for (var node : graph.path("nodes")) {
            if (node.path("config") instanceof ObjectNode config) {
                config.remove(List.of("credentialRef","connectionRef","workflowId","bodyWorkflowId","headers","query","body","jsonBody","templateRef","attachments","pathParameters","signingCredentialRef"));
                if ("PARALLEL".equals(node.path("type").asText())) config.remove("branches");
            }
        }
        return graph;
    }

    private ObjectNode clean(JsonNode definition) {
        var graph = json.createObjectNode().put("schemaVersion",1);
        project(graph,definition,"nodes","id","type","label","position","enabled","description","notes","config");
        project(graph,definition,"edges","id","source","sourceHandle","target","targetHandle","label");
        project(graph,definition,"notes","id","position","content","color","width","height");
        project(graph,definition,"groups","id","position","label","color","width","height","members");
        if (definition.path("viewport").isObject()) {
            graph.set("viewport",fields(definition.path("viewport"),"x","y","zoom"));
        }
        return graph;
    }

    private void project(ObjectNode target,JsonNode definition,String key,String... keys) {
        var list = target.putArray(key);
        for (var item : definition.path(key)) {
            var clean = fields(item,keys);
            if (clean.has("position")) clean.set("position",fields(clean.path("position"),"x","y"));
            list.add(clean);
        }
    }

    private ObjectNode fields(JsonNode source,String... keys) {
        var target = json.createObjectNode();
        for (var key : keys) {
            if (source.has(key)) target.set(key,source.get(key).deepCopy());
        }
        return target;
    }


    private void remap(ObjectNode graph) {
        var ids = new HashMap<String,String>();
        for (var collection : List.of("nodes","edges","notes","groups")) {
            for (var entry : graph.path(collection)) {
                var object = (ObjectNode)entry;
                var replacement = UUID.randomUUID().toString();
                ids.put(object.path("id").asText(),replacement);
                object.put("id",replacement);
            }
        }
        for (var entry : graph.path("edges")) {
            var edge = (ObjectNode)entry;
            for (var field : List.of("source","target")) edge.put(field,ids.get(edge.path(field).asText()));
        }
        for (var entry : graph.path("groups")) {
            var group = (ObjectNode)entry;
            var members = json.createArrayNode();
            for (var member : group.path("members")) members.add(ids.get(member.asText()));
            group.set("members",members);
        }
    }

    private void references(UUID workspace, UUID user, UUID current, JsonNode definition) {
        var pending = new java.util.ArrayDeque<JsonNode>();
        var inspected = new java.util.HashSet<UUID>();
        pending.add(definition);
        while (!pending.isEmpty()) {
            for (var node : pending.remove().path("nodes")) {
                for (var value : links(node)) {
                    if (value.isBlank()) continue;
                    UUID target;
                    try { target = UUID.fromString(value); }
                    catch (IllegalArgumentException invalid) { throw bad("Invalid sub-workflow reference."); }
                    if (target.equals(current)) throw conflict("Recursive sub-workflows are unavailable.");
                    if (!inspected.add(target)) continue;
                    if (inspected.size()>50) throw bad("Too many linked sub-workflows.");
                    if (workflows.get(workspace,user,target).get("deletedAt")!=null) throw missing();
                    pending.add(graph(stored(workspace,target)));
                }
            }
        }
    }

    private List<String> links(JsonNode node) {
        var config = node.path("config");
        return switch (node.path("type").asText()) {
            case "EXECUTE_ANOTHER_WORKFLOW" -> List.of(config.path("workflowId").asText());
            case "LOOP" -> List.of(config.path("bodyWorkflowId").asText());
            case "PARALLEL" -> {
                var ids = new java.util.ArrayList<String>();
                for (var branch : config.path("branches")) ids.add(branch.path("workflowId").asText());
                yield ids;
            }
            default -> List.of();
        };
    }

    private Map<String,Object> writable(UUID workspace,UUID user,UUID id,boolean write) {
        workspaces.require(workspace,user,Role.DEVELOPER,write);
        var row = workflows.get(workspace,user,id);
        if (row.get("deletedAt")!=null) throw missing();
        return row;
    }

    private Map<String,Object> stored(UUID workspace,UUID id) {
        return one(db.queryForList("""
                SELECT definition_json, version, CONVERT(varchar(33),definition_saved_at,126) AS savedAt
                FROM workflows WHERE workspace_id=? AND id=?
                """,workspace.toString(),id.toString()));
    }

    private JsonNode graph(Map<String,Object> row) {
        try { return json.readTree(row.get("definition_json").toString()); }
        catch (JsonProcessingException failure) { throw new IllegalStateException("Stored workflow definition is invalid.",failure); }
    }
}

