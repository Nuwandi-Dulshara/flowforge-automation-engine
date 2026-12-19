package com.flowforge.workflow;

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
public class WorkflowController {
    private final Workflows workflows;

    public WorkflowController(Workflows workflows) {
        this.workflows = workflows;
    }

    @GetMapping("/workflows")
    public Workflows.Page workflows(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @RequestParam(defaultValue = "") String q, @RequestParam(required = false) Workflows.Status status, @RequestParam(required = false) Boolean active, @RequestParam(required = false) UUID folderId, @RequestParam(required = false) List<UUID> tagIds, @RequestParam(required = false) UUID ownerId, @RequestParam(required = false) String category, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size, @RequestParam(defaultValue = "updated") String sort, @RequestParam(defaultValue = "false") boolean deleted) {
        return workflows.list(workspace,account.userId(),q,status,active,folderId,tagIds,ownerId,category,deleted,false,page,size,sort);
    }

    @GetMapping("/favourites")
    public Workflows.Page favourites(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @RequestParam(defaultValue = "") String q, @RequestParam(required = false) Workflows.Status status, @RequestParam(required = false) Boolean active, @RequestParam(required = false) UUID folderId, @RequestParam(required = false) List<UUID> tagIds, @RequestParam(required = false) UUID ownerId, @RequestParam(required = false) String category, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size, @RequestParam(defaultValue = "updated") String sort) {
        return workflows.list(workspace,account.userId(),q,status,active,folderId,tagIds,ownerId,category,false,true,page,size,sort);
    }

    @PostMapping("/workflows")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> create(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @Valid @RequestBody Workflows.Input input) {
        return workflows.create(workspace,account.userId(),input);
    }

    @GetMapping("/workflows/{id}")
    public Map<String,Object> get(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        return workflows.get(workspace,account.userId(),id);
    }

    @PatchMapping("/workflows/{id}")
    public Map<String,Object> update(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id, @Valid @RequestBody Workflows.Input input) {
        return workflows.update(workspace,account.userId(),id,input);
    }

    @PostMapping("/workflows/{id}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> duplicate(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        return workflows.duplicate(workspace,account.userId(),id);
    }

    @DeleteMapping("/workflows/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam long version) {
        workflows.lifecycle(workspace,account.userId(),id,"delete",version);
    }

    @PostMapping("/workflows/{id}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restore(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam long version) {
        workflows.lifecycle(workspace,account.userId(),id,"restore",version);
    }

    @PostMapping("/workflows/{id}/publish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void publish(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam(defaultValue = "0") long version) {
        workflows.lifecycle(workspace,account.userId(),id,"publish",version);
    }

    @PostMapping("/workflows/{id}/activate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void activate(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam(defaultValue = "0") long version) {
        workflows.lifecycle(workspace,account.userId(),id,"activate",version);
    }

    @PostMapping("/workflows/{id}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivate(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam long version) {
        workflows.lifecycle(workspace,account.userId(),id,"deactivate",version);
    }

    @PutMapping("/workflows/{id}/tags")
    public Map<String,Object> tags(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id, @Valid @RequestBody Workflows.TagInput input) {
        return workflows.tags(workspace,account.userId(),id,input);
    }

    @PutMapping("/favourites/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void favourite(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        workflows.favourite(workspace,account.userId(),id,true);
    }

    @DeleteMapping("/favourites/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfavourite(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        workflows.favourite(workspace,account.userId(),id,false);
    }

    @GetMapping("/workflows/{id}/collaborators")
    public List<Map<String,Object>> collaborators(@AuthenticationPrincipal AccountPrincipal account,
                                                   @PathVariable UUID workspace,@PathVariable UUID id) {
        return workflows.collaborators(workspace,account.userId(),id);
    }

    @PutMapping("/workflows/{id}/collaborators/{user}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void grant(@AuthenticationPrincipal AccountPrincipal account,@PathVariable UUID workspace,
                      @PathVariable UUID id,@PathVariable UUID user) {
        workflows.collaborator(workspace,account.userId(),id,user,true);
    }

    @DeleteMapping("/workflows/{id}/collaborators/{user}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal AccountPrincipal account,@PathVariable UUID workspace,
                       @PathVariable UUID id,@PathVariable UUID user) {
        workflows.collaborator(workspace,account.userId(),id,user,false);
    }
}
