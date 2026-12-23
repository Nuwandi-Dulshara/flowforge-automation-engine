package com.flowforge.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowforge.security.AccountPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}")
public class ExecutionController {
    public record RunRequest(JsonNode input) {}
    private final Executions executions;
    private final ExecutionEvents events;
    private final ExecutionAnalytics analytics;

    public ExecutionController(Executions executions, ExecutionEvents events, ExecutionAnalytics analytics) {
        this.executions = executions;
        this.events = events;
        this.analytics = analytics;
    }

    @PostMapping("/workflows/{workflow}/execute")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> execute(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID workflow,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) RunRequest request) {
        return executions.enqueue(workspace, account.userId(), workflow, key, request == null ? null : request.input());
    }

    @GetMapping("/executions")
    public List<Map<String, Object>> history(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(required = false) UUID workflowId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "") String status,
            @RequestParam(required = false) Integer days,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through) {
        if (workflowId != null && status.isBlank() && days == null && from == null && through == null) {
            return executions.history(workspace, account.userId(), workflowId, page);
        }
        return executions.history(workspace, account.userId(), workflowId, page, status, days == null ? 30 : days,
                from, through);
    }

    @GetMapping("/executions/{id}")
    public Map<String, Object> detail(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return executions.detail(workspace, account.userId(), id);
    }

    @GetMapping("/executions/{id}/children")
    public List<Map<String, Object>> children(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return executions.children(workspace, account.userId(), id);
    }

    @GetMapping("/executions/{id}/attempts")
    public List<Map<String, Object>> attempts(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
        return executions.attempts(workspace, account.userId(), id, page);
    }

    @GetMapping("/executions/{id}/logs")
    public ResponseEntity<List<Map<String, Object>>> logs(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(executions.logs(workspace, account.userId(), id, page));
    }

    @GetMapping("/executions/{id}/export")
    public ResponseEntity<Map<String, Object>> summaryExport(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=flowforge-execution.json")
                .header("Cache-Control", "no-store").body(executions.exportSummary(workspace, account.userId(), id));
    }

    @GetMapping("/executions/analytics")
    public ExecutionAnalytics.Report analytics(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) UUID workflowId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through) {
        return analytics.report(workspace, account.userId(), days, workflowId, from, through, true);
    }

    @GetMapping(value = "/executions/export", produces = "text/csv")
    public ResponseEntity<String> export(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam UUID workflowId,
            @RequestParam(defaultValue = "0") int page) {
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=flowforge-executions.csv")
                .header("Cache-Control", "no-store").contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .body(executions.exportHistory(workspace, account.userId(), workflowId, page));
    }

    @GetMapping("/executions/{id}/nodes")
    public List<Map<String, Object>> nodes(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return executions.nodes(workspace, account.userId(), id);
    }

    @GetMapping("/executions/{id}/snapshot")
    public JsonNode snapshot(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return executions.snapshot(workspace, account.userId(), id);
    }

    @GetMapping("/executions/{id}/preview")
    public ResponseEntity<ExecutionPreview.Preview> preview(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam String field,
            @RequestParam(required = false) Integer step) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(executions.preview(workspace, account.userId(), id, field, step));
    }

    @PostMapping("/executions/{id}/cancel")
    public Map<String, Object> cancel(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return executions.control(workspace, account.userId(), id, ExecutionStatus.Command.CANCEL);
    }

    @PostMapping("/executions/{id}/pause")
    public Map<String, Object> pause(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return executions.control(workspace, account.userId(), id, ExecutionStatus.Command.PAUSE);
    }

    @PostMapping("/executions/{id}/resume")
    public Map<String, Object> resume(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return executions.control(workspace, account.userId(), id, ExecutionStatus.Command.RESUME);
    }

    @GetMapping(value = "/executions/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastId, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache, no-store");
        response.setHeader("X-Accel-Buffering", "no");
        return events.stream(id, lastId, () -> executions.detail(workspace, account.userId(), id));
    }

    @PostMapping("/executions/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> retry(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return executions.retry(workspace, account.userId(), id);
    }

    @GetMapping("/dead-letters")
    public List<Map<String, Object>> deadLetters(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(defaultValue = "0") int page,
            @RequestParam(required = false) UUID workflowId, @RequestParam(defaultValue = "") String category,
            @RequestParam(defaultValue = "") String search) {
        return executions.deadLetters(workspace, account.userId(), page, workflowId, category, search);
    }

    @GetMapping("/dead-letters/{id}")
    public Map<String, Object> deadLetter(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return executions.deadLetter(workspace, account.userId(), id);
    }

    @PostMapping("/dead-letters/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> retryDeadLetter(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return executions.retryDeadLetter(workspace, account.userId(), id);
    }

    @PostMapping("/dead-letters/{id}/resolve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resolve(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        executions.resolveDeadLetter(workspace, account.userId(), id);
    }
}
