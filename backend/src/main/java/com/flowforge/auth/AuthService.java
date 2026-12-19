package com.flowforge.auth;

import com.flowforge.audit.SecurityMail;
import com.flowforge.common.ApiFailure;
import com.flowforge.security.AccessTokens;
import com.flowforge.security.AccountPasswords;
import com.flowforge.security.AccountPrincipal;
import com.flowforge.security.OpaqueTokens;
import com.flowforge.user.UserAccount;
import com.flowforge.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    public record UserView(UUID id, String email, String displayName, String status, boolean hasAvatar, List<String> roles) {}
    public record Session(String accessToken, Instant expiresAt, UserView user) {}
    public record LoginResult(Session session, String refresh, Duration cookieLifetime, String challengeId) {}

    private final UserRepository users;
    private final AuthRepository repository;
    private final AccountPasswords passwords;
    private final OpaqueTokens opaque;
    private final AccessTokens access;
    private final SecurityMail mail;
    private final MfaService mfa;
    private final String publicUrl;
    private final Duration dailySession;
    private final Duration rememberedSession;

    public AuthService(UserRepository users, AuthRepository repository, AccountPasswords passwords, OpaqueTokens opaque,
                       AccessTokens access, SecurityMail mail, MfaService mfa, @Value("${APP_PUBLIC_URL}") String publicUrl,
                       @Value("${FLOWFORGE_SESSION_LIFETIME:PT24H}") Duration dailySession,
                       @Value("${FLOWFORGE_REMEMBER_LIFETIME:P30D}") Duration rememberedSession) {
        this.users = users;
        this.repository = repository;
        this.passwords = passwords;
        this.opaque = opaque;
        this.access = access;
        this.mail = mail;
        this.mfa = mfa;
        this.publicUrl = publicUrl.replaceFirst("/$", "");
        this.dailySession = dailySession;
        this.rememberedSession = rememberedSession;
    }

    @Transactional
    public void register(AuthRequests.Registration request) {
        if (request.displayName().strip().length() < 2) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "DISPLAY_NAME", "Enter at least two characters.");
        }
        var user = new UserAccount(request.email().strip(), normalize(request.email()), passwords.hash(request.password()),
                request.displayName().strip());
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException conflict) {
            throw new ApiFailure(HttpStatus.CONFLICT, "EMAIL_UNAVAILABLE", "An account could not be created with that email.");
        }
        sendProof(user, AuthRepository.Proof.VERIFY);
        repository.event(user.id(), "REGISTER", "SUCCESS");
    }

    @Transactional
    public void requestProof(String email, AuthRepository.Proof type) {
        users.findForLogin(normalize(email))
                .filter(user -> type == AuthRepository.Proof.VERIFY ? "PENDING".equals(user.status()) : user.active())
                .ifPresent(user -> sendProof(user, type));
    }

    private void sendProof(UserAccount user, AuthRepository.Proof type) {
        var token = opaque.create();
        var verify = type == AuthRepository.Proof.VERIFY;
        int minutes = verify ? 1440 : 30;
        repository.addProof(type, user.id(), opaque.hash(token), now().plusMinutes(minutes));
        String link = publicUrl + (verify ? "/verify-email" : "/reset-password") + "?token=" + token;
        mail.queue(user.email(), verify ? "Verify your FlowForge email" : "Reset your FlowForge password",
                "Open this single-use link to continue:\n" + link, minutes);
    }

    @Transactional
    public void verify(String token) {
        var user = consume(AuthRepository.Proof.VERIFY, token);
        user.verify();
        repository.event(user.id(), "EMAIL_VERIFIED", "SUCCESS");
    }

    @Transactional
    public void reset(AuthRequests.Reset request) {
        var hash = passwords.hash(request.newPassword());
        var user = consume(AuthRepository.Proof.RESET, request.token());
        if (!user.active()) throw invalidProof();
        changePassword(user, hash);
    }

    private UserAccount consume(AuthRepository.Proof type, String token) {
        var hash = opaque.hash(token);
        var user = repository.proofOwner(type, hash).flatMap(users::findForUpdate).orElseThrow(this::invalidProof);
        if (!repository.consume(type, hash)) throw invalidProof();
        return user;
    }

    @Transactional
    public LoginResult login(AuthRequests.Login request) {
        var user = users.findForLogin(normalize(request.email())).orElse(null);
        var matched = passwords.matches(request.password(), user == null ? null : user.passwordHash());
        if (user == null || !matched || !user.active() || !user.verified() || user.locked()) {
            if (user != null && user.active() && !user.locked()) {
                user.failedLogin();
                if (user.locked()) {
                    repository.event(user.id(), "LOGIN_LOCKOUT", "REJECTED");
                    mail.queue(user.email(), "FlowForge sign-in temporarily locked", "Several sign-in attempts failed.", 1440);
                }
            }
            repository.loginEvent(user == null ? null : user.id(), "REJECTED");

            return null;
        }
        if (mfa.enabled(user.id())) {
            return new LoginResult(null, null, null, mfa.newChallenge(user.id(), request.rememberMe()));
        }
        return beginSession(user, request.rememberMe());
    }

    @Transactional
    public LoginResult challenge(String challengeId, String code) {
        var hash = opaque.hash(challengeId);
        var preview = mfa.challenge(hash);
        if (preview == null) return null;
        var user = users.findForUpdate(preview.user()).orElse(null);
        var current = mfa.challenge(hash);
        if (current == null || user == null || !user.active() || user.locked()) return null;
        boolean valid = mfa.proof(user.id(), code);
        mfa.markChallenge(hash, valid);
        if (!valid) {
            repository.loginEvent(user.id(), "MFA_REJECTED");
            return null;
        }
        return beginSession(user, current.remember());
    }

    private LoginResult beginSession(UserAccount user, boolean remember) {
        user.successfulLogin();
        repository.loginEvent(user.id(), "SUCCESS");
        repository.event(user.id(), "NEW_SESSION", "SUCCESS");
        mail.queue(user.email(), "New FlowForge session", "A new session was started on your FlowForge account.", 1440);
        var authenticated = now();
        var lifetime = remember ? rememberedSession : dailySession;
        return issue(user, UUID.randomUUID(), authenticated, authenticated.plus(lifetime), remember, null);
    }

    @Transactional
    public LoginResult rotate(String rawToken) {
        if (rawToken == null || rawToken.length() > 128) return null;
        var hash = opaque.hash(rawToken);
        var found = repository.findRefresh(hash).orElse(null);
        if (found == null) return null;
        var user = users.findForUpdate(found.userId()).orElse(null);
        var current = repository.findRefresh(hash).orElseThrow();
        if (current.replacedBy() != null) {
            if (repository.revoke(current.userId(), current.family()) > 0 && user != null) {
                repository.event(user.id(), "REFRESH_REUSE", "REVOKED");
                mail.queue(user.email(), "FlowForge session revoked",
                        "A refresh credential was reused. The affected session was revoked.", 1440);
            }
            return null;
        }
        if (user == null || !user.active() || current.revoked() != null || !current.expires().isAfter(now())) return null;
        return issue(user, current.family(), current.authenticated(), current.expires(), current.remember(), current.id());
    }

    private LoginResult issue(UserAccount user, UUID family, LocalDateTime authenticated, LocalDateTime expires,
                              boolean remember, UUID previous) {
        var raw = opaque.create();
        var id = UUID.randomUUID();
        repository.addRefresh(new AuthRepository.Refresh(id, user.id(), family, expires, null, null, authenticated,
                remember), opaque.hash(raw));
        if (previous != null) repository.replaced(previous, id);
        var issued = access.issue(user.id(), family);
        return new LoginResult(new Session(issued.token(), issued.expiresAt(), view(user)), raw,
                remember ? Duration.between(now(), expires) : null, null);
    }

    @Transactional
    public void logout(String rawToken) {
        if (rawToken == null || rawToken.length() > 128) return;
        repository.findRefresh(opaque.hash(rawToken)).ifPresent(refresh -> {
            users.findForUpdate(refresh.userId());
            if (repository.revoke(refresh.userId(), refresh.family()) > 0) {
                repository.event(refresh.userId(), "LOGOUT", "SUCCESS");
            }
        });
    }

    @Transactional
    public void logoutAll(AccountPrincipal account) {
        users.findForUpdate(account.userId());
        repository.revokeAll(account.userId());
        repository.event(account.userId(), "LOGOUT_ALL", "SUCCESS");
    }

    @Transactional
    public void changePassword(AccountPrincipal account, String previous, String next) {
        var user = requireUser(account.userId(), true);
        if (!passwords.matches(previous, user.passwordHash())) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD", "The current password is incorrect.");
        }
        changePassword(user, passwords.hash(next));
    }

    private void changePassword(UserAccount user, String hash) {
        user.changePassword(hash);
        mfa.revokeChallenges(user.id());
        repository.revokeAll(user.id());
        repository.event(user.id(), "PASSWORD_CHANGED", "SUCCESS");
        mail.queue(user.email(), "FlowForge password changed", "The password for your FlowForge account was changed.", 1440);
    }

    public UserAccount requireUser(UUID id, boolean forUpdate) {
        return (forUpdate ? users.findForUpdate(id) : users.findById(id)).orElseThrow(() ->
                new ApiFailure(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "The user could not be found."));
    }

    public UserView view(UserAccount user) {
        return new UserView(user.id(), user.email(), user.displayName(), user.status(), user.avatarKey() != null, repository.roles(user.id()));
    }

    private ApiFailure invalidProof() {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "This link is invalid or has expired.");
    }

    private static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
