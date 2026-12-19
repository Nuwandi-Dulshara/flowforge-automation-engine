package com.flowforge.user;

import com.flowforge.auth.AuthRepository;
import com.flowforge.auth.AuthService;
import com.flowforge.auth.AuthThrottle;
import com.flowforge.common.ApiFailure;
import com.flowforge.security.AccountPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me")
public class AccountController {
    private final AccountService accounts;
    private final AuthService auth;
    private final AuthThrottle throttle;

    public AccountController(AccountService accounts, AuthService auth, AuthThrottle throttle) {
        this.accounts = accounts;
        this.auth = auth;
        this.throttle = throttle;
    }

    public record ProfileUpdate(@NotBlank @Size(min = 2, max = 100) String displayName) {}
    public record PasswordUpdate(@NotBlank @Size(max = 256) String currentPassword,
                                 @NotBlank @Size(max = 256) String newPassword) {}
    public record Activity(String type, String outcome, LocalDateTime createdAt) {}

    @GetMapping
    AuthService.UserView profile(@AuthenticationPrincipal AccountPrincipal user) {
        return accounts.profile(user.userId());
    }

    @PatchMapping
    AuthService.UserView edit(@AuthenticationPrincipal AccountPrincipal user, @Valid @RequestBody ProfileUpdate body) {
        return accounts.rename(user.userId(), body.displayName().strip());
    }

    @PostMapping("/change-password")
    ResponseEntity<Void> password(@AuthenticationPrincipal AccountPrincipal user, @Valid @RequestBody PasswordUpdate body,
                                  HttpServletRequest request) {
        throttle.check("change-password", request.getRemoteAddr(), user.userId().toString(), 40, 8);
        auth.changePassword(user, body.currentPassword(), body.newPassword());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/sessions")
    List<AuthRepository.SessionView> sessions(@AuthenticationPrincipal AccountPrincipal user) {
        return accounts.sessions(user.userId());
    }

    @DeleteMapping("/sessions/{id}")
    ResponseEntity<Void> revoke(@AuthenticationPrincipal AccountPrincipal user, @PathVariable UUID id) {
        accounts.revoke(user.userId(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/login-history")
    List<Activity> logins(@AuthenticationPrincipal AccountPrincipal user, @RequestParam(defaultValue = "0") int page,
                          @RequestParam(defaultValue = "25") int size) {
        pagination(page, size);
        return accounts.logins(user.userId(), page, size);
    }

    @GetMapping("/security-events")
    List<Activity> events(@AuthenticationPrincipal AccountPrincipal user, @RequestParam(defaultValue = "0") int page,
                          @RequestParam(defaultValue = "25") int size) {
        pagination(page, size);
        return accounts.events(user.userId(), page, size);
    }

    static void pagination(int page, int size) {
        if (page < 0 || page > 10000 || size < 1 || size > 100) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "PAGINATION", "Use a page between 0 and 10000 and a size between 1 and 100.");
        }
    }
}
