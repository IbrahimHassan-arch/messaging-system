package com.example.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;

import com.example.realtime.events.MessageEventListener;
import com.example.realtime.metrics.RealtimeMetrics;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.messaging.simp.SimpMessagingTemplate;

class MessageEventListenerTest {

    SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
    RealtimeMetrics metrics = new RealtimeMetrics(new SimpleMeterRegistry());
    MessageEventListener listener;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        listener = new MessageEventListener(mapper, template, metrics);
    }

    private String json(UUID eventId, UUID conversationId, long seq) {
        return "{\"eventId\":\"" + eventId + "\",\"messageId\":\"" + UUID.randomUUID()
                + "\",\"clientMessageId\":\"" + UUID.randomUUID() + "\",\"conversationId\":\"" + conversationId
                + "\",\"senderId\":\"" + UUID.randomUUID() + "\",\"content\":\"hi\",\"serverSequence\":" + seq
                + ",\"createdAt\":\"2026-01-01T10:00:00.123456Z\"}";
    }

    @Test
    void eventIsPushedToTheConversationTopic() {
        UUID conversationId = UUID.randomUUID();
        String body = json(UUID.randomUUID(), conversationId, 1);

        listener.onEvent(body);

        verify(template).convertAndSend(eq("/topic/conversations." + conversationId), eq(body));
        assertThat(metrics.snapshot().eventsConsumed()).isEqualTo(1);
    }

    @Test
    void redeliveredEventIsPushedOnlyOnce() {
        UUID conversationId = UUID.randomUUID();
        String body = json(UUID.randomUUID(), conversationId, 1);

        listener.onEvent(body);
        listener.onEvent(body); // RabbitMQ at-least-once: same event again

        verify(template, times(1)).convertAndSend(eq("/topic/conversations." + conversationId), eq(body));
        assertThat(metrics.snapshot().eventsDuplicate()).isEqualTo(1);
    }

    @Test
    void garbageGoesToTheDeadLetterQueue() {
        assertThatThrownBy(() -> listener.onEvent("not json"))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(template);
        assertThat(metrics.snapshot().eventsFailed()).isEqualTo(1);
    }
}
