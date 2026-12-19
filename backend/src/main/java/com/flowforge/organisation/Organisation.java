package com.flowforge.organisation;

import com.flowforge.workspace.Workspaces;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.flowforge.workspace.Workspaces.*;

@Service
@Transactional
public class Organisation {
    public record Folder(@NotBlank @Size(max=120) String name, UUID parentId, Long version) {}
    public record Tag(@NotBlank @Size(max=80) String name, String colour) {}

    private final JdbcTemplate db;
    private final Workspaces workspaces;

    public Organisation(JdbcTemplate db, Workspaces workspaces) {
        this.db = db;
        this.workspaces = workspaces;
    }

    public List<Map<String,Object>> folders(UUID workspace,UUID user) {
        workspaces.get(workspace,user);
        return db.queryForList("""
                SELECT f.id,f.name,f.parent_id AS parentId,f.version,
                    (SELECT COUNT(*) FROM workflows w WHERE w.workspace_id=f.workspace_id AND w.folder_id=f.id
                       AND w.deleted_at IS NULL
                """ + com.flowforge.workflow.Workflows.VISIBLE + """
                ) AS workflowCount
                FROM folders f WHERE f.workspace_id=? ORDER BY f.name,f.id
                """,user.toString(),user.toString(),workspace.toString());
    }

    public UUID saveFolder(UUID workspace,UUID user,UUID id,Folder input) {
        workspaces.require(workspace,user,Role.DEVELOPER,true);
        var target = id==null ? UUID.randomUUID() : id;
        var parents = new HashMap<UUID,UUID>();
        db.queryForList("SELECT id,parent_id FROM folders WHERE workspace_id=?",workspace.toString())
                .forEach(row -> parents.put(uuid(row.get("id")),uuid(row.get("parent_id"))));
        if (id!=null && !parents.containsKey(id)) throw missing();
        if (input.parentId()!=null && !parents.containsKey(input.parentId())) throw missing();
        parents.put(target,input.parentId());
        for (var folder : parents.keySet()) {
            var visited = new HashSet<UUID>();
            for (UUID ancestor=folder; ancestor!=null; ancestor=parents.get(ancestor)) {
                if (!visited.add(ancestor)) throw bad("A folder cannot contain itself.");
                if (visited.size()>10) throw bad("Folders can be nested up to ten levels.");
            }
        }
        var name = input.name().strip();
        var parent = input.parentId()==null ? null : input.parentId().toString();
        if (id==null) {
            unique(() -> db.update("""
                    INSERT INTO folders(id,workspace_id,parent_id,name,normalized_name,created_by) VALUES (?,?,?,?,?,?)
                    """,target.toString(),workspace.toString(),parent,name,normalized(name),user.toString()),
                    "A folder with this name already exists here.");
        } else {
            changed(unique(() -> db.update("""
                    UPDATE folders SET name=?,normalized_name=?,parent_id=?,version=version+1,updated_at=SYSUTCDATETIME()
                    WHERE workspace_id=? AND id=? AND version=?
                    """,name,normalized(name),parent,workspace.toString(),target.toString(),version(input.version())),
                    "A folder with this name already exists here."));
        }
        workspaces.activity(workspace,user,id==null ? "FOLDER_CREATED" : "FOLDER_UPDATED","folder",target,null);
        return target;
    }

    public void deleteFolder(UUID workspace,UUID user,UUID id) {
        workspaces.require(workspace,user,Role.DEVELOPER,true);
        one(db.queryForList("SELECT id FROM folders WHERE workspace_id=? AND id=?",workspace.toString(),id.toString()));
        if (!db.queryForList("""
                SELECT id FROM folders WHERE workspace_id=? AND parent_id=?
                UNION ALL SELECT id FROM workflows WHERE workspace_id=? AND folder_id=?
                """,workspace.toString(),id.toString(),workspace.toString(),id.toString()).isEmpty()) {
            throw conflict("Move all contents out of this folder before deleting it.");
        }
        db.update("DELETE FROM folders WHERE workspace_id=? AND id=?",workspace.toString(),id.toString());
        workspaces.activity(workspace,user,"FOLDER_DELETED","folder",id,null);
    }

    public List<Map<String,Object>> tags(UUID workspace,UUID user) {
        workspaces.get(workspace,user);
        return db.queryForList("SELECT id,name,colour FROM tags WHERE workspace_id=? ORDER BY name,id",workspace.toString());
    }

    public UUID saveTag(UUID workspace,UUID user,UUID id,Tag input) {
        workspaces.require(workspace,user,Role.DEVELOPER,true);
        var target = id==null ? UUID.randomUUID() : id;
        var name = input.name().strip();
        var colour = colour(input.colour());
        if (id==null) {
            unique(() -> db.update("INSERT INTO tags(id,workspace_id,name,normalized_name,colour) VALUES (?,?,?,?,?)",
                    target.toString(),workspace.toString(),name,normalized(name),colour),"A tag with this name already exists.");
        } else if (unique(() -> db.update("""
                UPDATE tags SET name=?,normalized_name=?,colour=?,updated_at=SYSUTCDATETIME() WHERE workspace_id=? AND id=?
                """,name,normalized(name),colour,workspace.toString(),target.toString()),"A tag with this name already exists.")==0) {
            throw missing();
        }
        workspaces.activity(workspace,user,id==null ? "TAG_CREATED" : "TAG_UPDATED","tag",target,null);
        return target;
    }

    public void deleteTag(UUID workspace,UUID user,UUID id) {
        workspaces.require(workspace,user,Role.DEVELOPER,true);
        db.update("""
                UPDATE w SET version=version+1,updated_at=SYSUTCDATETIME()
                FROM workflows w JOIN workflow_tags wt ON wt.workspace_id=w.workspace_id AND wt.workflow_id=w.id
                WHERE w.workspace_id=? AND wt.tag_id=?
                """,workspace.toString(),id.toString());
        db.update("DELETE FROM workflow_tags WHERE workspace_id=? AND tag_id=?",workspace.toString(),id.toString());
        if (db.update("DELETE FROM tags WHERE workspace_id=? AND id=?",workspace.toString(),id.toString())==0) throw missing();
        workspaces.activity(workspace,user,"TAG_DELETED","tag",id,null);
    }

    private static UUID uuid(Object value) { return value==null ? null : UUID.fromString(value.toString()); }
    private static String normalized(String name) { return name.toLowerCase(Locale.ROOT); }
}
