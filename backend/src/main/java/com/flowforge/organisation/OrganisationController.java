package com.flowforge.organisation;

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
public class OrganisationController {
    private final Organisation organisation;

    public OrganisationController(Organisation organisation) {
        this.organisation = organisation;
    }

    @GetMapping("/folders")
    public List<Map<String,Object>> folders(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) {
        return organisation.folders(workspace,account.userId());
    }

    @PostMapping("/folders")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,UUID> createFolder(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @Valid @RequestBody Organisation.Folder input) {
        return Map.of("id",organisation.saveFolder(workspace,account.userId(),null,input));
    }

    @PatchMapping("/folders/{id}")
    public Map<String,UUID> updateFolder(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id, @Valid @RequestBody Organisation.Folder input) {
        return Map.of("id",organisation.saveFolder(workspace,account.userId(),id,input));
    }

    @DeleteMapping("/folders/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFolder(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        organisation.deleteFolder(workspace,account.userId(),id);
    }

    @GetMapping("/tags")
    public List<Map<String,Object>> tags(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) {
        return organisation.tags(workspace,account.userId());
    }

    @PostMapping("/tags")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,UUID> createTag(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @Valid @RequestBody Organisation.Tag input) {
        return Map.of("id",organisation.saveTag(workspace,account.userId(),null,input));
    }

    @PatchMapping("/tags/{id}")
    public Map<String,UUID> updateTag(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id, @Valid @RequestBody Organisation.Tag input) {
        return Map.of("id",organisation.saveTag(workspace,account.userId(),id,input));
    }

    @DeleteMapping("/tags/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTag(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace, @PathVariable UUID id) {
        organisation.deleteTag(workspace,account.userId(),id);
    }
}
