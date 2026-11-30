package com.example.identity.dto;

import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request/response contracts of the Identity Service. */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Size(min = 3, max = 30)
            @Pattern(regexp = "^[A-Za-z0-9_.]+$", message = "may contain letters, digits, '_' and '.' only")
            String username,
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Size(min = 8, max = 72) String password,
            @Size(max = 100) String displayName) {
    }

    /** "username" may also be the account's e-mail address. */
    public record LoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    public record LoginResponse(String accessToken, String tokenType, long expiresInSeconds,
                                UUID userId, String username) {
    }

    public record UserResponse(UUID id, String username, String email, String displayName) {
    }

    /** What other users may see about someone (no e-mail). */
    public record PublicUserResponse(UUID id, String username, String displayName) {
    }
}
