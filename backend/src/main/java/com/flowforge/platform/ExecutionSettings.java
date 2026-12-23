package com.flowforge.platform;

import com.flowforge.common.ApiFailure;
import com.flowforge.workspace.Workspaces;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExecutionSettings {
    public record Settings(boolean maintenance, int workspaceQueueLimit, long revision) {}
    private final JdbcTemplate db;

    public ExecutionSettings(JdbcTemplate db) {
        this.db = db;
    }

    public Settings current() {
        return db.queryForObject("SELECT maintenance,workspace_queue_limit,revision FROM platform_execution_settings WHERE id=1",
                (row, index) -> new Settings(row.getBoolean(1), row.getInt(2), row.getLong(3)));
    }

    public void requireAdmission() {
        if (current().maintenance()) throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "MAINTENANCE_MODE",
                "New workflow executions are paused for maintenance.");
    }

    @Transactional
    public Settings update(UUID actor, Settings requested) {
        if (requested.workspaceQueueLimit()<1 || requested.workspaceQueueLimit()>1000) {
            throw Workspaces.bad("Set a workspace queue limit between 1 and 1,000.");
        }
        Workspaces.changed(db.update("""
                UPDATE platform_execution_settings SET maintenance=?,workspace_queue_limit=?,revision=revision+1,
                    updated_by=?,updated_at=SYSUTCDATETIME() WHERE id=1 AND revision=?
                """, requested.maintenance(), requested.workspaceQueueLimit(), actor.toString(), requested.revision()));
        db.update("""
                INSERT INTO platform_settings_audit(actor_id,maintenance,workspace_queue_limit,revision)
                VALUES(?,?,?,?)
                """, actor.toString(), requested.maintenance(), requested.workspaceQueueLimit(), requested.revision()+1);
        return current();
    }
}
