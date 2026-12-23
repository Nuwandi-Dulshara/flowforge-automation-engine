package com.flowforge.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowforge.security.AccountPrincipal;
import com.flowforge.workspace.Workspaces;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/transformations")
public class TransformationController {
    public record Preview(String type, JsonNode config, JsonNode input) {}

    private final ExecutionPlan plan;
    private final Workspaces workspaces;

    TransformationController(ExecutionPlan plan, Workspaces workspaces) {
        this.plan = plan;
        this.workspaces = workspaces;
    }

    @PostMapping("/preview")
    public JsonNode preview(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @RequestBody Preview preview) {
        workspaces.require(workspace, account.userId(), Workspaces.Role.DEVELOPER, true);
        return plan.previewTransformation(preview.type(), preview.config(), preview.input());
    }
}
