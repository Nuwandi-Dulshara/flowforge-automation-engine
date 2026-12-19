package com.flowforge.workspace;

import java.util.List;
import java.util.Map;
import com.flowforge.security.AccountPrincipal;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces")
public class WorkspaceController {
    private final Workspaces workspaces;
    private final Invitations invitations;

    public WorkspaceController(Workspaces workspaces, Invitations invitations) {
        this.workspaces = workspaces;
        this.invitations = invitations;
    }

    @GetMapping()
    public List<Map<String,Object>> list(@AuthenticationPrincipal AccountPrincipal account) {
        return workspaces.list(account.userId());
    }

    @PostMapping()
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> create(@AuthenticationPrincipal AccountPrincipal account, @Valid @RequestBody Workspaces.Input input) {
        return workspaces.create(account.userId(),input);
    }

    @GetMapping("/{workspace}")
    public Map<String,Object> get(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) {
        return workspaces.get(workspace,account.userId());
    }

    @PatchMapping("/{workspace}")
    public Map<String,Object> update(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @Valid @RequestBody Workspaces.Input input) {
        return workspaces.update(workspace,account.userId(),input);
    }

    @PostMapping("/{workspace}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) {
        workspaces.archive(workspace,account.userId(),true);
    }

    @PostMapping("/{workspace}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restore(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) {
        workspaces.archive(workspace,account.userId(),false);
    }

    @PostMapping("/{workspace}/transfer-ownership")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void transfer(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @Valid @RequestBody Workspaces.Transfer input) {
        workspaces.transfer(workspace,account.userId(),input);
    }

    @GetMapping("/{workspace}/members")
    public List<Map<String,Object>> members(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @RequestParam(defaultValue = "") String q) {
        return workspaces.members(workspace,account.userId(),q);
    }

    @PatchMapping("/{workspace}/members/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeRole(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id, @Valid @RequestBody Workspaces.RoleInput input) {
        workspaces.member(workspace,account.userId(),id,input.role());
    }

    @DeleteMapping("/{workspace}/members/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        workspaces.member(workspace,account.userId(),id,null);
    }

    @GetMapping("/{workspace}/invitations")
    public List<Map<String,Object>> invitations(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) {
        return invitations.list(workspace,account.userId());
    }

    @PostMapping("/{workspace}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    public void invite(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @Valid @RequestBody Invitations.Invite input) {
        invitations.create(workspace,account.userId(),input);
    }

    @PostMapping("/{workspace}/invitations/{id}/resend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resend(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        invitations.resend(workspace,account.userId(),id);
    }

    @DeleteMapping("/{workspace}/invitations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        invitations.revoke(workspace,account.userId(),id);
    }
}
