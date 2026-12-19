package com.flowforge.auth;

import com.flowforge.security.AccountPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me/mfa")
public class MfaController {
    private final MfaService service;
    private final AuthThrottle throttle;

    public MfaController(MfaService service, AuthThrottle throttle) {
        this.service = service;
        this.throttle = throttle;
    }

    public record Password(@NotBlank @Size(max = 256) String currentPassword) {}
    public record Code(@NotBlank @Size(max = 32) String code) {}
    public record Proof(@NotBlank @Size(max = 256) String currentPassword, @NotBlank @Size(max = 32) String code) {}
    public record Recovery(List<String> recoveryCodes) {}

    @GetMapping
    Map<String, Boolean> state(@AuthenticationPrincipal AccountPrincipal user) {
        return Map.of("enabled", service.enabled(user.userId()));
    }

    @PostMapping("/setup")
    ResponseEntity<MfaService.Enrollment> setup(@AuthenticationPrincipal AccountPrincipal user,
                                                @Valid @RequestBody Password body, HttpServletRequest request) {
        check("setup", user, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.setup(user.userId(), body.currentPassword()));
    }

    @PostMapping("/confirm")
    ResponseEntity<Recovery> confirm(@AuthenticationPrincipal AccountPrincipal user,
                                     @Valid @RequestBody Code body, HttpServletRequest request) {
        check("confirm", user, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Recovery(service.confirm(user.userId(), body.code())));
    }

    @PostMapping("/disable")
    ResponseEntity<Void> disable(@AuthenticationPrincipal AccountPrincipal user,
                                 @Valid @RequestBody Proof body, HttpServletRequest request) {
        check("disable", user, request);
        service.disable(user.userId(), body.currentPassword(), body.code());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/recovery-codes")
    ResponseEntity<Recovery> regenerate(@AuthenticationPrincipal AccountPrincipal user,
                                        @Valid @RequestBody Proof body, HttpServletRequest request) {
        check("recovery", user, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Recovery(service.regenerate(user.userId(), body.currentPassword(), body.code())));
    }

    private void check(String action, AccountPrincipal user, HttpServletRequest request) {
        throttle.check("mfa-" + action, request.getRemoteAddr(), user.userId().toString(), 60, 10);
    }
}
