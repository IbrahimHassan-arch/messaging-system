package com.example.realtime.events;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.example.realtime.dto.RealtimeDtos.MessageEvent;
import com.example.realtime.metrics.RealtimeMetrics;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Consumes MessageCreated events from RabbitMQ and pushes them to the sockets subscribed to the
 * conversation. RabbitMQ delivery is at-least-once, so the same event can arrive twice (for example
 * after an outbox retry); the eventId is remembered and repeats are dropped, making the push
 * effectively-once. The raw JSON is forwarded unchanged.
 */
@Component
public class MessageEventListener {

    private static final Logger log = LoggerFactory.getLogger(MessageEventListener.class);
    private static final int REMEMBER = 20_000;

    private final ObjectMapper objectMapper;
    private final SimpMessagingTemplate template;
    private final RealtimeMetrics metrics;

    /** Bounded memory of recently delivered event ids (oldest forgotten first). */
    private final Map<UUID, Boolean> delivered = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Boolean> eldest) {
            return size() > REMEMBER;
        }
    };

    public MessageEventListener(ObjectMapper objectMapper, SimpMessagingTemplate template,
                                RealtimeMetrics metrics) {
        this.objectMapper = objectMapper;
        this.template = template;
        this.metrics = metrics;
    }

    @RabbitListener(queues = "#{gatewayEventsQueue.name}")
    public void onEvent(String body) {
        MessageEvent event;
        try {
            event = objectMapper.readValue(body, MessageEvent.class);
        } catch (JsonProcessingException e) {
            metrics.eventFailed();
            // A malformed event can never succeed: send it straight to the dead-letter queue.
            throw new AmqpRejectAndDontRequeueException("Unparseable event", e);
        }
        if (event.eventId() == null || event.conversationId() == null) {
            metrics.eventFailed();
            throw new AmqpRejectAndDontRequeueException("Event without eventId/conversationId");
        }

        synchronized (delivered) {
            if (delivered.containsKey(event.eventId())) {
                metrics.eventDuplicate();
                return;
            }
        }

        template.convertAndSend("/topic/conversations." + event.conversationId(), body);

        synchronized (delivered) {
            delivered.put(event.eventId(), Boolean.TRUE);
        }
        long lagNanos = event.createdAt() == null ? 0
                : Duration.between(event.createdAt(), Instant.now()).toNanos();
        metrics.eventDelivered(lagNanos);
        log.debug("Delivered event {} (seq {}) to /topic/conversations.{}",
                event.eventId(), event.serverSequence(), event.conversationId());
    }
}
