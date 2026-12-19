package com.flowforge.user;

import com.flowforge.auth.AuthService;
import com.flowforge.security.AccountPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminController {
    private final AccountService accounts;

    public AdminController(AccountService accounts) {
        this.accounts = accounts;
    }

    public record StatusUpdate(@NotNull Boolean active) {}

    @GetMapping
    List<AuthService.UserView> users(@RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "25") int size) {
        AccountController.pagination(page, size);
        return accounts.all(page, size);
    }

    @PatchMapping("/{id}/status")
    AuthService.UserView status(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable UUID id,
                                @Valid @RequestBody StatusUpdate patch) {
        return accounts.status(actor.userId(), id, patch.active());
    }
}
