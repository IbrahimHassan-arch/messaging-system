package com.example.chatcore.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.chatcore.domain.Message;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRepository extends JpaRepository<Message, UUID> {

    Optional<Message> findBySenderIdAndClientMessageId(UUID senderId, UUID clientMessageId);

    List<Message> findByConversationIdAndServerSequenceGreaterThanOrderByServerSequenceAsc(
            UUID conversationId, long afterSequence, Pageable pageable);

    long countByConversationId(UUID conversationId);
}
