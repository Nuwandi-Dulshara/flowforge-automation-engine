package com.flowforge.security;

import com.flowforge.common.ApiFailure;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;

import static org.junit.jupiter.api.Assertions.*;

class PasswordAndJwtTest {
    @Test
    void bcryptDoesNotSilentlyTruncateMultibytePasswords() {
        var password = new AccountPasswords();
        var valid = "A long passphrase ä🚀";
        var hash = password.hash(valid);
        assertTrue(password.matches(valid, hash));
        assertFalse(password.matches(valid + "!", hash));
        var longValue = valid + "🚀".repeat(30);
        assertThrows(ApiFailure.class, () -> password.hash(longValue));
        assertFalse(password.matches(longValue, hash));
        assertThrows(ApiFailure.class, () -> password.hash("12345"));
    }

    @Test
    void accessTokensValidateIssuerSignatureAndExpiry() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String encoded = Base64.getEncoder().encodeToString(key);
        var issuer = new AccessTokens(encoded, "https://flowforge.example", Duration.ofMinutes(10));
        var user = UUID.randomUUID();
        var session = UUID.randomUUID();
        var issued = issuer.issue(user, session);
        assertEquals(session.toString(), issuer.read(issued.token()).getClaimAsString("sid"));
        assertThrows(JwtException.class, () -> issuer.read("invalid.token.value"));
        var other = new AccessTokens(encoded, "https://other.example", Duration.ofMinutes(10));
        assertThrows(JwtException.class, () -> other.read(issued.token()));
        var expired = new AccessTokens(encoded, "https://flowforge.example", Duration.ofSeconds(-1));
        assertThrows(JwtException.class, () -> issuer.read(expired.issue(user, session).token()));
    }
}
