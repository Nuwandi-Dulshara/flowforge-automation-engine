package com.flowforge.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

@Component
public class AccessTokens {
    private static final String AUDIENCE = "flowforge-api";
    private final byte[] key;
    private final String issuer;
    private final Duration lifetime;
    private final NimbusJwtDecoder decoder;

    public AccessTokens(@Value("${JWT_SIGNING_KEY}") String key, @Value("${APP_PUBLIC_URL}") String issuer,
                        @Value("${FLOWFORGE_ACCESS_LIFETIME:PT10M}") Duration lifetime) {
        this.key = Base64.getDecoder().decode(key);
        if (this.key.length < 32) throw new IllegalArgumentException("JWT_SIGNING_KEY must contain at least 32 Base64-encoded bytes");
        this.issuer = issuer;
        this.lifetime = lifetime;
        this.decoder = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(this.key, "HmacSHA256"))
                .macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),
                jwt -> jwt.getExpiresAt() != null && jwt.getExpiresAt().isAfter(Instant.now())
                        && jwt.getAudience() != null && jwt.getAudience().contains(AUDIENCE)
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
    }

    public Issued issue(UUID user, UUID session) {
        var now = Instant.now();
        var expiry = now.plus(lifetime);
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .subject(user.toString()).issuer(issuer).audience(AUDIENCE).issueTime(Date.from(now))
                .notBeforeTime(Date.from(now)).expirationTime(Date.from(expiry))
                .claim("sid", session.toString()).build());
        try {
            jwt.sign(new MACSigner(key));
        } catch (JOSEException error) {
            throw new IllegalStateException("Access token could not be signed", error);
        }
        return new Issued(jwt.serialize(), expiry);
    }

    public Jwt read(String token) {
        return decoder.decode(token);
    }

    public record Issued(String token, Instant expiresAt) {}
}
