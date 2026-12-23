package com.flowforge.execution;

import com.flowforge.workflow.Workflows;
import com.flowforge.workspace.Workspaces;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ExecutionAnalytics {
    public record Metrics(long total, long succeeded, long failed, long cancelled, long running, long retries,
                          Double successRate, Double averageDurationMs, Double medianDurationMs,
                          Double p95DurationMs) {}
    public record Report(Metrics totals, List<Map<String, Object>> daily,
                         List<Map<String, Object>> workflows, List<Map<String, Object>> nodeFailures) {}

    private static final String FROM = """
            FROM executions e JOIN workflows w ON e.workflow_id=w.id AND e.workspace_id=w.workspace_id
            """;
    private static final String WHERE = """
            WHERE e.workspace_id=? AND e.created_at>=CAST(? AS date) AND e.created_at<DATEADD(day,1,CAST(? AS date))
            """ + Workflows.VISIBLE;
    private final JdbcTemplate db;
    private final Workspaces workspaces;

    public ExecutionAnalytics(JdbcTemplate db, Workspaces workspaces) {
        this.db = db;
        this.workspaces = workspaces;
    }

    public Metrics totals(UUID workspace, UUID user, int days, UUID workflow) {
        return report(workspace, user, days, workflow, null, null, false).totals();
    }

    public Report report(UUID workspace, UUID user, int days, UUID workflow, LocalDate from, LocalDate through,
                         boolean includeDaily) {
        workspaces.get(workspace, user);
        var range = ExecutionDates.range(days, from, through);
        var filter = WHERE + (workflow == null ? "" : " AND w.id=?\n");
        var args = new java.util.ArrayList<Object>(List.of(workspace.toString(), range.from().toString(),
                range.through().toString(), user.toString(), user.toString()));
        if (workflow != null) args.add(workflow.toString());
        var result = db.queryForMap("""
                WITH visible AS (
                    SELECT e.status,DATEDIFF_BIG(millisecond,e.started_at,e.finished_at) AS duration,
                        (SELECT COUNT_BIG(*) FROM execution_attempts a WHERE a.execution_id=e.id AND a.attempt_number>1)
                            + CASE WHEN e.retry_of_execution_id IS NULL THEN 0 ELSE 1 END AS retries
                """ + FROM + filter + """
                ), totals AS (
                    SELECT COUNT_BIG(*) AS total,COUNT_BIG(CASE WHEN status='SUCCESS' THEN 1 END) AS succeeded,
                        COUNT_BIG(CASE WHEN status IN ('FAILED','TIMED_OUT') THEN 1 END) AS failed,
                        COUNT_BIG(CASE WHEN status='CANCELLED' THEN 1 END) AS cancelled,
                        COUNT_BIG(CASE WHEN status IN ('RUNNING','PAUSE_REQUESTED','CANCEL_REQUESTED','WAITING_CHILD') THEN 1 END) AS running,
                        AVG(CONVERT(float,duration)) AS avg_duration,COALESCE(SUM(retries),0) AS retries
                    FROM visible
                ), percentiles AS (
                    SELECT TOP (1)
                        PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY duration) OVER () AS median_duration,
                        PERCENTILE_CONT(0.95) WITHIN GROUP (ORDER BY duration) OVER () AS p95_duration
                    FROM visible WHERE duration IS NOT NULL
                )
                SELECT totals.*,percentiles.median_duration,percentiles.p95_duration
                FROM totals LEFT JOIN percentiles ON 1=1
                """, args.toArray());
        var succeeded = ((Number) result.get("succeeded")).longValue();
        var failed = ((Number) result.get("failed")).longValue();
        var cancelled = ((Number) result.get("cancelled")).longValue();
        var completed = succeeded + failed + cancelled;
        var metrics = new Metrics(((Number) result.get("total")).longValue(), succeeded, failed, cancelled,
                ((Number) result.get("running")).longValue(), ((Number) result.get("retries")).longValue(),
                completed == 0 ? null : succeeded * 100.0 / completed,
                number(result.get("avg_duration")), number(result.get("median_duration")), number(result.get("p95_duration")));
        var daily = includeDaily ? db.queryForList("""
                SELECT CONVERT(varchar(10),e.created_at,23) AS date,COUNT_BIG(*) AS total,
                    COUNT_BIG(CASE WHEN e.status='SUCCESS' THEN 1 END) AS succeeded,
                    COUNT_BIG(CASE WHEN e.status IN ('FAILED','TIMED_OUT') THEN 1 END) AS failed,
                    AVG(CONVERT(float,DATEDIFF_BIG(millisecond,e.started_at,e.finished_at))) AS averageDurationMs
                """ + FROM + filter + """
                GROUP BY CONVERT(varchar(10),e.created_at,23) ORDER BY date
                """, args.toArray()) : List.<Map<String, Object>>of();
        var workflows = includeDaily ? db.queryForList("""
                SELECT TOP (10) CONVERT(varchar(36),w.id) AS workflowId,w.name,COUNT_BIG(*) AS total,
                    COUNT_BIG(CASE WHEN e.status IN ('FAILED','TIMED_OUT') THEN 1 END) AS failed
                """ + FROM + filter + """
                GROUP BY w.id,w.name ORDER BY total DESC,w.name,w.id
                """, args.toArray()) : List.<Map<String, Object>>of();
        var nodeFailures = includeDaily ? db.queryForList("""
                SELECT TOP (10) n.node_type AS nodeType,COUNT_BIG(*) AS failures
                """ + FROM + " JOIN node_executions n ON n.execution_id=e.id\n" + filter + """
                AND n.status='FAILED' GROUP BY n.node_type ORDER BY failures DESC,n.node_type
                """, args.toArray()) : List.<Map<String, Object>>of();
        return new Report(metrics, daily, workflows, nodeFailures);
    }

    private Double number(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }
}
