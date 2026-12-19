package com.flowforge.auth;

import com.flowforge.common.ApiFailure;
import com.flowforge.security.AccountPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private static final String REFRESH = "flowforge_refresh";
    private final AuthService service;
    private final AuthThrottle throttle;
    private final boolean secure;

    public AuthController(AuthService service, AuthThrottle throttle, @Value("${FLOWFORGE_SECURE_COOKIES:true}") boolean secure) {
        this.service = service;
        this.throttle = throttle;
        this.secure = secure;
    }

    @GetMapping("/csrf")
    ResponseEntity<Map<String, String>> csrf(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("token", token.getToken()));
    }

    @PostMapping("/register")
    ResponseEntity<Void> register(@Valid @RequestBody AuthRequests.Registration body, HttpServletRequest request) {
        throttle.check("register", request.getRemoteAddr(), body.email(), 20, 4);
        service.register(body);
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @PostMapping("/verify-email")
    ResponseEntity<Void> verify(@Valid @RequestBody AuthRequests.Token body, HttpServletRequest request) {
        throttle.check("verify", request.getRemoteAddr(), "proof-submission", 90, 2000);
        service.verify(body.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/resend-verification")
    ResponseEntity<Void> resend(@Valid @RequestBody AuthRequests.EmailAddress body, HttpServletRequest request) {
        return sendProof(body, request, AuthRepository.Proof.VERIFY);
    }

    @PostMapping("/forgot-password")
    ResponseEntity<Void> forgot(@Valid @RequestBody AuthRequests.EmailAddress body, HttpServletRequest request) {
        return sendProof(body, request, AuthRepository.Proof.RESET);
    }

    private ResponseEntity<Void> sendProof(AuthRequests.EmailAddress body, HttpServletRequest request,
                                           AuthRepository.Proof type) {
        throttle.check(type.name(), request.getRemoteAddr(), body.email(), 24, 4);
        service.requestProof(body.email(), type);
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/reset-password")
    ResponseEntity<Void> reset(@Valid @RequestBody AuthRequests.Reset body, HttpServletRequest request) {
        throttle.check("reset", request.getRemoteAddr(), body.token(), 24, 6);
        service.reset(body);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/login")
    ResponseEntity<?> login(@Valid @RequestBody AuthRequests.Login body, HttpServletRequest request) {
        throttle.check("login", request.getRemoteAddr(), body.email(), 35, 12);
        return session(service.login(body));
    }

    public record Challenge(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 128) String challengeId,
                            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 32) String code) {}

    @PostMapping("/mfa/challenge")
    ResponseEntity<?> challenge(@Valid @RequestBody Challenge body, HttpServletRequest request) {
        throttle.check("mfa-challenge", request.getRemoteAddr(), body.challengeId(), 40, 8);
        return session(service.challenge(body.challengeId(), body.code()));
    }

    @PostMapping("/refresh")
    ResponseEntity<?> refresh(@CookieValue(name = REFRESH, required = false) String token) {
        return session(service.rotate(token));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = REFRESH, required = false) String token) {
        service.logout(token);
        return clearCookie();
    }

    @PostMapping("/logout-all")
    ResponseEntity<Void> logoutAll(@AuthenticationPrincipal AccountPrincipal principal) {
        service.logoutAll(principal);
        return clearCookie();
    }

    private ResponseEntity<?> session(AuthService.LoginResult result) {
        if (result == null) throw new ApiFailure(HttpStatus.UNAUTHORIZED, "AUTH_FAILED", "Sign-in or session validation failed.");
        if (result.challengeId() != null) {
            return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                    .body(Map.of("challengeId", result.challengeId()));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie(result.refresh(), result.cookieLifetime()).toString())
                .body(result.session());
    }

    private ResponseEntity<Void> clearCookie() {
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        var cookie = ResponseCookie.from(REFRESH, value).httpOnly(true).secure(secure).sameSite("Strict")
                .path("/api/v1/auth");
        if (maxAge != null) cookie.maxAge(maxAge.isNegative() ? Duration.ZERO : maxAge);
        return cookie.build();
    }
}
