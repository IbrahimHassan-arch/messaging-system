package com.example.realtime.ws;

import java.security.Principal;
import java.time.Instant;
import java.util.UUID;

/**
 * The authenticated user of one WebSocket session. getName() is the user id, which is what
 * Spring uses to route /user/queue/... messages. The raw token is kept only to call Chat Core
 * on the user's behalf (Chat Core re-checks it); it is never sent back to any client.
 */
public final class ChatPrincipal implements Principal {

    private final UUID userId;
    private final String username;
    private final String token;
    private final Instant expiresAt;

    public ChatPrincipal(UUID userId, String username, String token, Instant expiresAt) {
        this.userId = userId;
        this.username = username;
        this.token = token;
        this.expiresAt = expiresAt;
    }

    @Override
    public String getName() {
        return userId.toString();
    }

    public UUID userId() { return userId; }

    public String username() { return username; }

    public String token() { return token; }

    public Instant expiresAt() { return expiresAt; }

    public boolean isExpired() {
        return expiresAt != null && !expiresAt.isAfter(Instant.now());
    }

    @Override
    public String toString() {
        return "ChatPrincipal[" + userId + "]"; // never print the token
    }
}
