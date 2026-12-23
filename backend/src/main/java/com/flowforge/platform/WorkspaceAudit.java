package com.flowforge.platform;

import com.flowforge.security.AccountPrincipal;
import com.flowforge.workspace.Workspaces;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/audit")
public class WorkspaceAudit {
    private final JdbcTemplate db;
    private final Workspaces workspaces;

    public WorkspaceAudit(JdbcTemplate db, Workspaces workspaces) {
        this.db = db;
        this.workspaces = workspaces;
    }

    @GetMapping
    public List<Map<String,Object>> list(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @RequestParam(defaultValue="") String query, @RequestParam(defaultValue="0") int page) {
        if (page<0 || page>10000) throw Workspaces.bad("Invalid audit page.");
        return records(account, workspace, query, page * 50, 50);
    }

    @GetMapping("/export")
    public ResponseEntity<String> export(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @RequestParam(defaultValue="") String query) {
        var csv = new StringBuilder("Timestamp,Actor,Action,Target type\r\n");
        for (var record : records(account, workspace, query, 0, 1000)) {
            csv.append(csvCell(record.get("createdAt"))).append(',')
                    .append(csvCell(record.get("actor"))).append(',')
                    .append(csvCell(record.get("action"))).append(',')
                    .append(csvCell(record.get("targetType"))).append("\r\n");
        }
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("flowforge-workspace-audit.csv").build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(csv.toString());
    }

    private List<Map<String, Object>> records(AccountPrincipal account, UUID workspace, String query, int offset, int limit) {
        var actor = account.userId().toString();
        workspaces.require(workspace, account.userId(), Workspaces.Role.ADMIN, false);
        if (query.length()>120) throw Workspaces.bad("Invalid audit filters.");
        return db.queryForList("""
                SELECT a.id,a.action,a.target_type AS targetType,u.display_name AS actor,
                    CONVERT(varchar(33),a.created_at,126) + 'Z' AS createdAt
                FROM workspace_activity a JOIN users u ON u.id=a.actor_user_id
                LEFT JOIN workflows w ON w.id=a.target_id AND w.workspace_id=a.workspace_id AND a.target_type='workflow'
                WHERE a.workspace_id=? AND (a.audience_user_id IS NULL OR a.audience_user_id=?)
                    AND (a.target_type<>'workflow' OR w.visibility='SHARED' OR w.owner_user_id=?)
                    AND (?='' OR CHARINDEX(?,a.action)>0 OR CHARINDEX(?,u.display_name)>0)
                ORDER BY a.created_at DESC,a.id DESC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY
                """, workspace.toString(), actor, actor, query, query, query, offset, limit);
    }

    private static String csvCell(Object value) {
        var text = value == null ? "" : value.toString().replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
        var stripped = text.stripLeading();
        if (!stripped.isEmpty() && "=+-@".indexOf(stripped.charAt(0)) >= 0) text = "'" + text;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
