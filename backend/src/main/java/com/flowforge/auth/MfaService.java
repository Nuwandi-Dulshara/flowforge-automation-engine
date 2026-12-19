package com.flowforge.auth;

import com.eatthepath.otp.TimeBasedOneTimePasswordGenerator;
import com.flowforge.audit.SecurityMail;
import com.flowforge.common.ApiFailure;
import com.flowforge.security.AccountPasswords;
import com.flowforge.security.OpaqueTokens;
import com.flowforge.security.SecretEncryption;
import com.flowforge.user.UserAccount;
import com.flowforge.user.UserRepository;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.apache.commons.codec.binary.Base32;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MfaService {
    public record Enrollment(String secret, String uri) {}
    public record Challenge(UUID user, boolean remember, int attempts) {}
    private record Credential(byte[] secret, LocalDateTime enabled, LocalDateTime expires, Long accepted) {}

    private final JdbcTemplate db;
    private final UserRepository users;
    private final AuthRepository audit;
    private final AccountPasswords passwords;
    private final OpaqueTokens tokens;
    private final SecretEncryption encryption;
    private final SecurityMail mail;
    private final SecureRandom random = new SecureRandom();
    private final TimeBasedOneTimePasswordGenerator totp = new TimeBasedOneTimePasswordGenerator();

    public MfaService(JdbcTemplate db, UserRepository users, AuthRepository audit, AccountPasswords passwords,
                      OpaqueTokens tokens, SecretEncryption encryption, SecurityMail mail) {
        this.db = db;
        this.users = users;
        this.audit = audit;
        this.passwords = passwords;
        this.tokens = tokens;
        this.encryption = encryption;
        this.mail = mail;
    }

    public boolean enabled(UUID user) {
        var credential = credential(user);
        return credential != null && credential.enabled() != null;
    }

    @Transactional
    public Enrollment setup(UUID id, String password) {
        var user = unlockedAccount(id, password);
        if (enabled(id)) throw new ApiFailure(HttpStatus.CONFLICT, "MFA_ENABLED", "Multi-factor authentication is already enabled.");
        var secret = new byte[20];
        random.nextBytes(secret);
        db.update("DELETE FROM mfa_credentials WHERE user_id = ?", id.toString());
        db.update("""
                INSERT INTO mfa_credentials (user_id, encrypted_secret, enrollment_expires_at)
                VALUES (?, ?, DATEADD(minute, 10, SYSUTCDATETIME()))
                """, id.toString(), encryption.encrypt(secret, context(id)));
        var base32 = new Base32().encodeAsString(secret).replace("=", "");
        return new Enrollment(base32, "otpauth://totp/FlowForge:" + URLEncoder.encode(user.email(), StandardCharsets.UTF_8)
                + "?secret=" + base32 + "&issuer=FlowForge");
    }

    @Transactional
    public List<String> confirm(UUID id, String code) {
        var user = users.findForUpdate(id).orElseThrow();
        var credential = credential(id);
        if (credential == null || credential.enabled() != null
                || !credential.expires().isAfter(LocalDateTime.now(ZoneOffset.UTC)) || !totp(id, credential, code)) throw rejected();
        db.update("UPDATE mfa_credentials SET enabled_at = SYSUTCDATETIME() WHERE user_id = ?", id.toString());
        changed(user, "MFA_ENABLED");
        return newRecoveryCodes(id);
    }

    @Transactional
    public void disable(UUID id, String password, String code) {
        var user = unlockedAccount(id, password);
        if (!proof(id, code)) throw rejected();
        db.update("DELETE FROM mfa_recovery_codes WHERE user_id = ?", id.toString());
        db.update("DELETE FROM mfa_credentials WHERE user_id = ?", id.toString());
        db.update("UPDATE mfa_login_challenges SET used_at = SYSUTCDATETIME() WHERE user_id = ? AND used_at IS NULL", id.toString());
        changed(user, "MFA_DISABLED");
    }

    @Transactional
    public List<String> regenerate(UUID id, String password, String code) {
        var user = unlockedAccount(id, password);
        if (!proof(id, code)) throw rejected();
        changed(user, "MFA_RECOVERY_REPLACED");
        return newRecoveryCodes(id);
    }

    public String newChallenge(UUID id, boolean remember) {
        var token = tokens.create();
        db.update("""
                INSERT INTO mfa_login_challenges (id, user_id, token_hash, expires_at, remember_me)
                VALUES (NEWID(), ?, ?, DATEADD(minute, 5, SYSUTCDATETIME()), ?)
                """, id.toString(), tokens.hash(token), remember);
        return token;
    }

    public Challenge challenge(byte[] hash) {
        return db.query("""
                SELECT user_id, remember_me, attempts FROM mfa_login_challenges
                WHERE token_hash = ? AND used_at IS NULL AND expires_at > SYSUTCDATETIME() AND attempts < 5
                """, (row, index) -> new Challenge(UUID.fromString(row.getString(1)), row.getBoolean(2), row.getInt(3)),
                hash).stream().findFirst().orElse(null);
    }

    public void markChallenge(byte[] hash, boolean success) {
        if (success) {
            db.update("UPDATE mfa_login_challenges SET used_at = SYSUTCDATETIME() WHERE token_hash = ?", hash);
        } else {
            db.update("UPDATE mfa_login_challenges SET attempts = attempts + 1 WHERE token_hash = ?", hash);
        }
    }

    public void revokeChallenges(UUID user) {
        db.update("UPDATE mfa_login_challenges SET used_at = SYSUTCDATETIME() WHERE user_id = ? AND used_at IS NULL",
                user.toString());
    }

    public boolean proof(UUID id, String code) {
        var credential = credential(id);
        if (credential == null || credential.enabled() == null) return false;
        if (code.matches("[0-9]{6}")) return totp(id, credential, code);
        return db.update("""
                UPDATE mfa_recovery_codes SET used_at = SYSUTCDATETIME()
                WHERE user_id = ? AND code_hash = ? AND used_at IS NULL
                """, id.toString(), tokens.hash(code)) == 1;
    }

    private boolean totp(UUID user, Credential credential, String code) {
        if (!code.matches("[0-9]{6}")) return false;
        var key = new SecretKeySpec(encryption.decrypt(credential.secret(), context(user)), "HmacSHA1");
        long now = Instant.now().getEpochSecond() / 30;
        for (long step = now - 1; step <= now + 1; step++) {
            if (credential.accepted() != null && step <= credential.accepted()) continue;
            try {
                int expected = totp.generateOneTimePassword(key, Instant.ofEpochSecond(step * 30));
                if (String.format(Locale.ROOT, "%06d", expected).equals(code)) {
                    return db.update("""
                            UPDATE mfa_credentials SET last_accepted_step = ? WHERE user_id = ?
                            AND (last_accepted_step IS NULL OR last_accepted_step < ?)
                            """, step, user.toString(), step) == 1;
                }
            } catch (InvalidKeyException failure) {
                throw new IllegalStateException("MFA credential is invalid", failure);
            }
        }
        return false;
    }

    private List<String> newRecoveryCodes(UUID user) {
        db.update("DELETE FROM mfa_recovery_codes WHERE user_id = ?", user.toString());
        var codes = new ArrayList<String>();
        for (int i = 0; i < 8; i++) {
            var code = tokens.create().substring(0, 20);
            db.update("INSERT INTO mfa_recovery_codes (id, user_id, code_hash) VALUES (NEWID(), ?, ?)",
                    user.toString(), tokens.hash(code));
            codes.add(code);
        }
        return List.copyOf(codes);
    }

    private Credential credential(UUID id) {
        return db.query("""
                SELECT encrypted_secret, enabled_at, enrollment_expires_at, last_accepted_step
                FROM mfa_credentials WHERE user_id = ?
                """, (row, index) -> new Credential(row.getBytes(1), row.getObject(2, LocalDateTime.class),
                row.getObject(3, LocalDateTime.class), row.getObject(4, Long.class)), id.toString())
                .stream().findFirst().orElse(null);
    }

    private UserAccount unlockedAccount(UUID id, String password) {
        var user = users.findForUpdate(id).orElseThrow();
        if (!user.active() || !passwords.matches(password, user.passwordHash())) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "RECENT_AUTH_REQUIRED", "Enter your current password.");
        }
        return user;
    }

    private void changed(UserAccount user, String type) {
        audit.event(user.id(), type, "SUCCESS");
        mail.queue(user.email(), "FlowForge multi-factor settings changed",
                "The multi-factor authentication settings for your FlowForge account were updated.", 1440);
    }

    private byte[] context(UUID user) {
        return ("mfa:" + user).getBytes(StandardCharsets.UTF_8);
    }

    private ApiFailure rejected() {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "MFA_INVALID", "The code is invalid, expired or already used.");
    }
}
