package com.example.identity.service;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.example.common.ApiException;
import com.example.identity.domain.User;
import com.example.identity.domain.UserRepository;
import com.example.identity.dto.AuthDtos.LoginRequest;
import com.example.identity.dto.AuthDtos.LoginResponse;
import com.example.identity.dto.AuthDtos.PublicUserResponse;
import com.example.identity.dto.AuthDtos.RegisterRequest;
import com.example.identity.dto.AuthDtos.UserResponse;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokens;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, TokenService tokens) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
    }

    @Transactional
    public UserResponse register(RegisterRequest request) {
        String username = request.username().trim().toLowerCase(Locale.ROOT);
        String email = request.email().trim().toLowerCase(Locale.ROOT);

        if (users.existsByUsername(username)) {
            throw new ApiException(HttpStatus.CONFLICT, "Username is already taken");
        }
        if (users.existsByEmail(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "E-mail is already registered");
        }

        User user = User.create(username, email, passwordEncoder.encode(request.password()), request.displayName());
        // saveAndFlush so a concurrent duplicate hits the UNIQUE constraint right here (mapped to HTTP 409).
        users.saveAndFlush(user);
        return toResponse(user);
    }

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request) {
        String login = request.username().trim().toLowerCase(Locale.ROOT);
        Optional<User> found = login.contains("@") ? users.findByEmail(login) : users.findByUsername(login);

        // One generic message for every failure so attackers cannot learn which usernames exist.
        User user = found
                .filter(User::isEnabled)
                .filter(u -> passwordEncoder.matches(request.password(), u.getPasswordHash()))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));

        TokenService.IssuedToken token = tokens.issue(user);
        return new LoginResponse(token.value(), "Bearer", token.expiresInSeconds(), user.getId(), user.getUsername());
    }

    @Transactional(readOnly = true)
    public UserResponse me(UUID userId) {
        return users.findById(userId)
                .map(this::toResponse)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));
    }

    @Transactional(readOnly = true)
    public PublicUserResponse publicProfile(UUID userId) {
        return users.findById(userId)
                .map(u -> new PublicUserResponse(u.getId(), u.getUsername(), u.getDisplayName()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));
    }

    @Transactional(readOnly = true)
    public List<PublicUserResponse> search(String query) {
        String prefix = query.trim().toLowerCase(Locale.ROOT);
        if (prefix.length() < 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Search query must be at least 2 characters");
        }
        return users.findTop20ByUsernameStartingWith(prefix).stream()
                .map(u -> new PublicUserResponse(u.getId(), u.getUsername(), u.getDisplayName()))
                .toList();
    }

    private UserResponse toResponse(User u) {
        return new UserResponse(u.getId(), u.getUsername(), u.getEmail(), u.getDisplayName());
    }
}
