package com.flowforge.workspace;

import com.flowforge.common.ApiFailure;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class Workspaces {
    public enum Role { ADMIN, DEVELOPER, OPERATOR, VIEWER }

    public record Input(@NotBlank @Size(max = 120) String name,
                        @Size(max = 2000) String description, String accentColour, Long version) {}

    public record RoleInput(@NotNull Role role) {}

    public record Transfer(@NotNull UUID userId, @NotNull Boolean confirmed) {}

    private static final String SUMMARY = """
            SELECT w.id, w.name, w.description, w.owner_user_id AS ownerId, w.accent_colour AS accentColour,
                   w.archived_at AS archivedAt, w.version, m.role, CAST(CASE WHEN w.logo_png IS NULL THEN 0 ELSE 1 END AS bit) AS hasLogo
            FROM workspaces w JOIN workspace_members m ON m.workspace_id = w.id
            """;

    private final JdbcTemplate db;

    public Workspaces(JdbcTemplate db) {
        this.db = db;
    }

    public List<Map<String, Object>> list(UUID user) {
        return db.queryForList(SUMMARY + "WHERE m.user_id = ? ORDER BY w.name, w.id", user.toString());
    }

    public Map<String, Object> get(UUID workspace, UUID user) {
        return one(db.queryForList(SUMMARY + "WHERE w.id = ? AND m.user_id = ?",
                workspace.toString(), user.toString()));
    }

    public Map<String, Object> create(UUID user, Input input) {
        var id = UUID.randomUUID();
        db.update("INSERT INTO workspaces(id,name,description,owner_user_id,accent_colour) VALUES (?,?,?,?,?)",
                id.toString(), input.name().strip(), description(input), user.toString(), colour(input.accentColour()));
        db.update("INSERT INTO workspace_members(workspace_id,user_id,role) VALUES (?,?,'ADMIN')",
                id.toString(), user.toString());
        activity(id, user, "WORKSPACE_CREATED", "workspace", id, null);
        return get(id, user);
    }

    public Map<String, Object> update(UUID workspace, UUID user, Input input) {
        require(workspace, user, Role.ADMIN, true);
        changed(db.update("""
                UPDATE workspaces SET name=?, description=?, accent_colour=?, updated_at=SYSUTCDATETIME(),
                    version=version+1 WHERE id=? AND version=?
                """, input.name().strip(), description(input), colour(input.accentColour()), workspace.toString(),
                version(input.version())));
        activity(workspace, user, "WORKSPACE_UPDATED", "workspace", workspace, null);
        return get(workspace, user);
    }

    public void archive(UUID workspace, UUID user, boolean archived) {
        lock(workspace);
        require(workspace, user, Role.ADMIN, false);
        if (db.update("UPDATE workspaces SET archived_at=" + (archived ? "SYSUTCDATETIME()" : "NULL")
                + ", updated_at=SYSUTCDATETIME(), version=version+1 WHERE id=? AND archived_at IS "
                + (archived ? "NULL" : "NOT NULL"), workspace.toString()) > 0) {
            activity(workspace, user, archived ? "WORKSPACE_ARCHIVED" : "WORKSPACE_RESTORED",
                    "workspace", workspace, null);
        }
    }

    public List<Map<String, Object>> members(UUID workspace, UUID user, String query) {
        get(workspace, user);
        return db.queryForList("""
                SELECT u.id, u.display_name AS displayName, u.email, m.role, m.joined_at AS joinedAt
                FROM workspace_members m JOIN users u ON u.id=m.user_id
                WHERE m.workspace_id=? AND (CHARINDEX(?,u.display_name)>0 OR CHARINDEX(?,u.email)>0)
                ORDER BY u.display_name,u.id
                """, workspace.toString(), query, query);
    }

    public void transfer(UUID workspace, UUID user, Transfer transfer) {
        var membership = require(workspace, user, Role.ADMIN, true);
        if (!user.toString().equalsIgnoreCase(membership.get("ownerId").toString())) {
            throw denied();
        }
        if (!transfer.confirmed() || user.equals(transfer.userId())) {
            throw bad("Confirm a different member as the new owner.");
        }
        one(db.queryForList("""
                SELECT u.id FROM workspace_members m JOIN users u ON u.id=m.user_id
                WHERE m.workspace_id=? AND m.user_id=? AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
                """, workspace.toString(), transfer.userId().toString()));
        db.update("UPDATE workspace_members SET role='ADMIN', updated_at=SYSUTCDATETIME() WHERE workspace_id=? AND user_id=?",
                workspace.toString(), transfer.userId().toString());
        db.update("UPDATE workspaces SET owner_user_id=?,updated_at=SYSUTCDATETIME(),version=version+1 WHERE id=?",
                transfer.userId().toString(), workspace.toString());
        activity(workspace, user, "OWNERSHIP_TRANSFERRED", "member", transfer.userId(), null);
    }

    public void member(UUID workspace, UUID user, UUID target, Role role) {
        var membership = require(workspace, user, Role.ADMIN, true);
        if (target.toString().equalsIgnoreCase(membership.get("ownerId").toString())) {
            throw conflict("Transfer ownership before changing the owner's membership.");
        }
        if (role == null) {
            db.update("DELETE FROM workflow_collaborators WHERE workspace_id=? AND user_id=?",
                    workspace.toString(),target.toString());
        }
        int affected = role == null
                ? db.update("DELETE FROM workspace_members WHERE workspace_id=? AND user_id=?",
                        workspace.toString(), target.toString())
                : db.update("UPDATE workspace_members SET role=?,updated_at=SYSUTCDATETIME() WHERE workspace_id=? AND user_id=?",
                        role.name(), workspace.toString(), target.toString());
        if (role == null || role == Role.VIEWER) {
            db.update("DELETE FROM integration_credential_grants WHERE workspace_id=? AND user_id=?",
                    workspace.toString(), target.toString());
        }
        if (affected == 0) throw missing();
        activity(workspace, user, role == null ? "MEMBER_REMOVED" : "MEMBER_ROLE_CHANGED", "member", target, null);
    }

    public Map<String, Object> require(UUID workspace, UUID user, Role minimum, boolean write) {
        if (write) lock(workspace);
        var membership = get(workspace, user);
        var role = Role.valueOf(membership.get("role").toString());
        if (role.ordinal() > minimum.ordinal()) throw denied();
        if (write && membership.get("archivedAt") != null) throw conflict("This workspace is archived.");
        return membership;
    }

    public void lock(UUID workspace) {
        one(db.queryForList("SELECT id FROM workspaces WITH (UPDLOCK,HOLDLOCK) WHERE id=?", workspace.toString()));
    }

    public void activity(UUID workspace, UUID actor, String action, String type, UUID target, UUID audience) {
        db.update("""
                INSERT INTO workspace_activity(id,workspace_id,actor_user_id,action,target_type,target_id,audience_user_id)
                VALUES (?,?,?,?,?,?,?)
                """, UUID.randomUUID().toString(), workspace.toString(), actor.toString(), action, type,
                target.toString(), audience == null ? null : audience.toString());
    }

    public static Map<String, Object> one(List<Map<String, Object>> rows) {
        if (rows.isEmpty()) throw missing();
        return rows.getFirst();
    }

    public static void changed(int count) {
        if (count == 0) throw new ApiFailure(HttpStatus.CONFLICT, "STALE_VERSION", "This record changed. Reload it before trying again.");
    }

    public static long version(Long version) {
        if (version == null || version < 0) throw bad("An existing record version is required.");
        return version;
    }

    public static String colour(String colour) {
        if (colour == null) return "#7C3AED";
        if (!colour.matches("#[0-9a-fA-F]{6}")) throw bad("Choose a valid hex colour.");
        return colour;
    }

    public static ApiFailure bad(String message) { return new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_INPUT", message); }
    public static ApiFailure conflict(String message) { return new ApiFailure(HttpStatus.CONFLICT, "CONFLICT", message); }
    public static ApiFailure denied() { return new ApiFailure(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied."); }
    public static ApiFailure missing() { return new ApiFailure(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found."); }

    private static String description(Input input) {
        return input.description() == null ? "" : input.description().strip();
    }

    public static int unique(java.util.function.IntSupplier update, String message) {
        try {
            return update.getAsInt();
        } catch (DuplicateKeyException failure) {
            throw conflict(message);
        }
    }
}
