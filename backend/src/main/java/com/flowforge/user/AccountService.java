package com.flowforge.user;

import com.flowforge.auth.AuthRepository;
import com.flowforge.auth.AuthService;
import com.flowforge.auth.MfaService;
import com.flowforge.common.ApiFailure;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
    private final AuthService auth;
    private final AuthRepository sessions;
    private final JdbcTemplate database;
    private final UserRepository users;
    private final MfaService mfa;

    public AccountService(AuthService auth, AuthRepository sessions, JdbcTemplate database, UserRepository users, MfaService mfa) {
        this.auth = auth;
        this.sessions = sessions;
        this.database = database;
        this.users = users;
        this.mfa = mfa;
    }

    @Transactional(readOnly = true)
    public AuthService.UserView profile(UUID id) {
        return auth.view(auth.requireUser(id, false));
    }

    @Transactional
    public AuthService.UserView rename(UUID id, String name) {
        if (name.length() < 2) throw new ApiFailure(HttpStatus.BAD_REQUEST, "DISPLAY_NAME", "Enter at least two characters.");
        var user = auth.requireUser(id, true);
        user.rename(name);
        return auth.view(user);
    }

    public List<AuthRepository.SessionView> sessions(UUID id) {
        return sessions.sessions(id);
    }

    @Transactional
    public void revoke(UUID user, UUID session) {
        auth.requireUser(user, true);
        if (sessions.revoke(user, session) == 0) {
            throw new ApiFailure(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "This session could not be found.");
        }
        sessions.event(user, "SESSION_REVOKED", "SUCCESS");
    }

    public List<AccountController.Activity> logins(UUID user, int page, int size) {
        return database.query("""
                SELECT 'LOGIN', outcome, created_at FROM login_history WHERE user_id = ?
                ORDER BY created_at DESC, id OFFSET ? ROWS FETCH NEXT ? ROWS ONLY
                """, (row, index) -> new AccountController.Activity(row.getString(1), row.getString(2),
                row.getObject(3, LocalDateTime.class)), user.toString(), page * size, size);
    }

    public List<AccountController.Activity> events(UUID user, int page, int size) {
        return database.query("""
                SELECT event_type, outcome, created_at FROM security_events WHERE user_id = ?
                ORDER BY created_at DESC, id OFFSET ? ROWS FETCH NEXT ? ROWS ONLY
                """, (row, index) -> new AccountController.Activity(row.getString(1), row.getString(2),
                row.getObject(3, LocalDateTime.class)), user.toString(), page * size, size);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('PLATFORM_USERS_MANAGE')")
    public List<AuthService.UserView> all(int page, int size) {
        return users.findAll(PageRequest.of(page, size, Sort.by("createdAt", "id"))).map(auth::view).getContent();
    }

    @Transactional
    @PreAuthorize("hasAuthority('PLATFORM_USERS_MANAGE')")
    public AuthService.UserView status(UUID actor, UUID target, boolean active) {
        lockAdministration();
        var user = auth.requireUser(target, true);
        if (!active && user.active() && sessions.roles(target).contains("SUPER_ADMIN") && activeAdmins() <= 1) {
            throw new ApiFailure(HttpStatus.CONFLICT, "LAST_ADMIN", "The last active Super Admin must stay active.");
        }
        user.changeStatus(active);
        if (!active) {
            sessions.revokeAll(target);
            mfa.revokeChallenges(target);
        }
        sessions.event(actor, active ? "ACCOUNT_ACTIVATED" : "ACCOUNT_DEACTIVATED", "SUCCESS");
        if (!actor.equals(target)) sessions.event(target, active ? "ACCOUNT_ACTIVATED" : "ACCOUNT_DEACTIVATED", "SUCCESS");
        return auth.view(user);
    }

    void lockAdministration() {
        database.queryForObject("""
                SELECT id FROM roles WITH (UPDLOCK, HOLDLOCK) WHERE code = 'SUPER_ADMIN'
                """, String.class);
    }

    int activeAdmins() {
        return database.queryForObject("""
                SELECT COUNT(*) FROM user_roles ur JOIN users u ON u.id = ur.user_id
                JOIN roles r ON r.id = ur.role_id WHERE r.code = 'SUPER_ADMIN' AND u.status = 'ACTIVE'
                """, Integer.class);
    }
}
