package com.example.realtime.dto;

import java.time.Instant;
import java.util.UUID;

public final class RealtimeDtos {

    private RealtimeDtos() {
    }

    /** Body of a STOMP SEND to /app/chat.send. The sender is never part of it: it is the token's user. */
    public record SendPayload(UUID clientMessageId, UUID conversationId, String content) {
    }

    /** What Chat Core answers for an accepted message. */
    public record StoredMessage(UUID messageId, UUID clientMessageId, UUID conversationId, UUID senderId,
                                String content, long serverSequence, Instant createdAt, String status) {
    }

    /**
     * Private reply to the sender on /user/queue/acks.
     * status: ACCEPTED (stored, duplicate=true when it was a retry), REJECTED (do not retry),
     * UNAVAILABLE (nothing is known to be stored: retry with the SAME clientMessageId).
     */
    public record Ack(UUID clientMessageId, String status, UUID messageId, Long serverSequence,
                      String createdAt, boolean duplicate, String error) {

        public static Ack accepted(UUID clientMessageId, StoredMessage m, boolean duplicate) {
            return new Ack(clientMessageId, "ACCEPTED", m.messageId(), m.serverSequence(),
                    m.createdAt() == null ? null : m.createdAt().toString(), duplicate, null);
        }

        public static Ack rejected(UUID clientMessageId, String error) {
            return new Ack(clientMessageId, "REJECTED", null, null, null, false, error);
        }

        public static Ack unavailable(UUID clientMessageId, String error) {
            return new Ack(clientMessageId, "UNAVAILABLE", null, null, null, false, error);
        }
    }

    /** MessageCreated event published by Chat Core's outbox (parsed only to dedupe and route it). */
    public record MessageEvent(UUID eventId, UUID messageId, UUID clientMessageId, UUID conversationId,
                               UUID senderId, String content, long serverSequence, Instant createdAt) {
    }
}
