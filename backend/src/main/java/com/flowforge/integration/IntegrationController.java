package com.flowforge.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowforge.security.AccountPrincipal;
import com.flowforge.workspace.Workspaces;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/integrations")
public class IntegrationController {
    private final IntegrationConnections connections;
    private final IntegrationHttp http;
    private final Workspaces workspaces;

    IntegrationController(IntegrationConnections connections, IntegrationHttp http, Workspaces workspaces) {
        this.connections = connections;
        this.http = http;
        this.workspaces = workspaces;
    }

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "0") int page) {
        return connections.list(workspace, account.userId(), query, page);
    }

    @GetMapping("/stats")
    public Map<String, Object> stats(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) {
        return connections.stats(workspace, account.userId());
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        return connections.get(workspace, account.userId(), id);
    }

    @GetMapping("/{id}/history")
    public List<Map<String, Object>> history(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
        return connections.history(workspace, account.userId(), id, page);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestBody IntegrationConnections.Input input) {
        return connections.save(workspace, account.userId(), null, input);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestBody IntegrationConnections.Input input) {
        return connections.save(workspace, account.userId(), id, input);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @RequestParam long version) {
        connections.delete(workspace, account.userId(), id, version);
    }

    @PostMapping("/{id}/test")
    public JsonNode test(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        workspaces.require(workspace, account.userId(), Workspaces.Role.DEVELOPER, true);
        return connections.test(workspace, account.userId(), id, http);
    }

    @PostMapping("/http-test")
    public JsonNode testRequest(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @RequestBody JsonNode config, @RequestParam(defaultValue = "false") boolean confirmMutation) {
        workspaces.require(workspace, account.userId(), Workspaces.Role.DEVELOPER, true);
        if (!config.isObject()) throw Workspaces.bad("Expected an HTTP request configuration.");
        var method = config.path("method").asText();
        if (Set.of("POST", "PUT", "PATCH", "DELETE").contains(method) && !confirmMutation) {
            throw Workspaces.bad("Confirm that the test may modify data in the external service.");
        }
        return http.execute(workspace, account.userId(), config, () -> true);
    }
}
