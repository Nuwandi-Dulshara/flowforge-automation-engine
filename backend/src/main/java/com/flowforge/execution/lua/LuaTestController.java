package com.flowforge.execution.lua;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowforge.security.AccountPrincipal;
import com.flowforge.workspace.Workspaces;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/scripts")
public class LuaTestController {
    public record Script(String source, JsonNode input, JsonNode variables) {}
    private final Workspaces workspaces;
    private final IsolatedLua lua;
    private final WorkspaceLuaScripts scripts;

    public LuaTestController(Workspaces workspaces, IsolatedLua lua, WorkspaceLuaScripts scripts) {
        this.workspaces = workspaces;
        this.lua = lua;
        this.scripts = scripts;
    }

    @PostMapping("/validate")
    public JsonNode validate(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestBody Script script) {
        workspaces.require(workspace, account.userId(), Workspaces.Role.DEVELOPER, false);
        return lua.run(script.source(), null, null, true);
    }

    @PostMapping("/test")
    public JsonNode test(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestBody Script script) {
        var membership = workspaces.require(workspace, account.userId(), Workspaces.Role.DEVELOPER, false);
        if (membership.get("archivedAt") != null) throw Workspaces.conflict("This workspace is archived.");
        return lua.run(script.source(), script.input(), script.variables(), false);
    }

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "0") int page) {
        return scripts.list(workspace, account.userId(), search, page);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WorkspaceLuaScripts.Script create(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @Valid @RequestBody WorkspaceLuaScripts.Input input) {
        return scripts.create(workspace, account.userId(), input);
    }

    @GetMapping("/{id}")
    public WorkspaceLuaScripts.Script read(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam(required = false) Integer version) {
        return scripts.read(workspace, account.userId(), id, version);
    }

    @PutMapping("/{id}")
    public WorkspaceLuaScripts.Script update(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @Valid @RequestBody WorkspaceLuaScripts.Input input) {
        return scripts.update(workspace, account.userId(), id, input);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam int version) {
        scripts.delete(workspace, account.userId(), id, version);
    }

    @GetMapping("/{id}/versions")
    public List<Map<String, Object>> versions(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
        return scripts.versions(workspace, account.userId(), id, page);
    }

    @PostMapping("/{id}/validate")
    public JsonNode validateSaved(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @RequestParam(required = false) Integer version) {
        return lua.run(scripts.read(workspace, account.userId(), id, version).source(), null, null, true);
    }

    @PostMapping("/{id}/test")
    public JsonNode testSaved(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @RequestParam(required = false) Integer version, @RequestBody(required = false) Script sample) {
        var membership = workspaces.require(workspace, account.userId(), Workspaces.Role.DEVELOPER, false);
        if (membership.get("archivedAt") != null) throw Workspaces.conflict("This workspace is archived.");
        return lua.run(scripts.read(workspace, account.userId(), id, version).source(),
                sample == null ? null : sample.input(), sample == null ? null : sample.variables(), false);
    }
}
