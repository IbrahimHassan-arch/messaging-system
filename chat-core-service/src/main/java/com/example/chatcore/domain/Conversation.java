package com.example.chatcore.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "conversations")
public class Conversation {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ConversationType type;

    private String name;

    @Column(name = "private_key")
    private String privateKey;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "last_message_at")
    private Instant lastMessageAt;

    protected Conversation() {
        // required by JPA
    }

    public static Conversation privateChat(String privateKey, UUID createdBy) {
        Conversation c = new Conversation();
        c.id = UUID.randomUUID();
        c.type = ConversationType.PRIVATE;
        c.privateKey = privateKey;
        c.createdBy = createdBy;
        c.createdAt = Instant.now();
        return c;
    }

    public static Conversation group(String name, UUID createdBy) {
        Conversation c = new Conversation();
        c.id = UUID.randomUUID();
        c.type = ConversationType.GROUP;
        c.name = name;
        c.createdBy = createdBy;
        c.createdAt = Instant.now();
        return c;
    }

    public UUID getId() { return id; }
    public ConversationType getType() { return type; }
    public String getName() { return name; }
    public String getPrivateKey() { return privateKey; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastMessageAt() { return lastMessageAt; }
    public void setLastMessageAt(Instant lastMessageAt) { this.lastMessageAt = lastMessageAt; }
}
