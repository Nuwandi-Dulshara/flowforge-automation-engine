package com.flowforge.integration;

import com.flowforge.security.AccountPrincipal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}")
public class NotificationController {
    private final IntegrationNotifications notifications;
    private final EmailTemplates templates;

    NotificationController(IntegrationNotifications notifications, EmailTemplates templates) {
        this.notifications = notifications;
        this.templates = templates;
    }

    @GetMapping("/notifications")
    public List<Map<String, Object>> list(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(defaultValue = "0") int page) {
        return notifications.list(workspace, account.userId(), page);
    }

    @PutMapping("/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        notifications.read(workspace, account.userId(), id);
    }

    @GetMapping("/notifications/preferences")
    public IntegrationNotifications.Preferences preferences(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) {
        return notifications.preferences(workspace, account.userId());
    }

    @PutMapping("/notifications/preferences")
    public IntegrationNotifications.Preferences preferences(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestBody IntegrationNotifications.Preferences preferences) {
        return notifications.preferences(workspace, account.userId(), preferences);
    }

    @GetMapping("/email-deliveries")
    public List<Map<String, Object>> deliveries(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(defaultValue = "0") int page) {
        return notifications.deliveries(workspace, account.userId(), page);
    }

    @GetMapping("/email-templates")
    public List<Map<String, Object>> templates(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(defaultValue = "0") int page) {
        return templates.list(workspace, account.userId(), page);
    }

    @PostMapping("/email-templates")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createTemplate(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestBody EmailTemplates.Input input) {
        return templates.save(workspace, account.userId(), null, input);
    }

    @PutMapping("/email-templates/{id}")
    public Map<String, Object> updateTemplate(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestBody EmailTemplates.Input input) {
        return templates.save(workspace, account.userId(), id, input);
    }

    @DeleteMapping("/email-templates/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTemplate(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @RequestParam long version) {
        templates.delete(workspace, account.userId(), id, version);
    }
}
