package com.flowforge.dashboard;

import java.util.List;
import java.util.Map;
import com.flowforge.security.AccountPrincipal;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}")
public class DashboardController {
    private final Dashboard dashboard;

    public DashboardController(Dashboard dashboard) {
        this.dashboard = dashboard;
    }

    @GetMapping("/dashboard")
    public Dashboard.Summary summary(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @RequestParam(defaultValue = "30") int days) {
        return dashboard.summary(workspace,account.userId(),days);
    }

    @GetMapping("/activity")
    public List<Map<String,Object>> activity(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @RequestParam(defaultValue = "30") int days, @RequestParam(defaultValue = "") String type) {
        return dashboard.activity(workspace,account.userId(),days,type);
    }

    @GetMapping("/dashboard/preferences")
    public Dashboard.Preferences preferences(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) throws com.fasterxml.jackson.core.JsonProcessingException {
        return dashboard.preferences(workspace,account.userId());
    }

    @PutMapping("/dashboard/preferences")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void save(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @Valid @RequestBody Dashboard.Preferences input) throws com.fasterxml.jackson.core.JsonProcessingException {
        dashboard.save(workspace,account.userId(),input);
    }
}
