package com.flowforge.dashboard;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.execution.ExecutionAnalytics;
import com.flowforge.workspace.Workspaces;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.flowforge.workspace.Workspaces.*;

@Service
@Transactional
public class Dashboard {
    private static final Set<String> WIDGETS = Set.of("inventory","activity","health","executions","schedules");
    public record Preferences(@NotNull @Size(max=5) List<@NotNull String> widgets, @Size(max=80) String timeZone) {}
    public record Summary(Map<String,Object> workflows, List<Map<String,Object>> activity,
                          ExecutionAnalytics.Metrics executions, List<Map<String,Object>> schedules, Map<String,String> health) {}

    private final JdbcTemplate db;
    private final Workspaces workspaces;
    private final ObjectMapper json;
    private final ExecutionAnalytics analytics;

    public Dashboard(JdbcTemplate db,Workspaces workspaces,ObjectMapper json,ExecutionAnalytics analytics) {
        this.db=db;
        this.workspaces=workspaces;
        this.json=json;
        this.analytics=analytics;
    }

    public Summary summary(UUID workspace,UUID user,int days) {
        workspaces.get(workspace,user);
        var counts = db.queryForMap("""
                SELECT COUNT(*) AS total,
                    COUNT(CASE WHEN active=1 THEN 1 END) AS active,
                    COUNT(CASE WHEN active=0 THEN 1 END) AS inactive,
                    COUNT(CASE WHEN lifecycle_status='DRAFT' THEN 1 END) AS draft,
                    COUNT(CASE WHEN lifecycle_status='PUBLISHED' THEN 1 END) AS published
                FROM workflows w WHERE w.workspace_id=? AND w.deleted_at IS NULL
                """ + com.flowforge.workflow.Workflows.VISIBLE,workspace.toString(),user.toString(),user.toString());
        var upcoming = db.queryForList("""
                SELECT TOP (5) s.id,s.name,w.id AS workflowId,w.name AS workflowName,
                    CONVERT(varchar(33),s.next_run_at,126) + 'Z' AS nextRunAt,s.time_zone AS timeZone
                FROM integration_schedules s JOIN workflows w ON w.id=s.workflow_id AND w.workspace_id=s.workspace_id
                WHERE s.workspace_id=? AND s.enabled=1 AND s.next_run_at IS NOT NULL AND w.deleted_at IS NULL
                """ + com.flowforge.workflow.Workflows.VISIBLE + " ORDER BY s.next_run_at,s.id",
                workspace.toString(), user.toString(), user.toString());
        return new Summary(counts,activity(workspace,user,days,""),analytics.totals(workspace,user,days,null),upcoming,
                Map.of("api","UP","database","UP"));
    }

    public List<Map<String,Object>> activity(UUID workspace,UUID user,int days,String type) {
        workspaces.get(workspace,user);
        if (!Set.of("","workspace","member","invitation","workflow","folder","tag").contains(type)) throw bad("Unknown activity type.");
        if (days<1 || days>365) throw bad("Select a date range from 1 to 365 days.");
        return db.queryForList("""
                SELECT TOP (50) a.id,a.action,a.target_type AS targetType,CONVERT(varchar(33),a.created_at,126) AS createdAt,u.display_name AS actor,target.display_name AS subject
                FROM workspace_activity a JOIN users u ON u.id=a.actor_user_id
                LEFT JOIN users target ON a.target_type='member' AND target.id=a.target_id
                LEFT JOIN workflows w ON w.workspace_id=a.workspace_id AND w.id=a.target_id AND a.target_type='workflow'
                WHERE a.workspace_id=? AND a.created_at>=DATEADD(day,?,SYSUTCDATETIME()) AND (?='' OR a.target_type=?)
                    AND (a.audience_user_id IS NULL OR a.audience_user_id=?)
                    AND (a.target_type<>'workflow' OR w.visibility='SHARED' OR w.owner_user_id=?)
                ORDER BY a.created_at DESC,a.id DESC
                """,workspace.toString(),-days,type,type,user.toString(),user.toString());
    }

    public Preferences preferences(UUID workspace,UUID user) throws JsonProcessingException {
        workspaces.get(workspace,user);
        var rows = db.queryForList("SELECT preferences_json FROM dashboard_preferences WHERE workspace_id=? AND user_id=?",
                String.class,workspace.toString(),user.toString());
        return rows.isEmpty() ? new Preferences(List.of("inventory","activity","health","executions","schedules"),null)
                : json.readValue(rows.getFirst(),Preferences.class);
    }

    public void save(UUID workspace,UUID user,Preferences input) throws JsonProcessingException {
        workspaces.require(workspace,user,Role.VIEWER,true);
        var widgets = new HashSet<>(input.widgets());
        if (!WIDGETS.containsAll(widgets) || widgets.size()!=input.widgets().size()) throw bad("Invalid dashboard widgets.");
        if (input.timeZone()!=null && !java.time.ZoneId.getAvailableZoneIds().contains(input.timeZone())) {
            throw bad("Choose a supported time zone.");
        }
        var value = json.writeValueAsString(input);
        if (db.update("""
                UPDATE dashboard_preferences SET preferences_json=?,updated_at=SYSUTCDATETIME()
                WHERE workspace_id=? AND user_id=?
                """,value,workspace.toString(),user.toString())==0) {
            db.update("INSERT INTO dashboard_preferences(workspace_id,user_id,preferences_json) VALUES (?,?,?)",
                    workspace.toString(),user.toString(),value);
        }
    }
}
