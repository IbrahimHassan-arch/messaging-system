package com.example.realtime.ws;

import java.security.Principal;

import com.example.realtime.client.ChatCoreClient;
import com.example.realtime.client.ChatCoreClient.SendOutcome;
import com.example.realtime.dto.RealtimeDtos.Ack;
import com.example.realtime.dto.RealtimeDtos.SendPayload;
import com.example.realtime.metrics.RealtimeMetrics;

import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;

/**
 * STOMP SEND /app/chat.send. The message is NOT broadcast from here. It is handed to Chat Core,
 * which stores it durably; only then does the outbox -> RabbitMQ -> gateway path deliver it live
 * to every subscriber (including the sender). The sender additionally gets a private ack.
 */
@Controller
public class ChatSocketController {

    private static final int MAX_CONTENT = 4000;

    private final ChatCoreClient chatCore;
    private final SimpMessagingTemplate template;
    private final RealtimeMetrics metrics;

    public ChatSocketController(ChatCoreClient chatCore, SimpMessagingTemplate template, RealtimeMetrics metrics) {
        this.chatCore = chatCore;
        this.template = template;
        this.metrics = metrics;
    }

    @MessageMapping("/chat.send")
    public void send(SendPayload payload, Principal principal, @Header("simpSessionId") String sessionId) {
        if (!(principal instanceof ChatPrincipal user)) {
            return; // the interceptor already guarantees this; defensive only
        }
        metrics.sendReceived(sessionId);

        if (payload == null || payload.clientMessageId() == null || payload.conversationId() == null
                || payload.content() == null || payload.content().isBlank()
                || payload.content().length() > MAX_CONTENT) {
            metrics.sendRejected();
            reply(user, Ack.rejected(payload == null ? null : payload.clientMessageId(),
                    "clientMessageId, conversationId and content (1-" + MAX_CONTENT + " chars) are required"));
            return;
        }

        long started = System.nanoTime();
        SendOutcome outcome = chatCore.send(user.token(), payload);
        long elapsed = System.nanoTime() - started;

        if (outcome.stored()) {
            metrics.sendAccepted(outcome.duplicate(), elapsed);
            reply(user, Ack.accepted(payload.clientMessageId(), outcome.message(), outcome.duplicate()));
        } else if (outcome.status() >= 500) {
            metrics.sendUnavailable(elapsed);
            reply(user, Ack.unavailable(payload.clientMessageId(),
                    outcome.error() + " (nothing is confirmed stored; retry with the same clientMessageId)"));
        } else {
            metrics.sendRejected();
            reply(user, Ack.rejected(payload.clientMessageId(), outcome.error()));
        }
    }

    private void reply(ChatPrincipal user, Ack ack) {
        template.convertAndSendToUser(user.getName(), "/queue/acks", ack);
    }
}
