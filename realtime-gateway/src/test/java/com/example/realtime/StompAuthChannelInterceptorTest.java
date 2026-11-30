package com.example.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.example.realtime.client.ChatCoreClient;
import com.example.realtime.client.ChatCoreClient.Membership;
import com.example.realtime.ws.ChatPrincipal;
import com.example.realtime.ws.StompAuthChannelInterceptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/** Plain unit tests: no Spring context, no network. */
class StompAuthChannelInterceptorTest {

    final UUID userId = UUID.randomUUID();
    final UUID conversationId = UUID.randomUUID();

    JwtDecoder decoder = mock(JwtDecoder.class);
    ChatCoreClient chatCore = mock(ChatCoreClient.class);
    StompAuthChannelInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new StompAuthChannelInterceptor(decoder, chatCore);
        Instant now = Instant.now();
        Jwt good = Jwt.withTokenValue("good")
                .header("alg", "HS256")
                .subject(userId.toString())
                .claim("username", "alice")
                .issuedAt(now)
                .expiresAt(now.plus(1, ChronoUnit.HOURS))
                .build();
        when(decoder.decode("good")).thenReturn(good);
        when(decoder.decode("bad")).thenThrow(new BadJwtException("nope"));
    }

    private StompHeaderAccessor frame(StompCommand command) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId("s1");
        accessor.setLeaveMutable(true);
        return accessor;
    }

    private Message<byte[]> message(StompHeaderAccessor accessor) {
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private ChatPrincipal alice(Instant expiresAt) {
        return new ChatPrincipal(userId, "alice", "good", expiresAt);
    }

    @Test
    void connectWithValidTokenSetsThePrincipal() {
        StompHeaderAccessor accessor = frame(StompCommand.CONNECT);
        accessor.addNativeHeader("Authorization", "Bearer good");

        interceptor.preSend(message(accessor), null);

        assertThat(accessor.getUser()).isInstanceOf(ChatPrincipal.class);
        assertThat(accessor.getUser().getName()).isEqualTo(userId.toString());
    }

    @Test
    void connectWithoutTokenIsRejected() {
        StompHeaderAccessor accessor = frame(StompCommand.CONNECT);
        assertThatThrownBy(() -> interceptor.preSend(message(accessor), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void connectWithBadTokenIsRejected() {
        StompHeaderAccessor accessor = frame(StompCommand.CONNECT);
        accessor.addNativeHeader("Authorization", "Bearer bad");
        assertThatThrownBy(() -> interceptor.preSend(message(accessor), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void clientsCannotPublishDirectlyToTopics() {
        StompHeaderAccessor accessor = frame(StompCommand.SEND);
        accessor.setUser(alice(Instant.now().plusSeconds(60)));
        accessor.setDestination("/topic/conversations." + conversationId);
        assertThatThrownBy(() -> interceptor.preSend(message(accessor), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void sendToAppDestinationIsAllowed() {
        StompHeaderAccessor accessor = frame(StompCommand.SEND);
        accessor.setUser(alice(Instant.now().plusSeconds(60)));
        accessor.setDestination("/app/chat.send");
        assertThatCode(() -> interceptor.preSend(message(accessor), null)).doesNotThrowAnyException();
    }

    @Test
    void sendWithExpiredTokenIsRejected() {
        StompHeaderAccessor accessor = frame(StompCommand.SEND);
        accessor.setUser(alice(Instant.now().minusSeconds(5)));
        accessor.setDestination("/app/chat.send");
        assertThatThrownBy(() -> interceptor.preSend(message(accessor), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void membersMaySubscribeToTheirConversation() {
        when(chatCore.checkMembership(eq("good"), eq(conversationId))).thenReturn(Membership.MEMBER);
        StompHeaderAccessor accessor = frame(StompCommand.SUBSCRIBE);
        accessor.setUser(alice(Instant.now().plusSeconds(60)));
        accessor.setDestination("/topic/conversations." + conversationId);
        assertThatCode(() -> interceptor.preSend(message(accessor), null)).doesNotThrowAnyException();
    }

    @Test
    void nonMembersCannotSubscribe() {
        when(chatCore.checkMembership(any(), any())).thenReturn(Membership.NOT_MEMBER);
        StompHeaderAccessor accessor = frame(StompCommand.SUBSCRIBE);
        accessor.setUser(alice(Instant.now().plusSeconds(60)));
        accessor.setDestination("/topic/conversations." + conversationId);
        assertThatThrownBy(() -> interceptor.preSend(message(accessor), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void arbitraryTopicsAreRefused() {
        StompHeaderAccessor accessor = frame(StompCommand.SUBSCRIBE);
        accessor.setUser(alice(Instant.now().plusSeconds(60)));
        accessor.setDestination("/topic/everything");
        assertThatThrownBy(() -> interceptor.preSend(message(accessor), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void privateAckQueueIsAllowed() {
        StompHeaderAccessor accessor = frame(StompCommand.SUBSCRIBE);
        accessor.setUser(alice(Instant.now().plusSeconds(60)));
        accessor.setDestination("/user/queue/acks");
        assertThatCode(() -> interceptor.preSend(message(accessor), null)).doesNotThrowAnyException();
    }
}
