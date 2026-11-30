package com.example.realtime.ws;

import java.time.Instant;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.realtime.client.ChatCoreClient;
import com.example.realtime.client.ChatCoreClient.Membership;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * The security guard of the WebSocket protocol. Runs on every frame a client sends:
 *  - CONNECT   : must carry "Authorization: Bearer <jwt>"; the user becomes the session's principal.
 *  - SUBSCRIBE : only /user/queue/* and /topic/conversations.{id}; the second one only for members
 *                (asked from Chat Core, the owner of membership data).
 *  - SEND      : only to /app/* (so nobody can publish straight into /topic/*), and only while the
 *                token is still valid.
 * Throwing makes Spring answer with a STOMP ERROR frame and close the connection.
 */
@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private static final Pattern CONVERSATION_TOPIC =
            Pattern.compile("^/topic/conversations\\.([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})$");

    private final JwtDecoder jwtDecoder;
    private final ChatCoreClient chatCore;

    public StompAuthChannelInterceptor(JwtDecoder jwtDecoder, ChatCoreClient chatCore) {
        this.jwtDecoder = jwtDecoder;
        this.chatCore = chatCore;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message; // heartbeats and internal messages
        }
        StompCommand command = accessor.getCommand();
        if (StompCommand.CONNECT.equals(command) || StompCommand.STOMP.equals(command)) {
            authenticate(accessor);
        } else if (StompCommand.SUBSCRIBE.equals(command)) {
            authorizeSubscribe(accessor);
        } else if (StompCommand.SEND.equals(command)) {
            authorizeSend(accessor);
        }
        return message;
    }

    private void authenticate(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new MessagingException("Authentication required: send 'Authorization: Bearer <token>' in CONNECT");
        }
        String token = header.substring(7).trim();
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(token);
        } catch (JwtException e) {
            throw new MessagingException("Invalid or expired token");
        }
        UUID userId;
        try {
            userId = UUID.fromString(jwt.getSubject());
        } catch (RuntimeException e) {
            throw new MessagingException("Token subject is not a valid user id");
        }
        Instant expiresAt = jwt.getExpiresAt();
        accessor.setUser(new ChatPrincipal(userId, jwt.getClaimAsString("username"), token, expiresAt));
    }

    private void authorizeSubscribe(StompHeaderAccessor accessor) {
        ChatPrincipal user = requireLiveUser(accessor);
        String destination = accessor.getDestination();
        if (destination == null) {
            throw new MessagingException("Subscription without destination");
        }
        if (destination.startsWith("/user/queue/")) {
            return; // private per-user queues (acks); Spring routes them by principal name
        }
        Matcher m = CONVERSATION_TOPIC.matcher(destination);
        if (!m.matches()) {
            throw new MessagingException("Subscription to " + destination + " is not allowed");
        }
        Membership membership = chatCore.checkMembership(user.token(), UUID.fromString(m.group(1)));
        switch (membership) {
            case MEMBER -> { /* allowed */ }
            case UNAVAILABLE -> throw new MessagingException("Cannot verify membership right now, try again");
            default -> throw new MessagingException("You are not a participant of this conversation");
        }
    }

    private void authorizeSend(StompHeaderAccessor accessor) {
        requireLiveUser(accessor);
        String destination = accessor.getDestination();
        if (destination == null || !destination.startsWith("/app/")) {
            throw new MessagingException("Clients may only send to /app/*");
        }
    }

    private ChatPrincipal requireLiveUser(StompHeaderAccessor accessor) {
        if (!(accessor.getUser() instanceof ChatPrincipal user)) {
            throw new MessagingException("Not authenticated");
        }
        if (user.isExpired()) {
            throw new MessagingException("Token expired: log in again and reconnect");
        }
        return user;
    }
}
