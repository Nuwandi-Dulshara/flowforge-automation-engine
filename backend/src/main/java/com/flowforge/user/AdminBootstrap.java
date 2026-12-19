package com.flowforge.user;

import com.flowforge.auth.AuthRepository;
import java.util.Locale;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("bootstrap-admin")
public class AdminBootstrap implements ApplicationRunner {
    private final UserRepository users;
    private final AccountService accounts;
    private final AuthRepository audit;
    private final JdbcTemplate database;

    public AdminBootstrap(UserRepository users, AccountService accounts, AuthRepository audit, JdbcTemplate database) {
        this.users = users;
        this.accounts = accounts;
        this.audit = audit;
        this.database = database;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        var email = System.getenv("FLOWFORGE_BOOTSTRAP_EMAIL");
        if (email == null || email.isBlank()) throw new IllegalStateException("Set FLOWFORGE_BOOTSTRAP_EMAIL to a verified account");
        accounts.lockAdministration();
        if (accounts.activeAdmins() != 0) throw new IllegalStateException("A Super Admin already exists");
        var user = users.findForLogin(email.strip().toLowerCase(Locale.ROOT))
                .filter(candidate -> candidate.verified() && candidate.active())
                .orElseThrow(() -> new IllegalStateException("Register and verify the bootstrap account first"));
        int assigned = database.update("""
                INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE code = 'SUPER_ADMIN'
                """, user.id().toString());
        if (assigned != 1) throw new IllegalStateException("The Super Admin role is unavailable");
        audit.event(user.id(), "ADMIN_BOOTSTRAP", "SUCCESS");
    }
}
