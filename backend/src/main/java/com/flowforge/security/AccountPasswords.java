package com.flowforge.security;

import com.flowforge.common.ApiFailure;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class AccountPasswords {
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
    private final String dummy = encoder.encode("Transient-login-padding-password");

    public String hash(String password) {
        if (password.length() < 12 || !withinLimit(password) || password.isBlank()
                || password.codePoints().distinct().count() < 6) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "WEAK_PASSWORD",
                    "Use at least 12 characters with six distinct characters, up to 72 UTF-8 bytes.");
        }
        return encoder.encode(password);
    }

    public boolean matches(String password, String hash) {
        if (!withinLimit(password)) return false;
        boolean valid = encoder.matches(password, hash == null ? dummy : hash);
        return hash != null && valid;
    }

    private boolean withinLimit(String password) {
        return password.indexOf(0) < 0 && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}
