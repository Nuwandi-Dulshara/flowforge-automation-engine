package com.flowforge.integration;

import com.flowforge.workflow.Workflows;
import com.flowforge.workspace.Workspaces;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IntegrationNotifications {
    public record Preferences(boolean success, boolean failure) {}
    private final JdbcTemplate db;
    private final Workspaces workspaces;

    IntegrationNotifications(JdbcTemplate db, Workspaces workspaces) {
        this.db = db;
        this.workspaces = workspaces;
    }

    public void executionFinished(String execution, String state) {
        if (!java.util.Set.of("SUCCESS", "FAILED", "TIMED_OUT").contains(state)) return;
        db.update("""
                INSERT INTO integration_notifications(execution_id,workspace_id,user_id,status)
                SELECT e.id,e.workspace_id,e.triggered_by,e.status
                FROM executions e LEFT JOIN integration_notification_preferences p
                    ON p.workspace_id=e.workspace_id AND p.user_id=e.triggered_by
                WHERE e.id=? AND e.parent_execution_id IS NULL
                    AND ((e.status='SUCCESS' AND COALESCE(p.notify_success,0)=1)
                      OR (e.status IN ('FAILED','TIMED_OUT') AND COALESCE(p.notify_failure,1)=1))
                """, execution);
    }

    public List<Map<String, Object>> list(UUID workspace, UUID user, int page) {
        workspaces.get(workspace, user);
        return db.queryForList("""
                SELECT n.execution_id AS executionId,w.id AS workflowId,w.name AS workflowName,n.status,
                    CONVERT(varchar(33),n.created_at,126) + 'Z' AS createdAt,
                    CONVERT(varchar(33),n.read_at,126) + 'Z' AS readAt
                FROM integration_notifications n JOIN executions e ON e.id=n.execution_id
                    JOIN workflows w ON w.id=e.workflow_id AND w.workspace_id=n.workspace_id
                WHERE n.workspace_id=? AND n.user_id=? AND w.deleted_at IS NULL
                """ + Workflows.VISIBLE + """
                ORDER BY n.created_at DESC,n.execution_id OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, workspace.toString(), user.toString(), user.toString(), user.toString(), offset(page));
    }

    public List<Map<String, Object>> deliveries(UUID workspace, UUID user, int page) {
        workspaces.require(workspace, user, Workspaces.Role.OPERATOR, false);
        return db.queryForList("""
                SELECT e.id AS executionId,w.id AS workflowId,w.name AS workflowName,n.node_name AS nodeName,
                    n.status,CONVERT(varchar(33),n.finished_at,126) + 'Z' AS finishedAt
                FROM node_executions n JOIN executions e ON e.id=n.execution_id
                    JOIN workflows w ON w.id=e.workflow_id AND w.workspace_id=e.workspace_id
                WHERE e.workspace_id=? AND w.deleted_at IS NULL AND n.node_type='SEND_EMAIL' AND n.status<>'SKIPPED'
                """ + Workflows.VISIBLE + """
                ORDER BY n.finished_at DESC,e.id,n.step_index OFFSET ? ROWS FETCH NEXT 25 ROWS ONLY
                """, workspace.toString(), user.toString(), user.toString(), offset(page));
    }

    @Transactional
    public void read(UUID workspace, UUID user, UUID execution) {
        workspaces.get(workspace, user);
        db.update("""
                UPDATE integration_notifications SET read_at=COALESCE(read_at,SYSUTCDATETIME())
                WHERE workspace_id=? AND user_id=? AND execution_id=?
                """, workspace.toString(), user.toString(), execution.toString());
    }

    public Preferences preferences(UUID workspace, UUID user) {
        workspaces.get(workspace, user);
        return db.query("""
                SELECT notify_success,notify_failure FROM integration_notification_preferences WHERE workspace_id=? AND user_id=?
                """, (row, index) -> new Preferences(row.getBoolean(1), row.getBoolean(2)), workspace.toString(), user.toString())
                .stream().findFirst().orElse(new Preferences(false, true));
    }

    @Transactional
    public Preferences preferences(UUID workspace, UUID user, Preferences preferences) {
        workspaces.lock(workspace);
        workspaces.get(workspace, user);
        if (db.update("""
                UPDATE integration_notification_preferences SET notify_success=?,notify_failure=?
                WHERE workspace_id=? AND user_id=?
                """, preferences.success(), preferences.failure(), workspace.toString(), user.toString()) == 0) {
            db.update("INSERT INTO integration_notification_preferences VALUES (?,?,?,?)",
                    workspace.toString(), user.toString(), preferences.success(), preferences.failure());
        }
        return preferences;
    }

    private int offset(int page) {
        if (page < 0 || page > 10_000) throw Workspaces.bad("Invalid notification page.");
        return page * 25;
    }
}
