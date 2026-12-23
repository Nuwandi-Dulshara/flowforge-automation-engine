package com.flowforge.builder;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowforge.security.AccountPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.common.ApiFailure;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class BuilderController {
    private static final String WORKFLOW = "/workspaces/{workspace}/workflows/{id}";
    private final WorkflowDefinitions definitions;
    private final NodeCatalogue catalogue;
    private final ObjectMapper json;
    private final Validator validator;

    public BuilderController(WorkflowDefinitions definitions,NodeCatalogue catalogue,ObjectMapper json,Validator validator) {
        this.definitions = definitions;
        this.catalogue = catalogue;
        this.json = json;
        this.validator = validator;
    }

    @GetMapping("/node-types")
    public List<NodeCatalogue.Type> types() { return catalogue.types(); }

    @GetMapping("/node-types/{type}")
    public NodeCatalogue.Type type(@PathVariable String type) {
        var result = catalogue.find(type);
        if (result==null) throw com.flowforge.workspace.Workspaces.missing();
        return result;
    }

    @GetMapping(WORKFLOW + "/definition")
    public WorkflowDefinitions.Snapshot definition(@AuthenticationPrincipal AccountPrincipal account,
                                                   @PathVariable UUID workspace,@PathVariable UUID id) {
        return definitions.load(workspace,account.userId(),id);
    }

    @PutMapping(WORKFLOW + "/definition")
    public WorkflowDefinitions.Snapshot save(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace,@PathVariable UUID id,HttpServletRequest request) throws IOException {
        return definitions.save(workspace,account.userId(),id,saveBody(request),false);
    }

    @PostMapping(WORKFLOW + "/validate")
    public GraphValidation.Result validate(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace,@PathVariable UUID id,HttpServletRequest request) throws IOException {
        return definitions.validate(workspace,account.userId(),id,read(request,JsonNode.class));
    }

    @GetMapping(WORKFLOW + "/validation")
    public GraphValidation.Result savedValidation(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace,@PathVariable UUID id) {
        return definitions.savedValidation(workspace,account.userId(),id);
    }

    @GetMapping(WORKFLOW + "/export")
    public JsonNode export(@AuthenticationPrincipal AccountPrincipal account,@PathVariable UUID workspace,@PathVariable UUID id) {
        return definitions.export(workspace,account.userId(),id);
    }

    @PostMapping(WORKFLOW + "/import")
    public WorkflowDefinitions.Snapshot importGraph(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace,@PathVariable UUID id,HttpServletRequest request) throws IOException {
        return definitions.save(workspace,account.userId(),id,saveBody(request),true);
    }

    @PostMapping(WORKFLOW + "/import-new")
    @ResponseStatus(HttpStatus.CREATED)
    public WorkflowDefinitions.Imported importNew(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace,@PathVariable UUID id,HttpServletRequest request) throws IOException {
        return definitions.importNew(workspace,account.userId(),id,read(request,JsonNode.class));
    }

    private WorkflowDefinitions.Save saveBody(HttpServletRequest request) throws IOException {
        var body = read(request,WorkflowDefinitions.Save.class);
        if (body==null || !validator.validate(body).isEmpty()) {
            throw com.flowforge.workspace.Workspaces.bad("A definition and revision are required.");
        }
        return body;
    }

    private <T> T read(HttpServletRequest request,Class<T> type) throws IOException {
        int limit = 2_097_152 + 1024;
        if (request.getContentLengthLong()>limit) throw oversized();
        var bytes = request.getInputStream().readNBytes(limit+1);
        if (bytes.length>limit) throw oversized();
        try {
            return json.readerFor(type).with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(bytes);
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw com.flowforge.workspace.Workspaces.bad("The request must contain valid workflow JSON.");
        }
    }

    private ApiFailure oversized() {
        return new ApiFailure(HttpStatus.PAYLOAD_TOO_LARGE,"DEFINITION_TOO_LARGE","Workflow definitions are limited to 2 MiB.");
    }
}
