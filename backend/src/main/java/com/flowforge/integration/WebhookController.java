package com.flowforge.integration;

import com.flowforge.common.ApiFailure;
import com.flowforge.security.AccountPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class WebhookController {
    private static final String MANAGEMENT = "/workspaces/{workspace}/webhooks";
    private static final int LIMIT = 15_360;
    private final Webhooks webhooks;

    WebhookController(Webhooks webhooks) {
        this.webhooks = webhooks;
    }

    @GetMapping(MANAGEMENT)
    public List<Map<String, Object>> list(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestParam(defaultValue = "0") int page) {
        return webhooks.list(workspace, account.userId(), page);
    }

    @PostMapping(MANAGEMENT)
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @RequestBody Webhooks.Input input) {
        return webhooks.save(workspace, account.userId(), null, input);
    }

    @PutMapping(MANAGEMENT + "/{id}")
    public Map<String, Object> update(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestBody Webhooks.Input input) {
        return webhooks.save(workspace, account.userId(), id, input);
    }

    @PostMapping(MANAGEMENT + "/{id}/rotate-key")
    public Map<String, Object> rotate(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam long version) {
        return webhooks.rotate(workspace, account.userId(), id, version);
    }

    @DeleteMapping(MANAGEMENT + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @RequestParam long version) {
        webhooks.delete(workspace, account.userId(), id, version);
    }

    @PostMapping(MANAGEMENT + "/{id}/events/{event}/replay")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> replay(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
            @PathVariable UUID id, @PathVariable String event) {
        return webhooks.replay(workspace, account.userId(), id, event);
    }

    @GetMapping(MANAGEMENT + "/{id}/events")
    public List<Map<String, Object>> history(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable UUID workspace, @PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
        return webhooks.history(workspace, account.userId(), id, page);
    }

    @RequestMapping(path = "/hooks/{key}", method = {RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH},
            consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> receive(@PathVariable String key, HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > LIMIT) throw tooLarge();
        var body = request.getInputStream().readNBytes(LIMIT + 1);
        if (body.length > LIMIT) throw tooLarge();
        var headers = new Webhooks.Headers(request.getHeader("X-Event-ID"), request.getHeader("X-FlowForge-Timestamp"),
                request.getHeader("X-FlowForge-Signature"), request.getHeader("X-FlowForge-Secret"), request.getHeader("X-API-Key"));
        return webhooks.receive(key, request.getMethod(), headers, body);
    }

    private ApiFailure tooLarge() {
        return new ApiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "WEBHOOK_SIZE", "Webhook payload exceeds 15 KiB.");
    }
}
