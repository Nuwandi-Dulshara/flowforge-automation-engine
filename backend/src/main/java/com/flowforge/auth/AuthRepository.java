package com.flowforge.auth;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AuthRepository {
    public enum Proof {
        VERIFY("email_verification_tokens"), RESET("password_reset_tokens");
        private final String table;
        Proof(String table) { this.table = table; }
    }

    public record Refresh(UUID id, UUID userId, UUID family, LocalDateTime expires,
                          LocalDateTime revoked, UUID replacedBy, LocalDateTime authenticated, boolean remember) {}
    public record SessionView(UUID id, LocalDateTime createdAt, LocalDateTime lastUsedAt, LocalDateTime expiresAt) {}

    private final JdbcTemplate db;

    public AuthRepository(JdbcTemplate db) {
        this.db = db;
    }

    public void addProof(Proof type, UUID user, byte[] hash, LocalDateTime expires) {
        db.update("UPDATE " + type.table + " SET used_at = SYSUTCDATETIME() WHERE user_id = ? AND used_at IS NULL",
                user.toString());
        db.update("INSERT INTO " + type.table + " (id, user_id, token_hash, expires_at) VALUES (NEWID(), ?, ?, ?)",
                user.toString(), hash, expires);
    }

    public Optional<UUID> proofOwner(Proof type, byte[] hash) {
        return db.query("SELECT user_id FROM " + type.table
                        + " WHERE token_hash = ? AND used_at IS NULL AND expires_at > SYSUTCDATETIME()",
                (row, index) -> UUID.fromString(row.getString(1)), hash).stream().findFirst();
    }

    public boolean consume(Proof type, byte[] hash) {
        return db.update("UPDATE " + type.table + " SET used_at = SYSUTCDATETIME()"
                + " WHERE token_hash = ? AND used_at IS NULL AND expires_at > SYSUTCDATETIME()", hash) == 1;
    }

    public Optional<Refresh> findRefresh(byte[] hash) {
        return db.query("""
                SELECT id, user_id, family_id, expires_at, revoked_at, replaced_by_id, authenticated_at, remember_me
                FROM refresh_tokens WHERE token_hash = ?
                """, (row, index) -> new Refresh(UUID.fromString(row.getString(1)), UUID.fromString(row.getString(2)),
                UUID.fromString(row.getString(3)), row.getObject(4, LocalDateTime.class),
                row.getObject(5, LocalDateTime.class), row.getString(6) == null ? null : UUID.fromString(row.getString(6)),
                row.getObject(7, LocalDateTime.class), row.getBoolean(8)), hash).stream().findFirst();
    }

    public void addRefresh(Refresh session, byte[] hash) {
        db.update("""
                INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, expires_at, authenticated_at, remember_me, last_used_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME())
                """, session.id().toString(), session.userId().toString(), hash, session.family().toString(),
                session.expires(), session.authenticated(), session.remember());
    }

    public void replaced(UUID previous, UUID next) {
        db.update("""
                UPDATE refresh_tokens SET revoked_at = SYSUTCDATETIME(), last_used_at = SYSUTCDATETIME(), replaced_by_id = ?
                WHERE id = ?
                """, next.toString(), previous.toString());
    }

    public int revoke(UUID user, UUID family) {
        return db.update("""
                UPDATE refresh_tokens SET revoked_at = SYSUTCDATETIME()
                WHERE user_id = ? AND family_id = ? AND revoked_at IS NULL
                """, user.toString(), family.toString());
    }

    public void revokeAll(UUID user) {
        db.update("UPDATE refresh_tokens SET revoked_at = SYSUTCDATETIME() WHERE user_id = ? AND revoked_at IS NULL",
                user.toString());
    }

    public boolean live(UUID user, UUID family) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT CAST(CASE WHEN EXISTS (
                    SELECT 1 FROM refresh_tokens r JOIN users u ON u.id = r.user_id
                    WHERE r.user_id = ? AND r.family_id = ? AND r.revoked_at IS NULL
                      AND r.expires_at > SYSUTCDATETIME() AND u.status = 'ACTIVE'
                ) THEN 1 ELSE 0 END AS bit)
                """, Boolean.class, user.toString(), family.toString()));
    }

    public List<SessionView> sessions(UUID user) {
        return db.query("""
                SELECT family_id, authenticated_at, last_used_at, expires_at
                FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL AND expires_at > SYSUTCDATETIME()
                ORDER BY authenticated_at DESC
                """, (row, index) -> new SessionView(UUID.fromString(row.getString(1)),
                row.getObject(2, LocalDateTime.class), row.getObject(3, LocalDateTime.class),
                row.getObject(4, LocalDateTime.class)), user.toString());
    }

    public List<String> roles(UUID user) {
        return db.queryForList("""
                SELECT roles.code FROM user_roles JOIN roles ON roles.id = user_roles.role_id
                WHERE user_roles.user_id = ? AND roles.scope = 'PLATFORM'
                """, String.class, user.toString());
    }

    public List<String> permissions(UUID user) {
        return db.queryForList("""
                SELECT DISTINCT p.code FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                JOIN role_permissions rp ON rp.role_id = r.id JOIN permissions p ON p.id = rp.permission_id
                WHERE ur.user_id = ? AND r.scope = 'PLATFORM'
                """, String.class, user.toString());
    }

    public void loginEvent(UUID user, String outcome) {
        db.update("INSERT INTO login_history (id, user_id, outcome) VALUES (NEWID(), ?, ?)",
                user == null ? null : user.toString(), outcome);
    }

    public void event(UUID user, String event, String outcome) {
        db.update("INSERT INTO security_events (id, user_id, event_type, outcome) VALUES (NEWID(), ?, ?, ?)",
                user == null ? null : user.toString(), event, outcome);
    }
}
