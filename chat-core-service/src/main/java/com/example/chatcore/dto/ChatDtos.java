package com.example.chatcore.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.chatcore.domain.Conversation;
import com.example.chatcore.domain.ConversationType;
import com.example.chatcore.domain.Message;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request/response contracts of Chat Core (versioned JSON DTOs). */
public final class ChatDtos {

    private ChatDtos() {
    }

    public record PrivateConversationRequest(@NotNull UUID targetUserId) {
    }

    public record GroupConversationRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull @Size(min = 1, max = 99) List<UUID> memberIds) {
    }

    public record ConversationResponse(UUID id, ConversationType type, String name, Instant createdAt,
                                       Instant lastMessageAt, List<UUID> participantIds) {
        public static ConversationResponse from(Conversation c, List<UUID> participantIds) {
            return new ConversationResponse(c.getId(), c.getType(), c.getName(), c.getCreatedAt(),
                    c.getLastMessageAt(), participantIds);
        }
    }

    /** The sender is NOT part of this request: it is always the JWT subject. */
    public record SendMessageRequest(
            @NotNull UUID clientMessageId,
            @NotNull UUID conversationId,
            @NotBlank @Size(max = 4000) String content) {
    }

    public record MessageResponse(UUID messageId, UUID clientMessageId, UUID conversationId, UUID senderId,
                                  String content, long serverSequence, Instant createdAt, String status) {
        public static MessageResponse from(Message m) {
            return new MessageResponse(m.getId(), m.getClientMessageId(), m.getConversationId(), m.getSenderId(),
                    m.getContent(), m.getServerSequence(), m.getCreatedAt(), "ACCEPTED");
        }
    }

    /** nextAfter is the cursor to pass as ?after= on the next call. */
    public record HistoryResponse(List<MessageResponse> messages, long nextAfter, boolean hasMore) {
    }

    /** Event written to the outbox; later published to RabbitMQ for live delivery. */
    public record MessageCreatedEvent(UUID eventId, UUID messageId, UUID clientMessageId, UUID conversationId,
                                      UUID senderId, String content, long serverSequence, Instant createdAt) {
        public static MessageCreatedEvent from(UUID eventId, Message m) {
            return new MessageCreatedEvent(eventId, m.getId(), m.getClientMessageId(), m.getConversationId(),
                    m.getSenderId(), m.getContent(), m.getServerSequence(), m.getCreatedAt());
        }
    }
}
