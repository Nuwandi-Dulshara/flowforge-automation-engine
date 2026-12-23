package com.flowforge.integration;

import com.flowforge.security.AccountPrincipal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!bootstrap-admin")
@RequestMapping("/api/v1/workspaces/{workspace}/schedules")
public class ScheduleController {
    private final IntegrationSchedules schedules;

    ScheduleController(IntegrationSchedules schedules) {
        this.schedules = schedules;
    }

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(defaultValue = "0") int page) {
        return schedules.list(workspace, account.userId(), page);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestBody IntegrationSchedules.Input input) {
        return schedules.save(workspace, account.userId(), null, input);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestBody IntegrationSchedules.Input input) {
        return schedules.save(workspace, account.userId(), id, input);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @RequestParam long version) {
        schedules.delete(workspace, account.userId(), id, version);
    }

    @PostMapping("/preview")
    public List<Instant> preview(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestBody IntegrationSchedules.Timing timing) {
        return schedules.preview(workspace, account.userId(), timing);
    }

    @GetMapping("/calendar")
    public List<IntegrationSchedules.Occurrence> calendar(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam LocalDate from, @RequestParam LocalDate through) {
        return schedules.calendar(workspace, account.userId(), from, through);
    }

    @GetMapping("/{id}/runs")
    public List<Map<String, Object>> history(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
        return schedules.history(workspace, account.userId(), id, page);
    }
}
