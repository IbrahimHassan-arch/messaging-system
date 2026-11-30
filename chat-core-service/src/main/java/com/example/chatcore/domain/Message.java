package com.example.chatcore.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "messages")
public class Message {

    @Id
    private UUID id;

    @Column(name = "client_message_id", nullable = false)
    private UUID clientMessageId;

    @Column(name = "conversation_id", nullable = false)
    private UUID conversationId;

    @Column(name = "sender_id", nullable = false)
    private UUID senderId;

    @Column(nullable = false, length = 4000)
    private String content;

    @Column(name = "server_sequence", nullable = false)
    private long serverSequence;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Message() {
        // required by JPA
    }

    public static Message create(UUID clientMessageId, UUID conversationId, UUID senderId,
                                 String content, long serverSequence, Instant createdAt) {
        Message m = new Message();
        m.id = UUID.randomUUID();
        m.clientMessageId = clientMessageId;
        m.conversationId = conversationId;
        m.senderId = senderId;
        m.content = content;
        m.serverSequence = serverSequence;
        m.createdAt = createdAt;
        return m;
    }

    public UUID getId() { return id; }
    public UUID getClientMessageId() { return clientMessageId; }
    public UUID getConversationId() { return conversationId; }
    public UUID getSenderId() { return senderId; }
    public String getContent() { return content; }
    public long getServerSequence() { return serverSequence; }
    public Instant getCreatedAt() { return createdAt; }
}
