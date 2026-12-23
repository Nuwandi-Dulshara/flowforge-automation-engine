package com.flowforge.execution.lua;

import com.flowforge.security.SecretEncryption;
import com.flowforge.workspace.Workspaces;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspaceLuaScripts {
    public record Input(@NotBlank @Size(max = 120) String name, @Size(max = 500) String description,
                        @NotBlank @Size(max = 65_536) String source, Integer version) {}
    public record Script(UUID id, String name, String description, int version, String source) {}
    private final JdbcTemplate db;
    private final Workspaces workspaces;
    private final SecretEncryption encryption;

    public WorkspaceLuaScripts(JdbcTemplate db, Workspaces workspaces, SecretEncryption encryption) {
        this.db = db;
        this.workspaces = workspaces;
        this.encryption = encryption;
    }

    public List<Map<String, Object>> list(UUID workspace, UUID user, String query, int page) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, false);
        if (page < 0 || page > 10_000 || query.length() > 120) throw Workspaces.bad("Invalid script search.");
        return db.queryForList("""
                SELECT CONVERT(varchar(36),id) AS id,name,description,version
                FROM lua_scripts WHERE workspace_id=? AND deleted_at IS NULL AND (?='' OR CHARINDEX(?,name)>0)
                ORDER BY name,id OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, workspace.toString(), query, query, page * 25);
    }

    @Transactional(readOnly = true)
    public Script read(UUID workspace, UUID user, UUID id, Integer requestedVersion) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, false);
        var row = get(workspace, id);
        var version = requestedVersion == null ? ((Number) row.get("version")).intValue() : requestedVersion;
        var stored = Workspaces.one(db.queryForList("""
                SELECT encrypted_source FROM lua_script_versions WHERE script_id=? AND version=?
                """, id.toString(), version));
        var source = new String(encryption.decrypt((byte[]) stored.get("encrypted_source"), context(id, version)),
                StandardCharsets.UTF_8);
        return new Script(id, row.get("name").toString(), row.get("description").toString(), version, source);
    }

    @Transactional
    public Script create(UUID workspace, UUID user, Input input) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, true);
        var id = UUID.randomUUID();
        var name = input.name().strip();
        var description = input.description() == null ? "" : input.description().strip();
        try {
            db.update("""
                    INSERT INTO lua_scripts(id,workspace_id,name,description,version,created_by) VALUES (?,?,?,?,1,?)
                    """, id.toString(), workspace.toString(), name, description, user.toString());
        } catch (DuplicateKeyException duplicate) {
            throw Workspaces.conflict("A script with this name already exists.");
        }
        version(id, user, input.source(), 1);
        return new Script(id, name, description, 1, input.source());
    }

    @Transactional
    public Script update(UUID workspace, UUID user, UUID id, Input input) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, true);
        var current = ((Number) get(workspace, id).get("version")).intValue();
        if (input.version() == null || current != input.version()) {
            throw Workspaces.conflict("The script was updated. Reload it before saving.");
        }
        var next = current + 1;
        var name = input.name().strip();
        var description = input.description() == null ? "" : input.description().strip();
        try {
            db.update("""
                    UPDATE lua_scripts SET name=?,description=?,version=?,updated_at=SYSUTCDATETIME()
                    WHERE id=? AND workspace_id=?
                    """, name, description, next, id.toString(), workspace.toString());
        } catch (DuplicateKeyException duplicate) {
            throw Workspaces.conflict("A script with this name already exists.");
        }
        version(id, user, input.source(), next);
        return new Script(id, name, description, next, input.source());
    }

    @Transactional
    public void delete(UUID workspace, UUID user, UUID id, int version) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, true);
        get(workspace, id);
        var changed = db.update("""
                UPDATE lua_scripts SET deleted_at=SYSUTCDATETIME() WHERE id=? AND workspace_id=? AND version=?
                """, id.toString(), workspace.toString(), version);
        if (changed != 1) throw Workspaces.conflict("The script was updated. Reload it before deleting.");
    }

    public List<Map<String, Object>> versions(UUID workspace, UUID user, UUID id, int page) {
        workspaces.require(workspace, user, Workspaces.Role.DEVELOPER, false);
        if (page < 0 || page > 10_000) throw Workspaces.bad("Invalid script version page.");
        get(workspace, id);
        return db.queryForList("""
                SELECT version,CONVERT(varchar(33),created_at,126) + 'Z' AS createdAt
                FROM lua_script_versions WHERE script_id=?
                ORDER BY version DESC OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, id.toString(), page * 25);
    }

    private Map<String, Object> get(UUID workspace, UUID id) {
        return Workspaces.one(db.queryForList("""
                SELECT name,description,version FROM lua_scripts WHERE id=? AND workspace_id=? AND deleted_at IS NULL
                """, id.toString(), workspace.toString()));
    }

    private void version(UUID id, UUID user, String source, int version) {
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 65_536) throw Workspaces.bad("Lua source exceeds 65,536 bytes.");
        db.update("""
                INSERT INTO lua_script_versions(script_id,version,encrypted_source,created_by) VALUES (?,?,?,?)
                """, id.toString(), version, encryption.encrypt(bytes, context(id, version)), user.toString());
    }

    private byte[] context(UUID id, int version) {
        return ("lua-script/" + id.toString().toLowerCase(Locale.ROOT) + "/" + version)
                .getBytes(StandardCharsets.UTF_8);
    }
}
