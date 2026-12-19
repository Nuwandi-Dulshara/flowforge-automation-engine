package com.flowforge.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthRequests {
    private AuthRequests() {}

    public record Registration(@NotBlank @Size(min = 2, max = 100) String displayName,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 256) String password) {}

    public record Login(@NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 256) String password, boolean rememberMe) {}

    public record EmailAddress(@NotBlank @Email @Size(max = 254) String email) {}

    public record Token(@NotBlank @Size(max = 128) String token) {}

    public record Reset(@NotBlank @Size(max = 128) String token,
            @NotBlank @Size(max = 256) String newPassword) {}
}
