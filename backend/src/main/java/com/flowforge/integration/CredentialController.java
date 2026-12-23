package com.flowforge.integration;

import com.flowforge.security.AccountPrincipal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/credentials")
public class CredentialController {
    private final IntegrationCredentials credentials;

    public CredentialController(IntegrationCredentials credentials) {
        this.credentials = credentials;
    }

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "0") int offset) {
        return credentials.list(workspace, account.userId(), query, offset);
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return credentials.get(workspace, account.userId(), id);
    }

    @GetMapping("/{id}/usage")
    public Map<String, Object> usage(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return credentials.usage(workspace, account.userId(), id);
    }

    @GetMapping("/{id}/grants")
    public List<Map<String, Object>> grants(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id) {
        return credentials.grants(workspace, account.userId(), id);
    }

    @PutMapping("/{id}/grants/{user}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void grant(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @PathVariable UUID user) {
        credentials.grant(workspace, account.userId(), id, user, true);
    }

    @DeleteMapping("/{id}/grants/{user}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @PathVariable UUID user) {
        credentials.grant(workspace, account.userId(), id, user, false);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestBody IntegrationCredentials.Input input) {
        return credentials.save(workspace, account.userId(), null, input);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestBody IntegrationCredentials.Input input) {
        return credentials.save(workspace, account.userId(), id, input);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @RequestParam long version) {
        credentials.delete(workspace, account.userId(), id, version);
    }
}
