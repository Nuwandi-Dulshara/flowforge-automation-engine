package com.flowforge.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class SecurityRetention {
    private final JdbcTemplate database;

    public SecurityRetention(JdbcTemplate database) {
        this.database = database;
    }

    @Scheduled(cron = "${FLOWFORGE_RETENTION_CRON:0 23 3 * * *}", zone = "UTC")
    @Transactional
    public void purgeExpiredSecurityRows() {
        database.update("DELETE TOP (5000) FROM login_history WHERE created_at < DATEADD(day, -90, SYSUTCDATETIME())");
        database.update("DELETE TOP (5000) FROM security_events WHERE created_at < DATEADD(day, -90, SYSUTCDATETIME())");
        database.update("DELETE TOP (5000) FROM email_verification_tokens WHERE expires_at < SYSUTCDATETIME()");
        database.update("DELETE TOP (5000) FROM password_reset_tokens WHERE expires_at < SYSUTCDATETIME()");
        database.update("DELETE TOP (5000) FROM mfa_login_challenges WHERE expires_at < SYSUTCDATETIME()");
        database.update("DELETE TOP (5000) FROM mfa_credentials WHERE enabled_at IS NULL AND enrollment_expires_at < SYSUTCDATETIME()");
        database.update("""
                UPDATE TOP (5000) refresh_tokens SET replaced_by_id = NULL
                WHERE expires_at < DATEADD(day, -1, SYSUTCDATETIME()) AND replaced_by_id IS NOT NULL
                """);
        database.update("""
                DELETE TOP (5000) FROM refresh_tokens
                WHERE expires_at < DATEADD(day, -1, SYSUTCDATETIME())
                AND NOT EXISTS (SELECT 1 FROM refresh_tokens parent WHERE parent.replaced_by_id = refresh_tokens.id)
                """);
    }
}
