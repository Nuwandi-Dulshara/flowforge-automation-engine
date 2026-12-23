package com.flowforge.workflow;

import com.flowforge.workspace.Workspaces;
import com.flowforge.builder.GraphValidation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.flowforge.workspace.Workspaces.*;

@Service
@Transactional
public class Workflows {
    public enum Visibility { PRIVATE, SHARED }
    public enum Status { DRAFT, PUBLISHED }
    public record Input(@NotBlank @Size(max=120) String name, @Size(max=2000) String description,
                        @Size(max=80) String category, @NotNull Visibility visibility, UUID folderId,
                        @Size(max=30) List<@NotNull UUID> tagIds, Long version, UUID ownerId) {}
    public record TagInput(@NotNull @Size(max=30) List<@NotNull UUID> tagIds, @NotNull Long version) {}
    public record Page(List<Map<String,Object>> items, int page, int size, int totalElements, int totalPages) {}

    private static final String SELECT = """
            SELECT w.id,w.name,w.description,w.category,w.visibility,w.lifecycle_status AS status,w.active,
                 w.folder_id AS folderId,w.owner_user_id AS ownerId,u.display_name AS ownerName,
                 w.deleted_at AS deletedAt,CONVERT(varchar(33),w.updated_at,126) AS updatedAt,w.version,
                 CAST(CASE WHEN f.user_id IS NULL THEN 0 ELSE 1 END AS bit) AS favourite,
                 JSON_QUERY((SELECT t.id,t.name,t.colour FROM workflow_tags wt JOIN tags t
                     ON t.workspace_id=wt.workspace_id AND t.id=wt.tag_id
                     WHERE wt.workspace_id=w.workspace_id AND wt.workflow_id=w.id ORDER BY t.name,t.id FOR JSON PATH)) AS tagsJson
            FROM workflows w JOIN users u ON u.id=w.owner_user_id
            LEFT JOIN favourites f ON f.workflow_id=w.id AND f.user_id=?
            """;
    public static final String VISIBLE = """
             AND (w.visibility='SHARED' OR w.owner_user_id=? OR EXISTS (
               SELECT 1 FROM workflow_collaborators c
               WHERE c.workspace_id=w.workspace_id AND c.workflow_id=w.id AND c.user_id=?))
            """;

    private final JdbcTemplate db;
    private final Workspaces workspaces;

    private final GraphValidation graphValidation;
    private final ObjectMapper json;
    private final WorkflowVersionStore versions;

    public Workflows(JdbcTemplate db, Workspaces workspaces, GraphValidation graphValidation, ObjectMapper json, WorkflowVersionStore versions) {
        this.db = db;
        this.workspaces = workspaces;
        this.graphValidation = graphValidation;
        this.json = json;
        this.versions = versions;
    }

    public Page list(UUID workspace, UUID user, String q, Status status, Boolean active, UUID folder,
                     List<UUID> tags, UUID owner, String category, boolean deleted, boolean favourites,
                     int page, int size, String sort) {
        workspaces.get(workspace,user);
        if (page < 0 || page > 100_000 || size < 1 || size > 100 || (tags != null && tags.size() > 30)) {
            throw bad("Choose a valid page size and at most 30 tags.");
        }
        if (q.length() > 120) throw bad("Search must be 120 characters or shorter.");
        var args = new ArrayList<Object>(List.of(user.toString(),workspace.toString(),user.toString(),user.toString()));
        var where = new StringBuilder(" WHERE w.workspace_id=?").append(VISIBLE)
                .append(deleted ? " AND w.deleted_at IS NOT NULL" : " AND w.deleted_at IS NULL");
        if (favourites) where.append(" AND f.user_id IS NOT NULL");
        if (!q.isBlank()) {
            where.append(" AND (CHARINDEX(?,w.name)>0 OR CHARINDEX(?,w.description)>0)");
            args.add(q.strip());
            args.add(q.strip());
        }
        filter(where,args,"w.lifecycle_status",status);
        filter(where,args,"w.active",active);
        filter(where,args,"w.folder_id",folder);
        filter(where,args,"w.owner_user_id",owner);
        filter(where,args,"w.category",category);
        if (tags != null) {
            for (var tag : tags) {
                where.append(" AND EXISTS (SELECT 1 FROM workflow_tags wt WHERE wt.workspace_id=w.workspace_id AND wt.workflow_id=w.id AND wt.tag_id=?)");
                args.add(tag.toString());
            }
        }
        var order = switch (sort) {
            case "updated" -> "w.updated_at DESC";
            case "oldest" -> "w.updated_at ASC";
            case "name" -> "w.name ASC";
            default -> throw bad("Unknown workflow sort.");
        };
        int count = db.queryForObject("""
                SELECT COUNT(*) FROM workflows w LEFT JOIN favourites f ON f.workflow_id=w.id AND f.user_id=?
                """ + where, Integer.class, args.toArray());
        args.add(page * size);
        args.add(size);
        var items = db.queryForList(SELECT + where + " ORDER BY " + order + ",w.id OFFSET ? ROWS FETCH NEXT ? ROWS ONLY",
                args.toArray());
        return new Page(items,page,size,count,(int)Math.ceil((double) count / size));
    }

    private void filter(StringBuilder where,List<Object> args,String column,Object value) {
        if (value == null || "".equals(value)) return;
        where.append(" AND ").append(column).append("=?");
        args.add(value instanceof UUID || value instanceof Enum<?> ? value.toString() : value);
    }

    public Map<String,Object> get(UUID workspace,UUID user,UUID id) {
        workspaces.get(workspace,user);
        return one(db.queryForList(SELECT + " WHERE w.workspace_id=? AND w.id=?" + VISIBLE,
                user.toString(),workspace.toString(),id.toString(),user.toString(),user.toString()));
    }

    public Map<String,Object> create(UUID workspace,UUID user,Input input) {
        workspaces.require(workspace,user,Role.DEVELOPER,true);
        if (input.ownerId()!=null && !user.equals(input.ownerId())) throw denied();
        folder(workspace,input.folderId());
        var id = UUID.randomUUID();
        db.update("""
                INSERT INTO workflows(id,workspace_id,folder_id,owner_user_id,name,description,category,visibility)
                VALUES (?,?,?,?,?,?,?,?)
                """,id.toString(),workspace.toString(),id(input.folderId()),user.toString(),input.name().strip(),
                clean(input.description()),clean(input.category()),input.visibility().name());
        assign(workspace,id,input.tagIds());
        record(workspace,user,id,"WORKFLOW_CREATED",input.visibility().name(),user);
        return get(workspace,user,id);
    }

    public Map<String,Object> update(UUID workspace,UUID user,UUID id,Input input) {
        var current = writable(workspace,user,id,false);
        var previousOwner = UUID.fromString(current.get("ownerId").toString());
        var owner = input.ownerId() == null ? previousOwner : input.ownerId();
        if ((!owner.equals(previousOwner) || !input.visibility().name().equals(current.get("visibility"))) && !user.equals(previousOwner)) throw denied();
        if (!owner.equals(previousOwner)) {
            workspaces.get(workspace,owner);
        }
        folder(workspace,input.folderId());
        changed(db.update("""
                UPDATE workflows SET name=?,description=?,category=?,folder_id=?,visibility=?,owner_user_id=?,
                    updated_at=SYSUTCDATETIME(),version=version+1 WHERE workspace_id=? AND id=? AND version=?
                """,input.name().strip(),clean(input.description()),clean(input.category()),id(input.folderId()),
                input.visibility().name(),owner.toString(),workspace.toString(),id.toString(),version(input.version())));
        if (input.tagIds()!=null) assign(workspace,id,input.tagIds());
        var privateChange = input.visibility()==Visibility.PRIVATE || "PRIVATE".equals(current.get("visibility"));
        record(workspace,user,id,"WORKFLOW_UPDATED",privateChange ? "PRIVATE" : "SHARED",owner);
        if (input.visibility()==Visibility.PRIVATE && !user.equals(owner)) return Map.of("id",id);
        return get(workspace,user,id);
    }

    public Map<String,Object> duplicate(UUID workspace,UUID user,UUID source) {
        var current = writable(workspace,user,source,false);
        var copy = UUID.randomUUID();
        String base = current.get("name").toString();
        base = base.substring(0,Math.min(base.length(),100));
        var name = base + " (copy)";
        int suffix = 2;
        while (!db.queryForList("""
                SELECT id FROM workflows WHERE workspace_id=? AND deleted_at IS NULL AND name=?
                   AND (visibility='SHARED' OR owner_user_id=?)
                """,workspace.toString(),name,user.toString()).isEmpty()) name = base + " (copy " + suffix++ + ")";
        db.update("""
                INSERT INTO workflows(id,workspace_id,folder_id,owner_user_id,name,description,category,visibility,definition_json)
                SELECT ?,workspace_id,folder_id,?, ?,description,category,visibility,definition_json
                FROM workflows WHERE workspace_id=? AND id=?
                """,copy.toString(),user.toString(),name,workspace.toString(),source.toString());
        db.update("""
                INSERT INTO workflow_tags(workspace_id,workflow_id,tag_id)
                SELECT workspace_id,?,tag_id FROM workflow_tags WHERE workspace_id=? AND workflow_id=?
                """,copy.toString(),workspace.toString(),source.toString());
        record(workspace,user,copy,"WORKFLOW_DUPLICATED",current.get("visibility").toString(),user);
        return get(workspace,user,copy);
    }

    public void lifecycle(UUID workspace,UUID user,UUID id,String action,long version) {
        var current = writable(workspace,user,id,"restore".equals(action));
        Long publication = null;
        if ("publish".equals(action)) {
            if (((Number) current.get("version")).longValue() != version) changed(0);
            var definition = validateLifecycleGraph(workspace, id);
            if ("PUBLISHED".equals(current.get("status"))
                    && versions.published(workspace, id).definition().equals(definition.toString())) return;
            publication = versions.append(id, user, version, "Publication", "", definition, true);
        }
        if ("activate".equals(action)) {
            if ("activate".equals(action) && !"PUBLISHED".equals(current.get("status"))) {
                throw conflict("Publish this workflow before activating it.");
            }
        }
        var assignment = switch (action) {
            case "delete" -> "deleted_at=SYSUTCDATETIME(),active=0";
            case "restore" -> "deleted_at=NULL,active=0";
            case "deactivate" -> "active=0";
            case "publish" -> "lifecycle_status='PUBLISHED',published_version=" + publication;
            case "activate" -> "active=1";
            default -> throw missing();
        };
        changed(db.update("UPDATE workflows SET " + assignment + """
                ,updated_at=SYSUTCDATETIME(),version=version+1 WHERE workspace_id=? AND id=? AND version=?
                """,workspace.toString(),id.toString(),version));
        var activity = switch (action) {
            case "delete" -> "WORKFLOW_DELETED";
            case "restore" -> "WORKFLOW_RESTORED";
            case "publish" -> "WORKFLOW_PUBLISHED";
            case "activate" -> "WORKFLOW_ACTIVATED";
            default -> "WORKFLOW_DEACTIVATED";
        };
        record(workspace,user,id,activity,current.get("visibility").toString(),
                UUID.fromString(current.get("ownerId").toString()));
    }

    private com.fasterxml.jackson.databind.JsonNode validateLifecycleGraph(UUID workspace, UUID id) {
        var raw = db.queryForObject("SELECT definition_json FROM workflows WHERE id=? AND workspace_id=?",
                String.class, id.toString(), workspace.toString());
        try {
            var definition = json.readTree(raw);
            var result = graphValidation.validate(definition);
            if (!result.valid()) throw conflict(result.errors().getFirst().message());
            return definition;
        } catch (JsonProcessingException invalid) {
            throw conflict("The saved workflow definition is invalid.");
        }
    }

    public Map<String,Object> tags(UUID workspace,UUID user,UUID id,TagInput input) {
        var current = writable(workspace,user,id,false);
        changed(db.update("""
                UPDATE workflows SET updated_at=SYSUTCDATETIME(),version=version+1
                WHERE workspace_id=? AND id=? AND version=?
                """,workspace.toString(),id.toString(),version(input.version())));
        assign(workspace,id,input.tagIds());
        record(workspace,user,id,"WORKFLOW_TAGS_UPDATED",current.get("visibility").toString(),
                UUID.fromString(current.get("ownerId").toString()));
        return get(workspace,user,id);
    }

    public void favourite(UUID workspace,UUID user,UUID id,boolean add) {
        workspaces.require(workspace,user,Role.VIEWER,true);
        if (get(workspace,user,id).get("deletedAt")!=null) throw missing();
        if (add) {
            db.update("""
                    INSERT INTO favourites(user_id,workflow_id) SELECT ?,?
                    WHERE NOT EXISTS (SELECT 1 FROM favourites WHERE user_id=? AND workflow_id=?)
                    """,user.toString(),id.toString(),user.toString(),id.toString());
        } else {
            db.update("DELETE FROM favourites WHERE user_id=? AND workflow_id=?",user.toString(),id.toString());
        }
    }

    public List<Map<String,Object>> collaborators(UUID workspace,UUID user,UUID workflow) {
        var current = get(workspace,user,workflow);
        if (!user.toString().equalsIgnoreCase(current.get("ownerId").toString())) throw denied();
        return db.queryForList("""
                SELECT u.id,u.display_name AS displayName FROM workflow_collaborators c JOIN users u ON u.id=c.user_id
                WHERE c.workspace_id=? AND c.workflow_id=? ORDER BY u.display_name,u.id
                """,workspace.toString(),workflow.toString());
    }

    public void collaborator(UUID workspace,UUID user,UUID workflow,UUID target,boolean add) {
        var current = writable(workspace,user,workflow,false);
        if (!user.toString().equalsIgnoreCase(current.get("ownerId").toString())) throw denied();
        workspaces.get(workspace,target);
        if (user.equals(target)) throw bad("The owner already has access.");
        int changed;
        if (add) {
            changed = db.update("""
                    INSERT INTO workflow_collaborators(workspace_id,workflow_id,user_id)
                    SELECT ?,?,? WHERE NOT EXISTS (
                        SELECT 1 FROM workflow_collaborators WHERE workspace_id=? AND workflow_id=? AND user_id=?)
                    """,workspace.toString(),workflow.toString(),target.toString(),
                    workspace.toString(),workflow.toString(),target.toString());
        } else {
            changed = db.update("DELETE FROM workflow_collaborators WHERE workspace_id=? AND workflow_id=? AND user_id=?",
                    workspace.toString(),workflow.toString(),target.toString());
        }
        if (changed>0) record(workspace,user,workflow,add ? "COLLABORATOR_ADDED" : "COLLABORATOR_REMOVED","PRIVATE",user);
    }

    private Map<String,Object> writable(UUID workspace,UUID user,UUID id,boolean deleted) {
        workspaces.require(workspace,user,Role.DEVELOPER,true);
        var current = get(workspace,user,id);
        if ((current.get("deletedAt")!=null)!=deleted) throw missing();
        return current;
    }

    private void folder(UUID workspace,UUID folder) {
        if (folder!=null) one(db.queryForList("SELECT id FROM folders WHERE workspace_id=? AND id=?",
                workspace.toString(),folder.toString()));
    }

    private void assign(UUID workspace,UUID workflow,List<UUID> tags) {
        if (tags==null) return;
        db.update("DELETE FROM workflow_tags WHERE workspace_id=? AND workflow_id=?",workspace.toString(),workflow.toString());
        for (var tag : tags.stream().distinct().toList()) {
            if (db.update("""
                    INSERT INTO workflow_tags(workspace_id,workflow_id,tag_id)
                    SELECT workspace_id,?,id FROM tags WHERE workspace_id=? AND id=?
                    """,workflow.toString(),workspace.toString(),tag.toString())==0) throw missing();
        }
    }

    private void record(UUID workspace,UUID user,UUID workflow,String action,String visibility,UUID owner) {
        workspaces.activity(workspace,user,action,"workflow",workflow,"PRIVATE".equals(visibility) ? owner : null);
    }

    private static String clean(String value) { return value==null ? "" : value.strip(); }
    private static String id(UUID value) { return value==null ? null : value.toString(); }
}
