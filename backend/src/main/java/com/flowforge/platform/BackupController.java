package com.flowforge.platform;

import com.flowforge.security.AccountPrincipal;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!bootstrap-admin")
@RequestMapping("/api/v1/admin/platform/backups")
public class BackupController {
    private final DatabaseBackups backups;

    public BackupController(DatabaseBackups backups) {
        this.backups = backups;
    }

    @GetMapping
    public Map<String,Object> history() {
        return backups.history();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String,UUID> request(@AuthenticationPrincipal AccountPrincipal account) {
        return Map.of("id", backups.request(account.userId()));
    }
}
