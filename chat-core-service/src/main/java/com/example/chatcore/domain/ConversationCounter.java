package com.example.chatcore.domain;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Holds the last server sequence number of one conversation. Locked while a message is stored. */
@Entity
@Table(name = "conversation_counters")
public class ConversationCounter {

    @Id
    @Column(name = "conversation_id")
    private UUID conversationId;

    @Column(name = "last_seq", nullable = false)
    private long lastSeq;

    protected ConversationCounter() {
        // required by JPA
    }

    public ConversationCounter(UUID conversationId) {
        this.conversationId = conversationId;
        this.lastSeq = 0;
    }

    public UUID getConversationId() { return conversationId; }
    public long getLastSeq() { return lastSeq; }
    public void setLastSeq(long lastSeq) { this.lastSeq = lastSeq; }
}
