package com.flowforge.workspace;

import com.flowforge.auth.AuthThrottle;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import com.flowforge.security.AccountPrincipal;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/invitations")
public class InvitationController {
    private final Invitations invitations;
    private final AuthThrottle throttle;

    public InvitationController(Invitations invitations, AuthThrottle throttle) {
        this.invitations = invitations;
        this.throttle = throttle;
    }

    @PostMapping("/accept")
    public Map<String,UUID> accept(@AuthenticationPrincipal AccountPrincipal account, @Valid @RequestBody Invitations.Acceptance input, HttpServletRequest request) {
        throttle.check("workspace-invitation", request.getRemoteAddr(), account.userId().toString(), 60, 20);
        return Map.of("workspaceId",invitations.accept(account.userId(),input));
    }
}
