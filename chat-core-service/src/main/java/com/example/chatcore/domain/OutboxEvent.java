package com.example.chatcore.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Transactional-outbox row. Written in the same transaction as the message; a scheduled publisher
 * sends unpublished rows to RabbitMQ and marks them published only after the broker confirms.
 */
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    public static final String MESSAGE_CREATED = "MessageCreated";

    @Id
    @Column(name = "event_id")
    private UUID eventId;

    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Column(nullable = false, length = 8000)
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    protected OutboxEvent() {
        // required by JPA
    }

    public static OutboxEvent messageCreated(UUID eventId, UUID aggregateId, String payloadJson) {
        OutboxEvent e = new OutboxEvent();
        e.eventId = eventId;
        e.aggregateId = aggregateId;
        e.eventType = MESSAGE_CREATED;
        e.payload = payloadJson;
        e.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        e.attempts = 0;
        return e;
    }

    public void markPublished(Instant when) {
        this.publishedAt = when;
        this.nextAttemptAt = null;
    }

    public void markFailed(Instant nextAttempt) {
        this.attempts++;
        this.nextAttemptAt = nextAttempt;
    }

    public UUID getEventId() { return eventId; }
    public UUID getAggregateId() { return aggregateId; }
    public String getEventType() { return eventType; }
    public String getPayload() { return payload; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public int getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
}
